package ai.tasksense.app.reminder

import ai.tasksense.app.recognition.*
import ai.tasksense.core.reminder.*
import ai.tasksense.core.calendar.Timetable
import androidx.room.withTransaction
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import java.time.*

interface ReminderScheduler {
    fun canNotify():Boolean
    fun schedule(plan:ReminderPlan)
    fun cancel(id:String)
    fun unschedule(id:String)
    fun deliver(plan:ReminderPlan,audible:Boolean):Boolean
    fun update(plan:ReminderPlan)
    fun cancelAll()
}
data class ReminderView(val plan:ReminderPlan,val status:ReminderStatus)
class ReminderRepository(private val db:EventDatabase,private val protector:PayloadProtector,
    private val recognition:RecognitionRepository,private val scheduler:ReminderScheduler,private val scope:CoroutineScope,
    private val clock:()->Instant={Instant.now()},private val zone:()->ZoneId={ZoneId.systemDefault()},
    private val phase5Channels:Boolean=true) {
    private val dao=db.reminders()
    suspend fun semanticSettings():ai.tasksense.core.recognition.SemanticSettings = dao.setting("semantic-settings")?.let{
        decode(it.cipherPayload,ai.tasksense.core.recognition.SemanticSettings::class.java)}?:ai.tasksense.core.recognition.SemanticSettings()
    suspend fun setSemanticSettings(value:ai.tasksense.core.recognition.SemanticSettings)=gate.withLock{
        require(value.mode in setOf("OFF","SHADOW","ASSIST"))
        require(value.allowedActions.orEmpty().all{it in ai.tasksense.core.recognition.SemanticAction.entries.map{a->a.name}})
        require(value.thresholds.orEmpty().values.all{it.isFinite()&&it in 0.9..1.0})
        dao.saveSetting(StoredReminderSetting("semantic-settings",encode(value)))
    }
    suspend fun domainTerms():List<ai.tasksense.core.recognition.DomainTerm> = dao.setting("semantic-terms")?.let{
        decode(it.cipherPayload,Array<ai.tasksense.core.recognition.DomainTerm>::class.java).toList()}?:emptyList()
    suspend fun setDomainTerms(terms:List<ai.tasksense.core.recognition.DomainTerm>)=gate.withLock{
        require(terms.size<=100&&terms.all{it.term.length in 1..40&&it.definition.length<=300&&it.aliases.size<=8&&it.aliases.all{a->a.length in 1..40}&&it.examples.size<=4&&it.examples.all{e->e.length<=120}})
        dao.saveSetting(StoredReminderSetting("semantic-terms",encode(terms)))
    }
    private val gate=recognition.operations
    private val _error=MutableStateFlow<String?>(null)
    val error=_error.asStateFlow()
    private fun <T> encode(value:T)=protector.encrypt(ResultCodec.gson.toJson(value).toByteArray(Charsets.UTF_8))
    private fun <T> decode(bytes:ByteArray,type:Class<T>):T=ResultCodec.gson.fromJson(protector.decrypt(bytes).toString(Charsets.UTF_8),type)
    val reminders:StateFlow<List<ReminderView>> = dao.observe().map{rows->rows.mapNotNull{row->
        runCatching{ReminderView(decode(row.cipherPayload,ReminderPlan::class.java),ReminderStatus.valueOf(row.status))}
            .getOrElse{_error.value="提醒数据无法解密，已停止外部调度";null}
    }}.flowOn(Dispatchers.IO).stateIn(scope,SharingStarted.WhileSubscribed(5_000),emptyList())
    private val _settings=MutableStateFlow(ReminderSettingsState())
    val settingsState=_settings.asStateFlow()
    private val settingError=MutableStateFlow<String?>(null)
    val settingsError=settingError.asStateFlow()
    private val decodedSettings=DecodedPayloadCache {bytes:ByteArray->protector.decrypt(bytes).toString(Charsets.UTF_8)}
    init {scope.launch(Dispatchers.IO){dao.observeSettings().catch{
        settingError.value="设置无法读取，已安全停用，请检查本地存储"
        _settings.value=ReminderSettingsState(loaded=true,storageError=true,important=false)
    }.collect {rows->
        val known=rows.filter{it.id in setOf("global","timetable","auto-create","important-tips","urgency","view-preferences")}
        decodedSettings.retain(known.map{it.id}.toSet())
        fun <T> read(id:String,type:Class<T>,default:T):T=known.firstOrNull{it.id==id}?.let{
            ResultCodec.gson.fromJson(decodedSettings.read(it.id,it.cipherPayload),type)
        }?:default
        _settings.value=runCatching {
            val auto=read("auto-create",ai.tasksense.core.recognition.AutoCreateSettings::class.java,ai.tasksense.core.recognition.AutoCreateSettings())
            val urgency=read("urgency",UrgencySettings::class.java,UrgencySettings()).also{require(it.thresholdMinutes in 1..120)}
            ReminderSettingsState(loaded=true,config=validate(read("global",ReminderConfig::class.java,ReminderConfig())),
                timetable=known.firstOrNull{it.id=="timetable"}?.let{decode(it.cipherPayload,Timetable::class.java)}?.takeUnless{it.empty},
                auto=auto.copy(experimentalSources=auto.experimentalSources.orEmpty()),
                important=read("important-tips",Boolean::class.javaObjectType,true),urgency=urgency,
                view=read("view-preferences",ViewPreferences::class.java,ViewPreferences()).validated())
        }.getOrElse{settingError.value="设置无法读取，已安全停用，请检查本地存储";ReminderSettingsState(loaded=true,storageError=true,important=false)}
    }}}
    fun reportSettingsFailure(){settingError.value="设置未保存，请重试；已保存的选择仍保留"}
    private fun <T> settingFlow(default:T,select:(ReminderSettingsState)->T)=settingsState.map(select).distinctUntilChanged().stateIn(scope,SharingStarted.Eagerly,default)
    val config=settingFlow(ReminderConfig(enabled=false)){it.config}
    val autoSettings=settingFlow(ai.tasksense.core.recognition.AutoCreateSettings()){it.auto}
    val viewPreferences=settingFlow(ViewPreferences()){it.view}
    suspend fun setAutoSettings(value:ai.tasksense.core.recognition.AutoCreateSettings)=gate.withLock{
        dao.saveSetting(StoredReminderSetting("auto-create",encode(value)))
    }
    suspend fun updateAutoSettings(change:(ai.tasksense.core.recognition.AutoCreateSettings)->ai.tasksense.core.recognition.AutoCreateSettings)=gate.withLock{
        dao.saveSetting(StoredReminderSetting("auto-create",encode(change(autoSettingsSnapshot()))));settingError.value=null
    }
    suspend fun enableExperimentalSources(currentAuthorizedSources:Set<String>)=updateAutoSettings{
        it.copy(experimentalEnabled=true,experimentalSources=currentAuthorizedSources.toSet())
    }
    suspend fun autoSettingsSnapshot():ai.tasksense.core.recognition.AutoCreateSettings=dao.setting("auto-create")?.let{
        decode(it.cipherPayload,ai.tasksense.core.recognition.AutoCreateSettings::class.java).let{value->value.copy(experimentalSources=value.experimentalSources.orEmpty())}
    }?:ai.tasksense.core.recognition.AutoCreateSettings()
    val importantTips=settingFlow(true){it.important}
    suspend fun setImportantTips(enabled:Boolean)=gate.withLock{dao.saveSetting(StoredReminderSetting("important-tips",encode(enabled)))}
    suspend fun claimImportantNotice(key:String):Boolean=gate.withLock{
        dao.claim(StoredReminderReceipt("important:$key",clock().toEpochMilli()))!=-1L
    }
    val urgency=settingFlow(UrgencySettings()){it.urgency}
    suspend fun setUrgency(value:UrgencySettings){gate.withLock{dao.saveSetting(StoredReminderSetting("urgency",encode(value)))};reconcile()}
    private suspend fun loadUrgency()=dao.setting("urgency")?.let{decode(it.cipherPayload,UrgencySettings::class.java)}
        ?.also{require(it.thresholdMinutes in 1..120)}?:UrgencySettings()
    private fun validate(value:ReminderConfig):ReminderConfig {
        require(listOf(value.taskLeadMinutes,value.meetingLeadMinutes,value.pickupDelayMinutes).all{it in 0..10080})
        require(value.quiet.startMinute in 0..1439 && value.quiet.endMinute in 0..1439)
        return value
    }
    private fun Result<ReminderConfig>.mapValidated()=mapCatching(::validate)
    private suspend fun loadConfig()=validate(dao.setting("global")?.let{decode(it.cipherPayload,ReminderConfig::class.java)}?:ReminderConfig())
    suspend fun preference(id:String):EventReminderPreference {
        val value=dao.setting("event:$id")?.let{decode(it.cipherPayload,EventReminderPreference::class.java)}?:EventReminderPreference()
        require(value.leadMinutes==null || value.leadMinutes in 0..10080)
        return value
    }
    suspend fun setConfig(value:ReminderConfig){gate.withLock{dao.saveSetting(StoredReminderSetting("global",encode(value)))};reconcile()}
    suspend fun updateConfig(change:(ReminderConfig)->ReminderConfig){gate.withLock{
        dao.saveSetting(StoredReminderSetting("global",encode(validate(change(loadConfig())))));settingError.value=null
    };reconcile()}
    suspend fun setPreference(id:String,value:EventReminderPreference){gate.withLock{dao.saveSetting(StoredReminderSetting("event:$id",encode(value)))};reconcile()}
    private suspend fun snoozedUntil(id:String)=dao.setting("snooze:$id")?.let{decode(it.cipherPayload,Long::class.javaObjectType)}?.let(Instant::ofEpochMilli)
    /** Kept apart from the event's own preference, so snoozing never blocks undoing an earlier change. */
    suspend fun snooze(id:String,minutes:Int){
        require(minutes in 1..1440)
        gate.withLock{dao.saveSetting(StoredReminderSetting("snooze:$id",encode(clock().plusSeconds(minutes*60L).toEpochMilli())))};reconcile()
    }
    suspend fun updateTimetable(change:(Timetable?)->Timetable?)=gate.withLock{
        val next=change(dao.setting("timetable")?.let{decode(it.cipherPayload,Timetable::class.java)})
        next?.takeUnless{it.empty}?.let{java.time.LocalDate.parse(it.firstMonday);java.time.ZoneId.of(it.zone)
            require(it.courses.size<=100);it.courses.forEach{course->require(course.weekday in 1..7&&LocalTime.parse(course.start)<LocalTime.parse(course.end)&&course.weeks.all{week->week in 1..60})}}
        dao.saveSetting(StoredReminderSetting("timetable",encode(next?:Timetable())));settingError.value=null
    }
    suspend fun updateViewPreferences(change:(ViewPreferences)->ViewPreferences)=gate.withLock{
        val current=dao.setting("view-preferences")?.let{decode(it.cipherPayload,ViewPreferences::class.java)}?:ViewPreferences()
        dao.saveSetting(StoredReminderSetting("view-preferences",encode(change(current).validated())));settingError.value=null
    }
    private fun row(plan:ReminderPlan,status:ReminderStatus)=StoredReminder(plan.id,plan.entityId,status.name,
        plan.fireAt.toEpochMilli(),plan.occurrenceKey,encode(plan))
    private fun keys(plan:ReminderPlan)=(listOf(plan.occurrenceKey)+plan.aliasKeys.orEmpty()).distinct()
    /** Shared entity mutex makes schedule computation and publication consistent with approved fusion changes. */
    suspend fun reconcile(restore:Boolean=false)=withContext(Dispatchers.IO){gate.withLock{
        try { reconcileLocked(restore) } catch(e:CancellationException){throw e} catch(_:Exception){
            scheduler.cancelAll();_error.value="提醒恢复失败，事件仍可在应用内查看"
        }
    }}
    private suspend fun reconcileLocked(restore:Boolean) {
        val config=loadConfig();val now=clock();val old=dao.all().associateBy{it.id}
        val canonical=db.events().allCanonical()
        val desired=canonical.flatMap{stored->
            val entity=recognition.fusion.snapshot(stored)
            val preference=preference(entity.id)
            val regular=listOfNotNull(ReminderPolicy.plan(entity,config,preference,now,zone()))+
                if(phase5Channels)Phase5ReminderPolicy.channels(entity,config,preference,loadUrgency(),now,zone())else emptyList()
            val plans=regular+listOfNotNull(snoozedUntil(entity.id)?.let{ReminderPolicy.snoozed(entity,config,preference,it,now,zone())})
            plans.mapNotNull{plan->
                if(plan.fireAt<=now && config.quiet.contains(now,zone()))config.quiet.nextAllowed(now,zone())
                    ?.takeIf{it<=plan.expiresAt}?.let{plan.copy(fireAt=it)} else plan
            }
        }.associateBy{it.id}.toMutableMap()
        old.values.filter{it.id.endsWith(":AUTO_CREATED_NOTICE")}.forEach{stored->
            val plan=decode(stored.cipherPayload,ReminderPlan::class.java)
            if(plan.expiresAt>now&&canonical.any{it.id==plan.entityId&&it.state=="ACTIVE"&&it.revision==plan.entityRevision})desired[plan.id]=plan
        }
        if(desired.isEmpty())scheduler.cancelAll()
        for(previous in old.values)if(previous.id !in desired){
            scheduler.cancel(previous.id)
            val terminal=if(decode(previous.cipherPayload,ReminderPlan::class.java).expiresAt<now)ReminderStatus.EXPIRED else ReminderStatus.CANCELLED
            if(previous.status!=terminal.name)dao.save(previous.copy(status=terminal.name))
        }
        for(plan in desired.values) {
            val previous=old[plan.id];val previousPlan=previous?.let{decode(it.cipherPayload,ReminderPlan::class.java)}
            val receipt=keys(plan).firstNotNullOfOrNull{dao.receipt(it)}
            val status=if(receipt!=null) {
                if(previous?.status==ReminderStatus.CLAIMED.name && previous.occurrenceKey==plan.occurrenceKey)ReminderStatus.CLAIMED else ReminderStatus.DELIVERED
            } else if(scheduler.canNotify())ReminderStatus.SCHEDULED else ReminderStatus.IN_APP
            if(previousPlan!=plan||previous?.status!=status.name)dao.save(row(plan,status))
            if(receipt!=null)keys(plan).forEach{dao.claim(StoredReminderReceipt(it,receipt.claimedAt))}
            when(status) {
                ReminderStatus.SCHEDULED->if(restore||previousPlan!=plan||previous?.status!=status.name){
                    // Cancel notification from an earlier occurrence before replacing its alarm.
                    if(previous?.occurrenceKey!=plan.occurrenceKey)scheduler.cancel(plan.id)
                    try {scheduler.schedule(plan)}catch(e:Exception){dao.save(row(plan,ReminderStatus.IN_APP));throw e}
                }
                ReminderStatus.DELIVERED->{
                    scheduler.unschedule(plan.id)
                    if(!scheduler.canNotify())scheduler.cancel(plan.id)
                    if(previous?.occurrenceKey==plan.occurrenceKey && previousPlan!=plan)scheduler.update(plan)
                }
                else->scheduler.cancel(plan.id)
            }
        }
        _error.value=null
    }
    /** Batch due reminders by priority. Duplicate/stale alarms are harmless; permissions are rechecked at publication. */
    suspend fun deliverDue()=withContext(Dispatchers.IO){gate.withLock{
        try {
            reconcileLocked(false)
            val now=clock();val config=loadConfig()
            if(config.quiet.contains(now,zone()))return@withLock
            val due=dao.all().filter{it.status==ReminderStatus.SCHEDULED.name&&it.fireAt<=now.toEpochMilli()}
                .map{decode(it.cipherPayload,ReminderPlan::class.java)}
            for(plan in ReminderPolicy.prioritized(due)) {
                if(now>plan.expiresAt){dao.save(row(plan,ReminderStatus.EXPIRED));scheduler.cancel(plan.id);continue}
                if(!scheduler.canNotify()){dao.save(row(plan,ReminderStatus.IN_APP));scheduler.cancel(plan.id);continue}
                val last=dao.lastClaimedAt()
                // Durable claim before external side effect favors no repeated disturbance after a process crash.
                val claimed=db.withTransaction {
                    val inserted=keys(plan).none{dao.receipt(it)!=null}
                    if(inserted){keys(plan).forEach{dao.claim(StoredReminderReceipt(it,now.toEpochMilli()))};dao.save(row(plan,ReminderStatus.CLAIMED))}
                    inserted
                }
                if(!claimed)continue
                if(scheduler.deliver(plan,last==null||now.toEpochMilli()-last>=60_000)){
                    scheduler.unschedule(plan.id);dao.save(row(plan,ReminderStatus.DELIVERED))
                }
                else {keys(plan).forEach{dao.release(it)};dao.save(row(plan,ReminderStatus.IN_APP));scheduler.cancel(plan.id)}
            }
        } catch(e:CancellationException){throw e} catch(_:Exception){scheduler.cancelAll();_error.value="提醒投递未完成，请在应用内查看事件"}
    }}
    suspend fun clearExternal(){scheduler.cancelAll();reconcile()}
    suspend fun noticeAutoCreated(entityId:String)=gate.withLock{
        val stored=db.events().canonical(entityId)?:return@withLock
        val entity=recognition.fusion.snapshot(stored)
        val now=clock();val at=entity.event.task?.deadline?.instant?:entity.event.meeting?.scheduledTime?.instant?:return@withLock
        val kind=ReminderKind.AUTO_CREATED_NOTICE;val key=ReminderPolicy.digest("$entityId|$kind|${stored.createdAt}")
        val plan=ReminderPlan("$entityId:$kind",entityId,kind,key,at,now,now.plusSeconds(12),entityRevision=stored.revision,
            simulated=entity.members.first().result.sourceKind==ai.tasksense.core.SourceKind.DEBUG_FIXTURE,
            title=entity.event.title,detail=ReminderText.detail(entity.event,zone()))
        if(!loadConfig().enabled||!scheduler.canNotify())return@withLock
        val claimed=db.withTransaction{
            if(dao.receipt(key)!=null)false else {dao.claim(StoredReminderReceipt(key,now.toEpochMilli()));dao.save(row(plan,ReminderStatus.CLAIMED));true}
        }
        if(claimed&&scheduler.deliver(plan,false))dao.save(row(plan,ReminderStatus.DELIVERED))
    }
}
