package ai.tasksense.core.recognition

import ai.tasksense.core.SourceKind
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class Phase5RecognitionTest {
    private val sent=Instant.parse("2026-10-10T10:00:00Z")
    private fun parse(text:String,anchor:Instant=sent)=RuleBasedExtractor().recognize(AnalysisInput("p5","p5","fixture.p5",
        SourceKind.DEBUG_FIXTURE,anchor,anchor.plusSeconds(86400),"Asia/Shanghai",text,messageSentAt=anchor))
    @Test fun userDeliveryExamplesUseSentTime() {
        val evening=parse("今天晚上7点30要看见你的科研汇报")
        assertEquals(Classification.TASK,evening.classification)
        assertEquals(Instant.parse("2026-10-10T11:30:00Z"),evening.event?.task?.deadline?.instant)
        assertEquals(sent.plusSeconds(300),parse("5分钟后要看见你的汇报表格").event?.task?.deadline?.instant)
        assertEquals(Instant.parse("2026-10-10T16:03:00Z"),parse("五分钟后要收到你的报告",Instant.parse("2026-10-10T15:58:00Z")).event?.task?.deadline?.instant)
    }
    @Test fun observationQuoteWishNegationAndQuestionsCannotAutoCreate() {
        assertEquals(Classification.CHAT,parse("今天17点看到你整理的图表，配色很棒").classification)
        assertEquals(Classification.CANCEL,parse("申请表先别交了，这项要求撤掉").classification)
        listOf("老师说“要看见你的汇报”这句话很凶","希望五分钟后能看到报告","明天八点或九点要看见你的报告")
            .forEach { val result=parse(it);assertTrue(it,result.classification!=Classification.TASK || result.event?.task?.deadline?.instant==null) }
        assertEquals(Classification.TASK,parse("五分钟后你能发给我一份报告吗").classification)
    }
    @Test fun relativeTimeNeedsOneUnambiguousExpressionAndValidZone() {
        listOf("5分钟或10分钟后","大约5分钟后","0分钟后","明天5分钟后","5分钟后或10分钟后").forEach {
            assertNull(it,ChineseTimeParser.parse(it,sent,"Asia/Shanghai")?.instant) }
        assertNull(ChineseTimeParser.parse("5分钟后",sent,"invalid")?.instant)
        assertEquals(sent.plusSeconds(300),ChineseTimeParser.parse("5min后",sent,"UTC")?.instant)
        val expired=parse("今天晚上7点30要看见你的科研汇报",Instant.parse("2026-10-10T13:00:00Z"))
        assertEquals(Instant.parse("2026-10-10T11:30:00Z"),expired.event?.task?.deadline?.instant)
    }
}
