package ai.tasksense.core.recognition

import java.time.*
import java.time.temporal.TemporalAdjusters

/** Civil time extraction, never a guess at an unspecified deadline or a range endpoint. */
object ChineseTimeParser {
    private const val NUMBER = "(?:\\d{1,2}|[零〇一二两三四五六七八九十]{1,3})"
    private val datePattern = Regex("20[0-9]{2}[-/年]\\d{1,2}[-/月]\\d{1,2}日?|(?<!\\d)\\d{1,2}月\\d{1,2}(?:日|号)?|大后天|后天|明天|明日|明儿|明早|明晚|今天|今日|今早|今晚|(?:下周|本周|这周|周|星期|礼拜)[一二三四五六日天]")
    private val clockPattern = Regex("(?<![\\d])($NUMBER)(?:[:：](\\d{2})(?!\\d)|[点时](?:($NUMBER)分?(?!刻)|(半|一刻|三刻))?)(?!\\d)")
    private val periodPattern = Regex("凌晨|早晨|早上|上午|中午|下午|傍晚|晚上|晚间|早|晚")

    fun parse(text: String, anchor: Instant, timezone: String): TemporalField? {
        val source = text.take(4096)
        fun unknown(expression: String) = TemporalField(timezone = timezone, originalExpression = expression.take(80))
        val zone = runCatching { ZoneId.of(timezone) }.getOrNull() ?: return unknown(source)
        val local = anchor.atZone(zone)
        val dates = datePattern.findAll(source).toList()
        val clocks = clockPattern.findAll(source).toList()
        val relative = Regex("(?<![\\d])($NUMBER)\\s*(分钟|min|minutes?|小时|hours?)\\s*(后|以后|later)", RegexOption.IGNORE_CASE).findAll(source).toList()
        if (relative.isNotEmpty()) {
            if (relative.size != 1 || dates.isNotEmpty() || clocks.isNotEmpty() ||
                Regex("到|至|或|大约|差不多|左右").containsMatchIn(source.substring(0,relative.first().range.first)))
                return unknown(relative.joinToString(" ") { it.value })
            val match=relative.single()
            val amount=number(match.groupValues[1])
            if(amount !in 1..99)return unknown(match.value)
            val seconds=amount * if(match.groupValues[2] in setOf("小时","hour","hours")) 3600L else 60L
            val target=anchor.plusSeconds(seconds).atZone(zone)
            return TemporalField(target.toLocalDate(),target.toLocalTime(),timezone,TimePrecision.EXACT,target.toInstant(),match.value)
        }
        if (dates.isEmpty() && clocks.isEmpty()) {
            val vague = Regex("下周|本周|这周|下个月|半点|下班前|稍后|晚些时候").find(source)
            return vague?.let { unknown(it.value) }
        }
        // Multiple dates/clocks may be a range, alternatives, or old/new values. The caller first isolates a target.
        if (dates.map { it.value }.distinct().size > 1 || clocks.size > 1)
            return unknown((dates + clocks).sortedBy { it.range.first }.joinToString(" ") { it.value })
        val dateMatch = dates.firstOrNull()
        val clock = clocks.singleOrNull()
        var invalid = false
        val date = dateMatch?.let { match ->
            val value = match.value
            runCatching {
                when {
                    value.startsWith("20") -> {
                        val values = Regex("\\d+").findAll(value).map { it.value.toInt() }.toList()
                        LocalDate.of(values[0], values[1], values[2])
                    }
                    value.contains("月") -> {
                        val values = Regex("\\d+").findAll(value).map { it.value.toInt() }.toList()
                        LocalDate.of(local.year, values[0], values[1])
                    }
                    value == "大后天" -> local.toLocalDate().plusDays(3)
                    value == "后天" -> local.toLocalDate().plusDays(2)
                    value.startsWith("明") -> local.toLocalDate().plusDays(1)
                    value.startsWith("今") -> local.toLocalDate()
                    else -> {
                        val day = "一二三四五六日".indexOf(value.last().toString().replace("天", "日")) + 1
                        val monday = local.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                        when {
                            value.startsWith("下周") -> monday.plusWeeks(1).plusDays((day - 1).toLong())
                            value.startsWith("本周") || value.startsWith("这周") -> monday.plusDays((day - 1).toLong())
                            else -> local.toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.of(day)))
                        }
                    }
                }
            }.getOrElse { invalid = true; null }
        }
        var period: String? = null
        val time = clock?.let { match ->
            val prefix = source.substring(0, match.range.first).takeLast(12)
            period = periodPattern.findAll(prefix).lastOrNull()?.value
            // A preceding sentence's day part must not qualify this clock.
            if (!Regex("(?:凌晨|早晨|早上|上午|中午|下午|傍晚|晚上|晚间|早|晚)\\s*$").containsMatchIn(prefix)) period = null
            var hour = number(match.groupValues[1])
            val minute = when (match.groupValues[4]) {
                "半" -> 30; "一刻" -> 15; "三刻" -> 45
                else -> (match.groupValues[2].ifEmpty { match.groupValues[3] }).let { if (it.isEmpty()) 0 else number(it) }
            }
            if (period in setOf("下午", "傍晚", "晚上", "晚间", "晚") && hour in 1..11) hour += 12
            if (period == "中午" && hour in 1..10) hour += 12
            if (period == "凌晨" && hour == 12) hour = 0
            if ((period in setOf("早", "早晨", "早上", "上午") && hour > 12) ||
                (period in setOf("晚上", "晚间", "晚") && hour == 12)) {
                invalid = true; null
            } else runCatching { LocalTime.of(hour, minute) }.getOrElse { invalid = true; null }
        }
        val expression = listOfNotNull(dateMatch?.value, period, clock?.value).distinct().joinToString(" ")
        if (invalid) return unknown(expression)
        val instant = if (date != null && time != null) {
            val civil = LocalDateTime.of(date, time)
            val offsets = zone.rules.getValidOffsets(civil)
            if (offsets.size == 1) civil.toInstant(offsets.single()) else null
        } else null
        return TemporalField(date, time, timezone, when {
            instant != null -> TimePrecision.EXACT
            date != null && time == null -> TimePrecision.DATE_ONLY
            date == null && time != null -> TimePrecision.TIME_ONLY
            else -> TimePrecision.UNKNOWN
        }, instant, expression.take(80).takeIf(String::isNotBlank))
    }

    private fun number(value: String): Int {
        value.toIntOrNull()?.let { return it }
        val digits = mapOf('零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
        val tens = value.indexOf('十')
        return if (tens >= 0) (if (tens == 0) 1 else digits[value[0]] ?: return -1) * 10 +
            (if (tens + 1 < value.length) digits[value[tens + 1]] ?: return -1 else 0)
        else if (value.length == 1) digits[value[0]] ?: -1 else -1
    }
}
