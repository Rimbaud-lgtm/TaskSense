package ai.tasksense.app

import android.graphics.Bitmap
import android.net.Uri
import ai.tasksense.app.imageimport.ImageImportRepository
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageImportSafetyTest {
    @Test fun canHubCropRotateUsesOnlyBoundedPrivateUriAndProducesReadableOutput(){
        val instrumentation=InstrumentationRegistry.getInstrumentation();val ctx=instrumentation.targetContext
        require(ctx.packageName=="ai.tasksense.app.verification")
        val repository=ImageImportRepository(ctx);val file=repository.tempFile("png")
        instrumentation.context.assets.open("ocr-phase6/OCR001.png").use{input->file.outputStream().use{input.copyTo(it)}}
        val intent=android.content.Intent(ctx,ai.tasksense.app.imageimport.ImageCropActivity::class.java).setData(repository.uri(file))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        val directory=java.io.File(ctx.cacheDir,"image-import");val before=directory.listFiles().orEmpty().map{it.name}.toSet()
        androidx.test.core.app.ActivityScenario.launch<ai.tasksense.app.imageimport.ImageCropActivity>(intent).use{scenario->
            val deadline=android.os.SystemClock.elapsedRealtime()+10000;var ready=false
            while(!ready&&android.os.SystemClock.elapsedRealtime()<deadline){
                scenario.onActivity{ready=it.window.decorView.findViewWithTag<android.widget.Button>("crop-save").isEnabled}
                if(!ready)android.os.SystemClock.sleep(50)
            }
            assertTrue(ready)
            scenario.onActivity{activity->activity.window.decorView.findViewWithTag<android.widget.Button>("crop-rotate").performClick()
                activity.window.decorView.findViewWithTag<android.widget.Button>("crop-save").performClick()}
            val outputDeadline=android.os.SystemClock.elapsedRealtime()+10000
            while(scenario.state!=androidx.lifecycle.Lifecycle.State.DESTROYED&&android.os.SystemClock.elapsedRealtime()<outputDeadline)android.os.SystemClock.sleep(50)
            assertEquals(androidx.lifecycle.Lifecycle.State.DESTROYED,scenario.state)
            val cropped=directory.listFiles().orEmpty().single{it.name !in before&&it.extension=="jpg"}
            val bitmap=repository.decode(cropped);assertTrue(bitmap.width>0&&bitmap.height>0);assertTrue(maxOf(bitmap.width,bitmap.height)<=2560)
            bitmap.recycle();repository.remove(cropped)
        }
        repository.remove(file)
    }
    @Test fun boundedReadRejectsInvalidContentAndNetworkAndRotatesExifThenCleans()=runBlocking{
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext;require(ctx.packageName=="ai.tasksense.app.verification")
        val repository=ImageImportRepository(ctx)
        assertTrue(runCatching{repository.prepare(Uri.parse("https://example.invalid/private.png"))}.isFailure)
        val corrupt=repository.tempFile();corrupt.writeText("not an image")
        assertTrue(runCatching{repository.prepare(repository.uri(corrupt))}.isFailure);repository.remove(corrupt)
        val file=repository.tempFile();val bitmap=Bitmap.createBitmap(600,300,Bitmap.Config.ARGB_8888)
        file.outputStream().use{bitmap.compress(Bitmap.CompressFormat.JPEG,90,it)};bitmap.recycle()
        ExifInterface(file).apply{setAttribute(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_ROTATE_90.toString());saveAttributes()}
        val prepared=repository.prepare(repository.uri(file));val image=repository.decode(prepared.file)
        assertEquals(300,image.width);assertEquals(600,image.height);image.recycle()
        repository.remove(prepared.file);repository.remove(file);assertFalse(file.exists());assertFalse(prepared.file.exists())
        val oversized=repository.tempFile();java.io.RandomAccessFile(oversized,"rw").use{it.setLength(21L*1024*1024)}
        assertTrue(runCatching{repository.prepare(repository.uri(oversized))}.isFailure);repository.remove(oversized)
        Unit
    }
}
