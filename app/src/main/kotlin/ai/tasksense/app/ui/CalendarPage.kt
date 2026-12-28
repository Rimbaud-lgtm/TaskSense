package ai.tasksense.app.ui

import ai.tasksense.app.calendar.*
import ai.tasksense.app.fusion.UnifiedEntityView
import ai.tasksense.app.manual.EventEditorActivity
import ai.tasksense.app.recognition.CandidateView
import ai.tasksense.core.calendar.*
import ai.tasksense.core.recognition.EntityType
import android.content.Intent
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import java.time.*
import java.time.temporal.ChronoUnit

private const val MIDDLE=1200
private val DayNames=listOf("一","二","三","四","五","六","日")
private val CellHeight=58.dp
private val HourHeight=48.dp

/** Month and week only. Choosing a day or a view changes the screen at once; the choice is stored afterwards. */
@Composable fun CalendarScreen(home:HomeController,views:List<UnifiedEntityView>,waiting:List<CandidateView>,now:ZonedDateTime,lessons:List<Lesson>) {
    val sky=LocalSky.current;val app=home.app;val context=LocalContext.current;val scope=rememberCoroutineScope()
    val today=now.toLocalDate();val zone=now.zone
    val anchor=rememberSaveable{today.toEpochDay()}.let(LocalDate::ofEpochDay)
    var selectedDay by rememberSaveable{mutableLongStateOf(today.toEpochDay())};val selected=LocalDate.ofEpochDay(selectedDay)
    var week by rememberSaveable{mutableStateOf(app.reminders.settingsState.value.view.calendarMode=="周")}
    // Following "today" across midnight, unless another day was picked.
    val previousToday=remember{longArrayOf(today.toEpochDay())}
    LaunchedEffect(today){if(selectedDay==previousToday[0])selectedDay=today.toEpochDay();previousToday[0]=today.toEpochDay()}
    val entries=remember(views,waiting,zone,now,lessons){views.mapNotNull{CalendarProjection.entry(it.entity,zone,now.toInstant())}.filter{it.type!=EntityType.ORDER&&it.status!="CANCELLED"}+
        waiting.mapNotNull{CalendarProjection.candidate(it.result,zone)}+
        lessons.map{CalendarEntry(it.id,it.course.name,EntityType.MEETING,it.start.toLocalDate(),it.start.toLocalTime(),zone.id,ai.tasksense.core.recognition.TimePrecision.EXACT,endTime=it.end.toLocalTime())}}
    val byDay=remember(entries){buildMap<LocalDate,MutableList<CalendarEntry>>{entries.forEach{entry->entry.date?.let{start->
        val last=minOf(entry.endDate?:start,start.plusDays(60));var day=start
        while(day<=last){getOrPut(day){mutableListOf()}+=entry;day=day.plusDays(1)}
    }}}}
    val agenda=remember(byDay,selected){CalendarProjection.agenda(byDay[selected].orEmpty(),selected)}
    val months=rememberPagerState(MIDDLE){MIDDLE*2};val weeks=rememberPagerState(MIDDLE){MIDDLE*2}
    val firstMonth=YearMonth.from(anchor);val firstWeek=CalendarProjection.weekDays(anchor).first()
    fun monthAt(page:Int)=firstMonth.plusMonths((page-MIDDLE).toLong())
    fun weekAt(page:Int)=firstWeek.plusWeeks((page-MIDDLE).toLong())
    fun pageOfMonth(date:LocalDate)=MIDDLE+ChronoUnit.MONTHS.between(firstMonth,YearMonth.from(date)).toInt()
    fun pageOfWeek(date:LocalDate)=MIDDLE+ChronoUnit.WEEKS.between(firstWeek,CalendarProjection.weekDays(date).first()).toInt()
    val month=if(week)YearMonth.from(weekAt(weeks.currentPage).plusDays(3))else monthAt(months.currentPage)
    fun pick(date:LocalDate){selectedDay=date.toEpochDay()}
    fun open(entry:CalendarEntry,spot:CardSpot){if(entry.pending)home.nav.openCandidate(entry.id)else home.nav.openDetail(entry.id,spot.rect)}
    LazyColumn(Modifier.fillMaxSize().testTag("calendar-screen"),contentPadding=PaddingValues(start=20.dp,end=20.dp,top=topSpace()+16.dp,bottom=barSpace()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        item(key="head"){Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text((if(month.year==today.year)""else "${month.year}年")+"${month.monthValue}月",fontSize=30.sp,lineHeight=38.sp,fontWeight=FontWeight.Bold,color=sky.bare.text,
                maxLines=1,modifier=Modifier.weight(1f).semantics{heading()}.testTag("calendar-title"))
            val away=selected!=today||month!=YearMonth.from(today)
            if(away)QuietButton("今天",{pick(today);scope.launch{if(week)weeks.animateScrollToPage(pageOfWeek(today))else months.animateScrollToPage(pageOfMonth(today))}},
                Modifier.padding(end=8.dp).testTag("calendar-today"),filled=false,color=sky.bare.link)
            ModeSwitch(week){value->if(value!=week){
                scope.launch{if(value)weeks.scrollToPage(pageOfWeek(selected))else months.scrollToPage(pageOfMonth(selected))}
                week=value;app.runSettingsAction{app.reminders.updateViewPreferences{it.copy(calendarMode=if(value)"周"else "月")}}
            }}
        }}
        item(key="grid"){Column(Modifier.padding(top=4.dp)) {
            if(!week) {
                Row(Modifier.fillMaxWidth()){DayNames.forEach{Text(it,Modifier.weight(1f),fontSize=13.sp,color=sky.bare.soft,textAlign=TextAlign.Center)}}
                val rows=CalendarProjection.monthDays(monthAt(months.currentPage)).size/7
                val height by animateDpAsState(CellHeight*rows,tween(260,easing=Glide),label="month height")
                HorizontalPager(months,Modifier.fillMaxWidth().height(height).padding(top=4.dp).clipToBounds().testTag("month-pager"),beyondViewportPageCount=1,verticalAlignment=Alignment.Top,key={it}) {page->
                    MonthPage(monthAt(page),selected,today,byDay,::pick)}
            } else HorizontalPager(weeks,Modifier.fillMaxWidth().testTag("week-pager"),verticalAlignment=Alignment.Top,key={it}) {page->WeekPage(weekAt(page),selected,now,byDay,::pick,::open)}
        }}
        item(key="day"){Row(Modifier.fillMaxWidth().padding(top=10.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(dayText(selected,today),Modifier.weight(1f).semantics{heading()},fontSize=17.sp,fontWeight=FontWeight.Bold,color=sky.bare.text)
            QuietButton("加一件",{context.startActivity(Intent(context,EventEditorActivity::class.java).putExtra("date",selected.toString()))},Modifier.testTag("calendar-day-add"),filled=false,color=sky.bare.link)
        }}
        if(agenda.isEmpty())item(key="none"){Text("这一天没有安排",fontSize=15.sp,color=sky.bare.soft)}
        else items(agenda,key={(if(it.pending)"p-"else "e-")+it.id}){entry->AgendaRow(entry,selected){spot->open(entry,spot)}}
    }
}
@Composable private fun ModeSwitch(week:Boolean,onChange:(Boolean)->Unit) {
    val sky=LocalSky.current;val spot=animateFloatAsState(if(week)1f else 0f,tween(320,easing=Glide),label="mode")
    Row(Modifier.width(118.dp).height(46.dp).clip(RoundedCornerShape(23.dp)).background(sky.pillFill).padding(3.dp).drawBehind{
        drawRoundRect(sky.activeFill,Offset(size.width/2*spot.value,0f),androidx.compose.ui.geometry.Size(size.width/2,size.height),androidx.compose.ui.geometry.CornerRadius(size.height/2))}) {
        listOf("月" to false,"周" to true).forEach{(label,value)->
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(20.dp)).selectable(week==value,role=Role.Tab){onChange(value)}.testTag("calendar-$label"),contentAlignment=Alignment.Center){
                Text(label,fontSize=15.sp,fontWeight=if(week==value)FontWeight.Bold else FontWeight.Medium,color=sky.pill.text)}}
    }
}
/** Lunar text is worked out off the main thread the first time a month or week is shown. */
@Composable private fun rememberLunar(days:List<LocalDate>):Map<LocalDate,String> {
    val ready=remember(days){days.mapNotNull{day->cachedLunar(day)?.let{day to it}}.toMap()}
    if(ready.size==days.size)return ready
    val filled by produceState(ready,days){value=withContext(Dispatchers.Default){days.associateWith(::lunarDay)}}
    return filled
}
@Composable private fun MonthPage(month:YearMonth,selected:LocalDate,today:LocalDate,byDay:Map<LocalDate,List<CalendarEntry>>,onPick:(LocalDate)->Unit) {
    val days=remember(month){CalendarProjection.monthDays(month)};val lunar=rememberLunar(days)
    Column(Modifier.fillMaxWidth()){days.chunked(7).forEach{row->Row(Modifier.fillMaxWidth().height(CellHeight)){row.forEach{date->
        if(YearMonth.from(date)!=month)Spacer(Modifier.weight(1f)) else DayCell(date,lunar[date].orEmpty(),date==selected,date==today,byDay[date].orEmpty().size,Modifier.weight(1f).fillMaxHeight(),onPick)
    }}}}
}
@Composable private fun DayCell(date:LocalDate,lunar:String,chosen:Boolean,today:Boolean,count:Int,modifier:Modifier,onPick:(LocalDate)->Unit) {
    val sky=LocalSky.current;val ink=if(chosen)Color.White else if(today)sky.bare.link else sky.bare.text
    Column(modifier.padding(horizontal=1.dp,vertical=1.dp).clip(RoundedCornerShape(18.dp)).background(if(chosen)sky.next else Color.Transparent).selectable(chosen,role=Role.Button){onPick(date)}
        .semantics(mergeDescendants=true){contentDescription="${date.monthValue}月${date.dayOfMonth}日"+(if(count>0)"，$count 件安排"else "")}.testTag("date-$date"),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
        Text("${date.dayOfMonth}",fontSize=19.sp,lineHeight=23.sp,fontWeight=if(chosen||today)FontWeight.Bold else FontWeight.Medium,color=ink,style=Tabular)
        Text(lunar,fontSize=11.sp,lineHeight=14.sp,maxLines=1,color=if(chosen)Color.White else sky.bare.soft)
        Box(Modifier.padding(top=2.dp).size(5.dp).background(if(count==0)Color.Transparent else if(chosen)Color.White else sky.bare.link,CircleShape))
    }
}
@Composable private fun WeekPage(start:LocalDate,selected:LocalDate,now:ZonedDateTime,byDay:Map<LocalDate,List<CalendarEntry>>,onPick:(LocalDate)->Unit,onOpen:(CalendarEntry,CardSpot)->Unit) {
    val sky=LocalSky.current;val days=remember(start){(0L..6L).map(start::plusDays)};val lunar=rememberLunar(days);val today=now.toLocalDate()
    val hourPx=with(LocalDensity.current){HourHeight.roundToPx()}
    val scroll=rememberScrollState(maxOf(0,minOf(now.hour-1,8))*hourPx)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start=34.dp)){days.forEachIndexed{index,date->Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally){
            Text(DayNames[index],fontSize=13.sp,color=sky.bare.soft)
            DayCell(date,lunar[date].orEmpty(),date==selected,date==today,0,Modifier.fillMaxWidth().height(52.dp),onPick)
        }}}
        val allDay=days.flatMap{byDay[it].orEmpty()}.filter{it.time==null}.distinctBy{it.id}
        if(allDay.isNotEmpty())Text("不限时间："+allDay.joinToString("、"){it.title},fontSize=13.sp,color=sky.bare.soft,maxLines=2,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(start=34.dp,top=6.dp))
        Row(Modifier.fillMaxWidth().padding(top=8.dp).height(400.dp).clip(CardShape).background(sky.cardFill).verticalScroll(scroll).testTag("week-time-grid")) {
            Column(Modifier.width(34.dp)){repeat(24){hour->Text("$hour",Modifier.fillMaxWidth().height(HourHeight).padding(top=2.dp),fontSize=12.sp,color=sky.card.soft,textAlign=TextAlign.Center,style=Tabular)}}
            // One drawing pass for all lines instead of 168 bordered boxes.
            Row(Modifier.weight(1f).height(HourHeight*24).drawBehind{
                val line=sky.card.soft.copy(alpha=.16f);val step=HourHeight.toPx()
                for(i in 1..23)drawLine(line,Offset(0f,i*step),Offset(size.width,i*step),1f)
                for(i in 0..6)drawLine(line,Offset(size.width/7*i,0f),Offset(size.width/7*i,size.height),1f)
                val index=days.indexOf(today);if(index>=0){val y=(now.hour+now.minute/60f)*step;drawLine(sky.card.now,Offset(size.width/7*index,y),Offset(size.width/7*(index+1),y),2.dp.toPx())}
            }){days.forEach{date->Box(Modifier.weight(1f).fillMaxHeight()){
                byDay[date].orEmpty().filter{it.time!=null&&it.date==date}.forEach{entry->val spot=remember(entry.id){CardSpot()};val time=entry.time!!
                    val hours=entry.endTime?.takeIf{it>time}?.let{Duration.between(time,it).toMinutes()/60f}?:1f
                    Box(Modifier.fillMaxWidth().offset(y=HourHeight*(time.hour+time.minute/60f)).height(maxOf(HourHeight*hours,22.dp)-2.dp).padding(1.dp).spot(spot).clip(RoundedCornerShape(8.dp))
                        .background(if(entry.pending)sky.activeFill else sky.next).clickable{onOpen(entry,spot)}.padding(3.dp)) {
                        Text(entry.title,fontSize=11.sp,lineHeight=13.sp,maxLines=3,overflow=TextOverflow.Ellipsis,color=if(entry.pending)sky.card.text else Color.White)}
                }
            }}}
        }
    }
}
@Composable private fun AgendaRow(entry:CalendarEntry,date:LocalDate,onOpen:(CardSpot)->Unit) {
    val sky=LocalSky.current;val spot=remember{CardSpot()};val done=entry.status=="COMPLETED"
    Row(Modifier.fillMaxWidth().spot(spot).heightIn(min=56.dp).clip(CardShape).background(sky.cardFill).clickable{onOpen(spot)}.testTag("calendar-event-${entry.id}").padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(if(entry.date==date)entry.time?.format(Clock)?:(if(entry.type==EntityType.TASK)"当天"else "全天")else "继续",Modifier.width(62.dp),fontSize=16.sp,color=sky.card.text,style=Tabular)
        Column(Modifier.weight(1f)) {
            Text(entry.title,fontSize=16.sp,lineHeight=24.sp,fontWeight=FontWeight.Medium,color=if(done)sky.card.soft else sky.card.text,textDecoration=if(done)TextDecoration.LineThrough else null,maxLines=2,overflow=TextOverflow.Ellipsis)
            val note=when{entry.pending->"等你确认";entry.status=="CONFLICT"->"几条消息说法不一样";entry.status=="OVERDUE"&&entry.type==EntityType.TASK->"还没做";else->null}
            if(note!=null)Text(note,fontSize=14.sp,lineHeight=20.sp,color=sky.card.warn)
        }
    }
}
