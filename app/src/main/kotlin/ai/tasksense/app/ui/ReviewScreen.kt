package ai.tasksense.app.ui

import ai.tasksense.app.fusion.*
import ai.tasksense.app.recognition.CandidateView
import ai.tasksense.core.SourceKind
import ai.tasksense.core.calendar.*
import ai.tasksense.core.recognition.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.time.*

@Composable fun ReviewScreen(home:HomeController,waiting:List<CandidateView>,views:List<UnifiedEntityView>,zone:ZoneId,busy:List<Busy>) {
    val sky=LocalSky.current;val names=rememberAppNames()
    val links=remember(views){views.flatMap{view->view.links.filter{it.row.reviewState=="PENDING"&&!it.row.active}.map{it to view}}.groupBy{it.first.row.candidateId}}
    LazyColumn(Modifier.fillMaxSize().testTag("review-list"),contentPadding=PaddingValues(start=20.dp,end=20.dp,top=topSpace()+16.dp,bottom=barSpace()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        item(key="head"){Column{
            Text("待确认",fontSize=30.sp,lineHeight=38.sp,fontWeight=FontWeight.Bold,color=sky.bare.text,modifier=Modifier.semantics{heading()})
            Text(if(waiting.isEmpty())"没有要确认的，认出来的安排会直接加入"else "从通知里找到的安排，确认后才会提醒你",fontSize=14.sp,lineHeight=20.sp,color=sky.bare.soft)
        }}
        items(waiting,key={it.id}){ReviewCard(home,it,links[it.id].orEmpty(),names,zone,busy,Modifier.animateItem())}
    }
}
private fun kindText(result:RecognitionResult):String {
    val type=when(result.event?.type){EntityType.TASK->"任务";EntityType.MEETING->"会议";EntityType.PARCEL->"快递";EntityType.ORDER->"订单";null->"安排"}
    return when(result.event?.intent){EventIntent.UPDATE->"${type}有变化";EventIntent.CANCEL->"${type}可能取消了";EventIntent.COMPLETE->"${type}可能完成了";else->if(type=="安排")"新安排"else "新$type"}
}
@Composable private fun ReviewCard(home:HomeController,view:CandidateView,links:List<Pair<LinkView,UnifiedEntityView>>,names:AppNames,zone:ZoneId,busy:List<Busy>,modifier:Modifier) {
    val sky=LocalSky.current;val result=view.result;val event=result.event;val fusion=home.app.recognition.fusion
    val time=event?.task?.deadline?:event?.meeting?.scheduledTime;val today=LocalDate.now(zone)
    val changing=event?.intent in setOf(EventIntent.UPDATE,EventIntent.CANCEL,EventIntent.COMPLETE)
    fun ignore()=home.change(Notice("已忽略","撤销"){home.change{home.app.recognition.unconfirm(view.id)}}){home.app.recognition.ignore(view.id)}
    SoftCard(modifier.testTag("review-${view.id}"),PaddingValues(start=16.dp,end=16.dp,top=14.dp,bottom=12.dp)) {
        Text(kindText(result),fontSize=14.sp,lineHeight=20.sp,fontWeight=FontWeight.Medium,color=if(changing)sky.card.warn else sky.card.link)
        Text(event?.title?:result.semantic?.objectText?:"一条可能的安排",fontSize=18.sp,lineHeight=26.sp,fontWeight=FontWeight.Bold,color=sky.card.text)
        val at=time?.instant?.atZone(zone)
        val whenLine=when{at!=null->dayText(at.toLocalDate(),today)+" "+at.format(Clock);time?.date!=null->dayText(time.date!!,today)+"，没说几点"
            event?.parcel!=null->listOfNotNull(event.parcel?.pickupLocation,event.parcel?.pickupCode?.let{"取件码 $it"}).joinToString("，").ifEmpty{null};else->"没说时间"}
        if(whenLine!=null)Text(whenLine,fontSize=16.sp,lineHeight=24.sp,color=sky.card.text)
        // A changed event is compared with everything except the event it changes.
        val mine=event?.takeIf{it.intent in setOf(EventIntent.CREATE,EventIntent.UPDATE)}?.let{Conflicts.span(it,view.id)}
        val clash=mine?.let{Conflicts.of(it,busy,links.map{link->link.second.entity.id}.toSet()+view.id)}.orEmpty()
        clash.take(2).forEach{Text(it.text,fontSize=15.sp,lineHeight=22.sp,fontWeight=FontWeight.Bold,color=sky.card.warn,modifier=Modifier.testTag("review-clash-${view.id}"))}
        val free=mine?.takeIf{!changing&&links.isEmpty()&&clash.any{it.certain}&&ReviewPolicy.canCreateEntity(result)}?.let{Conflicts.nextFree(it,busy,zone)}
        val from=if(result.sourceKind==SourceKind.USER_INPUT)"你贴的文字"else names.of(result.sourcePackage)
        Text(from+(quote(result)?.let{"：“$it”"}?:""),fontSize=14.sp,lineHeight=20.sp,color=sky.card.soft,modifier=Modifier.padding(top=4.dp))
        if(changing&&links.isEmpty()&&result.semantic==null)Text("没找到它说的是哪件事，可以忽略，或者自己去改。",fontSize=14.sp,lineHeight=20.sp,color=sky.card.warn,modifier=Modifier.padding(top=4.dp))
        links.take(3).forEach{(link,target)->
            PrimaryButton(when(event?.intent){EventIntent.UPDATE->"更新“${target.entity.event.title.take(14)}”";EventIntent.CANCEL->"取消“${target.entity.event.title.take(14)}”"
                EventIntent.COMPLETE->"“${target.entity.event.title.take(14)}”做完了";else->"和“${target.entity.event.title.take(14)}”是一件事"},
                {home.change(Notice("好了","撤销"){home.undo(target.entity.id)}){fusion.approveLink(link.row.id)}},Modifier.fillMaxWidth().padding(top=10.dp).testTag("review-link-${link.row.id}"))
        }
        if(free!=null&&event!=null)QuietButton("改到 ${free.format(Clock)} 再加入",{home.change(Notice("已加入，时间是 ${free.format(Clock)}")){
            home.app.recognition.correct(view.id,result.copy(event=event.copy(meeting=event.meeting?.copy(scheduledTime=Postpone.exact(free)))));home.app.recognition.confirm(view.id)
        }},Modifier.fillMaxWidth().padding(top=10.dp).testTag("review-free-${view.id}"))
        Row(Modifier.fillMaxWidth().padding(top=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            val edit={home.nav.openCandidate(view.id,"edit")};val look={home.nav.openCandidate(view.id)}
            when {
                result.semantic!=null->PrimaryButton("看看",look,Modifier.weight(1f).testTag("review-open-${view.id}"))
                changing->Unit
                ReviewPolicy.canCreateEntity(result)&&links.isNotEmpty()->QuietButton("当成新的加入",{home.change(Notice("已加入")){fusion.createSeparate(view.id)}},Modifier.weight(1f).testTag("review-add-${view.id}"))
                ReviewPolicy.canCreateEntity(result)&&time?.instant==null&&event?.type in setOf(EntityType.TASK,EntityType.MEETING)->{
                    PrimaryButton("补上时间",edit,Modifier.weight(1f).testTag("review-edit-${view.id}"));QuietButton("直接加入",{home.change(Notice("已加入")){home.app.recognition.confirm(view.id)}},Modifier.testTag("review-add-${view.id}"))}
                ReviewPolicy.canCreateEntity(result)->{
                    PrimaryButton("加入",{home.change(Notice("已加入")){home.app.recognition.confirm(view.id)}},Modifier.weight(1f).testTag("review-add-${view.id}"))
                    if(event?.type in setOf(EntityType.TASK,EntityType.MEETING))QuietButton("修改",edit,Modifier.testTag("review-edit-${view.id}"))}
                else->QuietButton("看看",look,Modifier.weight(1f))
            }
            QuietButton("忽略",::ignore,Modifier.testTag("review-ignore-${view.id}"),filled=false,color=sky.card.soft)
        }
    }
}
