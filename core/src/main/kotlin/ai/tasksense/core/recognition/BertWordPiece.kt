package ai.tasksense.core.recognition

/** BGE's pinned tokenizer has do_lower_case=false. Offsets refer to original UTF-16 input. */
class BertWordPiece(vocabulary:List<String>,private val maxLength:Int=96) {
    private val ids=vocabulary.withIndex().associate{it.value to it.index.toLong()}
    data class Tokens(val ids:LongArray,val mask:LongArray,val types:LongArray,val spans:List<TextSpan?>)
    fun tokenize(text:String):Tokens {
        val words=mutableListOf<Pair<String,TextSpan>>()
        var start=0
        while(start<text.length){
            val c=text[start]
            if(c.isWhitespace()||c.isISOControl()){start++;continue}
            val chinese=c.code in 0x3400..0x9fff
            val punctuation=!c.isLetterOrDigit()
            var end=start+1
            if(!chinese&&!punctuation)while(end<text.length&&text[end].isLetterOrDigit()&&text[end].code !in 0x3400..0x9fff)end++
            words+=text.substring(start,end) to TextSpan(start,end);start=end
        }
        val tokens=mutableListOf(ids.getValue("[CLS]"));val spans=mutableListOf<TextSpan?>(null)
        for((word,span) in words){
            if(tokens.size>=maxLength-1)break
            val pieces=mutableListOf<Pair<Long,TextSpan>>();var cursor=0;var failed=false
            while(cursor<word.length){
                var end=word.length;var id:Long?=null
                while(end>cursor){id=ids[(if(cursor>0)"##"else "")+word.substring(cursor,end)];if(id!=null)break;end--}
                if(id==null){failed=true;break}
                pieces+=id to TextSpan(span.start+cursor,(span.start+end).coerceAtMost(span.endExclusive));cursor=end
            }
            if(failed){tokens+=ids.getValue("[UNK]");spans+=span}else for((id,offset) in pieces){if(tokens.size>=maxLength-1)break;tokens+=id;spans+=offset}
        }
        tokens+=ids.getValue("[SEP]");spans+=null
        return Tokens(tokens.toLongArray(),LongArray(tokens.size){1},LongArray(tokens.size),spans)
    }
}
