package ai.tasksense.core.quick

import ai.tasksense.core.manual.*
import java.time.*
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** What one sentence means. Every part is shown to the user before anything is saved. */
data class QuickEvent(val title:String,val date:LocalDate?,val time:LocalTime?,val endDate:LocalDate?,val endTime:LocalTime?,
    val place:String?,val bring:String?,val category:ManualCategory) {
    fun draft(zone:ZoneId,lead:Int)=ManualEventDraft(category=category,title=title,date=date?.toString().orEmpty(),time=time?.toString().orEmpty(),
        endDate=endDate?.toString().orEmpty(),endTime=endTime?.toString().orEmpty(),timezone=zone.id,location=place.orEmpty(),materials=bring.orEmpty(),leadMinutes="$lead")
}
/**
 * Reads one typed or spoken sentence. Unlike the parser for notifications it may lean towards the usual meaning
 * ("3点" is the afternoon), because the user sees the result at once and can correct it.
 */
object QuickAdd {
    private const val N="[零〇一二两三四五六七八九十\\d]+"
    private const val DAYPART="凌晨|清晨|早上|早晨|上午|中午|下午|傍晚|晚上|夜里|今晚|明晚|后晚|今早|明早|早|晚"
    private val WEEK="一二三四五六日天"
    private fun number(text:String):Int? {
        text.toIntOrNull()?.let{return it}
        val digits="零一二三四五六七八九";fun one(c:Char)=when(c){'〇'->0;'两'->2;else->digits.indexOf(c).takeIf{it>=0}}
        if('十' in text){val (a,b)=text.split('十',limit=2);val tens=if(a.isEmpty())1 else a.singleOrNull()?.let(::one)?:return null;val ones=if(b.isEmpty())0 else b.singleOrNull()?.let(::one)?:return null;return tens*10+ones}
        return if(text.length==1)one(text[0])else null
    }
    private fun plain(text:String)=text.map{when(it){in '０'..'９'->'0'+(it-'０');'：'->':';'～','~','—','–','－'->'-';'\u3000','\n','\t'->' ';else->it}}.joinToString("").trim()
    private class Scan(var rest:String) {
        /** Takes the first match out of the text and leaves a gap, so that words on both sides do not merge. */
        fun take(pattern:String):MatchResult? = Regex(pattern).find(rest)?.also{rest=rest.replaceRange(it.range,"\u0001")}
    }
    /** "晚上12点" belongs to the night of the day named, so it is the start of the next one. */
    private data class Clock(val time:LocalTime,val part:String?,val sure:Boolean){val midnight get()=time==LocalTime.MIDNIGHT&&part?.contains("晚")==true}

