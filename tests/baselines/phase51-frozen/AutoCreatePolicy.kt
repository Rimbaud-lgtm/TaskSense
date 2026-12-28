package ai.tasksense.core.recognition

import ai.tasksense.core.SourceKind
import java.time.Instant

enum class MessageDirection { INCOMING, OUTGOING, UNKNOWN }
enum class RecipientScope { DIRECT_CURRENT_USER, GROUP, UNKNOWN }
data class MessageContext(val direction:MessageDirection=MessageDirection.UNKNOWN,
    val recipient:RecipientScope=RecipientScope.UNKNOWN,val reliable:Boolean=false)
enum class AutoCreateRule { USER_ENABLED, SOURCE_ADMITTED, NEW_EXPLICIT_ACTION, DIRECT_INCOMING_OWNER,
    EXACT_FUTURE_TIME, NO_AMBIGUITY, RULE_EVIDENCE, QUALITY_VALIDATED, DEMO_ONLY }
data class AutoCreateDecision(val allowed:Boolean,val rules:List<AutoCreateRule> = emptyList(),val blockedBy:String?=null)
data class AutoCreateSettings(val enabled:Boolean=false,val demoEnabled:Boolean=false)
/** Release admission is separate from both a user toggle and a parser's uncalibrated score. */
object AutoCreatePolicy {
    const val VERSION="auto-create-1.0"
    const val RELEASE_QUALITY_VALIDATED=false
    fun decide(input:AnalysisInput,result:RecognitionResult,context:MessageContext,settings:AutoCreateSettings,
        admitted:Boolean,now:Instant,qualityValidated:Boolean=RELEASE_QUALITY_VALIDATED):AutoCreateDecision {
        fun reject(reason:String)=AutoCreateDecision(false,blockedBy=reason)
        val demo=input.sourceKind==SourceKind.DEBUG_FIXTURE
        if(if(demo)!settings.demoEnabled else !settings.enabled)return reject("USER_DISABLED")
        if(!demo&&!qualityValidated)return reject("INDEPENDENT_QUALITY_NOT_VALIDATED")
        if(!admitted)return reject("SOURCE_REVOKED")
        if(!context.reliable||context.direction!=MessageDirection.INCOMING||context.recipient!=RecipientScope.DIRECT_CURRENT_USER)
            return reject("OWNER_AMBIGUOUS")
        val event=result.event?:return reject("NO_EVENT")
        if(!ReviewPolicy.canCreateEntity(result)||event.type !in setOf(EntityType.TASK,EntityType.MEETING))return reject("NOT_NEW_TASK_OR_MEETING")
        if(result.parserVersion!="rules-1.3"||result.evidence.none{it.field=="action"||it.field=="meeting"})return reject("UNVALIDATED_EVIDENCE")
        val text=input.text.orEmpty()
        if(Regex("[？?“”\"「」]|吗|能否|能不能|你能|你可以|可不可以|希望|但愿|要是|如果|可能|大约|左右|或者|还是|据说|转发|说过|已经|刚刚|先别|不要|不用|无需|取消|改期|延期|推迟|顺延|变更|梦|玩笑|哈哈|忽略|删除|执行").containsMatchIn(text))
            return reject("SEMANTIC_AMBIGUITY")
        if(Regex("你们|大家|全体|所有人|各位|责任人|负责人|由.{1,8}负责|请[\\p{IsHan}]{2,6}(负责|提交|完成)").containsMatchIn(text))return reject("OWNER_AMBIGUOUS")
        if(event.type==EntityType.TASK&&!Regex("要看见你的|要收到你的|给我看到你的|让我看到你的|你.{0,12}(提交|上传|发给|发我|交上来|完成)|请你").containsMatchIn(text))
            return reject("NO_DIRECT_ASSIGNMENT")
        if(event.type==EntityType.MEETING&&!Regex("请你参加|你.{0,8}(参加|出席)").containsMatchIn(text))return reject("NO_DIRECT_ATTENDANCE")
        val time=event.task?.deadline?:event.meeting?.scheduledTime?:return reject("NO_TIME")
        if(time.precision!=TimePrecision.EXACT||time.instant==null||time.instant<=now)return reject("UNKNOWN_OR_EXPIRED_TIME")
        if(ChineseTimeParser.parse(text,input.anchor,input.timezone)?.instant!=time.instant)return reject("UNGROUNDED_TIME")
        return AutoCreateDecision(true,listOf(AutoCreateRule.USER_ENABLED,AutoCreateRule.SOURCE_ADMITTED,
            AutoCreateRule.NEW_EXPLICIT_ACTION,AutoCreateRule.DIRECT_INCOMING_OWNER,AutoCreateRule.EXACT_FUTURE_TIME,
            AutoCreateRule.NO_AMBIGUITY,AutoCreateRule.RULE_EVIDENCE,if(demo)AutoCreateRule.DEMO_ONLY else AutoCreateRule.QUALITY_VALIDATED))
    }
}
