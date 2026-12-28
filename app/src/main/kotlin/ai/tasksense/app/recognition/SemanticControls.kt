package ai.tasksense.app.recognition

import ai.tasksense.app.TaskSenseApp
import ai.tasksense.core.SourceKind
import ai.tasksense.core.recognition.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.*

fun actionLabel(a:SemanticAction)=when(a){
    SemanticAction.CREATE_TASK->"新建任务";SemanticAction.CREATE_MEETING->"新建会议";SemanticAction.UPDATE_TIME->"修改时间"
    SemanticAction.UPDATE_FIELDS->"补充材料 / 地点";SemanticAction.CANCEL->"取消事项";SemanticAction.RESTORE->"恢复事项"
    SemanticAction.COMPLETE->"标记完成";SemanticAction.CHAT->"普通交流";SemanticAction.CONDITIONAL->"条件 / 引用"
    SemanticAction.QUESTION->"询问";SemanticAction.PARCEL->"物流";SemanticAction.ORDER->"订单";SemanticAction.UNKNOWN->"尚不明确"
}
@Composable fun SemanticSettingsCard(app:TaskSenseApp) {
    var value by remember{mutableStateOf<SemanticSettings?>(null)};var terms by remember{mutableStateOf<List<DomainTerm>>(emptyList())}
    var term by remember{mutableStateOf("")};var aliases by remember{mutableStateOf("")};var definition by remember{mutableStateOf("")}
    var domain by remember{mutableStateOf("")};var example by remember{mutableStateOf("")}
    LaunchedEffect(Unit){withContext(Dispatchers.IO){value=app.reminders.semanticSettings();terms=app.reminders.domainTerms()}}
    Card(Modifier.fillMaxWidth()){Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text("离线语义与多轮事项",style=MaterialTheme.typography.titleMedium)
        Text("这是新训练模型的测试功能。建议需要核对；自动改期、取消、恢复和完成尚无独立质量证据，保持人工审核。")
        val settings=value
        if(settings!=null){
            Row(Modifier.horizontalScroll(rememberScrollState())){listOf("OFF" to "关闭","SHADOW" to "提供建议","ASSIST" to "动作实验").forEach{(mode,label)->
                FilterChip(settings.mode==mode,{value=settings.copy(mode=mode);app.runSettingsAction{app.reminders.setSemanticSettings(settings.copy(mode=mode));if(mode=="OFF")app.semanticBackend.close()}},label={Text(label)},modifier=Modifier.testTag("semantic-mode-$mode"))}}
            if(settings.mode=="ASSIST"){
                Text("动作开关只代表你的授权，仍须满足来源授权、唯一目标和独立验证门槛。")
                listOf(SemanticAction.UPDATE_TIME,SemanticAction.UPDATE_FIELDS,SemanticAction.CANCEL,SemanticAction.RESTORE,SemanticAction.COMPLETE).forEach{a->
                    Row{Checkbox(a.name in settings.allowedActions.orEmpty(),{enabled->
                        val next=settings.copy(allowedActions=if(enabled)settings.allowedActions.orEmpty()+a.name else settings.allowedActions.orEmpty()-a.name)
                        value=next;app.runSettingsAction{app.reminders.setSemanticSettings(next)}
                    });Text(actionLabel(a)+" · 待独立验证",Modifier.padding(top=12.dp))}
                }
            }
            Text("本地术语（加密保存）",style=MaterialTheme.typography.titleSmall)
            Text("保留PPI等原写法；解释和别名仅帮助理解，不会赋予操作权限。",style=MaterialTheme.typography.bodySmall)
            terms.forEach{t->Row{Text("${t.term} · ${t.definition}",Modifier.weight(1f));TextButton(onClick={val next=terms-t;terms=next;app.runSettingsAction{app.reminders.setDomainTerms(next)}}){Text("删除")}}}
            OutlinedTextField(term,{term=it.take(40)},label={Text("术语")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(aliases,{aliases=it.take(160)},label={Text("别名，用、分隔")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(definition,{definition=it.take(300)},label={Text("你的解释")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(domain,{domain=it.take(40)},label={Text("领域")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(example,{example=it.take(120)},label={Text("例句（可选）")},modifier=Modifier.fillMaxWidth())
            TextButton(enabled=term.isNotBlank()&&terms.size<100,onClick={
                val next=terms.filter{it.term!=term}+DomainTerm(term,aliases.split('、').filter{it.isNotBlank()}.take(8),definition,domain,listOf(example).filter{it.isNotBlank()},System.currentTimeMillis())
                terms=next;term="";aliases="";definition="";domain="";example="";app.runSettingsAction{app.reminders.setDomainTerms(next)}
            }){Text("保存术语")}
        }
    }}
}

@Composable fun SemanticActionReview(app:TaskSenseApp,candidate:CandidateView,onSaved:()->Unit) {
    val s=candidate.result.semantic?:return
    var names by remember(candidate.id){mutableStateOf<Map<String,String>>(emptyMap())}
    var target by remember(candidate.id){mutableStateOf(s.targets.orEmpty().singleOrNull()?.entityId)}
    var error by remember{mutableStateOf<String?>(null)};var busy by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    LaunchedEffect(candidate.id){names=withContext(Dispatchers.IO){app.recognition.fusion.semanticContext().associate{it.id to it.event.title}}}
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
        Text("语义建议：${actionLabel(s.action)}",style=MaterialTheme.typography.titleMedium)
        Text("对象：${s.objectText?:"需结合已有事项核对"} · 时间：${s.timeExpression?:"未明确"}")
        if(!s.materials.isNullOrEmpty())Text("补充材料：${s.materials.orEmpty().joinToString("、")}")
        if(!s.flags.isNullOrEmpty())Text("存在条件、引用或否定，请通过完整编辑明确你的意图",color=MaterialTheme.colorScheme.error)
        val create=s.action in setOf(SemanticAction.CREATE_TASK,SemanticAction.CREATE_MEETING)
        s.targets.orEmpty().forEach{t->Row{
            RadioButton(target==t.entityId,{target=t.entityId});Text((names[t.entityId]?:"事项已变化")+if(t.reliable)" · 明确关联"else " · 可能相关，请核对",Modifier.padding(top=12.dp))
        }}
        if(!create&&s.targets.isNullOrEmpty())Text("没有明确目标。可在输入页选择已有事项后重新分析，避免错改同名任务。")
        val actionable=s.action in setOf(SemanticAction.CREATE_TASK,SemanticAction.CREATE_MEETING,SemanticAction.UPDATE_TIME,SemanticAction.UPDATE_FIELDS,SemanticAction.CANCEL,SemanticAction.RESTORE,SemanticAction.COMPLETE)
        if(actionable&&candidate.state==ReviewState.PENDING)Button(enabled=!busy&&s.flags.isNullOrEmpty()&&(create||target!=null),onClick={
            busy=true;scope.launch{try{withContext(Dispatchers.IO){
                val selected=s.targets.orEmpty().firstOrNull{it.entityId==target}
                fun allowed()=candidate.result.sourceKind!=SourceKind.SYSTEM_NOTIFICATION||
                    (app.settings.state.value.localTextConsent&&app.settings.state.value.effectivePolicy.enabled&&candidate.result.sourcePackage in app.settings.state.value.effectivePolicy.allowedPackages&&ai.tasksense.app.diagnostics.PermissionDiagnostics.snapshot(app).notificationAccess)
                app.mutateEvent{app.recognition.fusion.applySemanticAction(candidate.id,selected?.entityId,selected?.revision,valid=::allowed)}
            };onSaved()}catch(_:Exception){error="目标或来源已变化，或字段不完整；请重新核对后再操作"}finally{busy=false}}
        },modifier=Modifier.testTag("semantic-confirm-action")){Text("核对并${actionLabel(s.action)}")}
        error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
    }
}
