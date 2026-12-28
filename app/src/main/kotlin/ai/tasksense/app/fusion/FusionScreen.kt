package ai.tasksense.app.fusion

import ai.tasksense.app.TaskSenseApp
import ai.tasksense.core.SourceKind
import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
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
import ai.tasksense.app.reminder.EventReminderDialog

private fun statusText(s:LogisticsStatus)=when(s){
    LogisticsStatus.UNKNOWN->"未明确";LogisticsStatus.SHIPPED->"已发货";LogisticsStatus.IN_TRANSIT->"运输中"
    LogisticsStatus.OUT_FOR_DELIVERY->"派送中";LogisticsStatus.AT_STATION->"到站 / 驿站代收"
    LogisticsStatus.READY_FOR_PICKUP->"待取件";LogisticsStatus.SIGNED->"已签收（本人取件未确认）";LogisticsStatus.COLLECTED->"本人已取件"
}
private fun timeText(t:TemporalField?)=if(t==null)"未明确" else "${t.date?:"日期待核对"} ${t.time?:"时刻待核对"} ${t.timezone}"
private fun stateText(s:CanonicalState)=when(s){CanonicalState.ACTIVE->"进行中";CanonicalState.CANCELLED->"已取消"
    CanonicalState.CONFLICT->"存在未解决冲突";CanonicalState.ARCHIVED->"已归档";CanonicalState.MERGED->"已合并"}
private fun reviewText(s:String)=when(s){"PENDING"->"待审核";"AUTO_APPROVED"->"可靠标识自动关联"
    "USER_APPROVED"->"人工确认";"REJECTED"->"已拒绝";"DETACHED"->"已解除，证据保留";else->s}
