package ai.tasksense.core.calendar

import org.junit.Assert.*
import org.junit.Test
import java.time.*

class TimetableTest {
    private val zone=ZoneId.of("Asia/Shanghai")
    private val course=Course("c1","机器学习","教二 105",null,4,"08:00","09:35",(1..16).toList())
    private val table=Timetable("2026-09-07",zone.id,listOf(course,Course("c2","学术英语","外语楼 410",null,2,"14:00","15:35",(1..15 step 2).toList())))
    @Test fun lessonsFollowWeeksAndSkips() {
        assertEquals(listOf("机器学习"),Lessons.on(table,LocalDate.of(2026,9,10),zone).map{it.course.name})
        assertEquals(1,Lessons.on(table,LocalDate.of(2026,9,8),zone).size);assertEquals(0,Lessons.on(table,LocalDate.of(2026,9,15),zone).size)
        assertEquals(0,Lessons.on(table,LocalDate.of(2026,12,31),zone).size);assertEquals(24,Lessons.all(table,zone).size)
        val id=Lessons.on(table,LocalDate.of(2026,9,10),zone).single().id;assertTrue(Lessons.on(table.copy(skipped=setOf(id)),LocalDate.of(2026,9,10),zone).isEmpty())
        assertEquals(1,Lessons.weekOf(table,LocalDate.of(2026,9,13)));assertEquals(2,Lessons.weekOf(table,LocalDate.of(2026,9,14)))
    }
    @Test fun lessonKeepsSchoolTimeWhenLookedAtFromAbroad() {
        val lesson=Lessons.on(table,LocalDate.of(2026,9,9),ZoneId.of("America/New_York")).single();assertEquals(LocalTime.of(20,0),lesson.start.toLocalTime())
    }
    @Test fun todayShowsLessonsWithEvents() {
        val now=LocalDateTime.of(2026,9,10,8,30).atZone(zone);val day=DayTimeline.build(emptyList(),now,lessons=Lessons.on(table,now.toLocalDate(),zone))
        assertEquals(DayStatus.STARTED,day.upcoming.single().status);assertTrue(day.unfinished.isEmpty())
    }
    @Test fun readsTypedLines() {
        val read=TimetableText.parse("周四 1、2节 机器学习 教二105 1-16周\n周二 第5-6节 学术英语 外语楼410 单周 王老师\n星期五 10:00-11:35 数值分析 教一201 1-8,10-16周\n这一行不是课")
        assertEquals(listOf("学术英语","机器学习","数值分析"),read.courses.map{it.name});val (english,ml,number)=read.courses
        assertEquals("08:00" to "09:35",ml.start to ml.end);assertEquals("教二105",ml.place);assertEquals((1..16).toList(),ml.weeks)
        assertEquals("14:00" to "15:35",english.start to english.end);assertEquals("王老师",english.teacher);assertEquals("1 到 15 周，单周",Lessons.weeksText(english.weeks))
        assertEquals("1 到 8、10 到 16 周",Lessons.weeksText(number.weeks));assertEquals(listOf("这一行不是课"),read.unread)
    }
    private fun ics(vararg events:String)="BEGIN:VCALENDAR\r\n"+events.joinToString("\r\n"){"BEGIN:VEVENT\r\n$it\r\nEND:VEVENT"}+"\r\nEND:VCALENDAR"
    @Test fun readsCalendarFile() {
        val read=TimetableIcs.parse(ics("SUMMARY:机器学习\r\nDTSTART;TZID=Asia/Shanghai:20260910T080000\r\nDTEND;TZID=Asia/Shanghai:20260910T093500\r\nRRULE:FREQ=WEEKLY;UNTIL=20261224T235959Z;INTERVAL=1\r\nLOCATION:教二 105 李雷\r\nBEGIN:VALARM\r\nSUMMARY:别读我\r\nEND:VALARM",
            "SUMMARY:学术\r\n 英语\r\nDTSTART;TZID=Asia/Shanghai:20260908T140000\r\nDTEND;TZID=Asia/Shanghai:20260908T153500\r\nRRULE:FREQ=WEEKLY;INTERVAL=2;COUNT=8\r\nEXDATE;TZID=Asia/Shanghai:20260922T140000",
            "SUMMARY:每月例会\r\nDTSTART:20260908T140000\r\nDTEND:20260908T150000\r\nRRULE:FREQ=MONTHLY"),ZoneId.of("America/New_York"))
        assertEquals(LocalDate.of(2026,9,7),read.firstMonday);assertEquals("Asia/Shanghai",read.zone);assertEquals(listOf("每月例会"),read.unread)
        val (english,ml)=read.courses;assertEquals("学术英语",english.name);assertEquals(listOf(1,5,7,9,11,13,15),english.weeks)
        assertEquals((1..16).toList(),ml.weeks);assertEquals("教二 105",ml.place);assertEquals("李雷",ml.teacher)
    }
    @Test fun singleDatesOfOneCourseBecomeOneCourse() {
        fun day(d:String)="SUMMARY:讨论班\nDTSTART:$d"+"T100000\nDTEND:$d"+"T110000"
        val read=TimetableIcs.parse(ics(day("20260909"),day("20260916"),day("20260930")),zone)
        assertEquals(listOf(1,2,4),read.courses.single().weeks)
    }
    @Test fun phoneCalendarOnlyChangesWhatChanged() {
        val a=PhoneEntry("a","组会",1,2,false,"UTC","","");val b=a.copy(key="b");val c=a.copy(key="c")
        val plan=PhoneMirror.plan(listOf(PhoneRow(1,"a",a.digest),PhoneRow(2,"b","old"),PhoneRow(3,"gone","x"),PhoneRow(4,"a",a.digest)),listOf(a,b,c))
        assertEquals(listOf(c),plan.add);assertEquals(listOf(2L to b),plan.replace);assertEquals(listOf(3L,4L),plan.remove.sorted())
        assertTrue(PhoneMirror.plan(listOf(PhoneRow(1,"a",a.digest)),listOf(a)).none)
    }
}
