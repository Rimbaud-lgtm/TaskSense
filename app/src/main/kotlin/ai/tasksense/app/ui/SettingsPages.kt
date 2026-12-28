package ai.tasksense.app.ui

import ai.tasksense.app.diagnostics.*
import ai.tasksense.app.reminder.EventReminderDialog
import ai.tasksense.core.ListenerState
import ai.tasksense.core.reminder.*
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import java.time.*

@Composable internal fun SettingsPage(home:HomeController,page:String,host:HostState,actions:HostActions,zone:ZoneId) {
    val back={home.nav.back()}
    when(page) {
        HomeNav.CAPTURE->PageFrame("从通知里找安排",back){CapturePage(home,host,actions)}
        HomeNav.SOURCES->PageFrame("哪些应用",back){SourcesPage(home)}
        HomeNav.PRIVACY->PageFrame("隐私与数据",back){PrivacyPage(home)}
        HomeNav.BACKGROUND->PageFrame("收不到提醒？",back){BackgroundPage(home,host,actions)}
        HomeNav.ARCHIVE->PageFrame("撤掉的安排",back){ArchivePage(home,zone)}
        HomeNav.ABOUT->PageFrame("关于",back){AboutPage(home)}
        HomeNav.TOOLS->PageFrame("开发者选项",back){ToolList(home)}
        else->PageFrame("设置",back){MainSettings(home,host,actions)}
    }
}
@Composable private fun Page(tag:String,content:LazyListScope.()->Unit) {
    val bottom=WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()+32.dp
    LazyColumn(Modifier.fillMaxSize().testTag(tag),contentPadding=PaddingValues(top=8.dp,bottom=bottom),verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
}
@Composable private fun Group(title:String?,content:@Composable ColumnScope.()->Unit) {
    val sky=LocalSky.current
    Column(Modifier.padding(bottom=14.dp)) {
        if(title!=null)Text(title,fontSize=15.sp,lineHeight=22.sp,color=sky.bare.soft,modifier=Modifier.padding(start=4.dp,bottom=8.dp).semantics{heading()})
        SoftCard(padding=PaddingValues(0.dp),content=content)
    }
}
@Composable private fun RowShell(modifier:Modifier,title:String,note:String?,last:Boolean,tail:@Composable RowScope.()->Unit) {
    val sky=LocalSky.current
    Row(modifier.fillMaxWidth().heightIn(min=54.dp).padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end=12.dp)) {
            Text(title,fontSize=16.sp,lineHeight=24.sp,color=sky.card.text)
            if(note!=null)Text(note,fontSize=13.sp,lineHeight=19.sp,color=sky.card.soft)
        }
        tail()
    }
    if(!last)HorizontalDivider(Modifier.padding(horizontal=16.dp),color=sky.card.soft.copy(alpha=.18f))
}
@Composable private fun LinkRow(title:String,value:String?=null,tag:String="",note:String?=null,last:Boolean=false,onClick:()->Unit)=
    RowShell(Modifier.clickable(role=Role.Button,onClick=onClick).testTag(tag),title,note,last) {
        val sky=LocalSky.current
        if(value!=null)Text(value,fontSize=15.sp,color=sky.card.soft,textAlign=TextAlign.End,maxLines=2,overflow=TextOverflow.Ellipsis,modifier=Modifier.widthIn(max=190.dp))
        LineIcon(Icons.NEXT,sky.card.soft,Modifier.padding(start=4.dp),16.dp)
    }
@Composable private fun SwitchRow(title:String,on:Boolean,tag:String,note:String?=null,last:Boolean=false,enabled:Boolean=true,onChange:(Boolean)->Unit)=
    RowShell(Modifier,title,note,last){Switch(on,onChange,Modifier.testTag(tag).semantics{contentDescription=title},enabled=enabled)}
@Composable private fun Explain(text:String)=Text(text,fontSize=14.sp,lineHeight=22.sp,color=LocalSky.current.bare.soft,modifier=Modifier.padding(horizontal=4.dp,vertical=4.dp))
private fun leadText(minutes:Int)=if(minutes==0)"准时"else ai.tasksense.core.calendar.durationText(minutes.toLong())
private fun clockText(minutes:Int)="${minutes/60}:${"%02d".format(minutes%60)}"

