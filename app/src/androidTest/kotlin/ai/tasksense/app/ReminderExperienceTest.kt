package ai.tasksense.app

import ai.tasksense.app.manual.ManualEventService
import ai.tasksense.app.reminder.*
import ai.tasksense.app.ui.HomeNav
import ai.tasksense.core.calendar.*
import ai.tasksense.core.manual.*
import ai.tasksense.core.recognition.*
import ai.tasksense.core.reminder.*
import android.app.*
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.time.*

/** Notification buttons, clashes, unfinished tasks and the two daily notices. Made-up data in the isolated app only. */
@RunWith(AndroidJUnit4::class)
class ReminderExperienceTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app get()=ui.activity.application as TaskSenseApp
    private val manager get()=app.getSystemService(NotificationManager::class.java)
    private val zone=ZoneId.systemDefault()
    private val tomorrow=LocalDate.now().plusDays(1)
    private fun shell(command:String)=InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).close()
    private fun draft(title:String,at:ZonedDateTime,category:ManualCategory,end:ZonedDateTime?=null,place:String="",bring:String="",lead:Int=0)=ManualEventDraft(title=title,date=at.toLocalDate().toString(),
        time=at.toLocalTime().withSecond(0).withNano(0).toString(),endDate=end?.toLocalDate()?.toString().orEmpty(),endTime=end?.toLocalTime()?.toString().orEmpty(),category=category,location=place,materials=bring,leadMinutes="$lead")
    private fun save(vararg drafts:ManualEventDraft)=runBlocking{ManualEventService(app.recognition.fusion).save(drafts.toList())}
    private fun day(clock:String)=tomorrow.atTime(LocalTime.parse(clock)).atZone(zone)
    private fun event(id:String)=runBlocking{app.recognition.fusion.snapshot(app.database.events().canonical(id)!!)}
    private fun shown(prefix:String)=manager.activeNotifications.filter{it.tag?.startsWith(prefix)==true}
    private fun wait(what:()->Boolean)=ui.waitUntil(40_000,what)
    private fun shot(name:String) {
        Thread.sleep(1200);val image=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?:return
        File(File(app.filesDir,"shots").apply{mkdirs()},"$name.png").outputStream().use{image.compress(Bitmap.CompressFormat.PNG,100,it)}
    }
    @Before fun prepare() {
        require(app.packageName=="ai.tasksense.app.verification")
        runBlocking{app.awaitReminderReady();app.recognition.clear();app.reminders.setConfig(ReminderConfig());app.reminders.setImportantTips(true)}
        manager.cancelAll();ui.runOnIdle{ui.activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);ui.activity.nav.home()}
        Assume.assumeTrue(app.reminderScheduler.canNotify())
    }
    @After fun cleanup(){shell("cmd statusbar collapse");manager.cancelAll();runBlocking{app.recognition.clear()}}

    @Test fun notificationNamesTheEventAndDoneButtonFinishesIt() {
        val soon=ZonedDateTime.now().plusMinutes(40).withSecond(0).withNano(0)
        val id=save(draft("交实验周报",soon,ManualCategory.TASK,lead=60)).single()
        runBlocking{app.mutateEvent{}}
        wait{shown("$id:").isNotEmpty()}
        val note=shown("$id:").single().notification
        assertTrue(note.extras.getString(Notification.EXTRA_TITLE)!!.startsWith("交实验周报，还有"));assertEquals(Notification.VISIBILITY_PRIVATE,note.visibility)
        assertFalse(note.publicVersion.extras.toString().contains("周报"))
        assertEquals(listOf("做完了","10 分钟后再叫"),note.actions.map{it.title.toString()});assertTrue(note.actions[0].isAuthenticationRequired);assertFalse(note.actions[1].isAuthenticationRequired)
        note.actions[0].actionIntent.send()
        wait{event(id).event.intent==EventIntent.COMPLETE};wait{shown("$id:").isEmpty()}
    }
    @Test fun snoozeButtonHidesNowAndPlansOneMoreReminder() {
        val soon=ZonedDateTime.now().plusMinutes(40).withSecond(0).withNano(0)
        val id=save(draft("课题组组会",soon,ManualCategory.MEETING,place="理科楼 302",lead=60)).single()
        runBlocking{app.mutateEvent{}};wait{shown("$id:").isNotEmpty()}
        assertEquals(listOf("知道了","10 分钟后再叫"),shown("$id:").single().notification.actions.map{it.title.toString()})
        val before=System.currentTimeMillis();shown("$id:").single().notification.actions[1].actionIntent.send()
        wait{shown("$id:").isEmpty()};wait{runBlocking{app.database.reminders().find("$id:SNOOZED")!=null}}
        val row=runBlocking{app.database.reminders().find("$id:SNOOZED")!!}
        assertEquals("SCHEDULED",row.status);assertTrue(row.fireAt-before in 590_000L..660_000L)
        // Undoing an earlier change must still work after a snooze.
        runBlocking{app.mutateEvent{app.recognition.fusion.markDone(id)};app.mutateEvent{app.recognition.fusion.rollbackLatest(id)}}
        assertNotEquals(EventIntent.COMPLETE,event(id).event.intent)
    }
    @Test fun onlyTheMostUrgentStageOfOneEventStaysInTheShade() {
        val at=Instant.now().plusSeconds(300);fun plan(kind:ReminderKind)=ReminderPlan("one:${kind.name}","one",kind,"k-$kind",at,Instant.now(),at,title="组会",detail="14:00")
        app.reminderScheduler.deliver(plan(ReminderKind.MEETING),false);app.reminderScheduler.deliver(plan(ReminderKind.DEADLINE_URGENT),false)
        wait{shown("one:").map{it.tag}==listOf("one:DEADLINE_URGENT")}
        app.reminderScheduler.deliver(plan(ReminderKind.MEETING),false);Thread.sleep(500);assertEquals(listOf("one:DEADLINE_URGENT"),shown("one:").map{it.tag})
    }
    @Test fun foundMeetingSaysWhatItClashesWithAndCanBeAddedFromTheNotification() {
        save(draft("家庭聚餐",day("15:00"),ManualCategory.PERSONAL_EVENT,day("17:00")))
        val id=runBlocking{app.analyzeUserText("明天下午三点开项目会议，地点302",Instant.now(),"local.input",MessageContext(),"clash-notice")!!}
        wait{app.recognition.candidates.value.any{it.id==id}}
        val view=runBlocking{app.recognition.candidateView(id)!!};Assume.assumeTrue(view.result.event?.type==EntityType.MEETING&&view.result.event?.meeting?.scheduledTime?.instant!=null)
        val content=runBlocking{app.candidateNotice(view)!!};assertTrue(content.body,content.body.contains("和“家庭聚餐”撞了"));assertEquals(listOf("加入","忽略"),content.actions.map{it.label})
        ui.runOnIdle{ui.activity.nav.home(HomeNav.REVIEW)};wait{ui.onAllNodesWithTag("review-clash-$id",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithTag("review-free-$id").assertExists();shot("30-review-clash")
        app.reminderScheduler.importantNotice(ImportantItem("t","项目会议",candidateId=id),content)
        wait{shown("important:t").isNotEmpty()};shown("important:t").single().notification.actions[0].actionIntent.send()
        wait{runBlocking{app.database.events().canonicalFor(id)!=null}}
    }
    @Test fun unfinishedTaskMovesToTomorrowAndCanBeUndone() {
        val id=save(draft("给合作方回邮件",day("11:30"),ManualCategory.TASK),draft("提交实验周报",day("22:00"),ManualCategory.TASK),draft("机器学习",day("08:00"),ManualCategory.MEETING,day("09:35"),"教二 105"),
            draft("数值分析",day("10:00").plusDays(1),ManualCategory.MEETING,day("11:35").plusDays(1),"教一 201")).first()
        ui.runOnIdle{ui.activity.testNow=day("21:30");ui.activity.nav.openPage(HomeNav.WRAP)}
        wait{ui.onAllNodesWithTag("tomorrow-$id").fetchSemanticsNodes().isNotEmpty()};shot("31-wrap")
        ui.onNodeWithTag("tomorrow-$id").performClick();wait{event(id).event.task?.deadline?.instant==day("11:30").plusDays(1).toInstant()}
        wait{ui.onAllNodesWithTag("notice-action").fetchSemanticsNodes().isNotEmpty()};ui.onNodeWithTag("notice-action").performClick()
        wait{event(id).event.task?.deadline?.instant==day("11:30").toInstant()}
        wait{ui.onAllNodesWithTag("drop-$id").fetchSemanticsNodes().isNotEmpty()};ui.onNodeWithTag("drop-$id").performClick()
        wait{runBlocking{app.database.events().canonical(id)!!.state=="ARCHIVED"}}
    }
    @Test fun dateOnlyTaskMovesWithoutGainingAClock() {
        val id=save(ManualEventDraft(title="买打印纸",date=tomorrow.toString(),category=ManualCategory.TASK)).single()
        runBlocking{app.mutateEvent{app.recognition.fusion.editTime(id,Postpone.onDate(null,tomorrow.plusDays(2),zone),moveEnd=true)}}
        val time=event(id).event.task!!.deadline!!;assertEquals(tomorrow.plusDays(2),time.date);assertNull(time.time);assertNull(time.instant)
    }
    @Test fun todayShowsClashesAndMovingAMeetingKeepsItsLength() {
        val (a,b)=save(draft("课题组组会",day("14:00"),ManualCategory.MEETING,day("15:30"),"理科楼 302"),draft("导师约谈",day("15:00"),ManualCategory.MEETING,day("16:00"),"办公室"))
        ui.runOnIdle{ui.activity.testNow=day("13:25");ui.activity.nav.home()};wait{ui.onAllNodesWithTag("clash-$b",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()};shot("32-today-clash")
        runBlocking{app.mutateEvent{app.recognition.fusion.editTime(b,Postpone.exact(day("16:00")),moveEnd=true)}}
        assertEquals(day("17:00").toInstant(),event(b).event.schedule!!.end!!.instant)
        wait{ui.onAllNodesWithTag("clash-$a",useUnmergedTree=true).fetchSemanticsNodes().isEmpty()}
    }
    @Test fun dailyNoticesAppearOnceADayAndOnlyWhenUseful() {
        app.getSharedPreferences("day_briefs_v1",0).edit().clear().commit()
        runBlocking{app.briefs.fire(DayBriefs.EVENING,day("21:30"))};assertTrue(shown("brief:").isEmpty())
        save(draft("机器学习",day("08:00"),ManualCategory.MEETING,day("09:35"),"教二 105"),draft("给合作方回邮件",day("11:30"),ManualCategory.TASK),draft("提交实验周报",day("22:00"),ManualCategory.TASK))
        runBlocking{app.briefs.fire(DayBriefs.MORNING,day("07:31"));app.briefs.fire(DayBriefs.EVENING,day("21:31"))}
        wait{shown("brief:").size==2}
        assertEquals("今天 3 件事，8:00 机器学习",shown("brief:morning").single().notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("还有 2 件没做完",shown("brief:evening").single().notification.extras.getString(Notification.EXTRA_TITLE))
        manager.cancelAll();Thread.sleep(500);runBlocking{app.briefs.fire(DayBriefs.EVENING,day("21:40"))};Thread.sleep(500);assertTrue(shown("brief:").isEmpty())
        runBlocking{app.briefs.fire(DayBriefs.MORNING,day("15:00").plusDays(1))};assertTrue(shown("brief:").isEmpty())
    }
    @Test fun shadeLooksRight() {
        val now=Instant.now();fun plan(kind:ReminderKind,name:String,minutes:Long,detail:String,task:Boolean)=ReminderPlan("$name:${kind.name}",name,kind,"k-$name",now.plusSeconds(minutes*60),now,now.plusSeconds(90_000),title=name,detail=detail,task=task)
        app.reminderScheduler.deliver(plan(ReminderKind.MEETING,"课题组组会",15,"14:00 到 15:30，理科楼 302。带上实验数据、PPT",false),false)
        app.reminderScheduler.deliver(plan(ReminderKind.DEADLINE_URGENT,"提交实验周报",9,"22:00",true),false)
        app.briefs.post(DayBriefs.MORNING,NoticeText("今天 5 件事，8:00 机器学习","8:00 机器学习，教二 105；14:00 课题组组会",listOf("8:00 机器学习，教二 105","14:00 课题组组会，理科楼 302","18:00 回复导师论文修改意见")))
        wait{shown("").size>=3};shell("cmd statusbar expand-notifications");Thread.sleep(3000);shot("33-shade")
    }
}
