package ai.tasksense.app.ui

import ai.tasksense.core.sky.SkyModel
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.time.ZonedDateTime

@Immutable data class SkyInk(val light:Boolean,val text:Color,val soft:Color,val now:Color,val warn:Color,val link:Color)
@Immutable data class SkyColors(val minute:Int,val night:Float,val bare:SkyInk,val card:SkyInk,val pill:SkyInk,val bar:SkyInk,val active:SkyInk,
    val cardFill:Color,val pillFill:Color,val glassFill:Color,val activeFill:Color,val edge:Color,val next:Color)
val LocalSky=compositionLocalOf<SkyColors>{error("SkyTheme is missing")}
/** Same curve for every movement in the app. */
val Glide=CubicBezierEasing(.32f,.72f,0f,1f)

/** Ticks once a minute, only while visible. Pages must not run their own per-second clocks. */
@Composable fun rememberMinute():State<ZonedDateTime> {
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    return produceState(ZonedDateTime.now(),lifecycle){
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            while(true){
                val next=ZonedDateTime.now();value=next
                delay(60_000L-next.toInstant().toEpochMilli()%60_000L+20L)
            }
        }
    }
}
@Composable private fun animatedInk(ink:SkyModel.Ink):SkyInk {
    val previous=remember{booleanArrayOf(ink.light)}
    // Only the dark/light flip is animated. The small minute-to-minute drift is applied directly.
    val spec:AnimationSpec<Color> = if(previous[0]!=ink.light)tween(700)else snap()
    SideEffect{previous[0]=ink.light}
    val text by animateColorAsState(Color(ink.text),spec,label="ink")
    val soft by animateColorAsState(Color(ink.soft),spec,label="soft")
    val now by animateColorAsState(Color(ink.now),spec,label="now")
    val warn by animateColorAsState(Color(ink.warn),spec,label="warn")
    val link by animateColorAsState(Color(ink.link),spec,label="link")
    return SkyInk(ink.light,text,soft,now,warn,link)
}
@Composable fun SkyTheme(minute:Int,content:@Composable ()->Unit) {
    val palette=remember(minute){SkyModel.palette(minute)}
    val colors=SkyColors(minute,palette.night.toFloat(),animatedInk(palette.bare),animatedInk(palette.card),animatedInk(palette.pill),
        animatedInk(palette.bar),animatedInk(palette.active),Color(palette.cardFill),Color(palette.pillFill),Color(palette.glassFill),
        Color(palette.activeFill),Color(palette.edge),Color(palette.next))
    TaskSenseTheme(palette.night>.5){CompositionLocalProvider(LocalSky provides colors,content=content)}
}
private val Day=lightColorScheme(primary=Color(0xFF1F5FD9),onPrimary=Color.White,secondary=Color(0xFF36404F),background=Color(0xFFF4F6FA),
    onBackground=Color(0xFF161B24),surface=Color(0xFFF9FAFC),onSurface=Color(0xFF161B24),onSurfaceVariant=Color(0xFF36404F),
    primaryContainer=Color(0xFFDCE7FC),onPrimaryContainer=Color(0xFF123A86),secondaryContainer=Color(0xFFE1E8F5),onSecondaryContainer=Color(0xFF1C2A44),
    surfaceContainerHighest=Color(0xFFDFE5EE),surfaceContainerHigh=Color(0xFFF1F4F9),surfaceContainerLow=Color(0xFFF6F8FB),surfaceContainer=Color(0xFFF1F4F9),outline=Color(0xFF66738A),outlineVariant=Color(0xFFC9D1DE))
private val Night=darkColorScheme(primary=Color(0xFFB9D4FF),onPrimary=Color(0xFF0D2A5C),secondary=Color(0xFFD3DBE9),background=Color(0xFF111827),
    onBackground=Color(0xFFF5F7FC),surface=Color(0xFF172033),onSurface=Color(0xFFF5F7FC),onSurfaceVariant=Color(0xFFD3DBE9),
    primaryContainer=Color(0xFF254A94),onPrimaryContainer=Color(0xFFE6EEFF),secondaryContainer=Color(0xFF2A3854),onSecondaryContainer=Color(0xFFE6EEFF),
    surfaceContainerHighest=Color(0xFF33415C),surfaceContainerHigh=Color(0xFF1E2A42),surfaceContainerLow=Color(0xFF192338),surfaceContainer=Color(0xFF1E2A42),outline=Color(0xFF9DAAC0),outlineVariant=Color(0xFF3B4963))
@Composable fun TaskSenseTheme(dark:Boolean,content:@Composable ()->Unit)=MaterialTheme(colorScheme=if(dark)Night else Day,content=content)
@Composable fun TaskSenseTheme(content:@Composable ()->Unit) {
    val now=remember{ZonedDateTime.now()}
    TaskSenseTheme(SkyModel.night(now.hour*60+now.minute)>.5,content)
}

/** One gradient and four soft clouds. Redrawn once a minute, never while scrolling. */
@Composable fun SkyBackground(minute:Int,modifier:Modifier=Modifier) {
    val frame=remember(minute){SkyModel.frame(minute)}
    fun opaque(rgb:Int)=Color(rgb or (0xFF shl 24))
    Spacer(modifier.fillMaxSize().graphicsLayer{}.drawWithCache{
        val sx=size.width/SkyModel.WIDTH.toFloat();val sy=size.height/SkyModel.HEIGHT.toFloat()
        val base=Brush.verticalGradient(0f to opaque(frame.top),.5f to opaque(frame.middle),1f to opaque(frame.bottom))
        val unit=100f
        val clouds=frame.blobs.map{blob->val color=opaque(blob.color)
            blob to Brush.radialGradient(0f to color.copy(alpha=blob.alpha.toFloat()),1f to color.copy(alpha=0f),center=Offset.Zero,radius=unit)}
        onDrawBehind{
            drawRect(base)
            clouds.forEach{(blob,brush)->withTransform({
                translate(blob.x.toFloat()*sx,blob.y.toFloat()*sy)
                scale(blob.rx.toFloat()*sx/unit,blob.ry.toFloat()*sy/unit,Offset.Zero)
            }){drawCircle(brush,unit,Offset.Zero)}}
        }
    })
}
