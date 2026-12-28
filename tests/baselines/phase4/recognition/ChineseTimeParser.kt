package ai.tasksense.core.recognition

import java.time.*
import java.time.temporal.TemporalAdjusters

object ChineseTimeParser {
    fun parse(text: String, anchor: Instant, timezone: String): TemporalField? {
        val zone = runCatching { ZoneId.of(timezone) }.getOrNull() ?: return TemporalField(timezone = timezone)
        val local = anchor.atZone(zone)
        val iso = Regex("(20[0-9]{2})[-/年](\\d{1,2})[-/月](\\d{1,2})日?").find(text)
        val monthDay = Regex("(?<!\\d)(\\d{1,2})月(\\d{1,2})(?:日|号)?").find(text)
        var expression: String? = null
        var invalid = false
        val date: LocalDate? = when {
            iso != null -> {
                expression = iso.value
                runCatching { LocalDate.of(iso.groupValues[1].toInt(), iso.groupValues[2].toInt(), iso.groupValues[3].toInt()) }
                    .getOrElse { invalid = true; null }
            }
            monthDay != null -> {
                expression = monthDay.value
                runCatching { LocalDate.of(local.year, monthDay.groupValues[1].toInt(), monthDay.groupValues[2].toInt()) }
                    .getOrElse { invalid = true; null }
            }
            text.contains("大后天") -> { expression = "大后天"; local.toLocalDate().plusDays(3) }
            text.contains("后天") -> { expression = "后天"; local.toLocalDate().plusDays(2) }
            text.contains("明天") -> { expression = "明天"; local.toLocalDate().plusDays(1) }
            text.contains("今天") || text.contains("今晚") -> {
                expression = if(text.contains("今晚")) "今晚" else "今天"; local.toLocalDate()
            }
            else -> {
                val weekday = Regex("(下周|本周|这周|周|星期|礼拜)([一二三四五六日天])").find(text)
                weekday?.let {
                    expression = it.value
                    val day = "一二三四五六日".indexOf(it.groupValues[2].replace("天", "日")) + 1
                    val monday = local.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                    when(it.groupValues[1]) {
                        "下周" -> monday.plusWeeks(1).plusDays((day - 1).toLong())
                        "本周", "这周" -> monday.plusDays((day - 1).toLong())
                        else -> local.toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.of(day)))
                    }
                }
            }
        }
        val clock = Regex("(?:(凌晨|早上|上午|中午|下午|傍晚|晚上)\\s*)?(?<!\\d)(\\d{1,2}|[零〇一二两三四五六七八九十]{1,3})(?::|：|点|时)(?:(\\d{1,2}|[零〇一二两三四五六七八九十]{1,3})分?|(半))?(?!\\d)").find(text)
        val time = clock?.let {
            var hour = number(it.groupValues[2])
            val minute = if(it.groupValues[4] == "半") 30 else if(it.groupValues[3].isEmpty()) 0 else number(it.groupValues[3])
            val period = it.groupValues[1]
            if (period in setOf("下午", "傍晚", "晚上") && hour in 1..11) hour += 12
            if (period == "中午" && hour in 1..10) hour += 12
            if (period == "凌晨" && hour == 12) hour = 0
            if (period in setOf("上午", "早上") && hour > 12) { invalid = true; null }
            else runCatching { LocalTime.of(hour, minute) }.getOrElse { invalid = true; null }
        }
        if (date == null && clock == null && !invalid) return null
        if (invalid) return TemporalField(timezone = timezone, originalExpression = listOfNotNull(expression, clock?.value).joinToString(" "))
        val instant = if(date != null && time != null) {
            val civil = LocalDateTime.of(date, time)
            val offsets = zone.rules.getValidOffsets(civil)
            if(offsets.size == 1) civil.toInstant(offsets.single()) else null
        } else null
        return TemporalField(date, time, timezone,
            when { date != null && time != null && instant != null -> TimePrecision.EXACT
                date != null && time == null -> TimePrecision.DATE_ONLY
                date == null && time != null -> TimePrecision.TIME_ONLY
                else -> TimePrecision.UNKNOWN },
            instant, listOfNotNull(expression, clock?.value).joinToString(" ").takeIf(String::isNotBlank))
    }
    private fun number(value: String): Int {
        value.toIntOrNull()?.let { return it }
        val digits = mapOf('零' to 0,'〇' to 0,'一' to 1,'二' to 2,'两' to 2,'三' to 3,'四' to 4,'五' to 5,'六' to 6,'七' to 7,'八' to 8,'九' to 9)
        val tens = value.indexOf('十')
        return if(tens >= 0) (if(tens == 0) 1 else digits[value[0]] ?: 0) * 10 +
            (if(tens + 1 < value.length) digits[value[tens+1]] ?: 0 else 0)
        else digits[value.firstOrNull()] ?: -1
    }
}
