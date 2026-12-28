package ai.tasksense.app.reminder

import ai.tasksense.app.TaskSenseApp
import ai.tasksense.core.reminder.*
import ai.tasksense.core.recognition.EntityType
import ai.tasksense.core.recognition.AutoCreatePolicy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import java.time.Instant

@Composable fun ReminderScreen(app:TaskSenseApp,unlocked:Boolean,notificationsAllowed:Boolean,requestNotifications:()->Unit,modifier:Modifier=Modifier) {
    val repository=app.reminders
    val sourceSettings by app.settings.state.collectAsStateWithLifecycle()
    val saved by repository.settingsState.collectAsStateWithLifecycle()
    val config=saved.config;val auto=saved.auto;val urgency=saved.urgency
    val saveError by repository.settingsError.collectAsStateWithLifecycle()
    val reminders by repository.reminders.collectAsStateWithLifecycle()
    val entities by app.recognition.fusion.entities.collectAsStateWithLifecycle()
    val error by repository.error.collectAsStateWithLifecycle()
    var edit by remember{mutableStateOf<String?>(null)}
    var enableAuto by remember{mutableStateOf(false)}
    var urgentMinutes by remember(urgency){mutableStateOf(urgency.thresholdMinutes.toString())}
    var actionError by remember{mutableStateOf<String?>(null)}
    fun action(block:suspend ()->Unit){app.runSettingsAction(block)}
    val choices=(listOf("local.input","local.share")+sourceSettings.effectivePolicy.allowedPackages.sorted()).distinct()
    if(!saved.loaded){Text("正在读取已保存的设置…",modifier);return}
    if(saved.storageError){Text(saveError?:"设置读取失败，请检查本地存储",modifier);return}
    LazyColumn(modifier.testTag("reminder-list"),verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(bottom=24.dp)) {
        item{ai.tasksense.app.notification.BackgroundHealthCard(app)}
        item{ai.tasksense.app.recognition.SemanticSettingsCard(app)}
        item{ReminderCard("提醒权限与降级") {
            Text(if(notificationsAllowed)"系统通知允许" else "系统通知未允许：事件和提醒仍可在应用内查看")
            Button(onClick=requestNotifications,modifier=Modifier.testTag("request-reminder-permission")){Text("设置系统通知权限")}
            Text("未确认事项不会写进手机日历。")
        }}
        if(error!=null||saveError!=null||actionError!=null)item{Text(error?:saveError?:actionError.orEmpty(),color=MaterialTheme.colorScheme.error)}
        item{ReminderCard("重要事项即时提示") {
            Text("新任务或会议识别后立即提示，与低优先级静默摘要分开；可随时关闭。")
            val important=saved.important
            Row{Text("重要事项即时提示",Modifier.weight(1f));Switch(important,{value->action{repository.setImportantTips(value)}},modifier=Modifier.testTag("important-tips-enabled"))}
        }}
        item{ReminderCard("实验性自动创建 · 按来源开启") {
            Text("实验模式尚未达到95%真实准确率，可能误判。仅明确新事项、可靠责任人、确定未来时刻及已授权来源可自动加入日历；不确定、改期、取消仍审核。开启不代表质量验收通过。")
            Row{Text("主动启用实验模式",Modifier.weight(1f));Switch(auto.experimentalEnabled,{value->if(value)enableAuto=true else action{repository.updateAutoSettings{it.copy(experimentalEnabled=false)}}},enabled=sourceSettings.loaded&&!sourceSettings.storageError,modifier=Modifier.testTag("auto-create-enabled"))}
            choices.forEach{source->
                val label=when(source){"local.input"->"本机输入";"local.share"->"Android分享";else->source}
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    Checkbox(source in auto.experimentalSources.orEmpty(),{value->action{repository.updateAutoSettings{current->current.copy(experimentalSources=
                        if(value)current.experimentalSources.orEmpty()+source else current.experimentalSources.orEmpty()-source)}}},enabled=auto.experimentalEnabled,modifier=Modifier.testTag("experimental-$source"))
                    Text(label)
                }
            }
            Text("纯微信通知通常缺少可靠单聊方向元数据，这类消息仍审核并即时提示。自己发出的消息可用添加/分享入口，并声明责任归属。")
            if(ai.tasksense.app.fixture.DiagnosticFixtures.enabled)Row{Text("仅模拟输入演示自动创建",Modifier.weight(1f));Switch(auto.demoEnabled,{value->action{repository.updateAutoSettings{it.copy(demoEnabled=value)}}},modifier=Modifier.testTag("auto-create-demo"))}
            OutlinedTextField(urgentMinutes,{urgentMinutes=it},label={Text("持续紧急提醒阈值（分钟，默认10）")},singleLine=true,modifier=Modifier.testTag("urgent-threshold"))
            TextButton(enabled=urgentMinutes.toIntOrNull() in 1..120,onClick={action{repository.setUrgency(UrgencySettings(urgentMinutes.toInt()))}}){Text("保存紧急阈值")}
        }}
        item{ReminderCard("智能提醒") {
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Text("提醒总开关",Modifier.weight(1f))
                Switch(config.enabled,{value->action{repository.updateConfig{it.copy(enabled=value)}}},modifier=Modifier.testTag("reminder-enabled"))}
            Text("任务提前 ${config.taskLeadMinutes} 分钟 · 会议提前 ${config.meetingLeadMinutes} 分钟\n到站后 ${config.pickupDelayMinutes} 分钟提醒取件")
            OutlinedButton(onClick={edit="global"},modifier=Modifier.testTag("edit-reminder-policy")){Text("提前时间与免打扰")}
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Text("低优先级静默待审核摘要",Modifier.weight(1f))
                Switch(config.reviewHints,{value->action{repository.updateConfig{it.copy(reviewHints=value)}}},modifier=Modifier.testTag("review-hints"))}
            Text(if(config.quiet.enabled)"免打扰 ${minuteText(config.quiet.startMinute)}–${minuteText(config.quiet.endMinute)}（设备时区）" else "免打扰未开启")
        }}
        item{Text("提醒记录 ${reminders.count{it.status !in setOf(ReminderStatus.CANCELLED,ReminderStatus.EXPIRED)}}",style=MaterialTheme.typography.titleMedium)}
        if(!unlocked)item{Text("内容已隐藏，解锁后查看事件提醒")}
        else items(entities,key={it.entity.id}){view->
            ReminderCard(view.entity.event.title){
                val plans=reminders.filter{it.plan.entityId==view.entity.id}
                if(plans.isEmpty())Text("当前未调度：时间未知、事件结束、冲突或提醒已关闭")
                plans.forEach{Text("${kindText(it.plan.kind)} · ${statusText(it.status)}\n${it.plan.fireAt.atZone(java.time.ZoneId.systemDefault())}")}
                OutlinedButton(onClick={edit=view.entity.id},modifier=Modifier.testTag("event-reminder-${view.entity.id}")){Text("此事件提醒设置")}
            }
        }
    }
    if(enableAuto)AlertDialog(onDismissRequest={enableAuto=false},title={Text("开启实验性自动创建")},
        text={Text("该模式尚未达到95%真实准确率。开启时将选中当前已授权列表的全部来源，之后可逐项关闭并保存选择；新增来源仍需确认。仅可靠责任人、明确新事项和确定未来时刻可自动创建。不会开启额外通知采集或上传。") },
        confirmButton={TextButton(enabled=sourceSettings.loaded&&!sourceSettings.storageError,onClick={enableAuto=false;action{repository.enableExperimentalSources(choices.toSet())}},modifier=Modifier.testTag("confirm-auto-create")){Text("我了解，开启并全选")}},
        dismissButton={TextButton(onClick={enableAuto=false}){Text("取消")}})
    if(edit=="global")PolicyDialog(config,{edit=null}){value->action{repository.updateConfig{it.copy(taskLeadMinutes=value.taskLeadMinutes,
        meetingLeadMinutes=value.meetingLeadMinutes,pickupDelayMinutes=value.pickupDelayMinutes,quiet=value.quiet)}};edit=null}
    else if(unlocked)edit?.let{id->EventReminderDialog(app,id,entities.firstOrNull{it.entity.id==id}?.entity?.type,{edit=null})}
}
private fun minuteText(value:Int)="%02d:%02d".format(value/60,value%60)
fun kindText(kind:ReminderKind)=when(kind){ReminderKind.DEADLINE->"截止提醒";ReminderKind.MEETING->"会议提醒";ReminderKind.PICKUP->"取件提醒";ReminderKind.REVIEW,ReminderKind.CANDIDATE_NOTICE->"审核提示"
    ReminderKind.AUTO_CREATED_NOTICE->"自动创建成功";ReminderKind.DEADLINE_URGENT->"持续紧急提醒";ReminderKind.AT_DEADLINE->"到期提醒";ReminderKind.SNOOZED->"再叫一次"}
