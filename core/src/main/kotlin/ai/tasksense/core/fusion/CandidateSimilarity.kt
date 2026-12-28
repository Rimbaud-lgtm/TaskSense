package ai.tasksense.core.fusion

/** A replaceable local recall module. Scores never grant permission to merge. */
fun interface CandidateSimilarity { fun score(a:String,b:String):Double }

/** Small deterministic concept dictionary + character bigrams, not a trained embedding model. */
class LocalSemanticSimilarity:CandidateSimilarity {
    private fun concepts(value:String)=value.replace(Regex("上交|递交|交付"),"提交")
        .replace(Regex("审查|评议"),"评审").replace(Regex("讨论|商讨"),"研讨")
        .replace(Regex("补交|增补"),"补充").replace(Regex("截止日期|截止时刻"),"截止时间")
    override fun score(a:String,b:String)=FusionEngine.similarity(concepts(a),concepts(b))
}
