package ai.tasksense.app.island

import android.content.Context
import android.graphics.*
import android.os.Build
import android.text.*
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat

/**
 * Draws the name of an event as a wide white icon. The idea of using the icon slot for text comes from ZFHelper (Apache-2.0) and Capsulyric.
 * Only for Xiaomi's island: a normal status bar would squeeze the words into a square.
 */
object LiveName {
    fun supported()=Build.VERSION.SDK_INT>=36&&listOf(Build.MANUFACTURER,Build.BRAND).any{it.lowercase() in setOf("xiaomi","redmi","poco")}
    fun icon(context:Context,name:String)=draw(context,name)?.let(IconCompat::createWithBitmap)
    internal fun draw(context:Context,name:String):Bitmap? {
        if(name.isBlank())return null
        return try {
            val metrics=context.resources.displayMetrics;val sharp=3f
            val paint=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{textSize=16f*metrics.density*sharp;color=Color.WHITE;isFakeBoldText=true}
            // About six Chinese characters fit beside the camera.
            val label=TextUtils.ellipsize(name.trim(),paint,98f*metrics.density*sharp,TextUtils.TruncateAt.END).toString()
            val font=paint.fontMetrics;val side=2f*metrics.density*sharp;val edge=3f*metrics.density*sharp
            val bitmap=createBitmap((paint.measureText(label)+side*2).toInt().coerceAtLeast(1),(font.descent-font.ascent+edge*2).toInt())
            bitmap.density=(metrics.densityDpi*sharp).toInt()
            Canvas(bitmap).apply{density=Bitmap.DENSITY_NONE}.drawText(label,side,edge-font.ascent,paint);bitmap
        }catch(_:RuntimeException){null}
    }
}
