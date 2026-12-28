package ai.tasksense.core.calendar

import ai.tasksense.core.island.LiveEntry
import ai.tasksense.core.recognition.EntityType
import java.time.*
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Times are plain text ("08:00") so that a saved timetable stays readable by later versions. Weekday 1 is Monday. */
data class Course(val id:String="",val name:String="",val place:String?=null,val teacher:String?=null,val weekday:Int=1,
    val start:String="08:00",val end:String="09:35",val weeks:List<Int> = emptyList())
/** The whole term is one small record. Single lessons are worked out when needed, not stored one by one. */
data class Timetable(val firstMonday:String="",val zone:String="",val courses:List<Course> = emptyList(),
    val skipped:Set<String> = emptySet(),val remind:Boolean=true,val periods:Periods=Periods()) {
    val empty get()=courses.isEmpty()||firstMonday.isEmpty()
}
data class Lesson(val id:String,val course:Course,val start:ZonedDateTime,val end:ZonedDateTime) {
    fun live()=LiveEntry(id,course.name,start.toInstant(),end.toInstant(),false,course.place,lesson=true)
    fun busy()=Busy(id,course.name,start.toInstant(),end.toInstant(),true)
}
object Lessons {
    const val PREFIX="lesson:"
    fun isLesson(id:String)=id.startsWith(PREFIX)
    /** [zone] is where the user looks from; the lesson itself keeps the zone of the school. */
    fun on(table:Timetable?,date:LocalDate,zone:ZoneId):List<Lesson> = between(table,date,date,zone)
    fun between(table:Timetable?,from:LocalDate,to:LocalDate,zone:ZoneId):List<Lesson> {
        if(table==null||table.empty)return emptyList()
        val monday=LocalDate.parse(table.firstMonday);val home=runCatching{ZoneId.of(table.zone)}.getOrDefault(zone)
        return table.courses.flatMap{course->
            val start=LocalTime.parse(course.start);val end=LocalTime.parse(course.end)
            course.weeks.mapNotNull{week->
                val day=monday.plusWeeks(week-1L).plusDays(course.weekday-1L);val id="$PREFIX${course.id}@$day"
                if(id in table.skipped||day<from.minusDays(1)||day>to.plusDays(1))return@mapNotNull null
                val begin=day.atTime(start).atZone(home).withZoneSameInstant(zone)
                Lesson(id,course,begin,day.atTime(end).atZone(home).withZoneSameInstant(zone)).takeIf{begin.toLocalDate() in from..to}
            }
        }.sortedWith(compareBy<Lesson>{it.start.toInstant()}.thenBy{it.id})
    }
    fun all(table:Timetable?,zone:ZoneId):List<Lesson> {
        if(table==null||table.empty)return emptyList()
        val monday=LocalDate.parse(table.firstMonday);val last=table.courses.maxOf{it.weeks.maxOrNull()?:1}
        return between(table,monday.minusDays(1),monday.plusWeeks(last.toLong()).plusDays(1),zone)
    }
    fun dayItem(lesson:Lesson,now:ZonedDateTime)=DayItem(lesson.id,lesson.course.name,EntityType.MEETING,lesson.start,lesson.end,
        when{lesson.start>now->DayStatus.AHEAD;lesson.end>now->DayStatus.STARTED;else->DayStatus.PASSED},lesson.start.toLocalDate(),lesson.course.place)
    fun weekOf(table:Timetable,date:LocalDate)=(ChronoUnit.DAYS.between(LocalDate.parse(table.firstMonday),date).let{Math.floorDiv(it,7L)}+1).toInt()
    /** "1 到 16 周", "1 到 15 周，单周", "3、5、9 周" */
    fun weeksText(weeks:List<Int>):String {
        val list=weeks.distinct().sorted();if(list.isEmpty())return "没有选周"
        if(list.size==1)return "第 ${list[0]} 周"
        val step=list[1]-list[0]
        if(list.zipWithNext().all{(a,b)->b-a==step})when(step){1->return "${list.first()} 到 ${list.last()} 周";2->if(list.size>2)return "${list.first()} 到 ${list.last()} 周，"+if(list[0]%2==1)"单周"else "双周"}
        val parts=mutableListOf<IntRange>();list.forEach{week->val open=parts.lastOrNull();if(open!=null&&open.last==week-1)parts[parts.lastIndex]=open.first..week else parts+=week..week}
        return parts.joinToString("、"){if(it.first==it.last)"${it.first}"else "${it.first} 到 ${it.last}"}+" 周"
    }
}

