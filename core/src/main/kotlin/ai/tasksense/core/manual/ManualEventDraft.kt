package ai.tasksense.core.manual

import ai.tasksense.core.SourceKind
import ai.tasksense.core.recognition.*
import java.time.*
import java.util.UUID

/** Compatible optional encrypted payload; old records have schedule == null. No second database. */
enum class ManualCategory { TASK, MEETING, PERSONAL_EVENT, TRIP }
data class ScheduleDetails(val category: ManualCategory, val end: TemporalField? = null,
    val allDay: Boolean = false, val location: String? = null, val requirements: String? = null,
    val materials: String? = null, val notes: String? = null, val departure: String? = null,
    val destination: String? = null, val transportNumber: String? = null, val seatOrTerminal: String? = null,
    val historical: Boolean = false)
data class ManualEventDraft(
    val token: String = UUID.randomUUID().toString(), val entityId: String? = null, val expectedRevision: Int? = null,
    val source: SourceKind = SourceKind.MANUAL, val category: ManualCategory = ManualCategory.PERSONAL_EVENT,
    val title: String = "", val date: String = "", val time: String = "", val endDate: String = "", val endTime: String = "",
    val timezone: String = ZoneId.systemDefault().id, val endTimezone: String = timezone,
    val allDay: Boolean = false, val location: String = "", val requirements: String = "", val materials: String = "",
    val notes: String = "", val departure: String = "", val destination: String = "", val transportNumber: String = "",
    val seatOrTerminal: String = "", val reminderEnabled: Boolean = true, val leadMinutes: String = "15",
    val imageDigest: String? = null,
)
data class DraftValidation(val event: RecognizedEvent?, val errors: List<String>, val warnings: List<String>) {
    val valid get() = event != null && errors.isEmpty()
}
object EventDraftValidator {
    fun validate(draft: ManualEventDraft, now: Instant = Instant.now()): DraftValidation {
        val errors = mutableListOf<String>(); val warnings = mutableListOf<String>()
        if(draft.title.trim().length !in 1..120) errors += "标题必填，最多120字"
        if(draft.source !in setOf(SourceKind.MANUAL,SourceKind.IMAGE_IMPORT)) errors += "来源无效"
        if(listOf(draft.location,draft.requirements,draft.materials,draft.notes,draft.departure,draft.destination,draft.transportNumber,draft.seatOrTerminal).any{it.length>2000}) errors += "单个字段最多2000字"
        if(draft.leadMinutes.toIntOrNull() !in 0..10080) errors += "提前提醒应为0至10080分钟"
        fun temporal(date: String,time: String,zone: String,label: String): TemporalField? {
            val zoneId=runCatching{ZoneId.of(zone)}.getOrNull()
            if(zoneId==null){errors += "$label 时区无效";return null}
            if(date.isBlank()&&time.isBlank())return null
            val day=runCatching{LocalDate.parse(date.trim())}.getOrNull()
            if(day==null){errors += "$label 日期需为 yyyy-MM-dd；不能只有时间";return null}
            if(draft.allDay||time.isBlank())return TemporalField(date=day,timezone=zone,precision=TimePrecision.DATE_ONLY)
            val clock=runCatching{LocalTime.parse(time.trim())}.getOrNull()
            if(clock==null){errors += "$label 时间需为 HH:mm";return null}
            val civil=day.atTime(clock);val offsets=zoneId.rules.getValidOffsets(civil)
            if(offsets.size!=1){errors += "$label 夏令时不存在或重复，请选择其他时刻或明确 UTC 偏移时区";return null}
            return TemporalField(day,clock,zone,TimePrecision.EXACT,civil.toInstant(offsets.single()))
        }
        val start=temporal(draft.date,draft.time,draft.timezone,"开始 / 截止")
        val end=temporal(draft.endDate,draft.endTime,draft.endTimezone,"结束 / 抵达")
        if(draft.allDay&&draft.date.isBlank())errors += "全天事项需要日期"
        if(end!=null){
            if(start==null)errors += "填写结束时间前请补全开始日期"
            else if(start.precision!=end.precision)errors += "开始与结束需要相同时间精度"
            else if(start.instant!=null&&end.instant!=null&&end.instant<=start.instant)errors += "结束须晚于开始；跨午夜请填写下一天"
            else if(end.date!=null&&start.date!=null&&start.instant==null&&end.date<start.date)errors += "结束日期不能早于开始"
        }
        if(start==null)warnings += "未设置日期，将保存到无明确日期列表，不安排闹钟"
        else if(start.precision==TimePrecision.DATE_ONLY)warnings += "只有日期，不虚构时刻；不会安排定时闹钟"
        if(start?.instant?.let{it<now}==true||start?.let{it.instant==null&&it.date!=null&&it.date<now.atZone(ZoneId.of(it.timezone)).toLocalDate()}==true)
            warnings += "开始 / 截止已过去，请确认日期；保存历史事项不补发过期提醒"
        fun clean(value:String)=value.trim().ifBlank{null}
        val schedule=ScheduleDetails(draft.category,end,draft.allDay,clean(draft.location),clean(draft.requirements),clean(draft.materials),
            clean(draft.notes),clean(draft.departure),clean(draft.destination),clean(draft.transportNumber),clean(draft.seatOrTerminal),start?.instant?.let{it<now}==true)
        val type=if(draft.category==ManualCategory.TASK)EntityType.TASK else EntityType.MEETING
        val event=RecognizedEvent(type,EventIntent.CREATE,draft.title.trim(),
            task=if(type==EntityType.TASK)TaskFields(clean(draft.requirements),start,"本人",draft.materials.split('、','\n').filter{it.isNotBlank()})else null,
            meeting=if(type==EntityType.MEETING)MeetingFields(start,clean(draft.location))else null,requiresConfirmation=false,schedule=schedule)
        return DraftValidation(if(errors.isEmpty())event else null,errors,warnings)
    }
}
