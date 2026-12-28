package ai.tasksense.core.recognition

import ai.tasksense.core.SourceKind
import java.time.Instant

enum class MessageDirection { INCOMING, OUTGOING, UNKNOWN, SELF }
enum class RecipientScope { DIRECT_CURRENT_USER, GROUP, UNKNOWN }
data class MessageContext(val direction:MessageDirection=MessageDirection.UNKNOWN,
    val recipient:RecipientScope=RecipientScope.UNKNOWN,val reliable:Boolean=false,
    val conversationId:String?=null,val explicitTargetId:String?=null)
enum class AutoCreateRule { USER_ENABLED, SOURCE_ADMITTED, NEW_EXPLICIT_ACTION, DIRECT_INCOMING_OWNER,
    EXACT_FUTURE_TIME, NO_AMBIGUITY, RULE_EVIDENCE, QUALITY_VALIDATED, DEMO_ONLY, EXPERIMENTAL_USER_OPT_IN, USER_DECLARED_SELF,
    /** The user asked for events to be added without a question each time. */
    DIRECT_ADD }
data class AutoCreateDecision(val allowed:Boolean,val rules:List<AutoCreateRule> = emptyList(),val blockedBy:String?=null)
data class AutoCreateSettings(val enabled:Boolean=false,val demoEnabled:Boolean=false,
    val experimentalEnabled:Boolean=false,val experimentalSources:Set<String>?=emptySet(),
    /** Null means never chosen. The app then treats it as on. */
    val direct:Boolean?=null)
/** Release admission is separate from both a user toggle and a parser's uncalibrated score. */
object AutoCreatePolicy {
    const val VERSION="auto-create-experimental-1.1"
    const val RELEASE_QUALITY_VALIDATED=false
    fun decide(input:AnalysisInput,result:RecognitionResult,context:MessageContext,settings:AutoCreateSettings,
        admitted:Boolean,now:Instant,qualityValidated:Boolean=RELEASE_QUALITY_VALIDATED):AutoCreateDecision {
        fun reject(reason:String)=AutoCreateDecision(false,blockedBy=reason)
        val demo=input.sourceKind==SourceKind.DEBUG_FIXTURE
        if(demo&&!settings.demoEnabled)return reject("USER_DISABLED")
        if(!demo&&(!settings.experimentalEnabled||input.sourcePackage !in settings.experimentalSources.orEmpty()))
            return reject("EXPERIMENTAL_SOURCE_NOT_ENABLED")
        if(!admitted)return reject("SOURCE_REVOKED")
        val ownInput=input.sourceKind==SourceKind.USER_INPUT&&context.direction==MessageDirection.SELF
        if(!context.reliable||(!ownInput&&context.direction!=MessageDirection.INCOMING)||context.recipient!=RecipientScope.DIRECT_CURRENT_USER)
            return reject("OWNER_AMBIGUOUS")
        val event=result.event?:return reject("NO_EVENT")
        if(!ReviewPolicy.canCreateEntity(result)||event.type !in setOf(EntityType.TASK,EntityType.MEETING))return reject("NOT_NEW_TASK_OR_MEETING")
        if(result.parserVersion !in setOf("rules-1.3",EverydayReader.VERSION)||result.evidence.none{it.field=="action"||it.field=="meeting"})return reject("UNVALIDATED_EVIDENCE")
        val text=input.text.orEmpty()
        if(Regex("[？?“”\"「」]|吗|能否|能不能|你能|你可以|可不可以|希望|但愿|要是|如果|可能|大约|左右|或者|还是|据说|转发|说过|已经|刚刚|先别|不要|不用|无需|取消|改期|延期|推迟|顺延|变更|梦|玩笑|哈哈|忽略|删除|执行").containsMatchIn(text))
            return reject("SEMANTIC_AMBIGUITY")
        if(Regex("你们|大家|全体|所有人|各位|责任人|负责人|由.{1,8}负责").containsMatchIn(text)||
            event.task?.responsibleParty?.let{it !in setOf("你","你的","本人") }==true)return reject("OWNER_AMBIGUOUS")
        if(event.type==EntityType.TASK&&!Regex("请|务必|必须|要看见|要收到|给我看到|让我看到|你.{0,12}(提交|上传|发给|发我|交上来|完成)").containsMatchIn(text))
            return reject("NO_DIRECT_ASSIGNMENT")
        if(event.type==EntityType.MEETING&&!Regex("请你参加|你.{0,8}(参加|出席)").containsMatchIn(text))return reject("NO_DIRECT_ATTENDANCE")
        val time=event.task?.deadline?:event.meeting?.scheduledTime?:return reject("NO_TIME")
        if(time.precision!=TimePrecision.EXACT||time.instant==null||time.instant<=now)return reject("UNKNOWN_OR_EXPIRED_TIME")
        if(ChineseTimeParser.parse(text,input.anchor,input.timezone)?.instant!=time.instant)return reject("UNGROUNDED_TIME")
        return AutoCreateDecision(true,listOf(AutoCreateRule.USER_ENABLED,AutoCreateRule.SOURCE_ADMITTED,
            AutoCreateRule.NEW_EXPLICIT_ACTION,if(ownInput)AutoCreateRule.USER_DECLARED_SELF else AutoCreateRule.DIRECT_INCOMING_OWNER,AutoCreateRule.EXACT_FUTURE_TIME,
            AutoCreateRule.NO_AMBIGUITY,AutoCreateRule.RULE_EVIDENCE,if(demo)AutoCreateRule.DEMO_ONLY else AutoCreateRule.EXPERIMENTAL_USER_OPT_IN))
    }
}

/** Adds what was found at once and offers to undo it. A wrong entry costs one tap; a waiting one is as good as missed. */
object DirectAddPolicy {
    fun decide(input:AnalysisInput,result:RecognitionResult,context:MessageContext,admitted:Boolean,now:Instant):AutoCreateDecision {
        fun reject(reason:String)=AutoCreateDecision(false,listOf(AutoCreateRule.DIRECT_ADD),reason)
        if(!admitted)return reject("SOURCE_REVOKED")
        // A message the user wrote to someone else is not an instruction to the user.
        if(context.direction==MessageDirection.OUTGOING)return reject("WRITTEN_BY_USER")
        val event=result.event?:return reject("NO_EVENT")
        if(!ReviewPolicy.canCreateEntity(result))return reject("NOT_NEW")
        when(event.type) {
            EntityType.ORDER->return reject("ORDER")
            EntityType.PARCEL->if(event.parcel?.status !in setOf(LogisticsStatus.AT_STATION,LogisticsStatus.READY_FOR_PICKUP))return reject("NOT_ARRIVED")
            else->{
                val time=event.task?.deadline?:event.meeting?.scheduledTime
                val zone=runCatching{java.time.ZoneId.of(input.timezone)}.getOrNull()?:return reject("NO_ZONE")
                if(time?.instant?.let{it<=now}==true||time?.instant==null&&time?.date?.let{it<now.atZone(zone).toLocalDate()}==true)return reject("OVER")
                if(event.type==EntityType.MEETING&&time?.date==null)return reject("NO_TIME")
            }
        }
        return AutoCreateDecision(true,listOf(AutoCreateRule.USER_ENABLED,AutoCreateRule.SOURCE_ADMITTED,AutoCreateRule.DIRECT_ADD))
    }
}