@Composable private fun MainSettings(home:HomeController,host:HostState,actions:HostActions) {
    val app=home.app;val nav=home.nav;val repository=app.reminders
    val local by app.settings.state.collectAsStateWithLifecycle();val saved by repository.settingsState.collectAsStateWithLifecycle()
    val saveError by repository.settingsError.collectAsStateWithLifecycle()
    val archived by app.recognition.fusion.archivedEntities.collectAsStateWithLifecycle()
    var lead by remember{mutableStateOf(false)};var quiet by remember{mutableStateOf(false)}
    var calendar by remember{mutableStateOf(false)};val calendarFailed by app.phoneCalendar.failed.collectAsStateWithLifecycle()
    fun save(block:suspend ()->Unit){app.runSettingsAction(block)}
    val missing=listOf(host.permissions.notificationAccess,local.effectivePolicy.enabled,local.localTextConsent).count{!it}
    val config=saved.config
    Page("settings-list") {
        if(local.storageError||saved.storageError||saveError!=null)item{Text(saveError?:"设置没能读出来，请重新打开应用再试",fontSize=15.sp,color=LocalSky.current.bare.now)}
        item{Group("找安排") {
            LinkRow("从通知里找安排",if(missing==0)"已开启"else "还差 $missing 步","open-capture"){nav.openPage(HomeNav.CAPTURE)}
            LinkRow("哪些应用","${local.policy.allowedPackages.size} 个","open-sources",last=true){nav.openPage(HomeNav.SOURCES)}
        }}
        item{Group("提醒") {
            if(!host.permissions.appNotificationsEnabled)LinkRow("系统还没允许发通知","去允许","request-reminder-permission",onClick=actions.requestNotifications)
            SwitchRow("到时间提醒我",config.enabled,"reminder-enabled",enabled=saved.loaded){value->save{repository.updateConfig{it.copy(enabled=value)}}}
            LinkRow("提前多久","任务 ${leadText(config.taskLeadMinutes)}，会议 ${leadText(config.meetingLeadMinutes)}","edit-reminder-policy"){lead=true}
            LinkRow("免打扰",if(config.quiet.enabled)"${clockText(config.quiet.startMinute)} 到 ${clockText(config.quiet.endMinute)}"else "关","edit-quiet"){quiet=true}
            SwitchRow("早上告诉我今天的安排",config.morningBrief,"morning-brief","第一件事前半小时，没安排就不打扰",enabled=saved.loaded&&config.enabled){value->save{repository.updateConfig{it.copy(morningBrief=value)}}}
            SwitchRow("晚上提醒没做完的事",config.eveningWrap,"evening-wrap","21:30，都做完了就不打扰",enabled=saved.loaded&&config.enabled){value->save{repository.updateConfig{it.copy(eveningWrap=value)}}}
            SwitchRow("找到新安排马上告诉我",saved.important,"important-tips-enabled",enabled=saved.loaded){value->save{repository.setImportantTips(value)}}
            SwitchRow("上灵动岛",saved.view.island,"island-enabled",when{android.os.Build.VERSION.SDK_INT<36->"这台手机的系统还没有，会用普通通知代替";else->"开始前半小时出现在手机自带的灵动岛上"},
                enabled=saved.loaded&&config.enabled){value->save{repository.updateViewPreferences{it.copy(island=value)}}}
            if(saved.view.island&&host.permissions.appNotificationsEnabled&&ai.tasksense.app.island.LiveIsland.promotionAllowed(app)==false)LinkRow("系统还没允许上灵动岛","去允许","island-permission"){ai.tasksense.app.island.LiveIsland.openPromotionSettings(app)}
            LinkRow("收不到提醒？",null,"open-background",last=true){nav.openPage(HomeNav.BACKGROUND)}
        }}
        item{Group("课表和日历") {
            LinkRow("课表",saved.timetable?.let{"${it.courses.size} 门课"}?:"导入","open-timetable"){nav.openPage(HomeNav.TIMETABLE)}
            SwitchRow("写进手机日历",saved.view.phoneCalendar,"phone-calendar",if(calendarFailed)"上次没写进去，下次有变化时再试"else if(saved.view.phoneCalendar&&!app.phoneCalendar.allowed())"日历权限被收回了，关掉再开一次"else "单独建一个日历，不动你原来的",last=true,enabled=saved.loaded){value->
                if(value)calendar=true else save{repository.updateViewPreferences{it.copy(phoneCalendar=false)}}}
        }}
        item{Group("其他") {
            if(archived.isNotEmpty())LinkRow("撤掉的安排","${archived.size} 件","open-archive"){nav.openPage(HomeNav.ARCHIVE)}
            if(saved.view.calendarZone!=null)LinkRow("时区固定为 ${saved.view.calendarZone}","改回跟随手机","calendar-zone-reset"){save{repository.updateViewPreferences{it.copy(calendarZone=null)}}}
            LinkRow("隐私与数据","只存在本机","open-privacy"){nav.openPage(HomeNav.PRIVACY)}
            LinkRow("关于",null,"open-about",last=true){nav.openPage(HomeNav.ABOUT)}
        }}
    }
    if(lead)LeadDialog(config,{lead=false}){next->lead=false;save{repository.updateConfig{it.copy(taskLeadMinutes=next.taskLeadMinutes,meetingLeadMinutes=next.meetingLeadMinutes,pickupDelayMinutes=next.pickupDelayMinutes)}}}
    if(quiet)QuietDialog(config.quiet,{quiet=false}){next->quiet=false;save{repository.updateConfig{it.copy(quiet=next)}}}
    if(calendar)AlertDialog({calendar=false},title={Text("写进手机日历")},text={Text("会在手机日历里单独建一个叫 TaskSense 的日历，把已确认的安排和课表放进去，以后跟着更新。\n\n你原来的日历不会看，也不会改。关掉后这个日历会一起删掉。",fontSize=16.sp,lineHeight=24.sp)},
        confirmButton={TextButton({calendar=false;actions.requestCalendar{fine->if(fine)save{repository.updateViewPreferences{it.copy(phoneCalendar=true)}}else home.say("没有日历权限，没有开启")}},Modifier.testTag("confirm-phone-calendar")){Text("开启")}},
        dismissButton={TextButton({calendar=false}){Text("取消")}})
}
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun Choices(title:String,options:List<Int>,value:Int,tag:String,label:(Int)->String=::leadText,onPick:(Int)->Unit) {
    Text(title,fontSize=15.sp,modifier=Modifier.padding(top=8.dp))
    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){(options+value).distinct().sorted().forEach{option->
        FilterChip(option==value,{onPick(option)},{Text(label(option),fontSize=15.sp)},Modifier.testTag("$tag-$option"))}}
}
@Composable private fun LeadDialog(config:ReminderConfig,onClose:()->Unit,onSave:(ReminderConfig)->Unit) {
    var next by remember{mutableStateOf(config)}
    AlertDialog(onClose,title={Text("提前多久提醒")},text={Column(Modifier.verticalScroll(rememberScrollState())) {
        Choices("任务",listOf(0,15,30,60,180,1440),next.taskLeadMinutes,"policy-task"){next=next.copy(taskLeadMinutes=it)}
        Choices("会议和日程",listOf(0,5,10,15,30,60),next.meetingLeadMinutes,"policy-meeting"){next=next.copy(meetingLeadMinutes=it)}
        Choices("快递到了以后",listOf(0,30,60,180),next.pickupDelayMinutes,"policy-pickup",{if(it==0)"马上"else "过 "+leadText(it)}){next=next.copy(pickupDelayMinutes=it)}
    }},confirmButton={TextButton({onSave(next)},Modifier.testTag("save-reminder-policy")){Text("保存")}},dismissButton={TextButton(onClose){Text("取消")}})
}
private fun pickClock(context:Context,value:Int,onPick:(Int)->Unit)=TimePickerDialog(context,{_,hour,minute->onPick(hour*60+minute)},value/60,value%60,true).show()
@Composable private fun QuietDialog(quiet:QuietHours,onClose:()->Unit,onSave:(QuietHours)->Unit) {
    var next by remember{mutableStateOf(quiet)};val context=LocalContext.current
    AlertDialog(onClose,title={Text("免打扰")},text={Column {
        Row(verticalAlignment=Alignment.CenterVertically){Text("这段时间不提醒",Modifier.weight(1f),fontSize=16.sp);Switch(next.enabled,{next=next.copy(enabled=it)},Modifier.testTag("quiet-enabled"))}
        if(next.enabled)Row(Modifier.padding(top=8.dp),verticalAlignment=Alignment.CenterVertically) {
            OutlinedButton({pickClock(context,next.startMinute){next=next.copy(startMinute=it)}}){Text(clockText(next.startMinute),fontSize=16.sp)}
            Text("到",Modifier.padding(horizontal=10.dp),fontSize=16.sp)
            OutlinedButton({pickClock(context,next.endMinute){next=next.copy(endMinute=it)}}){Text(clockText(next.endMinute),fontSize=16.sp)}
        }
        if(next.enabled)Text("被挡住的提醒会在免打扰结束后补上。",fontSize=14.sp,modifier=Modifier.padding(top=8.dp))
    }},confirmButton={TextButton({onSave(next)},Modifier.testTag("save-quiet")){Text("保存")}},dismissButton={TextButton(onClose){Text("取消")}})
}
@Composable private fun rememberSources(home:HomeController):List<InstalledSource>? {
    val sources by produceState(home.sources){value=withContext(Dispatchers.IO){installedSources(home.app)};home.sources=value}
    return sources
}
/** Three separate decisions, each asked on its own. None of them is switched on silently. */
@Composable private fun CapturePage(home:HomeController,host:HostState,actions:HostActions) {
    val app=home.app;val local by app.settings.state.collectAsStateWithLifecycle();val sources=rememberSources(home)
    val auto by app.reminders.autoSettings.collectAsStateWithLifecycle()
    var scope by remember{mutableStateOf<Set<String>?>(null)};var consent by remember{mutableStateOf(false)}
    val usable=local.loaded&&!local.storageError
    Page("capture-list") {
        item{Explain("聊天、邮件、快递这些通知里常常带着安排。开启后会找出来直接加进安排，并发一条通知告诉你；加错了，在通知上点“不要这条”就行。全部在这台手机上完成，不联网。")}
        item{Group("一共三步") {
            LinkRow("1. 允许读取通知",if(host.permissions.notificationAccess)"已允许"else "去允许","capture-access","在系统设置里打开",onClick=actions.openNotificationAccess)
            SwitchRow("2. 看我选的应用",local.effectivePolicy.enabled,"capture-switch",if(local.pendingCapturePackages.isNotEmpty()&&local.scopeReviewed)"有 ${local.pendingCapturePackages.size} 个新应用等你确认"
                else "已选 ${local.policy.allowedPackages.size} 个",enabled=usable){value->if(value&&(!local.scopeReviewed||local.pendingCapturePackages.isNotEmpty()))scope=local.policy.allowedPackages else app.settings.setEnabled(value)}
            if(local.scopeReviewed&&local.pendingCapturePackages.isNotEmpty())LinkRow("确认新应用",null,"review-capture-scope"){scope=local.policy.allowedPackages}
            SwitchRow("3. 读懂通知里的文字",local.localTextConsent,"local-analysis-consent","不开的话，只知道来了通知，找不出安排",last=true,enabled=usable){value->if(value)consent=true else app.settings.setLocalTextConsent(false)}
        }}
        item{Group(null){
            SwitchRow("认出来就直接加入",auto.direct!=false,"direct-add","关掉的话，会先放到“待确认”等你点",enabled=usable){value->app.runSettingsAction{app.reminders.updateAutoSettings{it.copy(direct=value)}}}
            LinkRow("选择应用",null,"capture-sources",last=true){home.nav.openPage(HomeNav.SOURCES)}
        }}
    }
    scope?.let{CaptureScopeDialog(home,it,sources.orEmpty()){next->scope=next}}
    if(consent)ConsentDialog({consent=false}){app.settings.setLocalTextConsent(true);consent=false}
}
@Composable internal fun ConsentDialog(onClose:()->Unit,onAgree:()->Unit)=AlertDialog(onClose,title={Text("读懂通知里的文字")},
    text={Text("只看你选中的应用收到的新通知，在这台手机上分析，不上传。\n\n验证码、支付和安全类通知会跳过。通知原文不保存，只加密保存时间、地点这类结果和一小段依据。\n\n随时可以关掉，关掉后没确认过的结果会一起清除。",fontSize=16.sp,lineHeight=24.sp)},
    confirmButton={TextButton(onAgree,Modifier.testTag("agree-local-analysis")){Text("同意")}},dismissButton={TextButton(onClose){Text("先不开")}})