private fun typeText(t:EntityType)=when(t){EntityType.TASK->"任务";EntityType.MEETING->"会议";EntityType.PARCEL->"包裹";EntityType.ORDER->"订单"}
private fun basisText(b:String)=when(b){
    "CARRIER_AND_FULL_TRACKING"->"相同快递公司与完整运单号"
    "FULL_TRACKING_MISSING_CARRIER"->"运单相同，快递公司缺失"
    "TAIL_ONLY_REQUIRES_REVIEW"->"仅运单尾号相同"
    "MEETING_BUSINESS_ID"->"相同会议业务标识"
    "TASK_BUSINESS_ID"->"相同任务业务标识"
    "PLATFORM_AND_ORDER_ID"->"相同平台与订单号"
    "MEETING_STRUCTURED_FIELDS_REVIEW","TASK_FIELDS_REVIEW"->"结构字段一致，需核对"
    "TITLE_SIMILARITY_RECALL_ONLY","LOCAL_SEMANTIC_RECALL_ONLY"->"本地词义归一与标题相似，仅作为候选"
    "SAME_NOTIFICATION_FAMILY_REVIEW"->"同一来源通知族，需核对"
    "USER_CONFIRMED_NEW_ENTITY"->"用户确认独立事件"
    "LEGACY_USER_CONFIRMATION"->"保留 Phase 1 人工确认"
    else->b
}
@Composable fun FusionScreen(app:TaskSenseApp,unlocked:Boolean,modifier:Modifier=Modifier,focusedEntityId:String?=null,onClearFocus:()->Unit={}){
    val repository=app.recognition.fusion
    val entities by repository.entities.collectAsStateWithLifecycle()
    val candidates by app.recognition.candidates.collectAsStateWithLifecycle()
    val storageError by repository.error.collectAsStateWithLifecycle()
    val scope=rememberCoroutineScope()
    var error by remember{mutableStateOf<String?>(null)}
    var split by remember{mutableStateOf<UnifiedEntityView?>(null)}
    var selected by remember{mutableStateOf<Set<String>>(emptySet())}
    var confirm by remember{mutableStateOf<Pair<String,suspend ()->Unit>?>(null)}
    var history by remember{mutableStateOf<String?>(null)}
    var reminderEdit by remember{mutableStateOf<CanonicalEntity?>(null)}
    fun action(block:suspend ()->Unit){scope.launch{runCatching{block()}.onFailure{error="操作未完成：目标可能已变更，请重新核对；关联证据仍保留。"}}}
    LazyColumn(modifier.testTag("fusion-list"),verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(bottom=24.dp)){
        item{FusionCard("统一事件中心"){
            Text("可靠标识关联同一事件；弱匹配、冲突、更新及取消等待审核。所有来源证据保留，可拆分或撤销最近变更。")
            Text("事件 ${entities.size} · 待关联审核 ${entities.sumOf{v->v.links.count{it.row.reviewState=="PENDING"}}}")
            if(focusedEntityId!=null)TextButton(onClick=onClearFocus){Text("查看全部事件")}
        }}
        if(error!=null||storageError!=null)item{Text(error?:storageError.orEmpty(),color=MaterialTheme.colorScheme.error)}
        if(!unlocked)item{FusionCard("内容已隐藏"){Text("解锁并返回后查看融合事件。")}}
        else{
            if(entities.isEmpty())item{FusionCard("暂无统一事件"){Text("在智能识别结果确认首个事件，随后关联其他来源。模拟样例位于模拟输入，真实结果须另行授权本地文本处理。")}}
            if(focusedEntityId!=null&&entities.none{it.entity.id==focusedEntityId})item{Text("此事件已归档或合并，请查看全部事件")}
            items(entities.filter{focusedEntityId==null||it.entity.id==focusedEntityId},key={it.entity.id}){view->
                val relatedTitles=view.related.mapNotNull{r->entities.firstOrNull{it.entity.id==if(r.orderId==view.entity.id)r.parcelId else r.orderId}?.entity?.event?.title}
                EntityCard(view,relatedTitles,onApprove={link->confirm="确认关联并应用提议？请核对来源、目标与新字段。" to {repository.approveLink(link)}},
                    onReject={link->action{repository.rejectLink(link)}},
                    onSplit={selected=emptySet();split=view},
                    onRollback={confirm="恢复最近一次操作之前的信息？后续变更存在时会阻止恢复。" to {repository.rollbackLatest(view.entity.id)}},
                    onHistory={action{history=repository.history(view.entity.id).joinToString("\n"){"${it.action} · 版本 ${it.revisionBefore} → ${it.revisionAfter}"+(if(it.rolledBack)" · 已回滚" else "")}}},
                    onReminder={reminderEdit=view.entity},onDone={confirm=(if(view.entity.type==EntityType.PARCEL)"确认本人已取件？这会取消待取件提醒，并保留可撤销记录。" else "确认此任务已完成？这会取消提醒，并保留可撤销记录。") to {repository.markDone(view.entity.id)}})
            }
            val active=entities.flatMap{it.links}.filter{it.row.active}.map{it.row.candidateId}.toSet()
            val pending=entities.flatMap{it.links}.filter{it.row.reviewState=="PENDING"}.map{it.row.candidateId}.toSet()
            items(candidates.filter{it.id !in active&&it.id !in pending&&it.state!=ReviewState.IGNORED&&it.result.event!=null},key={"unlinked-"+it.id}){c->
                FusionCard(c.result.event!!.title){
                    Text(if(c.result.event?.intent!=EventIntent.CREATE)"没有可靠关联目标，暂不修改已有事件。可在智能识别结果纠正或忽略。" else "尚未关联 · 需人工确认新事件")
                    Text(if(c.result.sourceKind==SourceKind.DEBUG_FIXTURE)"模拟数据" else "真实通知 · 本地处理")
                    if(ReviewPolicy.canCreateEntity(c.result))TextButton(onClick={action{repository.createSeparate(c.id)}},modifier=Modifier.testTag("separate-${c.id}")){Text("确认事件（可靠标识关联现有）")}
                }
            }
        }
    }
    if(unlocked)confirm?.let{(text,block)->AlertDialog(onDismissRequest={confirm=null},title={Text("核对操作")},text={Text(text)},
        confirmButton={TextButton(onClick={action(block);confirm=null},modifier=Modifier.testTag("fusion-confirm-action")){Text("确认")}},
        dismissButton={TextButton(onClick={confirm=null}){Text("取消")}})}
    if(unlocked)split?.let{view->AlertDialog(onDismissRequest={split=null},title={Text("解除合并 / 拆分来源")},
        text={Column{Text("选中的来源将移到独立事件；仅更新/取消的来源返回待关联。其余来源重新计算，原关联与历史保留。")
            view.entity.members.distinctBy{it.candidateId}.forEach{m->Row{
                Checkbox(m.candidateId in selected,{yes->selected=if(yes)selected+m.candidateId else selected-m.candidateId},modifier=Modifier.testTag("split-source-${m.candidateId}"))
                Text("${m.result.sourcePackage} · ${m.result.event?.intent}")
            }}}},confirmButton={TextButton(enabled=selected.isNotEmpty()&&selected.size<view.entity.members.size,
                onClick={action{repository.split(view.entity.id,selected)};split=null},modifier=Modifier.testTag("split-apply")){Text("拆分")}},
        dismissButton={TextButton(onClick={split=null}){Text("取消")}})}
    if(unlocked)history?.let{text->AlertDialog(onDismissRequest={history=null},title={Text("操作与恢复历史")},text={Text(text.ifEmpty{"尚无操作"})},
        confirmButton={TextButton(onClick={history=null}){Text("关闭")}})}
    if(unlocked)reminderEdit?.let{EventReminderDialog(app,it.id,it.type){reminderEdit=null}}
}
@Composable private fun FusionCard(title:String,content:@Composable ColumnScope.()->Unit){
    Card(Modifier.fillMaxWidth()){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(title,style=MaterialTheme.typography.titleMedium);content()
    }}
}
@Composable private fun EventFields(event:RecognizedEvent,reveal:Boolean){
    event.task?.let{Text("要求：${it.requirements?:"未明确"}\n责任人：${it.responsibleParty?:"待核对"}\n截止：${timeText(it.deadline)}\n材料：${it.materials.joinToString("、").ifEmpty{"未明确"}}")}
    event.meeting?.let{Text("时间：${timeText(it.scheduledTime)}\n地点：${it.location?:"未明确"}\n发起人：${it.organizer?:"未明确"}")}
    event.parcel?.let{Text("${it.carrier?:"公司待核对"} · ${statusText(it.status)}\n运单："+(if(reveal)it.trackingNumber?:"仅尾号 ${it.trackingTail?:"未知"}" else "已隐藏")+
        "\n取件信息："+(if(reveal)"${it.pickupCode?:"未明确"} ${it.pickupLocation.orEmpty()}" else "已隐藏"))}
    event.order?.let{Text("商品：${it.productName?:"未明确"} · ${it.status?:"未明确"}\n订单号："+(if(reveal)it.orderNumber?:"未明确" else "已隐藏"))}
}
@Composable private fun EntityCard(view:UnifiedEntityView,relatedTitles:List<String>,onApprove:(String)->Unit,onReject:(String)->Unit,onSplit:()->Unit,onRollback:()->Unit,onHistory:()->Unit,onReminder:()->Unit,onDone:()->Unit){
    val entity=view.entity
    var expanded by remember(entity.id){mutableStateOf(false)}
    var reveal by remember(entity.id){mutableStateOf(false)}
    FusionCard(entity.event.title){
        Text("${typeText(entity.type)} · ${if(entity.event.intent==EventIntent.COMPLETE)"已完成" else stateText(entity.state)} · ${entity.members.size} 个来源 · 版本 ${entity.revision}")
        Text(ai.tasksense.app.manual.sourceLabel(entity.members.firstOrNull()?.result?.sourceKind))
        EventFields(entity.event,reveal)
        TextButton(onClick=onReminder,modifier=Modifier.testTag("entity-reminder-${entity.id}")){Text("提醒设置")}
        if(entity.state==CanonicalState.ACTIVE&&((entity.type==EntityType.TASK&&entity.event.intent!=EventIntent.COMPLETE)||
            (entity.type==EntityType.PARCEL&&entity.pickupRequired)))TextButton(onClick=onDone,modifier=Modifier.testTag("entity-done-${entity.id}")){
            Text(if(entity.type==EntityType.PARCEL)"标记本人已取件" else "标记任务完成")}
        if(entity.type in setOf(EntityType.PARCEL,EntityType.ORDER))TextButton(onClick={reveal=!reveal}){Text(if(reveal)"隐藏敏感字段" else "显示运单 / 取件信息")}
        if(entity.pickupRequired)Text("仍需核对取件，驿站代收及签收不表示本人已取。")
        if(entity.conflicts.isNotEmpty())Text("存在 ${entity.conflicts.size} 条冲突记录，请查看来源证据。")
        if(view.related.isNotEmpty())Text("已关联 ${view.related.size} 个订单 / 包裹（明确平台及订单引用，多对多）\n"+relatedTitles.joinToString("、"))
        TextButton(onClick={expanded=!expanded},modifier=Modifier.testTag("entity-details-${entity.id}")){Text(if(expanded)"收起来源" else "来源 / 时间线 / 合并原因")}
        if(expanded){
            if(entity.timeline.isNotEmpty())entity.timeline.forEach{t->Text("${t.businessAt} · ${t.sourcePackage}\n${statusText(t.status)}"+(if(t.conflict)" · 冲突" else ""))}
            view.links.forEach{link->
                HorizontalDivider()
                Text("来源：${link.evidence.result.sourcePackage}\n原消息时间：${link.evidence.result.originalMessageTime}\n${basisText(link.evidence.matchBasis)} · 得分 ${"%.2f".format(link.evidence.score)}\n审核：${reviewText(link.row.reviewState)}"+(if(link.evidence.conflicting)" · 字段冲突" else ""))
                if(link.row.reviewState=="PENDING"){
                    Text("提议：${link.evidence.result.event?.intent} · ${link.evidence.result.event?.title}")
                    link.evidence.result.event?.let{EventFields(it,reveal)}
                    Row{TextButton(onClick={onApprove(link.row.id)},modifier=Modifier.testTag("approve-link-${link.row.id}")){Text("核对并应用")}
                        TextButton(onClick={onReject(link.row.id)}){Text("忽略关联")}}
                }
            }
            if(entity.members.size>1)TextButton(onClick=onSplit,modifier=Modifier.testTag("split-${entity.id}")){Text("解除合并 / 拆分")}
            TextButton(onClick=onRollback,modifier=Modifier.testTag("rollback-${entity.id}")){Text("撤销最近变更")}
            TextButton(onClick=onHistory){Text("查看操作历史")}
        }
    }
}
