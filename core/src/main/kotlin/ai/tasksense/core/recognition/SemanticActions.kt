package ai.tasksense.core.recognition

import ai.tasksense.core.SourceKind
import ai.tasksense.core.fusion.*
import java.time.*

enum class SemanticAction { CREATE_TASK, CREATE_MEETING, UPDATE_TIME, UPDATE_FIELDS, CANCEL, RESTORE, COMPLETE, CHAT, CONDITIONAL, QUESTION, UNKNOWN, PARCEL, ORDER }
data class ActionTarget(val entityId:String,val revision:Int,val reliable:Boolean,val basis:String)
data class SemanticEvidence(val action:SemanticAction,val score:Double,val modelVersion:String,
    val objectText:String?=null,val timeExpression:String?=null,val materials:List<String>?=emptyList(),val location:String?=null,
    val flags:List<String>?=emptyList(),val targets:List<ActionTarget>?=emptyList(),val context:MessageContext?=null)
data class SemanticSettings(val mode:String="OFF",val allowedActions:Set<String>?=emptySet(),val thresholds:Map<String,Double>?=emptyMap())
data class DomainTerm(val term:String,val aliases:List<String> = emptyList(),val definition:String="",val domain:String="",val examples:List<String> = emptyList(),val updatedAt:Long=0)
object SemanticSafety {
    fun flags(text:String):List<String> = buildList {
        if(Regex("如果|假如|要是|等.{0,12}(同意|确认|批准).{0,5}才|可能|据说|转述|[“”\"「」]").containsMatchIn(text))add("CONDITIONAL_OR_QUOTED")
        if(Regex("[？?]|要不要|能否|是不是|请问|吗[，。！!]?$").containsMatchIn(text))add("QUESTION")
        if(Regex("(别|不要|不用|无需|不需要)取消").containsMatchIn(text))add("NEGATED_CANCEL")
    }
}

/** Only grounded span suggestions. Identity and entity IDs never come from the model. */
class SemanticIntentEngine(private val backend:LocalSemanticBackend) {
    fun analyze(input:AnalysisInput,context:MessageContext,entities:List<CanonicalEntity>,terms:List<DomainTerm> = emptyList()):SemanticEvidence? {
        val text=input.text?.takeIf{it.isNotBlank()&&it.length<=4096}?:return null
        val minimal=ai.tasksense.core.PrivacyGuard.redactFixture(text).orEmpty().take(512)
        if(minimal.isBlank()||RuleBasedExtractor().recognize(input).reasons.any{it in setOf(RecognitionReason.PRIVACY_EXCLUDED,RecognitionReason.UNTRUSTED_INSTRUCTION,RecognitionReason.GROUP_SUMMARY)})return null
        val p=try{backend.infer(SemanticRequest(minimal,input.anchor.toString(),input.timezone))}catch(_:Exception){null}?:return null
        if(p.schema!="2.0"||p.action==null||p.score?.let{it.isFinite()&&it in 0.0..1.0}!=true)return null
        fun span(s:TextSpan?):String?=s?.takeIf{it.start>=0&&it.endExclusive<=minimal.length&&it.endExclusive>it.start&&it.endExclusive-it.start<=120}?.let{minimal.substring(it.start,it.endExclusive)}
        val objectText=span(p.objectSpan)
        val time=span(p.timeExpression)
        val materials=p.materialSpans.orEmpty().take(8).map{span(it)?:return null}
        if(p.objectSpan!=null&&objectText==null||p.timeExpression!=null&&time==null)return null
        val location=Regex("(?:地点|地址)(?:改为|改到|调整为|[：:])\\s*([^，。；;\\n]{1,80})").find(minimal)?.groupValues?.get(1)
        val grounded=SemanticEvidence(p.action,requireNotNull(p.score),"bge-intent-bio-v1",objectText,time,materials,location,
            flags=SemanticSafety.flags(minimal),context=context)
        return grounded.copy(targets=ConversationEventResolver().resolve(input,grounded,entities,terms))
    }
}

