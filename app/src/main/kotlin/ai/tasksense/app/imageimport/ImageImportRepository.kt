package ai.tasksense.app.imageimport

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.UUID

data class PreparedImage(val file:File,val digest:String)
class ImageImportRepository(private val context:Context) {
    private val directory=File(context.cacheDir,"image-import").apply{mkdirs()}
    fun tempFile(extension:String="jpg")=File(directory,"${UUID.randomUUID()}.$extension")
    fun uri(file:File):Uri {require(file.canonicalFile.parentFile==directory.canonicalFile);return FileProvider.getUriForFile(context,"${context.packageName}.images",file)}
    suspend fun prepare(source:Uri):PreparedImage=withContext(Dispatchers.IO) {
        require(source.scheme=="content"){"请选择相册、相机或分享的图片"}
        val temporary=tempFile("source")
        try {
            val hash=MessageDigest.getInstance("SHA-256")
            context.contentResolver.openInputStream(source)?.use{input->temporary.outputStream().use{output->
                val buffer=ByteArray(16*1024);var total=0L
                while(true){val count=input.read(buffer);if(count<0)break;total+=count
                    require(total<=20L*1024*1024){"图片超过20MB，请先缩小或裁剪"};hash.update(buffer,0,count);output.write(buffer,0,count)}
            }}?:error("图片访问已失效，请重新选择")
            val bitmap=decode(temporary)
            val output=tempFile()
            try{output.outputStream().use{require(bitmap.compress(Bitmap.CompressFormat.JPEG,95,it))};PreparedImage(output,hash.digest().joinToString(""){"%02x".format(it)})}
            catch(e:Exception){output.delete();throw e}finally{bitmap.recycle()}
        }finally{temporary.delete()}
    }
    fun decode(file:File):Bitmap {
        require(file.length()<=20L*1024*1024)
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(file.path,bounds)
        require(bounds.outWidth>0&&bounds.outHeight>0){"无法读取图片；请尝试 JPG 或 PNG，部分机型不支持 HEIC"}
        require(bounds.outWidth.toLong()*bounds.outHeight<=100_000_000L){"图片尺寸过大，请先缩小"}
        var sample=1
        while(maxOf(bounds.outWidth,bounds.outHeight)/sample>2560)sample*=2
        val bitmap=requireNotNull(BitmapFactory.decodeFile(file.path,BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888}))
        try {
            val exif=ExifInterface(file);val matrix=Matrix()
            if(exif.isFlipped)matrix.postScale(-1f,1f)
            if(exif.rotationDegrees!=0)matrix.postRotate(exif.rotationDegrees.toFloat())
            if(matrix.isIdentity)return bitmap
            val oriented=Bitmap.createBitmap(bitmap,0,0,bitmap.width,bitmap.height,matrix,true)
            if(oriented!==bitmap)bitmap.recycle()
            return oriented
        }catch(e:Exception){bitmap.recycle();throw e}
    }
    fun remove(file:File?) {if(file!=null&&file.canonicalFile.parentFile==directory.canonicalFile)file.delete()}
    /** Previous process drafts are deliberately not persisted. Call once on a cold app start. */
    fun cleanAbandoned(beforeMillis:Long){directory.listFiles()?.filter{it.isFile&&it.lastModified()<beforeMillis}?.forEach{it.delete()}}
}
