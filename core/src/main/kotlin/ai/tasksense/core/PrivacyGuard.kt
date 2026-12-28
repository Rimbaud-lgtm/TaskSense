package ai.tasksense.core

/** Conservative exclusion is a privacy filter, never a task classifier. */
object PrivacyGuard {
    private val sensitive = Regex(
        "验证码|校验码|动态口令|一次性密码|密码重置|重置密码|安全验证|安全提醒|登录验证|登录提醒|异常登录|" +
            "支付|付款|收款|转账|交易|银行卡|信用卡|账户|账号|余额|银行|账单|" +
            "\\b(otp|verification\\s*code|security\\s*code|password|payment|bank|transaction|sign.?in|log.?in|account)\\b",
        RegexOption.IGNORE_CASE,
    )
    fun isSensitive(raw: RawNotification): Boolean =
        listOfNotNull(raw.title, raw.text, raw.bigText)
            .plus(raw.messages.mapNotNull { it.text }).plus(raw.textLines).any {
                // A platform brand is not itself a payment event. Payment/account/OTP cues still apply.
                sensitive.containsMatchIn(it.replace("支付宝", ""))
            }

    fun redactFixture(value: String?): String? = value?.let {
        it.replace(Regex("(?i)https?://\\S+"), "[链接]")
            .replace(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), "[邮箱]")
            .replace(Regex("(?<!\\d)1[3-9]\\d{9}(?!\\d)"), "[手机号]")
            .replace(Regex("(取件码|提货码|取货码)\\s*[:：]?\\s*[A-Za-z0-9-]+"), "$1：[已遮挡]")
            .replace(Regex("(?i)(运单号|运单|物流单号|tracking)\\s*[:：]?\\s*[A-Za-z0-9-]+"), "$1：[已遮挡]")
            .replace(Regex("\\b[A-Za-z]*\\d{8,}[A-Za-z0-9]*\\b"), "[长编号]")
            .take(1024)
    }
}
