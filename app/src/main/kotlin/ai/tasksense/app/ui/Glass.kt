package ai.tasksense.app.ui

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

/** The page below the floating bars, recorded so that only the small area behind each bar is blurred. */
val LocalBackdrop=staticCompositionLocalOf<GraphicsLayer?>{null}
fun Modifier.recordInto(layer:GraphicsLayer)=drawWithContent{layer.record{this@drawWithContent.drawContent()};drawLayer(layer)}

/** Real blur needs Android 12. Older phones get the same shape with a more solid fill. */
@Composable fun Glass(shape:Shape,modifier:Modifier=Modifier,content:@Composable BoxScope.()->Unit) {
    val sky=LocalSky.current;val backdrop=LocalBackdrop.current;val blurred=backdrop!=null&&Build.VERSION.SDK_INT>=31
    var origin by remember{mutableStateOf(Offset.Zero)}
    Box(modifier.onGloballyPositioned{origin=it.positionInRoot()}) {
        Box(Modifier.matchParentSize().clip(shape)) {
            if(blurred&&backdrop!=null)Spacer(Modifier.matchParentSize().graphicsLayer{
                renderEffect=BlurEffect(24.dp.toPx(),24.dp.toPx(),TileMode.Clamp);clip=true
            }.drawBehind{translate(-origin.x,-origin.y){drawLayer(backdrop)}})
            Spacer(Modifier.matchParentSize().background(when{blurred->sky.glassFill;backdrop==null->sky.pillFill;else->sky.glassFill.copy(alpha=.9f)}).border(1.dp,sky.edge,shape))
        }
        content()
    }
}
val CardShape=RoundedCornerShape(20.dp)
@Composable fun SoftCard(modifier:Modifier=Modifier,padding:PaddingValues=PaddingValues(horizontal=16.dp,vertical=6.dp),content:@Composable ColumnScope.()->Unit) {
    val sky=LocalSky.current
    CompositionLocalProvider(LocalContentColor provides sky.card.text){
        Column(modifier.fillMaxWidth().clip(CardShape).background(sky.cardFill).padding(padding),content=content)
    }
}

object Icons {
    const val SLIDERS="M4 7h10M18 7h2M4 17h2M10 17h10M18 7a2 2 0 1 1-4 0a2 2 0 1 1 4 0M10 17a2 2 0 1 1-4 0a2 2 0 1 1 4 0"
    const val PLUS="M12 5v14M5 12h14"
    const val BACK="M15 5l-7 7l7 7"
    const val NEXT="M9 5l7 7l-7 7"
    const val CHECK="M5 12.5l4.5 4.5L19 7.5"
    const val MIC="M12 4a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0V7a3 3 0 0 1 3-3M5.5 11.5a6.5 6.5 0 0 0 13 0M12 18v3"
    const val MORE="M5 12h.01M12 12h.01M19 12h.01"
}
@Composable fun LineIcon(path:String,color:Color,modifier:Modifier=Modifier,size:Dp=22.dp,width:Float=2f) {
    val shape=remember(path){PathParser().parsePathString(path).toPath()}
    Canvas(modifier.size(size)){scale(this.size.width/24f,Offset.Zero){
        drawPath(shape,color,style=Stroke(width,cap=StrokeCap.Round,join=StrokeJoin.Round))}}
}
@Composable fun RoundButton(icon:String,label:String,onClick:()->Unit,modifier:Modifier=Modifier,size:Dp=46.dp) {
    val sky=LocalSky.current
    Glass(CircleShapeRef,modifier.size(size)){
        Box(Modifier.matchParentSize().clip(CircleShapeRef).clickable(onClickLabel=label,role=Role.Button,onClick=onClick).semantics{contentDescription=label},
            contentAlignment=Alignment.Center){LineIcon(icon,if(LocalBackdrop.current==null)sky.pill.text else sky.bar.text)}
    }
}
private val CircleShapeRef=RoundedCornerShape(50)
@Composable fun PrimaryButton(text:String,onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true) {
    val sky=LocalSky.current
    Box(modifier.heightIn(min=44.dp).clip(RoundedCornerShape(22.dp)).background(if(enabled)sky.next else sky.next.copy(alpha=.45f))
        .clickable(enabled=enabled,role=Role.Button,onClick=onClick).padding(horizontal=20.dp),contentAlignment=Alignment.Center){
        Text(text,color=Color.White,fontWeight=FontWeight.Bold,style=MaterialTheme.typography.bodyLarge)}
}
@Composable fun QuietButton(text:String,onClick:()->Unit,modifier:Modifier=Modifier,filled:Boolean=true,color:Color=LocalSky.current.card.text) {
    Box(modifier.heightIn(min=44.dp).clip(RoundedCornerShape(22.dp)).then(if(filled)Modifier.background(LocalSky.current.activeFill)else Modifier)
        .clickable(role=Role.Button,onClick=onClick).padding(horizontal=16.dp),contentAlignment=Alignment.Center){
        Text(text,color=color,style=MaterialTheme.typography.bodyLarge)}
}