fun statusText(status:ReminderStatus)=when(status){ReminderStatus.SCHEDULED->"已调度";ReminderStatus.IN_APP->"应用内查看"
    ReminderStatus.CLAIMED->"已登记投递，恢复时不重复打扰";ReminderStatus.DELIVERED->"已投递";ReminderStatus.CANCELLED->"已撤销";ReminderStatus.EXPIRED->"已过期"}
@Composable private fun ReminderCard(title:String,content:@Composable ColumnScope.()->Unit){Card(Modifier.fillMaxWidth()){
    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){Text(title,style=MaterialTheme.typography.titleMedium);content()}}}
@Composable private fun PolicyDialog(config:ReminderConfig,onClose:()->Unit,onSave:(ReminderConfig)->Unit){
    var task by remember{mutableStateOf(config.taskLeadMinutes.toString())};var meeting by remember{mutableStateOf(config.meetingLeadMinutes.toString())}
    var parcel by remember{mutableStateOf(config.pickupDelayMinutes.toString())};var quiet by remember{mutableStateOf(config.quiet.enabled)}
    var start by remember{mutableStateOf(minuteText(config.quiet.startMinute))};var end by remember{mutableStateOf(minuteText(config.quiet.endMinute))}
    fun parseTime(text:String):Int? {val parts=text.split(':');if(parts.size!=2)return null
        val h=parts[0].toIntOrNull()?:return null;val m=parts[1].toIntOrNull()?:return null
        return if(h in 0..23&&m in 0..59)h*60+m else null}
    val valid=listOf(task,meeting,parcel).all{it.toIntOrNull() in 0..10080}&&parseTime(start)!=null&&parseTime(end)!=null
    AlertDialog(onDismissRequest=onClose,title={Text("提醒策略")},text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
        OutlinedTextField(task,{task=it},label={Text("任务提前分钟")},singleLine=true,modifier=Modifier.testTag("policy-task-lead"))
        OutlinedTextField(meeting,{meeting=it},label={Text("会议提前分钟")},singleLine=true)
        OutlinedTextField(parcel,{parcel=it},label={Text("取件延后分钟")},singleLine=true)
        Row{Checkbox(quiet,{quiet=it});Text("启用免打扰")}
        OutlinedTextField(start,{start=it},label={Text("开始 HH:mm")},singleLine=true)
        OutlinedTextField(end,{end=it},label={Text("结束 HH:mm")},singleLine=true)
        Text("分钟范围0–10080；起止相同表示全天免打扰。")}},confirmButton={TextButton(enabled=valid,onClick={onSave(config.copy(taskLeadMinutes=task.toInt(),
            meetingLeadMinutes=meeting.toInt(),pickupDelayMinutes=parcel.toInt(),quiet=QuietHours(quiet,parseTime(start)!!,parseTime(end)!!)))},
            modifier=Modifier.testTag("save-reminder-policy")){Text("保存")}},dismissButton={TextButton(onClick=onClose){Text("取消")}})
}
@Composable fun EventReminderDialog(app:TaskSenseApp,id:String,type:EntityType?,onClose:()->Unit){
    val repository=app.reminders
    var loaded by remember{mutableStateOf(false)};var enabled by remember{mutableStateOf(true)}
    var lead by remember{mutableStateOf("")};var error by remember{mutableStateOf<String?>(null)}
    LaunchedEffect(id){runCatching{repository.preference(id)}.onSuccess{enabled=it.enabled;lead=it.leadMinutes?.toString().orEmpty();loaded=true}.onFailure{error="设置无法读取"}}
    AlertDialog(onDismissRequest=onClose,title={Text("此事件提醒")},text={Column{
        Row{Checkbox(enabled,{enabled=it},enabled=loaded,modifier=Modifier.testTag("event-reminder-enabled"));Text("允许提醒")}
        OutlinedTextField(lead,{lead=it},label={Text(if(type==EntityType.PARCEL)"到站后分钟（留空跟随默认）" else "提前分钟（留空跟随默认）")},singleLine=true,
            modifier=Modifier.testTag("event-reminder-lead"))
        Text("0–10080分钟；关闭后不会发送此事件的新提醒。")
        error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
    }},confirmButton={TextButton(enabled=loaded&&(lead.isBlank()||lead.toIntOrNull() in 0..10080),onClick={app.runSettingsAction{
        val previous=repository.preference(id)
        repository.setPreference(id,previous.copy(enabled=enabled,leadMinutes=lead.toIntOrNull()))
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main){onClose()}
    }},modifier=Modifier.testTag("save-event-reminder")){Text("保存")}},dismissButton={TextButton(onClick=onClose){Text("取消")}})
}
