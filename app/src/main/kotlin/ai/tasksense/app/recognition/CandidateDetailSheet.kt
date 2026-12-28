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
import kotlinx.coroutines.*
import java.time.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun CandidateDetailSheet(app:TaskSenseApp,id:String,requestedAction:String?=null,onClose:()->Unit) {
    val scope=rememberCoroutineScope();var view by remember(id){mutableStateOf<CandidateView?>(null)}
    var edit by remember(id){mutableStateOf(requestedAction=="edit")};var error by remember{mutableStateOf<String?>(null)}
    LaunchedEffect(id){view=withContext(Dispatchers.IO){app.recognition.candidateView(id)}}
    val candidate=view
    if(candidate==null){ModalBottomSheet(onDismissRequest=onClose,modifier=Modifier.testTag("candidate-detail-sheet")){
        Text("正在打开…",Modifier.padding(24.dp))
    };return}
    val result=candidate.result;val event=result.event
    val time=event?.task?.deadline?:event?.meeting?.scheduledTime
    fun action(block:suspend ()->Unit){scope.launch{runCatching{withContext(Dispatchers.IO){app.mutateEvent(block)}}.onSuccess{onClose()}.onFailure{error="内容刚刚变过，请再看一眼"}}}
    ModalBottomSheet(onDismissRequest=onClose,modifier=Modifier.testTag("candidate-detail-sheet")) {
        Column(Modifier.fillMaxWidth().heightIn(max=620.dp).verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            val names=ai.tasksense.app.ui.rememberAppNames()
            Text(event?.title?:result.semantic?.objectText?:"一条可能的安排",style=MaterialTheme.typography.headlineSmall)
            SemanticActionReview(app,candidate,onClose)
            val at=time?.instant?.atZone(ZoneId.systemDefault());val today=LocalDate.now()
            Text(if(at!=null)ai.tasksense.app.ui.dayText(at.toLocalDate(),today)+" "+at.format(ai.tasksense.app.ui.Clock) else time?.date?.let{ai.tasksense.app.ui.dayText(it,today)+"，没说几点"}?:"没说时间")
            listOfNotNull(event?.meeting?.location?.let{"地点：$it"},event?.task?.materials?.takeIf{it.isNotEmpty()}?.let{"带上："+it.joinToString("、")},
                event?.task?.requirements?.takeIf{it!=event.title}?.let{"要求：$it"},event?.task?.responsibleParty?.let{"谁来做：$it"}).forEach{Text(it)}
            Text(names.of(result.sourcePackage)+(ai.tasksense.app.ui.quote(result)?.let{"：“$it”"}?:""),style=MaterialTheme.typography.bodyMedium)
            Row {
                if(event!=null&&result.semantic==null)TextButton(onClick={action{app.recognition.confirm(id)}},modifier=Modifier.testTag("candidate-confirm")){Text("加入")}
                if(event!=null)TextButton(onClick={edit=true},modifier=Modifier.testTag("candidate-edit-time")){Text("修改时间")}
                TextButton(onClick={action{app.recognition.ignore(id)}},modifier=Modifier.testTag("candidate-ignore")){Text("忽略")}
            }
            error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        }
    }
    if(edit&&event!=null)TimeFieldDialog(time,{edit=false}){updated->
        edit=false;scope.launch{
            runCatching{withContext(Dispatchers.IO){app.mutateEvent{app.recognition.correct(id,result.copy(event=event.copy(
                task=event.task?.copy(deadline=updated),meeting=event.meeting?.copy(scheduledTime=updated))))}}}
                .onSuccess{view=withContext(Dispatchers.IO){app.recognition.candidateView(id)}}.onFailure{error="修改未完成"}
        }
    }
}
@Composable fun TimeFieldDialog(old:TemporalField?,onClose:()->Unit,tag:String="candidate-time",onSave:(TemporalField)->Unit) {
    val context=androidx.compose.ui.platform.LocalContext.current
    var date by remember{mutableStateOf(old?.date?.toString().orEmpty())};var clock by remember{mutableStateOf(old?.time?.toString()?.take(5).orEmpty())}
    var zone by remember{mutableStateOf(old?.timezone?:ZoneId.systemDefault().id)}
    val valid=runCatching{val day=LocalDate.parse(date);val time=LocalTime.parse(clock);val z=ZoneId.of(zone)
        val civil=LocalDateTime.of(day,time);val offsets=z.rules.getValidOffsets(civil);require(offsets.size==1)
        TemporalField(day,time,zone,TimePrecision.EXACT,civil.toInstant(offsets.single()),"用户修改")}.getOrNull()
    AlertDialog(onDismissRequest=onClose,title={Text("改时间")},text={Column{
        OutlinedTextField(date,{date=it},label={Text("日期")},singleLine=true,trailingIcon={TextButton(onClick={val day=runCatching{LocalDate.parse(date)}.getOrDefault(LocalDate.now())
            android.app.DatePickerDialog(context,{_,y,m,d->date=LocalDate.of(y,m+1,d).toString()},day.year,day.monthValue-1,day.dayOfMonth).show()}){Text("选")}},modifier=Modifier.testTag("$tag-date"))
        OutlinedTextField(clock,{clock=it},label={Text("时间")},singleLine=true,trailingIcon={TextButton(onClick={val at=runCatching{LocalTime.parse(clock)}.getOrDefault(LocalTime.of(9,0))
            android.app.TimePickerDialog(context,{_,h,m->clock="%02d:%02d".format(h,m)},at.hour,at.minute,true).show()}){Text("选")}},modifier=Modifier.testTag("$tag-clock"))
        if(old!=null&&old.timezone!=ZoneId.systemDefault().id)OutlinedTextField(zone,{zone=it},label={Text("时区")},singleLine=true)
        if(valid==null)Text("日期写成 2026-12-24，时间写成 14:30")
    }},confirmButton={TextButton(enabled=valid!=null,onClick={valid?.let(onSave)},modifier=Modifier.testTag("$tag-save")){Text("保存")}},dismissButton={TextButton(onClick=onClose){Text("取消")}})
}