@Composable internal fun CaptureScopeDialog(home:HomeController,scope:Set<String>,sources:List<InstalledSource>,onChange:(Set<String>?)->Unit) {
    val app=home.app;val local by app.settings.state.collectAsStateWithLifecycle()
    AlertDialog({onChange(null)},title={Text("看这 ${scope.size} 个应用的通知？")},text={Column {
        Text(if(local.localTextConsent)"会在本机读懂它们的新通知，原文不保存。以后新装的应用不会自动加进来。"else "现在只知道它们来了通知，不读内容；读内容要另外同意。以后新装的应用不会自动加进来。",fontSize=15.sp,lineHeight=22.sp)
        Column(Modifier.padding(top=10.dp).heightIn(max=240.dp).verticalScroll(rememberScrollState())){
            scope.map{pkg->sources.firstOrNull{it.packageName==pkg}?.label?:pkg}.sorted().forEach{Text(it,fontSize=16.sp,lineHeight=26.sp)}}
    }},confirmButton={TextButton({val current=app.settings.state.value.policy.allowedPackages
        if(scope==current){app.settings.confirmCaptureScopeAndEnable(scope);onChange(null)}else onChange(current)},Modifier.testTag("confirm-capture-scope")){Text("开启")}},
        dismissButton={TextButton({onChange(null)},Modifier.testTag("cancel-capture-scope")){Text("取消")}})
}
@Composable private fun SourcesPage(home:HomeController) {
    val app=home.app;val local by app.settings.state.collectAsStateWithLifecycle();val sources=rememberSources(home);var search by remember{mutableStateOf("")}
    val usable=local.loaded&&!local.storageError
    val shown=remember(sources,search){sources.orEmpty().filter{it.label.contains(search.trim(),true)}}
    Page("home-list") {
        item{OutlinedTextField(search,{search=it},Modifier.fillMaxWidth(),placeholder={Text("搜应用")},singleLine=true,shape=CardShape,
            colors=OutlinedTextFieldDefaults.colors(unfocusedTextColor=LocalSky.current.bare.text,focusedTextColor=LocalSky.current.bare.text,unfocusedPlaceholderColor=LocalSky.current.bare.soft,focusedPlaceholderColor=LocalSky.current.bare.soft,unfocusedBorderColor=LocalSky.current.bare.soft))}
        if(sources==null)item{Explain("正在读取应用…")} else {
            item{Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                val all=sources.map{it.packageName}.toSet()
                QuietButton("全选",{if(usable)app.settings.setAllSources(all,true)},Modifier.testTag("sources-enable-all"));QuietButton("全不选",{if(usable)app.settings.setAllSources(all,false)},Modifier.testTag("sources-disable-all"))
            }}
            items(shown,key={it.packageName}){source->SoftCard(padding=PaddingValues(0.dp),modifier=Modifier.testTag("source-${source.packageName}")) {
                SwitchRow(source.label,source.packageName in local.policy.allowedPackages,"source-switch-${source.packageName}",
                    if(local.scopeReviewed&&source.packageName in local.pendingCapturePackages)"还没确认，现在不会看它的通知"else null,last=true,enabled=usable){app.settings.setSource(source.packageName,it)}}}
        }
    }
}
@Composable private fun PrivacyPage(home:HomeController) {
    val app=home.app;val local by app.settings.state.collectAsStateWithLifecycle();var clear by remember{mutableStateOf(false)}
    Page("privacy-list") {
        item{Explain("应用没有联网权限，内容出不了这台手机。通知原文不保存，识别结果加密保存。")}
        item{Group("没确认的安排保留多久"){Row(Modifier.padding(horizontal=16.dp,vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf(1,7,30).forEach{days->
            FilterChip(local.retentionDays==days,{app.settings.setRetentionDays(days);home.later{withContext(Dispatchers.IO){app.recognition.expire(days)}}},{Text("$days 天",fontSize=15.sp)})}}}}
        item{Group(null){LinkRow("清空所有安排和记录",null,"clear-recognition","包括已确认的安排和提醒设置，清空后找不回来",last=true){clear=true}}}
    }
    if(clear)AlertDialog({clear=false},title={Text("清空所有安排？")},text={Text("所有安排、待确认的内容、历史和提醒设置都会删除，找不回来。",fontSize=16.sp,lineHeight=24.sp)},
        confirmButton={TextButton({clear=false;app.observations.invalidateProcessing();home.change(Notice("已清空")){app.recognition.clear()}},Modifier.testTag("confirm-clear-recognition")){Text("清空",color=MaterialTheme.colorScheme.error)}},
        dismissButton={TextButton({clear=false}){Text("取消")}})
}
private fun openSystem(context:Context,intent:Intent)=runCatching{context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}
@Composable private fun BackgroundPage(home:HomeController,host:HostState,actions:HostActions) {
    val diagnostics by home.app.observations.diagnostics.collectAsStateWithLifecycle();val context=LocalContext.current
    Page("background-list") {
        item{Explain("手机为了省电会关掉后台应用，提醒就可能晚到或漏掉。逐项检查下面几处。")}
        item{Group(null) {
            LinkRow("允许发通知",if(host.permissions.appNotificationsEnabled)"已允许"else "去允许","background-notify",onClick=actions.requestNotifications)
            LinkRow("不限制后台耗电",null,"background-battery","在列表里找到本应用，选“不优化”"){openSystem(context,Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))}
            LinkRow("允许自启动",null,"background-app","在应用信息里打开“自启动”"){openSystem(context,Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${context.packageName}")))}
            LinkRow("读取通知",when{!host.permissions.notificationAccess->"没有允许";diagnostics.listener==ListenerState.CONNECTED->"正常";else->"断开了，点一下重连"},"background-listener",last=true){
                if(!host.permissions.notificationAccess)actions.openNotificationAccess()else{actions.reconnect();home.app.listenerRecovery.request();home.say("已请求重新连接")}}
        }}
    }
}
@Composable private fun ArchivePage(home:HomeController,zone:ZoneId) {
    val archived by home.app.recognition.fusion.archivedEntities.collectAsStateWithLifecycle();val sky=LocalSky.current;val today=LocalDate.now(zone)
    Page("archive-list") {
        if(archived.isEmpty())item{Explain("这里是空的")}
        items(archived,key={it.entity.id}){view->SoftCard(padding=PaddingValues(start=16.dp,end=6.dp,top=8.dp,bottom=8.dp)){Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)){Text(view.entity.event.title,fontSize=16.sp,lineHeight=24.sp,color=sky.card.text)
                (view.entity.event.task?.deadline?:view.entity.event.meeting?.scheduledTime)?.instant?.atZone(zone)?.let{Text(dayText(it.toLocalDate(),today)+" "+it.format(Clock),fontSize=14.sp,color=sky.card.soft)}}
            QuietButton("恢复",{home.undo(view.entity.id)},filled=false,color=sky.card.link)
        }}}
    }
}
private const val TOOL_PREFS="developer_options"
@Composable private fun AboutPage(home:HomeController) {
    val context=LocalContext.current;val prefs=remember{context.getSharedPreferences(TOOL_PREFS,Context.MODE_PRIVATE)}
    var taps by remember{mutableIntStateOf(0)};var enabled by remember{mutableStateOf(prefs.getBoolean("on",false))}
    val version=remember{runCatching{context.packageManager.getPackageInfo(context.packageName,0).versionName}.getOrNull().orEmpty()}
    Page("about-list") {
        item{Group(null) {
            LinkRow("版本",version,"about-version",last=!enabled){if(!enabled&&++taps>=7){enabled=true;prefs.edit().putBoolean("on",true).apply();home.say("开发者选项已打开")}}
            if(enabled)LinkRow("开发者选项",null,"open-tools",last=true){home.nav.openPage(HomeNav.TOOLS)}
        }}
        item{Explain("开源许可见项目的 THIRD_PARTY_NOTICES。")}
    }
}
@Composable private fun ToolList(home:HomeController) {
    val context=LocalContext.current;val sky=LocalSky.current
    Page("tools-list") {
        item{Explain("排查问题和试验功能用。平时不需要打开。")}
        item{Group(null){ToolNames.entries.forEach{(index,label)->LinkRow(label,null,"page-$index"){home.nav.openPage(HomeNav.TOOL+index)}}
            LinkRow("隐藏开发者选项",null,"hide-tools",last=true){context.getSharedPreferences(TOOL_PREFS,Context.MODE_PRIVATE).edit().putBoolean("on",false).apply();home.nav.back();home.nav.back()}}}
    }
}
