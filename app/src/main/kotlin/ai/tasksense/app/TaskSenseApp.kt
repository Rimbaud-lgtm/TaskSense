package ai.tasksense.app

import android.app.Application
import ai.tasksense.app.data.ObservationRepository
import ai.tasksense.app.data.SettingsStore
import ai.tasksense.app.fixture.DiagnosticFixtures
import ai.tasksense.app.diagnostics.PermissionDiagnostics
import ai.tasksense.app.recognition.*
import ai.tasksense.app.reminder.*
import ai.tasksense.app.island.LiveIsland
import ai.tasksense.app.phonecalendar.PhoneCalendar
import ai.tasksense.app.widget.Widgets
import ai.tasksense.core.*
import ai.tasksense.core.calendar.Conflicts
import ai.tasksense.core.calendar.Lessons
import ai.tasksense.core.reminder.*
import androidx.room.Room
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import ai.tasksense.core.recognition.*
import java.time.Instant

class TaskSenseApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val reminderReady=CompletableDeferred<Unit>()
    @Volatile private var activityVisible=false
    private val protector=CachingPayloadProtector(KeystorePayloadProtector())
    val database: EventDatabase by lazy { Room.databaseBuilder(this, EventDatabase::class.java, "recognition.db")
        .addMigrations(EventMigrations.FROM_1_TO_2,EventMigrations.FROM_2_TO_3).build() }
    val recognition: RecognitionRepository by lazy { RecognitionRepository(database, protector, appScope, followUps) }
    val followUps by lazy { OnnxFollowUpReader(this) }
    val reminderScheduler:AndroidReminderScheduler by lazy {AndroidReminderScheduler(this){plan,audible->live.ring(plan,audible)}}
    val reminders:ReminderRepository by lazy {ReminderRepository(database,protector,recognition,reminderScheduler,appScope)}
    val briefs:DayBriefs by lazy{DayBriefs(this)}
    val live:LiveIsland by lazy{LiveIsland(this)}
    val widgets:Widgets by lazy{Widgets(this)}
    val phoneCalendar:PhoneCalendar by lazy{PhoneCalendar(this)}
    val tips=TipDiagnostics()
    /** Everything outside the app that shows events: island, home screen widgets, the phone's calendar and the daily notices. */
    suspend fun surfaces(){briefs.refresh();live.refresh();widgets.update();phoneCalendar.sync()}
    val semanticBackend by lazy{OnnxSemanticBackend(this).also{backend->InferenceBudget.releaseSemantic={backend.close();followUps.close()}}}
    private val coordinator: LocalRecognitionCoordinator by lazy { LocalRecognitionCoordinator(recognition, { settings.state.value.localTextConsent },EverydayExtractor(),
        autoSettings={reminders.autoSettingsSnapshot().let{it.copy(direct=it.direct?:true)}},semantic=SemanticIntentEngine(BoundedSemanticBackend(semanticBackend)),semanticSettings={reminders.semanticSettings()},terms={reminders.domainTerms()}) }
    val observations: ObservationRepository by lazy {
        ObservationRepository(packageName, DiagnosticFixtures.enabled, appScope,
            permissionCheck = { PermissionDiagnostics.snapshot(this).notificationAccess },
            recognitionSink = { raw, observation, allowed -> coordinator.accept(raw, observation, allowed) })
    }
    val settings: SettingsStore by lazy { SettingsStore(this, observations, appScope,
        onConsentRevoked = { appScope.launch { recognition.removeRealPending() } }) }
    val listenerRecovery by lazy{ai.tasksense.app.notification.ListenerRecovery(this)}
    override fun onCreate() {
        super.onCreate()
        observations.setNotificationAccess(PermissionDiagnostics.snapshot(this).notificationAccess)
        settings
        val startupAt=System.currentTimeMillis()
        appScope.launch(Dispatchers.IO){ai.tasksense.app.imageimport.ImageImportRepository(this@TaskSenseApp).cleanAbandoned(startupAt)}
        appScope.launch {
            settings.state.filter{it.loaded}.map{it.effectivePolicy.enabled}.distinctUntilChanged().collect{enabled->
                listenerRecovery.maintain(enabled);listenerRecovery.request()
            }
        }
        appScope.launch {
            try {
                val ready = settings.state.first { it.loaded }
                if(!ready.storageError) { recognition.fusion.bootstrap(); recognition.expire(ready.retentionDays) }
                reminders.settingsState.first{it.loaded}
                reminders.reconcile(restore=true)
                reminderReady.complete(Unit)
                ReminderRecoveryWorker.maintain(this@TaskSenseApp)
                startReminderObservers()
            }catch(e:CancellationException){throw e}catch(e:Exception){reminderReady.completeExceptionally(e)}
        }
    }
    suspend fun awaitReminderReady()=reminderReady.await()
    @Deprecated("Android memory callback") override fun onTrimMemory(level:Int){super.onTrimMemory(level)
        if(level>=TRIM_MEMORY_RUNNING_LOW)appScope.launch(Dispatchers.IO){semanticBackend.close();followUps.close()}}
    fun runReminderAction(block:suspend TaskSenseApp.()->Unit)=appScope.launch(Dispatchers.IO){
        try {block(this@TaskSenseApp)}catch(e:CancellationException){throw e}catch(_:Exception){/* No third-party data in logs. UI retains repository errors. */}
    }
    fun runSettingsAction(block:suspend ()->Unit)=appScope.launch(Dispatchers.IO){
        try{awaitReminderReady();block()}catch(e:CancellationException){throw e}catch(_:Exception){reminders.reportSettingsFailure()}
    }
    fun setActivityVisible(value:Boolean){activityVisible=value}
    suspend fun analyzeUserText(text:String,anchor:Instant,source:String,context:MessageContext,key:String):String? {
        require(source in setOf("local.input","local.share"));require(text.length in 1..4096)
        val raw=RawNotification(source,key,anchor,Instant.now(),java.time.ZoneId.systemDefault().id,text=text,kind=SourceKind.USER_INPUT,messageContext=context)
        val outcome=NotificationNormalizer(packageName).normalize(raw,CapturePolicy())
        if(outcome !is NormalizationResult.Accepted)return null
        coordinator.accept(raw,outcome.observation){true}
        return outcome.observation.observationId
    }
    suspend fun mutateEvent(block:suspend ()->Unit){awaitReminderReady();block();reminders.reconcile();reminders.deliverDue()}
    fun refreshReminderPermissions(){runReminderAction{awaitReminderReady();reminders.reconcile(restore=true);reminders.deliverDue();surfaces()}}
    private val noticeKeys=java.util.concurrent.ConcurrentHashMap<String,String>()
    suspend fun publishImportant(item:ImportantItem,content:CandidateNoticeContent?=null){
        if(!reminders.importantTips.value)return
        tips.update{it.copy(dispatched=it.dispatched+1)}
        val posted=reminderScheduler.importantNotice(item,content)
        tips.update{if(posted)it.copy(posted=it.posted+1)else it.copy(refused=it.refused+1)}
    }
    private fun busy(entities:List<ai.tasksense.core.fusion.CanonicalEntity>)=Conflicts.busy(entities)+
        Lessons.all(reminders.settingsState.value.timetable,java.time.ZoneId.systemDefault()).map{it.busy()}
    private val clockText=java.time.format.DateTimeFormatter.ofPattern("H:mm")
    private fun moment(time:TemporalField?,zone:java.time.ZoneId=java.time.ZoneId.systemDefault()):String? {
        val at=time?.instant?.atZone(zone);val date=at?.toLocalDate()?:time?.date?:return null
        return ai.tasksense.app.ui.nearDayText(date,java.time.LocalDate.now(zone))+(at?.let{" "+it.format(clockText)}?:"，没说几点")
    }
    /** Says what a message changed, with a button to take it back. */
    internal suspend fun directNotice(change:DirectChange) {
        val row=database.events().canonical(change.entityId)?:return;val entity=recognition.fusion.snapshot(row);val event=entity.event
        val from=recognition.candidateView(change.candidateId)?.let{"来自"+ai.tasksense.app.ui.AppNames(this).of(it.result.sourcePackage)}
        val now=moment(event.task?.deadline?:event.meeting?.scheduledTime)
        val content=when(change.kind) {
            DirectKind.ADDED->if(event.parcel!=null)CandidateNoticeContent("${event.title}到了",listOfNotNull(event.parcel?.pickupCode?.let{"取件码 $it"},event.parcel?.pickupLocation,from).joinToString("，"),
                    listOf(NoticeAction("取到了",ReminderActionReceiver.DONE,entity.id),NoticeAction("不要这条",ReminderActionReceiver.DROP,entity.id)))
                else {val clash=Conflicts.span(event,entity.id)?.let{Conflicts.of(it,busy(database.events().allCanonical().map{one->recognition.fusion.snapshot(one)}),setOf(entity.id))}.orEmpty()
                    CandidateNoticeContent("已加入：${event.title}",listOfNotNull(now?:"没说时间",event.meeting?.location,clash.firstOrNull()?.text,from).joinToString("，"),
                        listOf(NoticeAction("不要这条",ReminderActionReceiver.DROP,entity.id),NoticeAction("改时间",AndroidReminderScheduler.EDIT,entity.id)))}
            DirectKind.MOVED->CandidateNoticeContent("${event.title} 改到${now.orEmpty()}了",listOfNotNull(moment(change.time)?.let{"原来是$it"},from).joinToString("，"),
                listOf(NoticeAction("改回去",ReminderActionReceiver.UNDO,entity.id)))
            DirectKind.MAYBE_MOVED->{val next=change.time?:return
                CandidateNoticeContent("${event.title} 是改到${moment(next).orEmpty()}吗",listOfNotNull(now?.let{"现在是$it"},from).joinToString("，"),
                    listOf(NoticeAction("改过去",ReminderActionReceiver.MOVE,entity.id,"${change.candidateId}|${next.date}|${next.time?:""}|${next.timezone}"),
                        NoticeAction("是另一件",ReminderActionReceiver.SEPARATE,change.candidateId),NoticeAction("不用管",ReminderActionReceiver.IGNORE,change.candidateId)))}
            DirectKind.MAYBE_CANCELLED->CandidateNoticeContent("${event.title} 可能取消了",listOfNotNull(now?.let{"原来是$it"},from).joinToString("，"),
                listOf(NoticeAction("取消它",ReminderActionReceiver.DROP,entity.id),NoticeAction("还照常",ReminderActionReceiver.DISMISS,entity.id)))
        }
        publishImportant(ImportantItem("${entity.id}:direct:${change.candidateId}",event.title,entityId=entity.id,detail=content.body),content)
    }
    /** Words and buttons for something found in a message. Null when a change matches no event, or more than one. */
    suspend fun candidateNotice(view:CandidateView):CandidateNoticeContent? {
        val event=view.result.event?:return null;val zone=java.time.ZoneId.systemDefault();val today=java.time.LocalDate.now(zone)
        fun words(time:TemporalField?):String?{val at=time?.instant?.atZone(zone);val date=at?.toLocalDate()?:time?.date?:return null
            return ai.tasksense.app.ui.nearDayText(date,today)+(at?.let{" "+it.format(clockText)}?:"，没说几点")}
        val time=event.task?.deadline?:event.meeting?.scheduledTime;val source=ai.tasksense.app.ui.AppNames(this).of(view.result.sourcePackage)
        val entities=database.events().allCanonical().map{recognition.fusion.snapshot(it)}
        if(event.intent!=EventIntent.CREATE) {
            val link=database.events().candidateLinks(view.id).singleOrNull{!it.active&&it.reviewState=="PENDING"}?:return null
            val target=entities.firstOrNull{it.id==link.entityId}?:return null
            val old=words(target.event.task?.deadline?:target.event.meeting?.scheduledTime)
            val cancel=event.intent==EventIntent.CANCEL;if(!cancel&&time?.instant==null)return null
            val next=time?.instant?.atZone(zone)
            val clash=if(cancel||next==null)emptyList()else Conflicts.span(target.event.copy(meeting=target.event.meeting?.copy(scheduledTime=time),
                schedule=null),target.id)?.let{Conflicts.of(it,busy(entities))}.orEmpty()
            return CandidateNoticeContent("${target.event.title} "+if(cancel)"可能取消了"else "可能改到${words(time)}",
                listOfNotNull(old?.let{"原来是$it"},clash.firstOrNull()?.let{"改后${it.text}"},"来自$source").joinToString("，"),
                listOf(NoticeAction(if(cancel)"取消它"else "改过去",ReminderActionReceiver.APPROVE,link.id),NoticeAction("不改",ReminderActionReceiver.REJECT,link.id,view.id)))
        }
        val clash=Conflicts.span(event,view.id)?.let{Conflicts.of(it,busy(entities))}.orEmpty()
        val possible=database.events().candidateLinks(view.id).any{it.reviewState=="PENDING"}
        val body=listOfNotNull(words(time)?:"没说时间",clash.firstOrNull()?.text,"来自$source").joinToString("，")
        // When it may already be on the list, adding it needs a look first.
        val first=if(time?.instant==null||possible)NoticeAction(if(possible)"看看"else "补上时间",AndroidReminderScheduler.EDIT.takeIf{!possible}?:AndroidReminderScheduler.OPEN,view.id)
            else NoticeAction("加入",ReminderActionReceiver.ACCEPT,view.id)
        return CandidateNoticeContent("${event.title}，要记下吗？",body,listOf(first,NoticeAction("忽略",ReminderActionReceiver.IGNORE,view.id)))
    }
    @OptIn(FlowPreview::class,ExperimentalCoroutinesApi::class) private fun startReminderObservers(){
        appScope.launch(Dispatchers.IO){
            // Prime old pending records silently. Fresh in-process commits retain their one-time event.
            val existing=database.events().observeCandidates().first();val fresh=recognition.freshNoticeIds()
            existing.filter{it.id !in fresh&&it.reviewState=="PENDING"}.forEach{row->
                val result=ResultCodec.decode(protector.decrypt(row.cipherPayload))
                if(recognition.noticeworthy(result)||result.classification in setOf(Classification.TASK,Classification.MEETING))reminders.claimImportantNotice(recognition.noticeFamily(result))
            }
            recognition.candidateNotices.collect{notice->
                tips.update{it.copy(candidateEvents=it.candidateEvents+1)}
                val view=recognition.candidateView(notice.candidateId)?:return@collect
                if(view.state!=ReviewState.PENDING||!reminders.importantTips.value)return@collect
                val result=view.result
                if(result.sourceKind==SourceKind.SYSTEM_NOTIFICATION&&(!settings.state.value.localTextConsent||
                    result.sourcePackage !in settings.state.value.effectivePolicy.allowedPackages||!PermissionDiagnostics.snapshot(this@TaskSenseApp).notificationAccess))return@collect
                val changing=result.event?.intent!=EventIntent.CREATE
                val content=candidateNotice(view)
                // A change that matches no known event is only listed in 待确认.
                if(changing&&content==null)return@collect
                if(!reminders.claimImportantNotice(notice.familyKey)){
                    tips.update{it.copy(suppressedDuplicate=it.suppressedDuplicate+1)};return@collect
                }
                noticeKeys[view.id]=notice.familyKey
                publishImportant(ImportantItem(notice.familyKey,result.event!!.title,candidateId=view.id,simulated=result.sourceKind==SourceKind.DEBUG_FIXTURE,detail=content?.body),content)
            }
        }
        appScope.launch(Dispatchers.IO){database.events().observeCandidates().collect{rows->
            val pending=rows.filter{it.reviewState=="PENDING"}.map{it.id}.toSet()
            noticeKeys.entries.filter{it.key !in pending}.forEach{reminderScheduler.cancelImportant(it.value);noticeKeys.remove(it.key)}
        }}
        appScope.launch(Dispatchers.IO){recognition.direct.collect{change->
            try{directNotice(change);reminders.reconcile();reminders.deliverDue()}catch(e:CancellationException){throw e}catch(_:Exception){/* The event itself is stored; only the notice is missing. */}
        }}
        appScope.launch(Dispatchers.IO){recognition.autoCreated.collect{id->
            tips.update{it.copy(autoEvents=it.autoEvents+1)}
            val row=database.events().canonical(id)?:return@collect
            val entity=recognition.fusion.snapshot(row)
            reminders.reconcile();reminders.noticeAutoCreated(id);reminders.deliverDue()
            publishImportant(ImportantItem("$id:auto:${row.createdAt}",entity.event.title,entityId=id,simulated=entity.members.firstOrNull()?.result?.sourceKind==SourceKind.DEBUG_FIXTURE,
                detail=ReminderText.detail(entity.event,java.time.ZoneId.systemDefault()).ifEmpty{null}))
        }}
        // Alarms do the work; this only covers a phone whose exact alarms were withdrawn while the app is open.
        appScope.launch(Dispatchers.IO){while(isActive){delay(5000)
            if(activityVisible&&database.reminders().all().any{it.status=="SCHEDULED"&&it.fireAt<=System.currentTimeMillis()})reminders.deliverDue()}}
        appScope.launch(Dispatchers.IO){
            combine(database.events().observeEntities(),database.reminders().observeSettings()){_,_->Unit}
                .debounce(100).collect{
                    reminders.reconcile();reminders.deliverDue();surfaces()
                }
        }
        appScope.launch(Dispatchers.IO){
            var previous:String?=null
            combine(database.events().observeCandidates(),database.events().observeLinks(),reminders.config){rows,links,config->
                val ids=(rows.filter{it.reviewState=="PENDING"&&it.classification !in setOf("CHAT","UNKNOWN")}.map{it.id}+
                    links.filter{it.reviewState=="PENDING"}.map{it.candidateId}).distinct().sorted()
                Triple(ids,config.reviewHints,ReminderPolicy.digest(ids.joinToString("|")))
            }.collect{(ids,enabled,key)->
                if(previous!=key+enabled){
                    previous=key+enabled;reminderScheduler.reviewHint(ids.size,enabled)
                }
            }
        }
    }
}
