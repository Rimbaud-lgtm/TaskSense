package ai.tasksense.core.recognition

import ai.tasksense.core.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class RecognitionAdditionalTest {
    private fun input(text:String,title:String?=null)=AnalysisInput("obs","family","fixture.additional",SourceKind.DEBUG_FIXTURE,
        Instant.parse("2026-10-08T02:00:00Z"),Instant.parse("2026-10-08T02:00:00Z"),"Asia/Shanghai",text,title)
    @Test fun hiddenTextIsUnknownInsteadOfOrdinaryChat(){
        assertEquals(Classification.UNKNOWN,RuleBasedExtractor().recognize(input("内容已隐藏")).classification)
    }
    @Test fun namedMaterialsAreExtractedWithoutCopyingTheEntireMessage(){
        val r=RuleBasedExtractor().recognize(input("请明天17点提交示例申请，所需材料：示例数据表、导师意见。附言不保存"))
        assertTrue(r.event!!.task!!.materials.containsAll(listOf("示例数据表","导师意见")))
        assertFalse(r.event!!.task!!.requirements!!.contains("附言"))
    }
    @Test fun brandNameAloneIsNotAFinancialTransaction(){
        assertFalse(PrivacyGuard.isSensitive(RawNotification("fixture","key",Instant.EPOCH,Instant.EPOCH,"UTC",
            title="支付宝",text="包裹到站，取件码8-1234")))
        assertTrue(PrivacyGuard.isSensitive(RawNotification("fixture","key",Instant.EPOCH,Instant.EPOCH,"UTC",
            title="支付宝",text="支付成功，交易金额100元")))
    }
}
