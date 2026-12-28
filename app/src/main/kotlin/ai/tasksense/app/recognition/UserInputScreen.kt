package ai.tasksense.app.recognition

import ai.tasksense.app.TaskSenseApp
import ai.tasksense.core.recognition.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable fun UserInputScreen(app:TaskSenseApp,initialText:String?=null,onDone:(String)->Unit,modifier:Modifier=Modifier) {
    var text by remember(initialText){mutableStateOf(initialText.orEmpty())};var owner by remember{mutableStateOf("unknown")}
    var anchorText by remember{mutableStateOf(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))}
    var busy by remember{mutableStateOf(false)};var message by remember{mutableStateOf<String?>(null)}
    val scope=rememberCoroutineScope();val key=remember(initialText){UUID.randomUUID().toString()}
    val source=if(initialText==null)"local.input"else "local.share"
    val entities by app.recognition.fusion.entities.collectAsStateWithLifecycle()
    val archived by app.recognition.fusion.archivedEntities.collectAsStateWithLifecycle()
    var target by remember{mutableStateOf<String?>(null)}
    val anchor=runCatching{val civil=LocalDateTime.parse(anchorText,DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));val offsets=ZoneId.systemDefault().rules.getValidOffsets(civil)
        require(offsets.size==1);civil.toInstant(offsets.single())}.getOrNull()
    Column(modifier.verticalScroll(rememberScrollState()).testTag("user-input-screen"),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text(if(initialText==null)"把聊天或邮件里的安排贴进来，会自动找出时间和事情。只在本机分析，原文不保存。"else "从分享的文字里找安排。只在本机分析，原文不保存。",fontSize=15.sp,lineHeight=23.sp)
        val field=OutlinedTextFieldDefaults.colors(focusedTextColor=LocalContentColor.current,unfocusedTextColor=LocalContentColor.current,
            unfocusedLabelColor=LocalContentColor.current,unfocusedBorderColor=LocalContentColor.current.copy(alpha=.6f))
        OutlinedTextField(text,{text=it.take(4096)},label={Text("事情或消息")},minLines=5,colors=field,modifier=Modifier.fillMaxWidth().testTag("user-input-text"))
        var more by remember{mutableStateOf(false)}
        TextButton(onClick={more=!more},modifier=Modifier.testTag("user-input-more")){Text(if(more)"收起"else "更多：谁来做、消息什么时候发的",color=LocalContentColor.current)}
        if(more) {
            Text("谁来做")
            listOf("mine" to "我来做","outgoing" to "别人做，我来跟进","unknown" to "还不确定").forEach{(value,label)->
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){RadioButton(owner==value,{owner=value});Text(label)}
            }
            OutlinedTextField(anchorText,{anchorText=it},label={Text("消息是什么时候发的")},colors=field,modifier=Modifier.fillMaxWidth().testTag("user-input-anchor"))
            Text("“明天”“5 分钟后”会按这个时间推算。",fontSize=14.sp)
            if(entities.isNotEmpty()||archived.isNotEmpty()) {
                Text("说的是哪件已有的事（改期、取消时选）")
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){RadioButton(target==null,{target=null});Text("不指定")}
                Column(Modifier.heightIn(max=220.dp).verticalScroll(rememberScrollState())){(entities+archived).forEach{view->Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    RadioButton(target==view.entity.id,{target=view.entity.id});Text(view.entity.event.title)
                }}}
            }
        }
        Button(enabled=!busy&&text.isNotBlank()&&anchor!=null,onClick={
            val submitted=text;val chosenOwner=owner;val submittedAt=anchor!!
            busy=true;scope.launch{
                try {
                    val id=withContext(Dispatchers.IO){
                        app.awaitReminderReady()
                        val context=when(chosenOwner){"mine"->MessageContext(MessageDirection.SELF,RecipientScope.DIRECT_CURRENT_USER,true)
                            "outgoing"->MessageContext(MessageDirection.OUTGOING,RecipientScope.UNKNOWN,true);else->MessageContext()}.copy(
                                explicitTargetId=target,conversationId=target?.let{"user-linked:$it"})
                        val candidate=app.analyzeUserText(submitted,submittedAt,source,context,key)
                        if(candidate!=null&&chosenOwner=="outgoing") {
                            val view=app.recognition.candidateView(candidate)
                            if(view?.result?.classification==Classification.TASK&&view.result.event?.intent==EventIntent.CREATE){
                                val result=view.result;val event=result.event!!
                                app.recognition.correct(candidate,result.copy(event=event.copy(title=("跟进："+event.title).take(120),
                                    task=event.task?.copy(responsibleParty="本人跟进")),evidence=result.evidence+Evidence("owner","用户明确创建自己的跟进事项")))
                                app.mutateEvent{app.recognition.fusion.createSeparate(candidate)}
                            }
                        }
                        candidate?.takeIf{val r=app.recognition.candidateView(it)?.result;r?.event!=null||r?.semantic!=null}
                    }
                    if(id==null)message="没找到安排，或者里面有验证码、支付这类不处理的内容"
                    else {text="";onDone(id)}
                }catch(_:Exception){message="没有完成，请再试一次"}finally{busy=false}
            }
        },modifier=Modifier.testTag("user-input-submit")){Text(if(busy)"正在找…"else "找出安排")}
        message?.let{Text(it,color=MaterialTheme.colorScheme.error)}
    }
}
