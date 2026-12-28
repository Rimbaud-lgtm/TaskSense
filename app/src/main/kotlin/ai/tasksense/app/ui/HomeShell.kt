package ai.tasksense.app.ui

import ai.tasksense.app.TaskSenseApp
import ai.tasksense.app.diagnostics.PermissionSnapshot
import ai.tasksense.app.recognition.CandidateDetailSheet
import ai.tasksense.app.recognition.UserInputScreen
import ai.tasksense.core.calendar.*
import ai.tasksense.core.recognition.*
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import java.time.*

/** Things only the activity can do. */
class HostActions(val requestNotifications:()->Unit,val requestCalendar:((Boolean)->Unit)->Unit,val openNotificationAccess:()->Unit,val reconnect:()->Unit)
data class HostState(val permissions:PermissionSnapshot,val unlocked:Boolean)
data class Notice(val text:String,val action:String?=null,val onAction:()->Unit={})

/** Shared page services: background work, short messages, instant "done" feedback. */
@Stable class HomeController(val app:TaskSenseApp,val nav:HomeNav,private val scope:CoroutineScope) {
    var notice by mutableStateOf<Notice?>(null)
    /** Last known app list, shown at once while it is read again. */
    var sources:List<ai.tasksense.app.diagnostics.InstalledSource>?=null
    /** Finished on screen right away; the encrypted write follows in the background. */
    val finished=mutableStateMapOf<String,Boolean>()
    fun say(text:String){notice=Notice(text)}
    fun change(success:Notice?=null,failure:String="没有完成，内容可能刚刚变过，请再看一眼",onSuccess:()->Unit={},onFailure:()->Unit={},block:suspend ()->Unit) {
        scope.launch{
            val began=android.os.SystemClock.elapsedRealtime();var written=false
            // The answer appears as soon as the change is stored; reminders are recalculated after that.
            try{withContext(Dispatchers.IO){app.mutateEvent{block();written=true
                    android.util.Log.i("TaskSenseUi","stored in ${android.os.SystemClock.elapsedRealtime()-began} ms")
                    withContext(Dispatchers.Main){onSuccess();if(success!=null)notice=success}}}
                android.util.Log.i("TaskSenseUi","change took ${android.os.SystemClock.elapsedRealtime()-began} ms")}
            catch(e:CancellationException){throw e}
            // Only the type and place of the error are logged, never event content.
            catch(e:Exception){android.util.Log.w("TaskSenseUi","change failed: ${e.javaClass.simpleName} at ${e.stackTrace.firstOrNull{it.className.startsWith("ai.tasksense")}}")
                if(!written){onFailure();notice=Notice(failure)}}
        }
    }
    fun later(block:suspend ()->Unit){scope.launch{try{block()}catch(e:CancellationException){throw e}catch(_:Exception){notice=Notice("没有完成，请再试一次")}}}
    fun finish(id:String,parcel:Boolean=false) {
        if(finished[id]==true)return
        finished[id]=true
        change(Notice(if(parcel)"已取件"else "做完了","撤销"){undo(id)},onFailure={finished.remove(id)}){app.recognition.fusion.markDone(id)}
    }
    fun undo(id:String,after:String="已恢复"){finished.remove(id);change(Notice(after)){app.recognition.fusion.rollbackLatest(id)}}
}

private val BarHeight=62.dp
/** Bottom space a page leaves so that its last row can scroll clear of the floating bar. */
@Composable fun barSpace()=BarHeight+44.dp+WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
@Composable fun topSpace()=WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

