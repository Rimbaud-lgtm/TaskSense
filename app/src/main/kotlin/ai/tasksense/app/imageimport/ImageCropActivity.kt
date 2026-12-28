package ai.tasksense.app.imageimport

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.canhub.cropper.CropImageView

/** CanHub owns crop/zoom/rotation. Only our already bounded private copy reaches the view. */
class ImageCropActivity:AppCompatActivity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState);window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val repository=ImageImportRepository(this)
        val source=intent.data
        if(source?.scheme!="content"||source.authority!="$packageName.images"){finish();return}
        val output=repository.tempFile();val outputUri=repository.uri(output)
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(12,48,12,36)}
        val crop=CropImageView(this).apply{tag="crop-view"}
        val controls=LinearLayout(this)
        val rotate=Button(this).apply{tag="crop-rotate";text="旋转90°";setOnClickListener{crop.rotateImage(90)}}
        val cancel=Button(this).apply{text="取消";setOnClickListener{repository.remove(output);finish()}}
        val save=Button(this).apply{tag="crop-save";text="完成裁剪";isEnabled=false;setOnClickListener{
            isEnabled=false;crop.croppedImageAsync(reqWidth=2560,reqHeight=2560,customOutputUri=outputUri)
        }}
        crop.setOnSetImageUriCompleteListener{_,_,error->save.isEnabled=error==null
            if(error!=null)Toast.makeText(this,"图片无法打开，请重新选择",Toast.LENGTH_LONG).show()}
        crop.setOnCropImageCompleteListener{_,result->
            if(result.isSuccessful){setResult(Activity.RESULT_OK,Intent().setData(outputUri).putExtra("cropFile",output.name));finish()}
            else{repository.remove(output);save.isEnabled=true;Toast.makeText(this,"裁剪未完成，请重试",Toast.LENGTH_LONG).show()}
        }
        controls.addView(rotate);controls.addView(cancel);controls.addView(save)
        root.addView(controls);root.addView(crop,LinearLayout.LayoutParams(-1,0,1f));setContentView(root)
        crop.setImageUriAsync(source)
    }
}
