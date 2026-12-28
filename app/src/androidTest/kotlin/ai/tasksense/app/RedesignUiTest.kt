package ai.tasksense.app

import ai.tasksense.app.manual.ManualEventService
import ai.tasksense.app.calendar.lunarDay
import ai.tasksense.app.ui.HomeNav
import ai.tasksense.core.fusion.CanonicalState
import ai.tasksense.core.manual.*
import ai.tasksense.core.recognition.*
import ai.tasksense.core.reminder.ReminderConfig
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

/** Everything here is made-up data in the isolated verification app. */
@RunWith(AndroidJUnit4::class)
class RedesignUiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app get()=ui.activity.application as TaskSenseApp
    private val today=LocalDate.now().plusDays(1)
    private var ids=emptyList<String>()
    private fun at(hour:Int,minute:Int=0)=today.atTime(hour,minute).atZone(ZoneId.systemDefault())
    private fun draft(title:String,time:String,category:ManualCategory,end:String="",place:String="",bring:String="",day:LocalDate=today)=ManualEventDraft(title=title,date=day.toString(),time=time,
        endDate=if(end.isEmpty())""else day.toString(),endTime=end,category=category,location=place,materials=bring)
    @Before fun prepare() {
        require(app.packageName=="ai.tasksense.app.verification")
        runBlocking{
            app.awaitReminderReady();app.recognition.clear();app.reminders.setImportantTips(false);app.reminders.setConfig(ReminderConfig(enabled=false,reviewHints=false))
            ids=ManualEventService(app.recognition.fusion).save(listOf(
                draft("机器学习","08:00",ManualCategory.MEETING,"09:35","教二 105"),draft("给合作方回邮件","11:30",ManualCategory.TASK),
                draft("课题组组会","14:00",ManualCategory.MEETING,"15:30","理科楼 302","本周实验数据、PPT"),
                draft("回复导师论文修改意见","18:00",ManualCategory.TASK),draft("提交实验周报","22:00",ManualCategory.TASK),
                draft("买打印纸","",ManualCategory.TASK),draft("数值分析","10:00",ManualCategory.MEETING,"11:35","教一 201",day=today.plusDays(1))))
        }
        clock(at(13,25))
        ui.runOnIdle{ui.activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);ui.activity.nav.home()}
        ui.waitUntil(10_000){app.recognition.fusion.entities.value.size==ids.size}
        ui.waitUntil(10_000){ui.onAllNodesWithText("课题组组会").fetchSemanticsNodes().isNotEmpty()};ui.waitForIdle()
    }
    @After fun cleanup(){runBlocking{app.recognition.clear()}}
    private fun clock(now:ZonedDateTime){ui.runOnIdle{ui.activity.testNow=now};ui.waitForIdle()}
    private fun shot(name:String) {
        ui.waitForIdle();Thread.sleep(900)
        val image=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?:return
        val folder=File(app.filesDir,"shots").apply{mkdirs()}
        File(folder,"$name.png").outputStream().use{image.compress(Bitmap.CompressFormat.PNG,100,it)}
    }
    private fun id(title:String)=app.recognition.fusion.entities.value.single{it.entity.event.title==title}.entity.id

    @Test fun todayOpensFirstAndMorningCanBeUnfoldedInTheAfternoon() {
        ui.onNodeWithTag("today-hint",useUnmergedTree=true).assertTextEquals("离下一件事还有 35 分钟")
        ui.onNodeWithTag("today-summary",useUnmergedTree=true).assertTextContains("还剩 4 件事",substring=true)
        shot("01-today")
        ui.onNodeWithTag("open-${id("给合作方回邮件")}").assertDoesNotExist()
        ui.onNodeWithTag("today-past").performClick();ui.onNodeWithTag("open-${id("给合作方回邮件")}").assertIsDisplayed();shot("02-today-morning")
    }
    @Test fun finishingATaskShowsAtOnceAndCanBeUndone() {
        val task=id("回复导师论文修改意见")
        ui.onNode(hasTestTag("done-circle") and hasContentDescription("回复导师论文修改意见",substring=true),useUnmergedTree=true).performClick()
        ui.waitUntil(40_000){runBlocking{app.recognition.fusion.snapshot(app.database.events().canonical(task)!!).event.intent==EventIntent.COMPLETE}}
        ui.waitUntil(40_000){ui.onAllNodesWithTag("notice-action").fetchSemanticsNodes().isNotEmpty()};shot("03-done-notice")
        ui.onNodeWithTag("notice-action").performClick()
        ui.waitUntil(40_000){runBlocking{app.recognition.fusion.snapshot(app.database.events().canonical(task)!!).event.intent!=EventIntent.COMPLETE}}
        ui.waitUntil(40_000){ui.onAllNodesWithTag("today-$task").fetchSemanticsNodes().isNotEmpty()}
    }
    @Test fun cardGrowsIntoDetailAndReturns() {
        val meeting=id("课题组组会")
        ui.onNodeWithTag("today-$meeting").performClick();ui.onNodeWithTag("event-detail-sheet").assertExists()
        ui.onNodeWithText("本周实验数据、PPT").assertExists();shot("04-detail")
        ui.onNodeWithTag("detail-back").performClick();ui.waitUntil(5000){ui.onAllNodesWithTag("event-detail-sheet").fetchSemanticsNodes().isEmpty()}
        ui.onNodeWithTag("today-$meeting").assertIsDisplayed()
    }
    @Test fun revokedEventLeavesTodayAndCanBeRestoredFromSettings() {
        val task=id("提交实验周报")
        ui.runOnIdle{ui.activity.nav.openDetail(task)};ui.waitUntil(5000){ui.onAllNodesWithTag("detail-more").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithTag("detail-more").performClick();ui.onNodeWithTag("detail-manual-revoke").performClick()
        ui.waitUntil(40_000){runBlocking{app.database.events().canonical(task)!!.state==CanonicalState.ARCHIVED.name}}
        ui.runOnIdle{ui.activity.nav.openPage(HomeNav.ARCHIVE)};ui.waitUntil(40_000){ui.onAllNodesWithText("恢复").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("恢复").performClick();ui.waitUntil(40_000){runBlocking{app.database.events().canonical(task)!!.state=="ACTIVE"}}
    }
    @Test fun calendarHasMonthAndWeekOnly() {
        assertEquals("初二",lunarDay(LocalDate.parse("2026-10-11")))
        ui.onNodeWithTag("tab-1").performClick();ui.onNodeWithTag("calendar-screen").assertIsDisplayed()
        ui.onNodeWithTag("calendar-年").assertDoesNotExist();ui.onNodeWithTag("calendar-日").assertDoesNotExist();shot("05-calendar-month")
        ui.onNodeWithTag("month-pager").performTouchInput{swipeLeft()};ui.waitForIdle();ui.onNodeWithTag("calendar-today").performClick()
        ui.onNodeWithTag("calendar-周").performClick();ui.onNodeWithTag("week-time-grid").assertExists();shot("06-calendar-week")
        ui.onNodeWithTag("calendar-月").performClick()
    }
    @Test fun reviewCardAddsToToday() {
        val candidate=runBlocking{app.analyzeUserText("请于明天下午三点前提交答辩PPT",Instant.now(),"local.input",MessageContext(),"redesign-review")!!}
        ui.waitUntil(40_000){app.recognition.candidates.value.any{it.id==candidate}}
        ui.onNodeWithTag("tab-2").performClick();ui.onNodeWithTag("review-$candidate").assertIsDisplayed();shot("07-review")
        ui.onNodeWithTag("review-add-$candidate").performClick()
        ui.waitUntil(40_000){runBlocking{app.database.events().canonicalFor(candidate)!=null}}
    }
    @Test fun settingsStayShortAndDiagnosticsStayHidden() {
        ui.onNodeWithTag("open-settings").performClick();ui.onNodeWithTag("settings-list").assertIsDisplayed();shot("08-settings")
        ui.onNodeWithTag("open-capture").performClick();ui.onNodeWithTag("capture-list").assertIsDisplayed();shot("09-capture")
        ui.onNodeWithTag("page-back").performClick();ui.waitForIdle()
        ui.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("open-about"));ui.onNodeWithTag("open-about").performClick();ui.waitForIdle()
        ui.onNodeWithTag("open-tools").assertDoesNotExist()
        repeat(7){ui.onNodeWithTag("about-version").performClick()}
        ui.onNodeWithTag("open-tools").performClick();ui.onNodeWithTag("tools-list").assertExists();shot("10-tools")
        ui.onNodeWithTag("tools-list").performScrollToNode(hasTestTag("hide-tools"));ui.onNodeWithTag("hide-tools").performClick()
    }
    @Test fun skyFollowsTheDay() {
        listOf("0640" to at(6,40),"1210" to at(12,10),"1820" to at(18,20),"1915" to at(19,15),"1945" to at(19,45),"2040" to at(20,40),"2330" to at(23,30),"0420" to at(4,20),"0525" to at(5,25))
            .forEach{(name,time)->clock(time);shot("20-sky-$name")}
    }
}
