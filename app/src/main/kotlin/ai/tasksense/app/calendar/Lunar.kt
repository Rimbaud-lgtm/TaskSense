package ai.tasksense.app.calendar

import java.time.*
import java.util.concurrent.ConcurrentHashMap

private val cache=ConcurrentHashMap<LocalDate,String>()
/** The system lunar calendar is slow, so every date is converted once and kept. */
internal fun lunarDay(date:LocalDate):String=cache.getOrPut(date){computeLunar(date)}
internal fun cachedLunar(date:LocalDate):String?=cache[date]
private fun computeLunar(date:LocalDate):String=runCatching{
    val c=android.icu.util.ChineseCalendar().apply{timeInMillis=date.atTime(12,0).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()}
    val day=c.get(android.icu.util.Calendar.DAY_OF_MONTH)
    val month=c.get(android.icu.util.Calendar.MONTH)+1
    val digits=listOf("一","二","三","四","五","六","七","八","九","十")
    when(day){1->(if(c.get(android.icu.util.Calendar.IS_LEAP_MONTH)==1)"闰"else "")+listOf("正","二","三","四","五","六","七","八","九","十","冬","腊")[month-1]+"月"
        in 2..10->"初"+digits[day-1];in 11..19->"十"+digits[day-11];20->"二十";in 21..29->"廿"+digits[day-21];30->"三十";else->""}
}.getOrDefault("")
