package ai.tasksense.app.ui

import ai.tasksense.core.calendar.*
import android.app.*
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import java.time.*
import java.time.temporal.TemporalAdjusters

private const val LIMIT=2_000_000
private val DayNames=listOf("周一","周二","周三","周四","周五","周六","周日")
private suspend fun readFile(context:Context,uri:Uri,zone:ZoneId):ImportedTable=withContext(Dispatchers.IO){
    val bytes=requireNotNull(context.contentResolver.openInputStream(uri)).use{input->val out=java.io.ByteArrayOutputStream();val part=ByteArray(16_384)
        while(true){val count=input.read(part);if(count<0)break;out.write(part,0,count);require(out.size()<=LIMIT)};out.toByteArray()}
    TimetableIcs.parse(bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF"),zone)
}
@Composable internal fun TimetablePage(home:HomeController,now:ZonedDateTime) {
    val saved by home.app.reminders.settingsState.collectAsStateWithLifecycle();val table=saved.timetable;val context=LocalContext.current;val sky=LocalSky.current
    var found by remember{mutableStateOf<ImportedTable?>(null)};var typing by rememberSaveable{mutableStateOf(false)};var text by rememberSaveable{mutableStateOf("")}
    var monday by remember{mutableStateOf<LocalDate?>(null)};var periods by remember(table?.periods){mutableStateOf(table?.periods?:Periods())};var editPeriods by remember{mutableStateOf(false)}
    var remove by remember{mutableStateOf(false)}
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)home.later{
        val read=runCatching{readFile(context,uri,now.zone)}.getOrNull();if(read==null||read.courses.isEmpty())home.say("这个文件里没找到课，请选 .ics 日历文件")else{found=read;monday=read.firstMonday}}}
    fun store(message:String,change:(Timetable?)->Timetable?){home.app.runSettingsAction{home.app.reminders.updateTimetable(change);withContext(Dispatchers.Main){home.say(message)}}}
    fun pickMonday(from:LocalDate,onPick:(LocalDate)->Unit)=DatePickerDialog(context,{_,y,m,d->onPick(LocalDate.of(y,m+1,d).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)))},from.year,from.monthValue-1,from.dayOfMonth).show()
    val bottom=WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()+32.dp
    LazyColumn(Modifier.fillMaxSize().testTag("timetable-list"),contentPadding=PaddingValues(top=8.dp,bottom=bottom),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        val read=found
        if(read!=null) {
            item{Text("找到 ${read.courses.size} 门课，看看对不对",fontSize=17.sp,fontWeight=FontWeight.Bold,color=sky.bare.text)}
            item{SoftCard(padding=PaddingValues(0.dp)){read.courses.forEach{course->CourseRow(course){found=read.copy(courses=read.courses-course)}}}}
            if(read.unread.isNotEmpty())item{Text("这些没看懂，没有放进来：\n"+read.unread.take(8).joinToString("\n"),fontSize=14.sp,lineHeight=21.sp,color=sky.bare.now,modifier=Modifier.testTag("timetable-unread"))}
            item{SoftCard(padding=PaddingValues(horizontal=16.dp,vertical=6.dp)){Row(Modifier.fillMaxWidth().heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("第一周从哪天开始",Modifier.weight(1f),fontSize=16.sp)
                // A calendar file already carries real dates. Only typed courses need to be told where the term starts.
                if(read.firstMonday!=null)Text(dayText(read.firstMonday!!,now.toLocalDate()),fontSize=15.sp,color=sky.card.soft)
                else QuietButton(monday?.let{dayText(it,now.toLocalDate())}?:"选一下",{pickMonday(monday?:now.toLocalDate()){monday=it}},Modifier.testTag("timetable-monday"),filled=false,color=sky.card.link)
            }}}
            if(read.zone!=null&&read.zone!=now.zone.id)item{Text("上课时间按 ${read.zone} 算，在这台手机上会换成当地时间。",fontSize=14.sp,color=sky.bare.soft)}
            if(table!=null)item{Text("会换掉现在的课表。",fontSize=14.sp,color=sky.bare.soft)}
            item{Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                PrimaryButton("导入 ${read.courses.size} 门课",{val first=monday;if(first==null)home.say("先选一下第一周从哪天开始")else {
                    val next=Timetable(first.toString(),read.zone?:now.zone.id,read.courses,remind=table?.remind?:true,periods=periods);found=null;typing=false;text="";store("课表导入好了"){next}}},Modifier.testTag("timetable-save"),enabled=read.courses.isNotEmpty())
                QuietButton("不要了",{found=null},color=sky.bare.text)
            }}
        } else {
            if(table!=null) {
                item{Text(table.firstMonday.let{val week=Lessons.weekOf(table,now.toLocalDate());if(week<1)"还没开学"else if(week>table.courses.maxOf{c->c.weeks.maxOrNull()?:1})"这学期的课上完了"else "今天是第 $week 周"},fontSize=17.sp,fontWeight=FontWeight.Bold,color=sky.bare.text)}
                item{SoftCard(padding=PaddingValues(0.dp)){table.courses.forEach{course->CourseRow(course){store("删掉了 ${course.name}"){it?.copy(courses=it.courses.filterNot{c->c.id==course.id})}}}}}
                item{SoftCard(padding=PaddingValues(horizontal=16.dp,vertical=6.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically){Text("上课前提醒我",Modifier.weight(1f),fontSize=16.sp)
                        Switch(table.remind,{value->home.app.runSettingsAction{home.app.reminders.updateTimetable{it?.copy(remind=value)}}},Modifier.testTag("timetable-remind"))}
                    if(table.skipped.isNotEmpty())Row(Modifier.fillMaxWidth().heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically){Text("这次不上的 ${table.skipped.size} 节",Modifier.weight(1f),fontSize=16.sp)
                        QuietButton("都恢复",{store("都恢复了"){it?.copy(skipped=emptySet())}},filled=false,color=sky.card.link)}
                }}
                item{QuietButton("删掉整张课表",{remove=true},Modifier.testTag("timetable-remove"),filled=false,color=sky.bare.now)}
                item{Text("换一张课表",fontSize=15.sp,color=sky.bare.soft,modifier=Modifier.padding(top=8.dp))}
            }
            item{SoftCard(padding=PaddingValues(0.dp)) {
                Choice("选日历文件","WakeUp 等课表软件导出的 .ics 文件","timetable-file"){runCatching{pick.launch(arrayOf("text/calendar","application/ics","application/octet-stream","text/plain"))}.onFailure{home.say("手机的文件选择没能打开")}}
                Choice("自己写","一行一门课，粘贴也可以","timetable-type"){typing=!typing}
            }}
            if(typing) {
                item{OutlinedTextField(text,{text=it.take(20_000)},Modifier.fillMaxWidth().heightIn(min=150.dp).testTag("timetable-text"),shape=CardShape,placeholder={Text("周四 1、2节 机器学习 教二105 1-16周\n周二 5、6节 学术英语 外语楼410 单周",fontSize=15.sp,lineHeight=23.sp)},
                    colors=OutlinedTextFieldDefaults.colors(unfocusedTextColor=sky.bare.text,focusedTextColor=sky.bare.text,unfocusedPlaceholderColor=sky.bare.soft,focusedPlaceholderColor=sky.bare.soft,unfocusedBorderColor=sky.bare.soft))}
                item{Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("看看",{val typed=TimetableText.parse(text,periods);if(typed.courses.isEmpty())home.say("没看懂，每行要有周几、第几节和课名")else{found=typed;monday=table?.firstMonday?.let(LocalDate::parse)}},Modifier.testTag("timetable-read"),enabled=text.isNotBlank())
                    QuietButton("每节课几点",{editPeriods=true},Modifier.testTag("timetable-periods"),color=sky.bare.text)
                }}
            }
        }
    }
    if(editPeriods)PeriodsDialog(periods,{editPeriods=false}){next->periods=next;editPeriods=false;if(table!=null)home.app.runSettingsAction{home.app.reminders.updateTimetable{it?.copy(periods=next)}}}
    if(remove)AlertDialog({remove=false},title={Text("删掉整张课表？")},text={Text("自己加的安排不受影响。",fontSize=16.sp)},confirmButton={TextButton({remove=false;store("课表删掉了"){null}},Modifier.testTag("timetable-remove-yes")){Text("删掉",color=MaterialTheme.colorScheme.error)}},
        dismissButton={TextButton({remove=false}){Text("取消")}})
}
@Composable private fun Choice(title:String,note:String,tag:String,onClick:()->Unit) {
    val sky=LocalSky.current
    Row(Modifier.fillMaxWidth().clickable(role=Role.Button,onClick=onClick).heightIn(min=60.dp).padding(horizontal=16.dp,vertical=10.dp).testTag(tag),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)){Text(title,fontSize=16.sp,lineHeight=24.sp);Text(note,fontSize=13.sp,lineHeight=19.sp,color=sky.card.soft)};LineIcon(Icons.NEXT,sky.card.soft,size=16.dp)}
}
@Composable private fun CourseRow(course:Course,onRemove:()->Unit) {
    val sky=LocalSky.current
    Row(Modifier.fillMaxWidth().padding(start=16.dp,end=4.dp,top=8.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {Text(course.name,fontSize=16.sp,lineHeight=24.sp,fontWeight=FontWeight.Medium)
            Text(listOfNotNull("${DayNames[course.weekday-1]} ${LocalTime.parse(course.start).format(Clock)} 到 ${LocalTime.parse(course.end).format(Clock)}",course.place,course.teacher).joinToString("，"),fontSize=14.sp,lineHeight=20.sp,color=sky.card.soft)
            Text(Lessons.weeksText(course.weeks),fontSize=14.sp,lineHeight=20.sp,color=sky.card.soft)}
        QuietButton("去掉",onRemove,Modifier.semantics{contentDescription="去掉${course.name}"},filled=false,color=sky.card.link)
    }
}
@Composable private fun PeriodsDialog(old:Periods,onClose:()->Unit,onSave:(Periods)->Unit) {
    val context=LocalContext.current;var next by remember{mutableStateOf(old)}
    val fine=next.starts.zipWithNext().all{(a,b)->LocalTime.parse(a).plusMinutes(next.minutes.toLong())<=LocalTime.parse(b)}
    AlertDialog(onClose,title={Text("每节课几点")},text={Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){Text("一节课",fontSize=15.sp);listOf(40,45,50).forEach{minutes->FilterChip(next.minutes==minutes,{next=next.copy(minutes=minutes)},{Text("$minutes 分钟")})}}
        next.starts.forEachIndexed{index,start->Row(Modifier.fillMaxWidth().heightIn(min=46.dp),verticalAlignment=Alignment.CenterVertically){Text("第 ${index+1} 节",Modifier.weight(1f),fontSize=16.sp)
            val time=LocalTime.parse(start);TextButton({TimePickerDialog(context,{_,h,m->next=next.copy(starts=next.starts.toMutableList().also{it[index]=LocalTime.of(h,m).toString()})},time.hour,time.minute,true).show()}){Text("${time.format(Clock)} 开始",fontSize=16.sp)}}}
        if(!fine)Text("有几节课的时间叠在一起了",color=MaterialTheme.colorScheme.error,fontSize=14.sp)
    }},confirmButton={TextButton({onSave(next)},enabled=fine){Text("保存")}},dismissButton={TextButton(onClose){Text("取消")}})
}
/** A single lesson has no page of its own: it can be skipped, or the whole table opened. */
@Composable internal fun LessonDialog(home:HomeController,id:String,now:ZonedDateTime) {
    val saved by home.app.reminders.settingsState.collectAsStateWithLifecycle();val close={home.nav.lesson=null}
    val lesson=remember(id,saved.timetable){Lessons.all(saved.timetable,now.zone).firstOrNull{it.id==id}}
    if(lesson==null){LaunchedEffect(id,saved.loaded){if(saved.loaded)close()};return}
    AlertDialog(close,title={Text(lesson.course.name)},text={Text(listOfNotNull(nearDayText(lesson.start.toLocalDate(),now.toLocalDate())+" "+lesson.start.format(Clock)+" 到 "+lesson.end.format(Clock),lesson.course.place,lesson.course.teacher,Lessons.weeksText(lesson.course.weeks)).joinToString("\n"),fontSize=16.sp,lineHeight=26.sp)},
        confirmButton={if(lesson.end>now)TextButton({close();home.app.runSettingsAction{home.app.reminders.updateTimetable{it?.copy(skipped=it.skipped+id)};withContext(Dispatchers.Main){home.notice=Notice("这次不上，已去掉","撤销"){
            home.app.runSettingsAction{home.app.reminders.updateTimetable{it?.copy(skipped=it.skipped-id)}}}}}},Modifier.testTag("lesson-skip")){Text("这次不上")}},
        dismissButton={TextButton({close();home.nav.openPage(HomeNav.TIMETABLE)}){Text("看课表")}},modifier=Modifier.testTag("lesson-dialog"))
}
