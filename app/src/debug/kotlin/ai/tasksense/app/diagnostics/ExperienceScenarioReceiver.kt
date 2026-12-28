package ai.tasksense.app.diagnostics

import android.content.*
import ai.tasksense.app.TaskSenseApp
import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import kotlinx.coroutines.*
import java.time.*

/** A single DUMP-protected, predefined and clearly simulated experience scenario. Never reads WeChat. */
class ExperienceScenarioReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        if(intent.action !in setOf("ai.tasksense.EXPERIENCE_TIP_ONCE","ai.tasksense.EXPERIENCE_TIP_CLEANUP"))return
        val pending=goAsync();val app=context.applicationContext as TaskSenseApp
        app.runReminderAction{
            try{withTimeout(12000){
                awaitReminderReady()
                if(intent.action=="ai.tasksense.EXPERIENCE_TIP_CLEANUP"){
                    val ids=database.events().candidateIdsForSource(SourceKind.DEBUG_FIXTURE.name,"fixture.island.fix")
                    ids.forEach{recognition.ignore(it)};reminders.reconcile();return@withTimeout
                }
                val now=Instant.now();val zone=ZoneId.systemDefault();val date=now.atZone(zone).toLocalDate()
                val cases=listOf("delivery13" to ("今天13点前要看见你的科研汇报" to date.atTime(10,0).atZone(zone).toInstant()),
                    "delivery5" to ("请于5分钟后提交研究生开题报告电子版和导师签字确认页。" to now))
                ScenarioState.results=cases.map{(id,pair)->
                    val (body,anchor)=pair
                    val result=RuleBasedExtractor().recognize(AnalysisInput(id,id,"fixture.island.fix",SourceKind.DEBUG_FIXTURE,anchor,now,zone.id,body))
                    val expected=if(id=="delivery13")date.atTime(13,0).atZone(zone).toInstant()else anchor.plusSeconds(300)
                    val queued=observations.enqueue(RawNotification("fixture.island.fix","scenario:${now}:$id",anchor,now,zone.id,text=body,
                        kind=SourceKind.DEBUG_FIXTURE,fixtureLabel="定向模拟 · $id",messageContext=MessageContext()))
                    mapOf("case" to id,"source_mode" to "APP_SIMULATED_NOT_WECHAT","classification" to result.classification.name,
                        "deadline_correct" to (result.event?.task?.deadline?.instant==expected),"queued" to queued)
                }
            }}finally{pending.finish()}
        }
    }
}
object ScenarioState { @Volatile var results:List<Map<String,Any>> = emptyList() }