class ConversationEventResolver(private val fusion:FusionEngine=FusionEngine()) {
    fun resolve(input:AnalysisInput,suggestion:SemanticEvidence,entities:List<CanonicalEntity>,terms:List<DomainTerm> = emptyList()):List<ActionTarget> {
        val context=suggestion.context?:MessageContext()
        val eligible=entities.filter{it.state!=CanonicalState.MERGED&&it.type in setOf(EntityType.TASK,EntityType.MEETING)}
        fun conflict(e:CanonicalEntity):Boolean {
            val ids=RuleBasedExtractor().recognize(input).externalIds.orEmpty()
            return listOf("taskId","calendarUid","meetingId").any{key->ids[key]!=null&&e.members.any{it.result.externalIds?.get(key)?.let{v->v!=ids[key]}==true}}
        }
        context.explicitTargetId?.let{id->return eligible.filter{it.id==id&&!conflict(it)}.map{ActionTarget(it.id,it.revision,true,"USER_SELECTED_TARGET")}}
        val base=RuleBasedExtractor().recognize(input)
        val strong=fusion.propose(base,eligible).targets.filter{it.reliableIdentity&&!it.conflict}
        if(strong.isNotEmpty())return strong.map{t->ActionTarget(t.entityId,eligible.first{it.id==t.entityId}.revision,true,t.basis)}
        val objectText=suggestion.objectText?.trim()?.takeIf{it.isNotEmpty()}
        val aliases=terms.filter{it.term==objectText||objectText in it.aliases}.flatMap{it.aliases+it.term}.toSet()+listOfNotNull(objectText)
        return eligible.filter{entity->
            !conflict(entity)&&entity.members.any{it.result.sourcePackage==input.sourcePackage}&&
                (aliases.any{entity.event.title.contains(it,ignoreCase=true)}||
                    context.conversationId?.let{c->entity.members.any{it.result.semantic?.context?.conversationId==c}}==true)
        }.map{entity->
            val sameConversation=context.conversationId!=null&&entity.members.any{it.result.semantic?.context?.conversationId==context.conversationId}
            // Context/alias similarity only recalls; a unique candidate is not sufficient for strong identity.
            ActionTarget(entity.id,entity.revision,false,if(sameConversation)"OBSERVED_CONTEXT_REVIEW"else "OBJECT_ALIAS_REVIEW")
        }.take(20)
    }
}

data class ActionAdmission(val allowed:Boolean,val reason:String)
object ActionSafetyPolicy {
    val releaseValidatedActions:Set<SemanticAction> = emptySet() // No independent human action evidence yet.
    fun decide(s:SemanticEvidence,input:AnalysisInput,settings:SemanticSettings,auto:AutoCreateSettings,admitted:Boolean,
        now:Instant,validated:Set<SemanticAction> = releaseValidatedActions):ActionAdmission {
        fun no(reason:String)=ActionAdmission(false,reason)
        if(!admitted)return no("SOURCE_REVOKED")
        if(settings.mode!="ASSIST"||s.action.name !in settings.allowedActions.orEmpty()||!auto.experimentalEnabled||input.sourcePackage !in auto.experimentalSources.orEmpty())return no("ACTION_NOT_AUTHORIZED")
        if(s.action !in validated)return no("INDEPENDENT_ACTION_QUALITY_NOT_VALIDATED")
        if(!s.flags.isNullOrEmpty())return no("UNSAFE_SEMANTICS")
        val context=s.context?:return no("OWNER_UNKNOWN")
        if(!context.reliable||context.direction !in setOf(MessageDirection.INCOMING,MessageDirection.SELF)||context.recipient!=RecipientScope.DIRECT_CURRENT_USER)return no("OWNER_UNKNOWN")
        if(s.score<(settings.thresholds?.get(s.action.name)?:0.99))return no("BELOW_ACTION_THRESHOLD")
        if(Duration.between(input.anchor,now).seconds !in -60..86400)return no("STALE_OR_FUTURE_MESSAGE")
        if(s.action !in setOf(SemanticAction.CREATE_TASK,SemanticAction.CREATE_MEETING)&&s.targets.orEmpty().count{it.reliable}!=1)return no("TARGET_NOT_UNIQUE_STRONG")
        if(s.targets.orEmpty().size>1)return no("MULTIPLE_TARGETS")
        return ActionAdmission(true,"AUTHORIZED_VALIDATED_ACTION")
    }
}
