package ai.tasksense.core.island

import org.junit.Assert.*
import org.junit.Test
import java.time.*

class IslandPlanTest {
    private val zone=ZoneId.of("Asia/Shanghai");private fun at(clock:String)=LocalDate.of(2026,12,25).atTime(LocalTime.parse(clock)).atZone(zone).toInstant()
    private val group=LiveEntry("g","课题组组会",at("14:00"),at("15:30"),false,"理科楼 302","PPT")
    private val report=LiveEntry("r","实验周报",at("22:00"),null,true)
    @Test fun appearsHalfAnHourBeforeAndNotEarlier() {
        assertNull(IslandPlan.card(listOf(group),at("13:29"),zone));val card=IslandPlan.card(listOf(group),at("13:35"),zone)!!
        assertEquals("14:00 开始，还有 25 分钟，理科楼 302，带上PPT",card.body);assertEquals("14:00 开始",card.pill);assertEquals(LivePhase.BEFORE,card.phase);assertEquals(16,card.percent)
    }
    @Test fun followsTheMeetingUntilItsEndThenLeaves() {
        val card=IslandPlan.card(listOf(group,LiveEntry("n","导师约谈",at("16:00"),null,false)),at("14:45"),zone)!!
        assertEquals("15:30 结束，还有 45 分钟，理科楼 302，接着 16:00 导师约谈",card.body);assertEquals("15:30 结束",card.pill);assertEquals(50,card.percent)
        assertNull(IslandPlan.card(listOf(group),at("15:30"),zone))
    }
    @Test fun taskLeavesAtItsDeadlineAndUnknownEndIsNotInvented() {
        assertEquals("22:00 截止",IslandPlan.card(listOf(report),at("21:50"),zone)!!.pill);assertNull(IslandPlan.card(listOf(report),at("22:00"),zone))
        val open=group.copy(end=null);assertEquals("已开始",IslandPlan.card(listOf(open),at("14:02"),zone)!!.pill);assertNull(IslandPlan.card(listOf(open),at("14:05"),zone))
    }
    @Test fun nearestThingWinsAndSwipedStageStaysAwayButNextStageReturns() {
        val next=LiveEntry("n","导师约谈",at("15:30"),at("16:00"),false)
        assertEquals("g",IslandPlan.card(listOf(group,next),at("15:10"),zone)!!.entry.id);assertEquals("n",IslandPlan.card(listOf(group,next),at("15:21"),zone)!!.entry.id)
        val hidden=setOf(IslandPlan.card(listOf(group),at("13:40"),zone)!!.key)
        assertNull(IslandPlan.card(listOf(group),at("13:50"),zone,hidden));assertNotNull(IslandPlan.card(listOf(group),at("14:01"),zone,hidden))
    }
    @Test fun wakesOnlyWhenTheCardMustChange() {
        assertEquals(at("13:30"),IslandPlan.nextChange(listOf(group),at("9:00".padStart(5,'0'))));assertEquals(at("13:50"),IslandPlan.nextChange(listOf(group),at("13:30")))
        assertEquals(at("14:00"),IslandPlan.nextChange(listOf(group),at("13:50")));assertEquals(at("15:30"),IslandPlan.nextChange(listOf(group),at("14:00")));assertNull(IslandPlan.nextChange(listOf(group),at("15:30")))
    }
    @Test fun barColoursFillTheWholeBar(){LivePhase.entries.forEach{assertEquals(100,LiveColors.lengths(LiveColors.of(it).size).sum())}}
    @Test fun bareRoomNumberIsNamedAsAPlace() {
        assertEquals("地点 302",group.copy(place="302").placeText);assertEquals("地点 B201",group.copy(place="B201").placeText)
        assertEquals("理科楼 302",group.placeText);assertEquals(null,group.copy(place=null).placeText)
    }
}