/** What was understood, plus lines that were not. Nothing is guessed silently. */
data class ImportedTable(val courses:List<Course>,val firstMonday:LocalDate?,val zone:String?,val unread:List<String> = emptyList())
/** Start of each class period and how long one lasts. Schools differ, so the user can change it. */
data class Periods(val starts:List<String> = listOf("08:00","08:50","10:00","10:50","14:00","14:50","16:00","16:50","19:00","19:50","20:40","21:30"),val minutes:Int=45) {
    fun span(first:Int,last:Int):Pair<String,String>? {
        if(first !in 1..starts.size||last !in first..starts.size)return null
        return starts[first-1] to LocalTime.parse(starts[last-1]).plusMinutes(minutes.toLong()).toString()
    }
}
object TimetableText {
    private val dayWord=Regex("(?:周|星期|礼拜)\\s*([一二三四五六日天1-7])")
    private val clockSpan=Regex("(\\d{1,2}:\\d{2})\\s*(?:-|到|至)\\s*(\\d{1,2}:\\d{2})")
    private val periodSpan=Regex("第?\\s*(\\d{1,2})(?:\\s*(?:-|到|至|、|,)\\s*(\\d{1,2}))*\\s*节")
    private val weekPart=Regex("第?\\s*((?:\\d{1,2}(?:\\s*(?:-|到|至)\\s*\\d{1,2})?\\s*[,、]\\s*)*\\d{1,2}(?:\\s*(?:-|到|至)\\s*\\d{1,2})?)\\s*周")
    fun weekday(text:String)=when(text){"日","天","7"->7;else->"一二三四五六".indexOf(text).takeIf{it>=0}?.plus(1)?:text.toInt()}
    private fun plain(text:String)=text.map{when(it){in '０'..'９'->'0'+(it-'０');'：'->':';'～','~','—','–','－'->'-';'，'->',';'（'->'(';'）'->')';'\u3000','\t'->' ';else->it}}.joinToString("")
    /** One course per line: 周四 1、2节 机器学习 教二105 1-16周 单周 */
    fun parse(text:String,periods:Periods=Periods()):ImportedTable {
        val unread=mutableListOf<String>();val found=mutableListOf<Course>()
        text.lines().map(String::trim).filter(String::isNotEmpty).take(200).forEach{line->
            val source=plain(line);val day=dayWord.find(source);val clock=clockSpan.find(source);val period=if(clock==null)periodSpan.find(source)else null
            val numbers=period?.let{Regex("\\d{1,2}").findAll(it.value).map{n->n.value.toInt()}.toList()}
            val span=clock?.let{runCatching{LocalTime.parse(it.groupValues[1].padStart(5,'0')).toString() to LocalTime.parse(it.groupValues[2].padStart(5,'0')).toString()}.getOrNull()?.takeIf{p->p.first<p.second}}
                ?:numbers?.let{periods.span(it.min(),it.max())}
            if(day==null||span==null){unread+=line;return@forEach}
            var rest=source.replaceFirst(day.value," ");(clock?:period)?.let{rest=rest.replaceFirst(it.value," ")}
            val week=weekPart.find(rest);val odd=Regex("单周|\\(单\\)|[(,]单[),]?").containsMatchIn(rest);val even=Regex("双周|\\(双\\)|[(,]双[),]?").containsMatchIn(rest)
            val weeks=(week?.groupValues?.get(1)?.let(::weeks)?:(1..16).toList()).filter{!odd||it%2==1}.filter{!even||it%2==0}
            week?.let{rest=rest.replaceFirst(it.value," ")}
            rest=rest.replace(Regex("单周|双周|\\([单双]\\)")," ")
            val words=rest.split(' ',',','，','|','/',';','；').map{it.trim()}.filter{it.isNotEmpty()&&it !in setOf("(",")","单","双")}
            val name=words.firstOrNull();if(name==null||weeks.isEmpty()){unread+=line;return@forEach}
            val place=words.drop(1).firstOrNull{word->word.any(Char::isDigit)||Regex("楼|教|室|馆|厅|场|区").containsMatchIn(word)}
            val teacher=words.drop(1).firstOrNull{it!=place}
            found+=Course("",name.take(60),place?.take(60),teacher?.take(30),weekday(day.groupValues[1]),span.first,span.second,weeks)
        }
        return ImportedTable(number(found),null,null,unread)
    }
    private fun weeks(text:String)=text.split(',','、').flatMap{part->val ends=Regex("\\d{1,2}").findAll(part).map{it.value.toInt()}.toList()
        if(ends.isEmpty()||ends.first()>ends.last())emptyList()else (ends.first()..ends.last()).toList()}.filter{it in 1..60}.distinct().sorted()
    internal fun number(courses:List<Course>)=courses.distinct().sortedWith(compareBy<Course>{it.weekday}.thenBy{it.start}.thenBy{it.name}).mapIndexed{index,course->course.copy(id="c${index+1}")}
}
/** Calendar files as exported by WakeUp, school systems and calendar apps. Only weekly patterns and single dates are read. */
object TimetableIcs {
    private class Event {val fields=mutableMapOf<String,Pair<String,String>>();val skip=mutableListOf<String>()}
    fun parse(text:String,here:ZoneId):ImportedTable {
        // Long lines are folded with a leading blank.
        val lines=text.replace("\r\n","\n").replace("\r","\n").replace("\n ","").replace("\n\t","").lines()
        val events=mutableListOf<Event>();var open:Event?=null;var inner=0
        for(line in lines) {
            when {
                line=="BEGIN:VEVENT"->{open=Event();inner=0};line=="END:VEVENT"->{open?.let(events::add);open=null}
                open==null->Unit;line.startsWith("BEGIN:")->inner++;line.startsWith("END:")->inner--
                inner==0->{val cut=colon(line);if(cut>0){val head=line.substring(0,cut);val name=head.substringBefore(';').uppercase()
                    if(name=="EXDATE")open.skip+=line.substring(cut+1).split(',')else open.fields.putIfAbsent(name,head to line.substring(cut+1))}}
            }
        }
        require(events.isNotEmpty()){"No events"}
        val unread=mutableListOf<String>();var zoneName:String?=null
        data class Slot(val name:String,val place:String?,val teacher:String?,val start:LocalTime,val end:LocalTime)
        val days=linkedMapOf<Slot,MutableSet<LocalDate>>()
        events.take(2000).forEach{event->
            val title=event.fields["SUMMARY"]?.second?.let(::unescape)?.trim().orEmpty()
            val begin=event.fields["DTSTART"]?.let{time(it,here)};val finish=event.fields["DTEND"]?.let{time(it,here)}
            if(title.isEmpty()||begin==null||finish==null||begin.first.toLocalDate()!=finish.first.toLocalDate()||finish.first<=begin.first){unread+=title.ifEmpty{"没有名字的一项"};return@forEach}
            zoneName=zoneName?:begin.second
            val dates=dates(event,begin.first);if(dates==null){unread+=title;return@forEach}
            val (place,teacher)=place(event)
            days.getOrPut(Slot(title.take(60),place,teacher,begin.first.toLocalTime(),finish.first.toLocalTime())){sortedSetOf()}+=dates
        }
        val first=days.values.flatten().minOrNull()?.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))?:return ImportedTable(emptyList(),null,null,unread)
        val courses=days.flatMap{(slot,dates)->dates.groupBy{it.dayOfWeek.value}.map{(day,list)->
            Course("",slot.name,slot.place,slot.teacher,day,slot.start.toString(),slot.end.toString(),list.map{(ChronoUnit.DAYS.between(first,it)/7+1).toInt()}.filter{it in 1..60}.sorted())}}
        return ImportedTable(TimetableText.number(courses.filter{it.weeks.isNotEmpty()}),first,zoneName,unread.distinct())
    }
    private fun colon(line:String):Int{var quoted=false;line.forEachIndexed{index,c->if(c=='"')quoted=!quoted else if(c==':'&&!quoted)return index};return -1}
    private fun unescape(text:String)=text.replace("\\n","\n").replace("\\N","\n").replace("\\,",",").replace("\\;",";").replace("\\\\","\\")
    /** WakeUp puts "place teacher" into LOCATION and repeats details in DESCRIPTION. */
    private fun place(event:Event):Pair<String?,String?> {
        val words=event.fields["LOCATION"]?.second?.let(::unescape)?.trim()?.split(Regex("\\s+")).orEmpty().filter(String::isNotEmpty)
        if(words.isEmpty())return null to null
        val last=words.last();val named=words.size>1&&last.length in 2..4&&last.none(Char::isDigit)&&!Regex("楼|室|馆|厅|场|区").containsMatchIn(last)
        return (if(named)words.dropLast(1)else words).joinToString(" ").take(60) to if(named)last else null
    }
    private fun time(field:Pair<String,String>,here:ZoneId):Pair<LocalDateTime,String>? = runCatching {
        val value=field.second.trim();if(!value.contains('T'))return null
        val at=LocalDateTime.of(LocalDate.of(value.substring(0,4).toInt(),value.substring(4,6).toInt(),value.substring(6,8).toInt()),LocalTime.of(value.substring(9,11).toInt(),value.substring(11,13).toInt()))
        if(value.endsWith("Z"))at.atOffset(ZoneOffset.UTC).atZoneSameInstant(here).toLocalDateTime() to here.id
        else {val zone=Regex("TZID=\"?([^;:\"]+)").find(field.first)?.groupValues?.get(1)?.let{runCatching{ZoneId.of(it).id}.getOrNull()};at to (zone?:here.id)}
    }.getOrNull()
    private fun dates(event:Event,begin:LocalDateTime):List<LocalDate>? {
        val skipped=event.skip.mapNotNull{runCatching{LocalDate.of(it.substring(0,4).toInt(),it.substring(4,6).toInt(),it.substring(6,8).toInt())}.getOrNull()}.toSet()
        val rule=event.fields["RRULE"]?.second?:return listOf(begin.toLocalDate())
        val parts=rule.split(';').associate{it.substringBefore('=').uppercase() to it.substringAfter('=')}
        if(parts["FREQ"]!="WEEKLY")return null
        val step=(parts["INTERVAL"]?.toIntOrNull()?:1).coerceAtLeast(1);val count=parts["COUNT"]?.toIntOrNull()
        val until=parts["UNTIL"]?.let{runCatching{LocalDate.of(it.substring(0,4).toInt(),it.substring(4,6).toInt(),it.substring(6,8).toInt())}.getOrNull()}
        val names=listOf("MO","TU","WE","TH","FR","SA","SU")
        val week=parts["BYDAY"]?.split(',')?.map{names.indexOf(it.takeLast(2))}?.filter{it>=0}?.sorted()?:listOf(begin.dayOfWeek.value-1)
        val monday=begin.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));val out=mutableListOf<LocalDate>()
        // Without an end the pattern is limited to one term.
        for(round in 0 until 60 step step)for(day in week){val date=monday.plusWeeks(round.toLong()).plusDays(day.toLong())
            if(date<begin.toLocalDate())continue
            if(count!=null&&out.size>=count||until!=null&&date>until||count==null&&until==null&&round>=20)return out.filter{it !in skipped}
            out+=date}
        return out.filter{it !in skipped}
    }
}
