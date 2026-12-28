package ai.tasksense.app.recognition

import ai.tasksense.app.TaskSenseApp
import ai.tasksense.core.SourceKind
import ai.tasksense.core.PrivacyGuard
import ai.tasksense.core.recognition.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun classificationLabel(category:Classification):String=when(category){
    Classification.CHAT->"普通聊天";Classification.TASK->"待办任务";Classification.MEETING->"会议日程"
    Classification.PARCEL->"快递物流";Classification.ORDER->"购物订单";Classification.UPDATE->"事件更新"
    Classification.CANCEL->"事件取消";Classification.UNKNOWN->"无法确定"
}
private fun reasonLabel(reason:RecognitionReason):String=when(reason){
    RecognitionReason.RULE_BASELINE->"本地规则基线，结果需核对"
    RecognitionReason.NO_BODY->"没有可读正文"
    RecognitionReason.GROUP_SUMMARY->"消息汇总不能直接当作单条事件"
    RecognitionReason.PRIVACY_EXCLUDED->"敏感类别已排除"
    RecognitionReason.UNTRUSTED_INSTRUCTION->"第三方文本中的指令不会被执行"
    RecognitionReason.CHAT_CONTEXT->"未发现明确事件要求"
    RecognitionReason.QUESTION->"疑问句不自动成为任务"
    RecognitionReason.HISTORICAL->"历史信息不建立当前事项"
    RecognitionReason.AMBIGUOUS_ACTION->"动作或对象不明确"
    RecognitionReason.AMBIGUOUS_TIME->"时间不完整或存在歧义"
    RecognitionReason.MISSING_TIME->"未给出明确时间"
    RecognitionReason.MISSING_OWNER->"责任归属未明确"
    RecognitionReason.INCOMPLETE_TRACKING->"缺少完整运单号"
    RecognitionReason.MISSING_CONTEXT->"需要核对对应原事件"
    RecognitionReason.UNSUPPORTED_FORMAT->"暂不支持该表达格式"
    RecognitionReason.SEMANTIC_PROPOSAL->"语义候选需人工核对"
}
private fun temporalText(value:TemporalField?):String=when {
    value==null->"未明确"
    value.precision==TimePrecision.UNKNOWN->"无法确定"
    value.date!=null && value.time!=null->"${value.date} ${value.time}（${value.timezone}）"
    value.date!=null->"${value.date}（未明确时刻）"
    value.time!=null->"${value.time}（日期待确认）"
    else->"未明确"
}
private fun logisticsLabel(status:LogisticsStatus):String=when(status){
    LogisticsStatus.UNKNOWN->"未明确";LogisticsStatus.SHIPPED->"已发货";LogisticsStatus.IN_TRANSIT->"运输中"
    LogisticsStatus.OUT_FOR_DELIVERY->"派送中";LogisticsStatus.AT_STATION->"到站/驿站代收"
    LogisticsStatus.READY_FOR_PICKUP->"待取件";LogisticsStatus.SIGNED->"已签收（不等于本人取件）";LogisticsStatus.COLLECTED->"本人已取件"
}
@Composable
fun RecognitionScreen(app:TaskSenseApp,unlocked:Boolean,modifier:Modifier=Modifier){
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val candidates by app.recognition.candidates.collectAsStateWithLifecycle()
    val loaded by app.recognition.loaded.collectAsStateWithLifecycle()
    val preferences by app.reminders.viewPreferences.collectAsStateWithLifecycle()
    val error by app.recognition.error.collectAsStateWithLifecycle()
    val scope=rememberCoroutineScope()
    var consentDialog by remember{mutableStateOf(false)}
    var clearDialog by remember{mutableStateOf(false)}
    var edit by remember{mutableStateOf<CandidateView?>(null)}
    var semanticDetail by remember{mutableStateOf<String?>(null)}
    val filter=preferences.recognitionFilter
    fun setFilter(value:ReviewState?){app.runSettingsAction{app.reminders.updateViewPreferences{it.copy(recognitionFilter=value)}}}
    var actionError by remember{mutableStateOf<String?>(null)}
    var historyRows by remember{mutableStateOf<List<ReviewView>?>(null)}
    fun action(block:suspend ()->Unit){scope.launch{runCatching{block()}.onFailure{actionError="操作未完成，请检查输入或本地存储"}}}
    LazyColumn(modifier.testTag("recognition-list"),verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(bottom=24.dp)){
        item { ResultCard("智能识别结果","本地规则基线 · 自动结果默认待确认\n模拟输入可直接演示；真实通知需单独同意本地文本处理。") }
        item { Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)){
            Text("真实通知本地文本处理",style=MaterialTheme.typography.titleMedium)
            Text(if(settings.localTextConsent)"已同意：仅处理允许来源的新通知，必要结果加密保存在本机"
                else "默认关闭：真实通知仅做字段诊断，不提取或保存识别文本")
            Switch(checked=settings.localTextConsent,enabled=settings.loaded&&!settings.storageError,
                onCheckedChange={if(it)consentDialog=true else app.settings.setLocalTextConsent(false)},
                modifier=Modifier.testTag("local-analysis-consent"))
            Text("关闭后清理未审核且未关联的真实结果；已确认事项与原关联证据保留，可手动清空。没有云端上传。")
        }}}
        item { Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            FilterChip(filter==null,{setFilter(null)},{Text("全部")})
            FilterChip(filter==ReviewState.PENDING,{setFilter(ReviewState.PENDING)},{Text("待确认")})
            FilterChip(filter==ReviewState.CONFIRMED,{setFilter(ReviewState.CONFIRMED)},{Text("已确认")})
            FilterChip(filter==ReviewState.IGNORED,{setFilter(ReviewState.IGNORED)},{Text("已忽略")})
        }}
        item { ResultCard("保留与清理","未关联的未确认记录保留${settings.retentionDays}天；已关联来源证据随事件保留。更新和取消请到统一事件中心审核。"){
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                listOf(1,7,30).forEach{days->
                    FilterChip(settings.retentionDays==days,{app.settings.setRetentionDays(days);action{app.recognition.expire(days)}},{Text("$days 天")})
                }
            }
            TextButton(onClick={clearDialog=true},modifier=Modifier.testTag("clear-recognition")){Text("清空识别记录")}
        }}
        if(error!=null||actionError!=null)item{Text(error?:actionError.orEmpty(),color=MaterialTheme.colorScheme.error)}
        if(!unlocked)item{ResultCard("内容已隐藏","解锁并返回后查看识别结果。")}
        else {
            val shown=candidates.filter{(filter==null||it.state==filter)&&it.result.sourceKind !in setOf(ai.tasksense.core.SourceKind.MANUAL,ai.tasksense.core.SourceKind.IMAGE_IMPORT)}
            if(!loaded)item{ResultCard("正在读取识别结果","已保存结果正在后台读取，新结果会实时更新。")}
            else if(shown.isEmpty())item{ResultCard("暂无识别结果","使用“模拟输入”注入样例，或同意本地处理后等待新的允许来源通知。")}
            items(shown,key={it.id}){view->
                RecognitionCard(view,onConfirm={action{app.recognition.confirm(view.id)}},
                    onIgnore={action{app.recognition.ignore(view.id)}},
                    onUnconfirm={action{app.recognition.unconfirm(view.id)}},
                    onEdit={edit=view},onHistory={action{historyRows=app.recognition.history(view.id)}},onSemantic={semanticDetail=view.id})
            }
        }
    }
    if(unlocked)semanticDetail?.let{CandidateDetailSheet(app,it,onClose={semanticDetail=null})}
    if(unlocked && consentDialog)AlertDialog(onDismissRequest={consentDialog=false},title={Text("同意本地文本识别")},
        text={Text("仅在本机处理你已勾选来源的新通知。验证码、支付和安全类排除；完整原文不保存，必要结构字段和短证据加密保存，不写日志或诊断，不上传。你可随时关闭并清理数据。")},
        confirmButton={TextButton(onClick={app.settings.setLocalTextConsent(true);consentDialog=false},modifier=Modifier.testTag("agree-local-analysis")){Text("同意并开启")}},
        dismissButton={TextButton(onClick={consentDialog=false}){Text("保持关闭")}})
    if(unlocked && clearDialog)AlertDialog(onDismissRequest={clearDialog=false},title={Text("清空全部识别记录")},
        text={Text("将删除待确认、已确认、审核历史和忽略记录。新通知仍会按当前开关处理。")},
        confirmButton={TextButton(onClick={app.observations.invalidateProcessing();action{app.recognition.clear()};clearDialog=false},modifier=Modifier.testTag("confirm-clear-recognition")){Text("清空")}},
        dismissButton={TextButton(onClick={clearDialog=false}){Text("取消")}})
    if(unlocked) edit?.let{view-> CorrectionDialog(view,onDismiss={edit=null},onSave={result->action{app.recognition.correct(view.id,result)};edit=null})}
    if(unlocked) historyRows?.let{rows->AlertDialog(onDismissRequest={historyRows=null},title={Text("审核历史")},
        text={Text(rows.joinToString("\n"){row->when(row.action){"CREATED"->"识别候选";"CONFIRMED"->"人工确认";"IGNORED"->"人工忽略";"CORRECTED"->"人工纠正";"UNCONFIRMED"->"撤回确认";else->"审核操作"}})},
        confirmButton={TextButton(onClick={historyRows=null}){Text("关闭")}})}
}
@Composable private fun ResultCard(title:String,body:String,content:@Composable ColumnScope.()->Unit={}){
    Card(Modifier.fillMaxWidth()){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(title,style=MaterialTheme.typography.titleMedium);Text(body,style=MaterialTheme.typography.bodyMedium);content()
    }}
}
@Composable private fun RecognitionCard(view:CandidateView,onConfirm:()->Unit,onIgnore:()->Unit,onUnconfirm:()->Unit,onEdit:()->Unit,onHistory:()->Unit,onSemantic:()->Unit={}){
    val result=view.result
    val event=result.event
    val label=if(result.sourceKind==SourceKind.DEBUG_FIXTURE)"模拟数据" else "真实通知 · 本地处理"
    val original=runCatching{DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of(result.timezone)).format(result.originalMessageTime)}.getOrElse{"时间/时区待核对"}
    var reveal by remember(view.id){mutableStateOf(false)}
    ResultCard(event?.title?:classificationLabel(result.classification),
        "$label · ${classificationLabel(result.classification)} · "+when(view.state){
            ReviewState.PENDING->"待确认";ReviewState.CONFIRMED->"已确认";ReviewState.IGNORED->"已忽略"
        }){
        Text("来源：${result.sourcePackage}\n" +
            (when(result.timeBasis){SourceTimeBasis.MESSAGE_SENT_AT->"原消息发送时间：";SourceTimeBasis.USER_PROVIDED_TIME->"用户提供的时间锚点：";else->"系统通知产生时间："}) + original)
        event?.task?.let{task->
            Text("要求：${task.requirements?:"未明确"}\n截止：${temporalText(task.deadline)}\n责任人：${task.responsibleParty?:"未明确"}")
            if(task.materials.isNotEmpty())Text("材料：${task.materials.joinToString("、")}")
        }
        event?.meeting?.let{meeting->Text("时间：${temporalText(meeting.scheduledTime)}\n地点：${meeting.location?:"未明确"}\n发起人：${meeting.organizer?:"未明确"}")}
        event?.parcel?.let{parcel->
            val tracking=parcel.trackingNumber?.let{if(reveal)it else "••••"+it.takeLast(4)}?:parcel.trackingTail?.let{"仅尾号 $it"}?:"未明确"
            Text("快递公司：${parcel.carrier?:"未明确"}\n运单：$tracking\n商品：${parcel.productName?:"未明确"}\n状态：${logisticsLabel(parcel.status)}")
            if(parcel.pickupCode!=null)Text("取件信息："+if(reveal)parcel.pickupCode else "已遮挡")
            parcel.pickupLocation?.let{Text("取件地点：$it")}
            if(parcel.trackingNumber!=null||parcel.pickupCode!=null)TextButton(onClick={reveal=!reveal}){Text(if(reveal)"隐藏敏感字段" else "查看完整取件/运单信息")}
        }
        event?.order?.let{order->Text("订单：${order.orderNumber?.let{if(reveal)it else "••••"+it.takeLast(4)}?:"未明确"}\n商品：${order.productName?:"未明确"}\n状态：${order.status?:"未明确"}")}
        if(result.evidence.isNotEmpty())Text("来源线索："+result.evidence.joinToString("；"){it.excerpt})
        Text("核对说明："+result.reasons.joinToString("；",transform=::reasonLabel))
        if(result.parserVersion=="manual-correction")Text("本候选已人工纠正")
        TextButton(onClick=onHistory){Text("查看审核历史")}
        result.semantic?.let{s->TextButton(onClick=onSemantic){Text("理解建议：${actionLabel(s.action)} · 核对关联事项")}}
        if(result.classification in setOf(Classification.UPDATE,Classification.CANCEL))Text("这是变更候选，确认后也不会自动修改其他事项。")
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            if(view.state==ReviewState.PENDING && event!=null && result.classification !in setOf(Classification.CHAT,Classification.UNKNOWN))
                Button(onClick=onConfirm,modifier=Modifier.testTag("confirm-${view.id}")){Text("确认")}
            if(view.state==ReviewState.CONFIRMED)OutlinedButton(onClick=onUnconfirm){Text("撤回确认")}
            if(view.state!=ReviewState.IGNORED)OutlinedButton(onClick=onIgnore,modifier=Modifier.testTag("ignore-${view.id}")){Text("忽略")}
            TextButton(onClick=onEdit,modifier=Modifier.testTag("correct-${view.id}")){Text("纠正")}
        }
    }
}
@Composable private fun CorrectionDialog(view:CandidateView,onDismiss:()->Unit,onSave:(RecognitionResult)->Unit){
    val original=view.result
    var category by remember{mutableStateOf(original.classification)}
    var title by remember{mutableStateOf(original.event?.title.orEmpty())}
    var requirements by remember{mutableStateOf(original.event?.task?.requirements.orEmpty())}
    var owner by remember{mutableStateOf(original.event?.task?.responsibleParty.orEmpty())}
    var materials by remember{mutableStateOf(original.event?.task?.materials?.joinToString("、").orEmpty())}
    val temporal=original.event?.task?.deadline?:original.event?.meeting?.scheduledTime
    var clock by remember{mutableStateOf(listOfNotNull(temporal?.date?.toString(),temporal?.time?.toString()).joinToString(" "))}
    var location by remember{mutableStateOf(original.event?.meeting?.location.orEmpty())}
    var organizer by remember{mutableStateOf(original.event?.meeting?.organizer.orEmpty())}
    var carrier by remember{mutableStateOf(original.event?.parcel?.carrier.orEmpty())}
    var tracking by remember{mutableStateOf(original.event?.parcel?.trackingNumber.orEmpty())}
    var pickup by remember{mutableStateOf(original.event?.parcel?.pickupCode.orEmpty())}
    var product by remember{mutableStateOf(original.event?.parcel?.productName?:original.event?.order?.productName.orEmpty())}
    var orderNumber by remember{mutableStateOf(original.event?.order?.orderNumber.orEmpty())}
    var orderStatus by remember{mutableStateOf(original.event?.order?.status.orEmpty())}
    var logistics by remember{mutableStateOf(original.event?.parcel?.status?:LogisticsStatus.UNKNOWN)}
    var logisticsMenu by remember{mutableStateOf(false)}
    var menu by remember{mutableStateOf(false)}
    var validation by remember{mutableStateOf<String?>(null)}
    val type=when(category){Classification.TASK->EntityType.TASK;Classification.MEETING->EntityType.MEETING
        Classification.PARCEL->EntityType.PARCEL;Classification.ORDER->EntityType.ORDER
        else->original.event?.type?:EntityType.TASK}
    AlertDialog(onDismissRequest=onDismiss,title={Text("纠正识别结果")},text={
        LazyColumn(Modifier.heightIn(max=480.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            item{Box{OutlinedButton(onClick={menu=true}){Text("类别：${classificationLabel(category)}")}
                DropdownMenu(menu,{menu=false}){Classification.entries.forEach{c->DropdownMenuItem(text={Text(classificationLabel(c))},onClick={category=c;menu=false})}}}}
            item{OutlinedTextField(title,{title=it.take(120)},label={Text("标题")},modifier=Modifier.testTag("correction-title"))}
            if(type in setOf(EntityType.TASK,EntityType.MEETING)){
                item{OutlinedTextField(clock,{clock=it.take(80)},label={Text("日期/时间（不明确可留空）")})}
            }
            if(type==EntityType.TASK){
                item{OutlinedTextField(requirements,{requirements=it.take(120)},label={Text("具体要求")})}
                item{OutlinedTextField(owner,{owner=it.take(30)},label={Text("责任人")})}
                item{OutlinedTextField(materials,{materials=it.take(120)},label={Text("材料（用、分隔）")})}
            }
            if(type==EntityType.MEETING){
                item{OutlinedTextField(location,{location=it.take(60)},label={Text("地点")})}
                item{OutlinedTextField(organizer,{organizer=it.take(30)},label={Text("发起人")})}
            }
            if(type==EntityType.PARCEL){
                item{OutlinedTextField(carrier,{carrier=it.take(30)},label={Text("快递公司")})}
                item{OutlinedTextField(tracking,{tracking=it.take(32)},label={Text("完整运单号")},visualTransformation=PasswordVisualTransformation())}
                item{OutlinedTextField(pickup,{pickup=it.take(20)},label={Text("取件码")},visualTransformation=PasswordVisualTransformation())}
                item{Box{OutlinedButton(onClick={logisticsMenu=true}){Text("状态：${logisticsLabel(logistics)}")}
                    DropdownMenu(logisticsMenu,{logisticsMenu=false}){LogisticsStatus.entries.forEach{status->DropdownMenuItem(
                        text={Text(logisticsLabel(status))},onClick={logistics=status;logisticsMenu=false})}}}}
            }
            if(type in setOf(EntityType.PARCEL,EntityType.ORDER))item{OutlinedTextField(product,{product=it.take(60)},label={Text("商品名称")})}
            if(type==EntityType.ORDER){
                item{OutlinedTextField(orderNumber,{orderNumber=it.take(40)},label={Text("订单号")},visualTransformation=PasswordVisualTransformation())}
                item{OutlinedTextField(orderStatus,{orderStatus=it.take(30)},label={Text("订单状态")})}
            }
            item{Text("修改后重新进入待确认；时间以原消息时刻为锚点，不会自动添加未知时刻。")}
            validation?.let{item{Text(it,color=MaterialTheme.colorScheme.error)}}
        }
    },confirmButton={TextButton(onClick={
        val time=clock.takeIf(String::isNotBlank)?.let{ChineseTimeParser.parse(it,original.originalMessageTime,original.timezone)}
        if(category !in setOf(Classification.CHAT,Classification.UNKNOWN)&&title.isBlank()){validation="请填写标题";return@TextButton}
        if(clock.isNotBlank()&&(time==null||time.precision==TimePrecision.UNKNOWN)){validation="时间格式无法解析，请输入合法日期或时刻";return@TextButton}
        if(type==EntityType.PARCEL&&tracking.isNotBlank()&&!tracking.matches(Regex("[A-Za-z0-9]{8,32}"))){validation="完整运单号至少8位；仅尾号请留空";return@TextButton}
        fun clean(text:String)=PrivacyGuard.redactFixture(text)?.trim()?.takeIf(String::isNotBlank)
        val event=if(category in setOf(Classification.CHAT,Classification.UNKNOWN))null else RecognizedEvent(type,
            when(category){Classification.UPDATE->EventIntent.UPDATE;Classification.CANCEL->EventIntent.CANCEL;else->EventIntent.CREATE},
            clean(title).orEmpty(),
            task=if(type==EntityType.TASK)TaskFields(clean(requirements),time,clean(owner),materials.split('、').mapNotNull(::clean))else null,
            meeting=if(type==EntityType.MEETING)MeetingFields(time,clean(location),clean(organizer))else null,
            parcel=if(type==EntityType.PARCEL)(original.event?.parcel?:ParcelFields()).copy(carrier=clean(carrier),
                trackingNumber=tracking.takeIf{it.matches(Regex("[A-Za-z0-9]{8,32}"))},pickupCode=pickup.takeIf(String::isNotBlank),
                productName=clean(product),status=logistics)else null,
            order=if(type==EntityType.ORDER)OrderFields(orderNumber.takeIf(String::isNotBlank),clean(product),clean(orderStatus))else null)
        onSave(original.copy(classification=category,event=event))
    },modifier=Modifier.testTag("save-correction")){Text("保存纠正")}},dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}
