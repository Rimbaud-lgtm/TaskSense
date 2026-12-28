package ai.tasksense.app

import ai.tasksense.app.recognition.ResultCodec
import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class ResultCodecTest {
    private fun input(text:String)=AnalysisInput("obs","family","fixture.codec",SourceKind.DEBUG_FIXTURE,
        Instant.parse("2026-10-08T02:00:00Z"),Instant.parse("2026-10-08T03:00:00Z"),"Asia/Shanghai",text)
    @Test fun typedDatesAndFieldsSurviveStructuredSerialization(){
        val result=RuleBasedExtractor().recognize(input("请明天17点提交示例报告电子版，负责人：张三。"))
        assertEquals(result,ResultCodec.decode(ResultCodec.encode(result)))
    }
    @Test fun unknownDatesStayNullAcrossStorage(){
        val result=RuleBasedExtractor().recognize(input("请今晚提交示例报告"))
        val round=ResultCodec.decode(ResultCodec.encode(result))
        assertNull(round.event?.task?.deadline?.instant)
        assertNull(round.event?.task?.deadline?.time)
    }
    @Test fun rawSuffixIsNotSavedAsAFullMessageField(){
        val result=RuleBasedExtractor().recognize(input("请明天17点提交示例报告。无关附言：RAW_SENTINEL_NOT_FOR_STORAGE"))
        val json=ResultCodec.encode(result).toString(Charsets.UTF_8)
        assertFalse(json.contains("RAW_SENTINEL_NOT_FOR_STORAGE"))
        assertFalse(json.contains("\"text\""))
        assertFalse(json.contains("\"rawBody\""))
    }
    @Test fun evidenceMasksSensitiveCourierIdentifiers(){
        val result=RuleBasedExtractor().recognize(input("顺丰包裹待取，运单号 DEMO123456789012，取件码8-1234"))
        assertEquals("DEMO123456789012",result.event?.parcel?.trackingNumber)
        assertTrue(result.evidence.none{it.excerpt.contains("8-1234")||it.excerpt.contains("123456789012")})
    }
    @Test fun mismatchAndUpdateNeverQualifyForNewCanonicalEntities(){
        val r=RuleBasedExtractor().recognize(input("请明天17点提交示例报告"))
        assertFalse(ReviewPolicy.canCreateEntity(r.copy(classification=Classification.MEETING)))
        assertFalse(ReviewPolicy.canCreateEntity(r.copy(classification=Classification.UPDATE,
            event=r.event?.copy(intent=EventIntent.UPDATE))))
    }
}
