package ai.tasksense.core

import org.junit.Test
import org.junit.Assert.*
import java.time.Instant

class PrivacyAcrossSourcesTest {
    private val at=Instant.parse("2026-10-12T01:00:00Z")
    private fun raw(pkg:String,text:String,title:String?=null)=RawNotification(pkg,"synthetic",at,at,"Asia/Shanghai",text=text,title=title)
    @Test fun otpAccountAndFinancialContentAreFilteredAcrossAllSourceNames(){
        val contents=listOf("验证码000000，请勿分享","账户异常登录","本次转账已经到账","Your verification code is 000000")
        for(pkg in listOf("fixture.chat","fixture.parcel","fixture.mail","fixture.unknown"))for(text in contents)
            assertTrue(PrivacyGuard.isSensitive(raw(pkg,text)))
    }
    @Test fun sourceBrandAloneDoesNotDecideWhetherContentIsSensitive(){
        assertFalse(PrivacyGuard.isSensitive(raw("fixture.bank.account","请明天15点提交阶段报告")))
        assertFalse(PrivacyGuard.isSensitive(raw("fixture.alipay","支付宝物流提醒：包裹待取件")))
        assertTrue(PrivacyGuard.isSensitive(raw("fixture.parcel","包裹待取件","账户登录提醒")))
    }
}
