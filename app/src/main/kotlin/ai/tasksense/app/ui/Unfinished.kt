package ai.tasksense.app.ui

import ai.tasksense.app.fusion.UnifiedEntityView
import ai.tasksense.core.calendar.*
import ai.tasksense.core.recognition.*
import android.app.DatePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.time.*

private fun HomeController.move(item:DayItem,to:TemporalField,label:String)=
    change(Notice("放到${label}了","撤销"){undo(item.id)},"没改成，请打开这件事再改"){app.recognition.fusion.editTime(item.id,to,moveEnd=true)}
fun HomeController.drop(id:String)=change(Notice("不做了","撤销"){undo(id)}){app.recognition.fusion.drop(id)}
private fun onDay(item:DayItem,date:LocalDate,zone:ZoneId)=item.start?.let{Postpone.exact(date.atTime(it.toLocalTime()).atZone(zone))}?:Postpone.onDate(null,date,zone)

/** An open task with the few things people really do about it: do it now, tonight, tomorrow, another day, or let it go. */
@OptIn(ExperimentalLayoutApi::class)
@Composable fun UnfinishedCard(home:HomeController,item:DayItem,now:ZonedDateTime,letGo:Boolean=false) {
    val sky=LocalSky.current;val context=LocalContext.current;val spot=remember{CardSpot()};val today=now.toLocalDate()
    val date=item.start?.toLocalDate()?:item.date;val ahead=item.start?.let{it>now}==true
    val note=when{date==null->"没定日子";ahead->"今天 ${item.start!!.format(Clock)} 截止";item.start!=null->nearDayText(date,today).substringBefore(" ")+" ${item.start!!.format(Clock)} 到的点，还没做";else->nearDayText(date,today).substringBefore(" ")+"要做的，还没做"}
    SoftCard(Modifier.spot(spot).testTag("open-${item.id}"),PaddingValues(start=4.dp,end=12.dp,top=4.dp,bottom=12.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            DoneCircle(false,sky.card.soft,item.title){home.finish(item.id)}
            Column(Modifier.weight(1f).clip(CardShape).clickable(onClickLabel="看详情"){home.nav.openDetail(item.id,spot.rect)}.padding(vertical=6.dp)) {
                Text(item.title,fontSize=16.sp,lineHeight=24.sp,fontWeight=FontWeight.Medium,color=sky.card.text)
                Text(note,fontSize=14.sp,lineHeight=20.sp,color=if(ahead)sky.card.soft else sky.card.warn)
            }
            if(letGo)QuietButton("不做了",{home.drop(item.id)},Modifier.testTag("drop-${item.id}"),filled=false,color=sky.card.soft)
            else QuietButton("详情",{home.nav.openDetail(item.id,spot.rect)},filled=false,color=sky.card.link)
        }
        FlowRow(Modifier.padding(start=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            if(!ahead)Postpone.tonight(now)?.let{at->QuietButton("今晚 ${at.format(Clock)}",{home.move(item,Postpone.exact(at),"今晚")},Modifier.testTag("tonight-${item.id}"))}
            QuietButton("明天",{home.move(item,onDay(item,today.plusDays(1),now.zone),"明天")},Modifier.testTag("tomorrow-${item.id}"))
            QuietButton("选日子",{DatePickerDialog(context,{_,y,m,d->val day=LocalDate.of(y,m+1,d);home.move(item,onDay(item,day,now.zone),dayText(day,today))},today.year,today.monthValue-1,today.dayOfMonth)
                .apply{datePicker.minDate=today.atStartOfDay(now.zone).toInstant().toEpochMilli()}.show()})
        }
    }
}
/** Opened from the evening notice, or from 今天 after 20:00. */
@Composable internal fun WrapPage(home:HomeController,views:List<UnifiedEntityView>,now:ZonedDateTime) {
    val sky=LocalSky.current;val done=home.finished.keys.toSet()
    val day=remember(views,now,done){DayTimeline.build(views.map{it.entity},now,done)}
    val finished=day.past.count{it.status==DayStatus.DONE};val open=day.unfinished
    LazyColumn(Modifier.fillMaxSize().testTag("wrap-list"),contentPadding=PaddingValues(top=8.dp,bottom=barSpace()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        item(key="head"){Column(Modifier.padding(bottom=6.dp)) {
            Text(if(finished>0)"今天做完 $finished 件"else "今天辛苦了",fontSize=24.sp,lineHeight=32.sp,fontWeight=FontWeight.Bold,color=sky.bare.text)
            Text(if(open.isEmpty())"没有落下的事，可以休息了"else "还有 ${open.size} 件没做，挪个时间就好",fontSize=16.sp,lineHeight=24.sp,color=sky.bare.soft,modifier=Modifier.testTag("wrap-count"))
        }}
        items(open,key={it.id}){Box(Modifier.animateItem()){UnfinishedCard(home,it,now,letGo=true)}}
        item(key="tomorrow"){Text("明天先看一眼",fontSize=17.sp,fontWeight=FontWeight.Bold,color=sky.bare.text,modifier=Modifier.padding(top=14.dp).semantics{heading()})}
        if(day.nextDay.isEmpty())item(key="free"){Text("明天还没有定好时间的事",fontSize=15.sp,color=sky.bare.soft)}
        else items(day.nextDay,key={"next-"+it.id}){TimeRow(it.start!!.format(Clock),Modifier.animateItem()){EventCard(home,it)}}
    }
}
