package ai.tasksense.app.recognition

import ai.tasksense.core.*
import ai.tasksense.core.recognition.*

class LocalRecognitionCoordinator(private val repository:RecognitionRepository,private val realTextConsent:()->Boolean,
    private val engine:UnderstandingEngine=ReplaceableExtractor(),
    private val autoSettings:suspend ()->AutoCreateSettings={AutoCreateSettings()},private val now:()->java.time.Instant={java.time.Instant.now()},
    private val semantic:SemanticIntentEngine?=null,private val semanticSettings:suspend ()->SemanticSettings={SemanticSettings()},
    private val terms:suspend ()->List<DomainTerm> = {emptyList()}) {
    suspend fun accept(raw:RawNotification,observation:SourceObservation,sourceStillAllowed:()->Boolean){
        val real=raw.kind==SourceKind.SYSTEM_NOTIFICATION
        fun permitted()=sourceStillAllowed() && (!real || realTextConsent())
        if(!permitted())return
        val body=raw.messages.lastOrNull{!it.text.isNullOrBlank()}?.text
            ?:raw.bigText?.takeIf(String::isNotBlank)?:raw.text?.takeIf(String::isNotBlank)
            ?:raw.textLines.takeIf{it.isNotEmpty()}?.joinToString("\n")
        val input=AnalysisInput(observation.observationId,observation.sourceMessageId,raw.packageName,raw.kind,
            raw.postedAt,raw.receivedAt,raw.timezone,body,raw.title,
            raw.messages.lastOrNull{!it.text.isNullOrBlank()}?.sentAt,raw.isGroupSummary)
        var result=engine.recognize(input).let{if(raw.kind==SourceKind.USER_INPUT)it.copy(timeBasis=SourceTimeBasis.USER_PROVIDED_TIME)else it}
        val semanticConfig=semanticSettings()
        if(semantic!=null&&semanticConfig.mode!="OFF"&&permitted()){
            val proposal=semantic.analyze(input,raw.messageContext,repository.fusion.semanticContext(raw.messageContext.explicitTargetId),terms())
            result=result.copy(semantic=proposal)
        }
        if(permitted())repository.accept(observation,result,{
            val auto=autoSettings()
            // Text the user pasted is shown at once, so it keeps its own page. Messages from other apps are added directly.
            if(real&&auto.direct==true)DirectAddPolicy.decide(input,result,raw.messageContext,permitted(),now())
            else AutoCreatePolicy.decide(input,result,raw.messageContext,auto,permitted(),now())
        },input.text,::permitted)
        val suggestion=result.semantic
        if(suggestion!=null&&permitted()){
            val admission=ActionSafetyPolicy.decide(suggestion,input,semanticConfig,autoSettings(),permitted(),now())
            if(admission.allowed){val target=suggestion.targets.orEmpty().singleOrNull()
                repository.fusion.applySemanticAction(observation.observationId,target?.entityId,target?.revision,true,admission,::permitted)}
        }
    }
}
