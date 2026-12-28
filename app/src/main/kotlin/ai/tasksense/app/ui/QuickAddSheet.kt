package ai.tasksense.app.ui

import ai.tasksense.app.manual.EventEditorActivity
import ai.tasksense.app.recognition.TimeFieldDialog
import ai.tasksense.core.calendar.*
import ai.tasksense.core.fusion.Conversation
import ai.tasksense.core.manual.*
import ai.tasksense.core.quick.*
import ai.tasksense.core.recognition.*
import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.*
import java.time.*
import java.util.UUID

/** One sentence in, one event out. What was understood is shown while typing and every line can be corrected. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun QuickAddSheet(home:HomeController,now:ZonedDateTime,busy:List<Busy>) {
    val context=LocalContext.current;val config by home.app.reminders.config.collectAsState()
    var text by rememberSaveable{mutableStateOf("")};var fixed by remember{mutableStateOf<QuickEvent?>(null)};var asking by remember{mutableStateOf<String?>(null)};var saving by remember{mutableStateOf(false)}
    val read=remember(text,now.toLocalDate(),now.hour){QuickAdd.parse(text,now)};val event=fixed?:read
    val focus=remember{FocusRequester()};fun close(){home.nav.adding=false}
    val voice=remember{Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE,"zh-CN").putExtra(RecognizerIntent.EXTRA_PROMPT,"说说要安排什么")}
    val canSpeak=remember{voice.resolveActivity(context.packageManager)!=null}
    val listen=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
        if(result.resultCode==Activity.RESULT_OK)result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let{said->text=(if(text.isBlank())said else "$text，$said").take(300);fixed=null}}
    val draft=event?.takeIf{it.title.isNotBlank()}?.draft(now.zone,if(event.category==ManualCategory.TASK)config.taskLeadMinutes else config.meetingLeadMinutes)
    val valid=remember(draft?.copy(token="")){draft?.let{EventDraftValidator.validate(it).event}}
    val clash=remember(valid,busy){valid?.let{Conflicts.span(it,"new")}?.let{Conflicts.of(it,busy)}.orEmpty()}
    // "组会改到四点", "算了不去了": the user means something already on the list.
    val views by home.app.recognition.fusion.entities.collectAsState();var asNew by remember{mutableStateOf(false)}
    val change=remember(text,views,asNew,now.toLocalDate(),now.hour){if(asNew||fixed!=null||text.isBlank())null else runCatching{Conversation.spoken(text,views.map{it.entity},ZonedDateTime.now(now.zone))}.getOrNull()}
    fun apply() {
        val what=change?.takeIf{!saving}?:return;val id=what.target.id;val time=what.time;saving=true
        home.change(onSuccess={close();home.notice=Notice(if(time==null)"已撤掉"else "改好了","撤销"){home.undo(id)}},onFailure={saving=false}){
            if(time==null)home.app.recognition.fusion.drop(id)else home.app.recognition.fusion.editTime(id,time,moveEnd=true)}
    }
    fun save() {
        val chosen=draft?.takeIf{valid!=null&&!saving}?:return
        saving=true;val token=UUID.randomUUID().toString();var id:String?=null
        home.change(onSuccess={close();home.notice=Notice("已加入","撤销"){id?.let{added->home.change(Notice("已撤掉")){home.app.recognition.fusion.archiveManual(added)}}}},onFailure={saving=false}){
            id=home.app.recognition.fusion.saveManualBatch(listOf(chosen.copy(token=token))).single()}
    }
    ModalBottomSheet(onDismissRequest=::close,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),modifier=Modifier.testTag("add-sheet")) {
        LaunchedEffect(Unit){kotlinx.coroutines.delay(300);runCatching{focus.requestFocus()}}
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start=20.dp,end=20.dp,bottom=20.dp).imePadding()) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(text,{text=it.take(300);fixed=null;asNew=false},Modifier.weight(1f).focusRequester(focus).testTag("quick-text"),placeholder={Text("明天下午三点去教务处交申请表",fontSize=16.sp)},shape=RoundedCornerShape(22.dp),maxLines=4,
                    keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done),keyboardActions=KeyboardActions(onDone={if(change!=null)apply()else save()}))
                if(canSpeak)Box(Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer).clickable(role=Role.Button){runCatching{listen.launch(voice)}.onFailure{home.say("手机的语音输入没能打开")}}
                    .semantics{contentDescription="说出来"}.testTag("quick-voice"),contentAlignment=Alignment.Center){LineIcon(Icons.MIC,MaterialTheme.colorScheme.onPrimaryContainer)}
            }
            if(change!=null) {
                val today=now.toLocalDate();val old=change.target.event.task?.deadline?:change.target.event.meeting?.scheduledTime
                fun words(time:TemporalField?)=time?.instant?.atZone(now.zone)?.let{nearDayText(it.toLocalDate(),today)+" "+it.format(Clock)}?:time?.date?.let{nearDayText(it,today)+"，没说几点"}?:"没定时间"
                val moved=change.time?.let{time->change.target.event.let{it.copy(task=it.task?.copy(deadline=time),meeting=it.meeting?.copy(scheduledTime=time),schedule=null)}}
                val clashes=moved?.let{Conflicts.span(it,change.target.id)}?.let{Conflicts.of(it,busy)}.orEmpty()
                Column(Modifier.padding(top=14.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(16.dp).testTag("quick-change")) {
                    Text((if(change.time==null)"撤掉“"else "改时间“")+change.target.event.title+"”",fontSize=17.sp,lineHeight=25.sp,fontWeight=FontWeight.Bold)
                    Text(if(change.time==null)words(old)else "${words(old)} 改到 ${words(change.time)}",fontSize=16.sp,lineHeight=24.sp)
                }
                clashes.firstOrNull()?.let{Text(it.text,fontSize=15.sp,color=MaterialTheme.colorScheme.error,modifier=Modifier.padding(top=10.dp,start=4.dp))}
                Button(::apply,Modifier.fillMaxWidth().padding(top=14.dp).height(52.dp).testTag("quick-apply"),enabled=!saving,shape=RoundedCornerShape(26.dp)){Text(if(change.time==null)"撤掉"else "改过去",fontSize=17.sp,fontWeight=FontWeight.Bold)}
                if(read?.title?.isNotBlank()==true)TextButton({asNew=true},Modifier.fillMaxWidth().testTag("quick-as-new")){Text("不是这件，当成新安排",fontSize=15.sp)}
            } else if(event!=null) {
                val today=now.toLocalDate()
                val whenText=event.date?.let{date->nearDayText(date,today)+(event.time?.let{" "+it.format(Clock)+(event.endTime?.let{end->" 到 "+end.format(Clock)}?:"")}?:"，没说几点")}?:"没定时间"
                Column(Modifier.padding(top=14.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).testTag("quick-preview")) {
                    Part("事情",event.title.ifBlank{"还没说是什么事"}){asking="title"};Part("时间",whenText,"quick-when"){asking="time"}
                    event.place?.let{Part("地点",it){asking="place"}};event.bring?.let{Part("带上",it){asking="bring"}}
                }
                clash.firstOrNull()?.let{Text(it.text,fontSize=15.sp,color=MaterialTheme.colorScheme.error,modifier=Modifier.padding(top=10.dp,start=4.dp).testTag("quick-clash"))}
                Button(::save,Modifier.fillMaxWidth().padding(top=14.dp).height(52.dp).testTag("quick-save"),enabled=valid!=null&&!saving,shape=RoundedCornerShape(26.dp)){Text(if(saving)"正在加入"else "加入",fontSize=17.sp,fontWeight=FontWeight.Bold)}
            } else Column(Modifier.padding(top=8.dp)) {
                AddRow("填详细一点","地点、备注、行程，也可以从照片里认","add-manual"){close();context.startActivity(Intent(context,EventEditorActivity::class.java).putExtra("date",now.toLocalDate().toString()))}
                AddRow("粘贴一段话","把聊天里的安排贴进来，自动找出时间和事情","add-text"){close();home.nav.openPage(HomeNav.INPUT)}
                AddRow("导入课表","日历文件，或者一行写一门课","add-timetable"){close();home.nav.openPage(HomeNav.TIMETABLE)}
            }
        }
    }
    val current=event
    if(current!=null)when(asking) {
        null->Unit
        "time"->TimeFieldDialog(TemporalField(current.date?:now.toLocalDate(),current.time,now.zone.id,if(current.time==null)TimePrecision.DATE_ONLY else TimePrecision.EXACT),{asking=null},"quick-time"){value->asking=null
            val at=requireNotNull(value.instant).atZone(now.zone);val length=current.time?.let{start->current.endTime?.let{end->Duration.between(current.date!!.atTime(start),(current.endDate?:current.date!!).atTime(end))}}
            val end=length?.let{at.plus(it)};fixed=current.copy(date=at.toLocalDate(),time=at.toLocalTime(),endDate=end?.toLocalDate(),endTime=end?.toLocalTime())}
        else->{val key=asking;PartDialog(when(key){"title"->"事情";"place"->"地点";else->"带上"},when(key){"title"->current.title;"place"->current.place.orEmpty();else->current.bring.orEmpty()},{asking=null}){value->asking=null
            fixed=when(key){"title"->current.copy(title=value);"place"->current.copy(place=value.ifBlank{null});else->current.copy(bring=value.ifBlank{null})}}}
    }
}
@Composable private fun Part(label:String,value:String,tag:String="",onClick:()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClickLabel="改$label",onClick=onClick).heightIn(min=50.dp).padding(horizontal=16.dp,vertical=12.dp)) {
        Text(label,Modifier.width(56.dp),fontSize=15.sp,lineHeight=24.sp,color=MaterialTheme.colorScheme.onSurfaceVariant);Text(value,Modifier.weight(1f).testTag(tag),fontSize=16.sp,lineHeight=24.sp,color=MaterialTheme.colorScheme.onSurface)}
}
@Composable private fun PartDialog(label:String,old:String,onClose:()->Unit,onSave:(String)->Unit) {
    var value by remember{mutableStateOf(old)}
    AlertDialog(onClose,title={Text(label)},text={OutlinedTextField(value,{value=it.take(120)},Modifier.fillMaxWidth())},confirmButton={TextButton({onSave(value.trim())}){Text("好")}},dismissButton={TextButton(onClose){Text("取消")}})
}
@Composable internal fun AddRow(title:String,detail:String,tag:String,onClick:()->Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick=onClick).padding(horizontal=8.dp,vertical=12.dp).testTag(tag)) {
        Text(title,fontSize=17.sp,fontWeight=FontWeight.Medium);Text(detail,fontSize=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
}