@Composable fun HomeShell(app:TaskSenseApp,nav:HomeNav,host:HostState,actions:HostActions,fixedNow:ZonedDateTime?=null) {
    val clock by rememberMinute();val now=fixedNow?:clock
    SkyTheme(now.hour*60+now.minute){Home(app,nav,host,actions,now)}
}
@Composable private fun Home(app:TaskSenseApp,nav:HomeNav,host:HostState,actions:HostActions,phoneNow:ZonedDateTime) {
    val sky=LocalSky.current;val scope=rememberCoroutineScope();val home=remember{HomeController(app,nav,scope)}
    val saved by app.reminders.settingsState.collectAsStateWithLifecycle()
    val zone=remember(saved.view.calendarZone,phoneNow.zone){saved.view.calendarZone?.let{runCatching{ZoneId.of(it)}.getOrNull()}?:phoneNow.zone}
    val now=remember(phoneNow,zone){phoneNow.withZoneSameInstant(zone)}
    val views by app.recognition.fusion.entities.collectAsStateWithLifecycle()
    val candidates by app.recognition.candidates.collectAsStateWithLifecycle()
    val waiting=remember(candidates){candidates.filter(::needsReview)}
    val lessons=remember(saved.timetable,zone){Lessons.all(saved.timetable,zone)}
    val busy=remember(views,lessons){Conflicts.busy(views.map{it.entity})+lessons.map{it.busy()}};val clashes=remember(busy){Conflicts.all(busy)}
    val pager=rememberPagerState(nav.tab){3}
    val backdrop=rememberGraphicsLayer()
    LaunchedEffect(nav.tab){if(pager.currentPage!=nav.tab||pager.isScrollInProgress)pager.animateScrollToPage(nav.tab,animationSpec=tween(420,easing=Glide))}
    LaunchedEffect(views){views.forEach{if(it.entity.event.intent==EventIntent.COMPLETE||it.entity.event.parcel?.status==LogisticsStatus.COLLECTED)home.finished.remove(it.entity.id)}}
    // The other two pages are prepared right after the first frame and then stay alive, so switching only slides.
    var warm by remember{mutableStateOf(false)}
    LaunchedEffect(Unit){withFrameNanos{};delay(250);warm=true}
    BackHandler(nav.canGoBack){nav.back()}
    SystemBarColors(sky)
    Box(Modifier.fillMaxSize()) {
        val hidden=if(nav.covered)Modifier.clearAndSetSemantics{}else Modifier
        Box(Modifier.fillMaxSize().recordInto(backdrop).then(hidden)) {
            SkyBackground(sky.minute)
            HorizontalPager(pager,Modifier.fillMaxSize(),beyondViewportPageCount=if(warm)2 else 0,userScrollEnabled=false,key={it}) {page->
                if(!host.unlocked)Locked() else when(page) {
                    HomeNav.TODAY->TodayScreen(home,views,now,host,clashes,lessons)
                    HomeNav.CALENDAR->CalendarScreen(home,views,waiting,now,lessons)
                    else->ReviewScreen(home,waiting,views,zone,busy)
                }
            }
        }
        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            Column(Modifier.align(Alignment.BottomCenter).then(hidden).navigationBarsPadding().padding(start=16.dp,end=16.dp,bottom=20.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                if(!nav.covered)NoticeBar(home)
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    TabBar(nav.tab,if(host.unlocked)waiting.size else 0,Modifier.weight(1f)){nav.tab=it}
                    RoundButton(Icons.PLUS,"添加",{nav.adding=true},Modifier.testTag("add"),BarHeight)
                }
            }
        }
        PageStack(home,host,actions,zone,views,now)
        ExpandingDetail(home,views,now,host.unlocked,clashes)
        if(nav.covered)Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start=16.dp,end=16.dp,bottom=96.dp)){NoticeBar(home)}
    }
    if(nav.adding)QuickAddSheet(home,now,busy)
    if(host.unlocked)nav.lesson?.let{LessonDialog(home,it,now)}
    if(host.unlocked)nav.candidate?.let{id->CandidateDetailSheet(app,id,nav.candidateAction,onClose={nav.candidate=null;nav.candidateAction=null})}
}
/** Status and navigation icons follow the same rule as text: dark on a bright sky, light on a dark one. */
@Composable private fun SystemBarColors(sky:SkyColors) {
    val view=LocalView.current
    LaunchedEffect(sky.bare.light,sky.bar.light){(view.context as? Activity)?.window?.let{window->WindowCompat.getInsetsController(window,view).apply{
        isAppearanceLightStatusBars=!sky.bare.light;isAppearanceLightNavigationBars=!sky.bar.light}}}
}
@Composable private fun Locked() {
    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Text("解锁手机后显示你的安排",color=LocalSky.current.bare.text)}
}
@Composable private fun TabBar(selected:Int,waiting:Int,modifier:Modifier,onSelect:(Int)->Unit) {
    val sky=LocalSky.current;val spot=animateFloatAsState(selected.toFloat(),tween(420,easing=Glide),label="tab")
    Glass(RoundedCornerShape(31.dp),modifier.height(BarHeight).testTag("tab-bar")) {
        // The moving disc is read while drawing, so sliding it does not recompose anything.
        Row(Modifier.matchParentSize().padding(4.dp).drawBehind{
            val width=size.width/3
            drawRoundRect(sky.activeFill,Offset(width*spot.value,0f),Size(width,size.height),CornerRadius(size.height/2))
        }) {listOf("今天","日历","待确认").forEachIndexed{index,label->
            val on=index==selected;val ink=if(on)sky.active.link else sky.bar.text
            Row(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(27.dp)).selectable(on,role=Role.Tab){onSelect(index)}.testTag("tab-$index"),
                horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                Text(label,color=ink,fontSize=15.sp,fontWeight=if(on)FontWeight.Bold else FontWeight.Medium,maxLines=1)
                if(index==2&&waiting>0)Box(Modifier.padding(start=5.dp).defaultMinSize(20.dp,20.dp).background(Color(0xFFB8420B),CircleShape).padding(horizontal=5.dp),contentAlignment=Alignment.Center){
                    Text(if(waiting>99)"99+"else "$waiting",color=Color.White,fontSize=12.sp,lineHeight=16.sp,fontWeight=FontWeight.Bold)}
            }
        }}
    }
}
@Composable private fun NoticeBar(home:HomeController) {
    val current=home.notice
    LaunchedEffect(current){if(current!=null){delay(if(current.action==null)3500 else 6000);if(home.notice===current)home.notice=null}}
    AnimatedVisibility(current!=null,enter=fadeIn()+slideInVertically{it/2},exit=fadeOut()) {
        val shown=remember{mutableStateOf(current)};if(current!=null)shown.value=current
        shown.value?.let{item->Row(Modifier.padding(bottom=12.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xF01B2330)).padding(start=20.dp,end=if(item.action==null)20.dp else 6.dp)
            .heightIn(min=48.dp).semantics{liveRegion=LiveRegionMode.Polite}.testTag("notice"),verticalAlignment=Alignment.CenterVertically){
            Text(item.text,color=Color.White,fontSize=15.sp,modifier=Modifier.weight(1f,fill=false))
            item.action?.let{label->Box(Modifier.padding(start=8.dp).heightIn(min=44.dp).clip(RoundedCornerShape(22.dp)).clickable{home.notice=null;item.onAction()}.padding(horizontal=14.dp).testTag("notice-action"),
                contentAlignment=Alignment.Center){Text(label,color=Color(0xFFB9D4FF),fontSize=15.sp,fontWeight=FontWeight.Bold)}}
        }}
    }
}
/** Settings and other full pages slide over the home pages; the sky underneath stays the same. */
@Composable private fun PageStack(home:HomeController,host:HostState,actions:HostActions,zone:ZoneId,views:List<ai.tasksense.app.fusion.UnifiedEntityView>,now:ZonedDateTime) {
    val nav=home.nav;val pages=nav.pages.toList()
    AnimatedContent(pages,Modifier.fillMaxSize(),transitionSpec={
        val forward=targetState.size>=initialState.size;val move=tween<IntOffset>(380,easing=Glide)
        (slideInHorizontally(move){if(forward)it else -it/4} togetherWith slideOutHorizontally(move){if(forward)-it/4 else it})
            .apply{targetContentZIndex=targetState.size.toFloat()}.using(SizeTransform(clip=false))
    },contentKey={it.joinToString("/")},label="pages") {stack->
        val page=stack.lastOrNull()
        if(page==null)Spacer(Modifier.fillMaxSize()) else Box(Modifier.fillMaxSize().pointerInput(Unit){}.testTag("page-$page")) {
            SkyBackground(LocalSky.current.minute)
            when {
                page==HomeNav.INPUT->PageFrame("粘贴一段话",nav::back){UserInputScreen(home.app,nav.sharedText,{id->
                    nav.sharedText=null;nav.home()
                    home.later{val entity=withContext(Dispatchers.IO){home.app.database.events().canonicalFor(id)}
                        if(entity==null)nav.openCandidate(id)else nav.openDetail(entity.id)}
                },Modifier.fillMaxSize())}
                page==HomeNav.TIMETABLE->PageFrame("课表",nav::back){TimetablePage(home,now)}
                page==HomeNav.WRAP->PageFrame("今天收个尾",nav::back){if(host.unlocked)WrapPage(home,views,now)}
                page.startsWith(HomeNav.TOOL)->ToolPage(home,page.removePrefix(HomeNav.TOOL).toIntOrNull()?:0,host,actions)
                else->SettingsPage(home,page,host,actions,zone)
            }
        }
    }
}
/** Title row for every full page. */
@Composable fun PageFrame(title:String,onBack:()->Unit,content:@Composable ()->Unit) {
    val sky=LocalSky.current
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
            RoundButton(Icons.BACK,"返回",onBack,Modifier.testTag("page-back"))
            Text(title,fontSize=22.sp,fontWeight=FontWeight.Bold,color=sky.bare.text,modifier=Modifier.padding(start=14.dp).semantics{heading()})
        }
        CompositionLocalProvider(LocalContentColor provides sky.bare.text){Box(Modifier.weight(1f).padding(horizontal=20.dp)){content()}}
    }
}
fun needsReview(view:ai.tasksense.app.recognition.CandidateView)=view.state==ReviewState.PENDING&&
    (view.result.classification !in setOf(Classification.CHAT,Classification.UNKNOWN)||view.result.semantic?.let{it.action !in setOf(SemanticAction.CHAT,SemanticAction.UNKNOWN,SemanticAction.QUESTION,SemanticAction.CONDITIONAL)}==true)&&
    view.result.sourceKind !in setOf(ai.tasksense.core.SourceKind.MANUAL,ai.tasksense.core.SourceKind.IMAGE_IMPORT)
