package ai.tasksense.core.recognition

/** `[CLS] earlier [SEP] said [SEP]`, lower case, the way the follow-up model was trained. */
fun BertWordPiece.pair(earlier:String,said:String):BertWordPiece.Tokens {
    val a=tokenize(earlier.lowercase());val b=tokenize(said.lowercase())
    val ids=a.ids+b.ids.drop(1)
    return BertWordPiece.Tokens(ids,LongArray(ids.size){1},LongArray(ids.size){if(it<a.ids.size)0 else 1},a.spans+b.spans.drop(1))
}