    fun parse(text:String,now:ZonedDateTime):QuickEvent? {
        val source=plain(text).take(300);if(source.isBlank())return null
        val scan=Scan(source);val today=now.toLocalDate()
        val bring=scan.take("(?:记得|要|别忘了?)?(?:带上|带着|带好|带)([^，。,；;！!\u0001]{1,40})")?.groupValues?.get(1)?.trim()?.trimEnd('。')
        var date:LocalDate?=null;var time:LocalTime?=null;var endDate:LocalDate?=null;var endTime:LocalTime?=null;var before=false

        // "2小时后", "半小时后", "20分钟以后": an exact moment.
        val later=scan.take("(?:(\\d+(?:\\.5)?|$N)\\s*个?(半)?\\s*(小时|钟头|分钟)|(半)个?(?:小时|钟头))\\s*(?:之后|以后|后)")
        if(later!=null){val minutes=if(later.groupValues[4].isNotEmpty())30L else {val raw=later.groupValues[1];val value=raw.toDoubleOrNull()?:number(raw)?.toDouble()?:0.0
                ((value+if(later.groupValues[2].isNotEmpty()).5 else 0.0)*if(later.groupValues[3]=="分钟")1 else 60).toLong()}
            val at=now.plusMinutes(minutes).withSecond(0).withNano(0);date=at.toLocalDate();time=at.toLocalTime()}
        // How long it takes, not when.
        val length=scan.take("(?:大概|大约|约|为期|持续|共)?(?:(\\d+(?:\\.5)?|$N)\\s*个?(半)?\\s*(小时|钟头|分钟)|(半)个?(?:小时|钟头))(?!\\s*(?:之?前|以前|内))")?.let{m->
            if(m.groupValues[4].isNotEmpty())30L else {val raw=m.groupValues[1];val value=raw.toDoubleOrNull()?:number(raw)?.toDouble()?:0.0;((value+if(m.groupValues[2].isNotEmpty()).5 else 0.0)*if(m.groupValues[3]=="分钟")1 else 60).toLong()}}

        var hint:String?=null
        if(date==null) {
            val near=scan.take("大后天|后天|明天|今天|明日|今日|(?:今|明|后)(?=(?:晚|早)(?!点))")
            if(near!=null)date=today.plusDays(when(near.value){"大后天"->3L;"后天","后"->2L;"明天","明日","明"->1L;else->0L})
        }
        if(date==null)scan.take("(?:(\\d{4})\\s*年)?\\s*($N)\\s*月\\s*($N)\\s*[日号]?")?.let{m->
            val month=number(m.groupValues[2]);val day=number(m.groupValues[3]);val year=m.groupValues[1].toIntOrNull()
            if(month!=null&&day!=null)date=if(year!=null)safe(year,month,day)else upcoming(today,month,day)}
        if(date==null)scan.take("(?<![\\d:])(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})(?!\\d)")?.let{m->date=safe(m.groupValues[1].toInt(),m.groupValues[2].toInt(),m.groupValues[3].toInt())}
        if(date==null)Regex("(?<![\\d:/-])(\\d{1,2})/(\\d{1,2})(?![\\d:/])").find(scan.rest)?.let{m->upcoming(today,m.groupValues[1].toInt(),m.groupValues[2].toInt())?.let{date=it;scan.rest=scan.rest.replaceRange(m.range,"\u0001")}}
        if(date==null)scan.take("(下下|下|这个?|本|上)?(?:个)?(?:周|星期|礼拜)([$WEEK]|末)")?.let{m->
            val day=if(m.groupValues[2]=="末")6 else if(m.groupValues[2] in "日天")7 else WEEK.indexOf(m.groupValues[2])+1
            val monday=today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            date=when(m.groupValues[1]){"下下"->monday.plusDays(day+13L);"下"->monday.plusDays(day+6L);"这","这个","本"->monday.plusDays(day-1L);"上"->null
                else->today.with(TemporalAdjusters.nextOrSame(DayOfWeek.of(day)))};if(m.groupValues[1].isEmpty()&&date==today)hint="week"}
        if(date==null)scan.take("($N)\\s*(天|个?星期|个?礼拜|周|个月)\\s*(?:之后|以后|后)")?.let{m->number(m.groupValues[1])?.toLong()?.let{n->
            date=if(m.groupValues[2]=="天")today.plusDays(n)else if(m.groupValues[2]=="个月")today.plusMonths(n)else today.plusWeeks(n)}}
        if(date==null)scan.take("元旦|除夕夜?|圣诞(?:节)?|平安夜|情人节|劳动节|五一|国庆(?:节)?|儿童节|教师节")?.let{m->
            date=when(m.value.take(2)){"元旦"->upcoming(today,1,1);"圣诞"->upcoming(today,12,25);"平安"->upcoming(today,12,24);"情人"->upcoming(today,2,14)
                "劳动","五一"->upcoming(today,5,1);"国庆"->upcoming(today,10,1);"儿童"->upcoming(today,6,1);"教师"->upcoming(today,9,10);else->null}}
        if(date==null)scan.take("(下个?|这个?|本)?月底")?.let{m->date=(if(m.groupValues[1].startsWith("下"))today.plusMonths(1)else today).with(TemporalAdjusters.lastDayOfMonth())}
        if(date==null)scan.take("(下个?月)?\\s*($N)\\s*[号日](?!线|楼|门|院|店|机|厅|库|车|航)")?.let{m->number(m.groupValues[2])?.let{day->
            date=if(m.groupValues[1].isNotEmpty())today.plusMonths(1).let{safe(it.year,it.monthValue,day)}
                else (0L..12L).firstNotNullOfOrNull{n->today.plusMonths(n).let{safe(it.year,it.monthValue,day)}?.takeIf{it>=today}}}}

        if(time==null) {
            val first=clock(scan,"");if(first!=null) {
                val second=if(Regex("\u0001\\s*(?:-|到|至)").containsMatchIn(scan.rest))clock(scan,"(?<=\u0001)\\s*(?:-|到|至)\\s*")else null
                time=settle(first,date?:today,now,date==null||date==today)
                if(date!=null&&first.midnight)date=date!!.plusDays(1)
                else if(date==null){date=if(today.atTime(time).atZone(now.zone)<now)today.plusDays(1)else today}
                else if(hint=="week"&&today.atTime(time).atZone(now.zone)<now)date=today.plusWeeks(1)
                if(second!=null){var end=second.time;if(!second.sure&&end<=time!!&&end.hour<12&&end.plusHours(12)>time)end=end.plusHours(12)
                    endTime=end;endDate=if(end>time)date else date!!.plusDays(1)}
            }
        }
        if(length!=null&&time!=null&&endTime==null&&length in 1..720){val end=date!!.atTime(time).plusMinutes(length);endDate=end.toLocalDate();endTime=end.toLocalTime()}
        if(scan.take("(?<=\u0001)\\s*(?:之前|以前|前|截止)")!=null)before=true

        val words=scan.rest;var place:String?=null;var body=words
        fun tidy(value:String)=value.replace("\u0001"," ").trim().trim(',','，','。','.','、',';','；','!','！',' ')
        val verbs="开会|开|参加|交|取|拿|办|找|见|吃|上课|上|买|看|打|领|还|面试|签|做|听|考|讨论|集合|举行|碰头|聊|体检|报到|接|送|寄|修|跑|练|写|答辩|汇报|约"
        Regex("地点\\s*(?:是|在|:)?\\s*([^，。,；;\u0001]{1,30})").find(body)?.let{place=it.groupValues[1].trim();body=body.replaceRange(it.range,"\u0001")}
        if(place==null)Regex("(?:在|去|到)\\s*([^，。,；;\u0001]{2,20}?)\\s*(?=(?:$verbs)[^，。,；;\u0001]*)").find(body)?.let{place=it.groupValues[1].trim();body=body.replaceRange(it.range,"\u0001")}
        if(place==null)Regex("在\\s*([^，。,；;\u0001]{2,20})(?=[，。,；;\u0001]|$)").find(body)?.let{place=it.groupValues[1].trim();body=body.replaceRange(it.range,"\u0001")}
        // "万达吃火锅", "图书馆听讲座": a place right before what happens there.
        if(place==null)Regex("(?:^|[\u0001，,])\\s*((?:[\u4e00-\u9fa5A-Za-z]{1,8}(?:馆|楼|室|厅|场|店|院|校区|中心|广场|公园|机场|站|餐厅|食堂|操场)|万达|海底捞)\\d{0,4})\\s*(?:的(?=飞机|航班|高铁|火车))?(?=(?:$verbs|飞机|航班)[^，。,；;\u0001]*)").find(body)?.let{m->place=m.groupValues[1];body=body.replaceRange(m.groups[1]!!.range,"\u0001")}
        val fillers=Regex("^(?:请|麻烦)?(?:提醒我|帮我|记一下|安排|添加|我要|我得|我|记得|别忘了?|要|得|需要|有个|有一个|有(?=会|课|考试|面试|讲座|活动)|是|的|于|就|会(?=去|有))+")
        val pieces=body.split('\u0001','，',',','。','；',';').map{tidy(it).replace(fillers,"").trim()}.filter{it.isNotEmpty()&&it !in setOf("前","之前","以前","后","到","至","在","去")}
        if(place==null&&pieces.size>1)pieces.drop(1).firstOrNull{Regex("^\\S{1,20}(?:楼|室|厅|馆|教室|校区|大厦|办公室|食堂|中心|店|站|广场|公园)\\s*\\d*$|^\\S{1,12}\\d{2,4}$").matches(it)}?.let{place=it}
        val title=pieces.filter{it!=place}.joinToString("，").ifEmpty{if(place!=null)"去$place"else ""}.take(120)
        val deadline=before||Regex("截止|提交|上交|交[^流通谈]|^交|完成|写|买|回复|回[^家来校]|还书|归还|取|打电话|寄|缴|报名|预约|订|修改|整理|准备|复习|洗|发给|发邮件").containsMatchIn(title)
        val meeting=Regex("会$|会议|组会|例会|开会|班会|面试|讨论|约谈|答辩|讲座|汇报|宣讲|课$|上课").containsMatchIn(title)
        val category=if(before)ManualCategory.TASK else if(meeting)ManualCategory.MEETING else if(deadline||time==null)ManualCategory.TASK else ManualCategory.PERSONAL_EVENT
        // A task has one moment. Its length would only confuse the reminder.
        if(category==ManualCategory.TASK){endDate=null;endTime=null}
        return QuickEvent(title,date,time,endDate,endTime,place?.takeIf(String::isNotBlank),bring?.takeIf(String::isNotBlank),category)
    }
    private fun safe(year:Int,month:Int,day:Int)=runCatching{LocalDate.of(year,month,day)}.getOrNull()
    /** A date without a year is the next one to come. */
    private fun upcoming(today:LocalDate,month:Int,day:Int)=(0..4).firstNotNullOfOrNull{safe(today.year+it,month,day)?.takeIf{d->d>=today}}
    private fun clock(scan:Scan,lead:String):Clock? {
        scan.take("$lead($DAYPART)?\\s*的?\\s*(\\d{1,2}):(\\d{2})(?!\\d)")?.let{m->return clock(m.groupValues[1],m.groupValues[2].toInt(),m.groupValues[3].toInt(),true)?.let{it.copy(sure=it.sure||m.groupValues[2].startsWith("0"))}}
        scan.take("$lead($DAYPART)?\\s*的?\\s*(?!一点(?:都|也|儿|不|小))($N)\\s*[点點时](?!间|候|评)(?:\\s*(半|一刻|三刻|整|钟|$N)(?![起同块直定般个家])\\s*分?)?钟?")?.let{m->
            val hour=number(m.groupValues[2])?:return null
            val minute=when(val tail=m.groupValues[3]){"","整","钟"->0;"半"->30;"一刻"->15;"三刻"->45;else->number(tail)?:0}
            return clock(m.groupValues[1],hour,minute,false)}
        // "早八", "晚七点": the student way of saying it.
        if(lead.isEmpty())scan.take("(早|晚)([六七八九十])(?![\\u4e00-\\u9fa5]?[点:])")?.let{m->return clock(m.groupValues[1],number(m.groupValues[2])!!,0,false)}
        // "中午" alone is noon. "下午" alone stays without a clock, because no time was said.
        if(lead.isEmpty())scan.take("中午")?.let{return Clock(LocalTime.NOON,"中午",true)}
        if(lead.isEmpty())scan.take(DAYPART.replace("|早|晚",""))
        return null
    }
    private fun clock(part:String,hour:Int,minute:Int,digital:Boolean):Clock? {
        if(hour !in 0..24||minute !in 0..59)return null
        val late=part.contains("晚")||part in setOf("下午","傍晚","夜里")
        val h=when{hour==24->0;late&&hour in 1..11->if(part=="夜里"&&hour<5)hour else hour+12;part=="中午"&&hour in 1..4->hour+12;part=="凌晨"&&hour==12->0;late&&part.contains("晚")&&hour==12->0;else->hour}
        return Clock(LocalTime.of(h%24,minute),part.ifEmpty{null},part.isNotEmpty()||hour>12||hour==0||digital&&hour>=8)
    }
    /** Without 上午 or 下午: 1 to 7 is the afternoon or evening; today, a time that is over means the later half of the day. */
    private fun settle(clock:Clock,date:LocalDate,now:ZonedDateTime,today:Boolean):LocalTime {
        val time=clock.time;if(clock.sure||time.hour>=12)return time
        if(time.hour in 1..7)return time.plusHours(12)
        return if(today&&date.atTime(time).atZone(now.zone)<now&&date.atTime(time.plusHours(12)).atZone(now.zone)>now)time.plusHours(12)else time
    }
}
