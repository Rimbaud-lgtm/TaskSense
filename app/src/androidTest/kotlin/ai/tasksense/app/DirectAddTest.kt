package ai.tasksense.app

import ai.tasksense.app.recognition.LocalRecognitionCoordinator
import ai.tasksense.app.reminder.*
import ai.tasksense.core.*
import ai.tasksense.core.fusion.*
import ai.tasksense.core.recognition.*
import ai.tasksense.core.reminder.ReminderConfig
import android.app.*
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.time.*

/** Messages from other apps go straight onto the list, and the notice about it can take them back. Made-up messages only. */
@RunWith(AndroidJUnit4::class)
class DirectAddTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app get()=ui.activity.application as TaskSenseApp
    private val manager get()=app.getSystemService(NotificationManager::class.java)
    private val zone=ZoneId.systemDefault();private val tomorrow=LocalDate.now().plusDays(1)
    private val normalizer=NotificationNormalizer("own.app")
    private fun shell(command:String)=InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).close()
    private fun wait(what:()->Boolean)=ui.waitUntil(40_000,what)
    private fun hear(text:String,direct:Boolean=true,chat:String="chat"):String {
        val at=Instant.now();val raw=RawNotification("fixture.chat",chat,at,at,zone.id,title="王老师",text=text)
        val seen=(normalizer.normalize(raw,CapturePolicy(true,setOf("fixture.chat"))) as NormalizationResult.Accepted).observation
        runBlocking{LocalRecognitionCoordinator(app.recognition,{true},EverydayExtractor(),autoSettings={AutoCreateSettings(direct=direct)}).accept(raw,seen){true}}
        return seen.observationId
    }
    private fun events()=runBlocking{app.database.events().allCanonical().filter{it.state=="ACTIVE"}.map{app.recognition.fusion.snapshot(it)}}
    private fun at(event:CanonicalEntity)=(event.event.task?.deadline?:event.event.meeting?.scheduledTime)?.instant?.atZone(zone)?.toLocalDateTime()
    private fun state(id:String)=runBlocking{app.recognition.candidateView(id)!!.state}
    private fun notice(words:String)=manager.activeNotifications.firstOrNull{it.id==AndroidReminderScheduler.IMPORTANT_ID&&it.notification.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains(words)}?.notification
    private fun press(words:String,label:String){wait{notice(words)!=null};notice(words)!!.actions.first{it.title.toString()==label}.actionIntent.send()}
    @Before fun prepare() {
        require(app.packageName=="ai.tasksense.app.verification")
        runBlocking{app.awaitReminderReady();app.recognition.clear();app.reminders.setConfig(ReminderConfig());app.reminders.setImportantTips(true)}
        manager.cancelAll();ui.runOnIdle{ui.activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);ui.activity.nav.home()}
        Assume.assumeTrue(app.reminderScheduler.canNotify())
    }
    @After fun cleanup(){shell("cmd statusbar collapse");manager.cancelAll();runBlocking{app.recognition.clear()}}

    @Test fun messageIsAddedAtOnceAndCanBeThrownAway() {
        val id=hear("你明天上午十点来我办公室一趟");assertEquals(ReviewState.CONFIRMED,state(id))
        val event=events().single();assertEquals(tomorrow.atTime(10,0),at(event));assertEquals("来我办公室一趟（王老师）",event.event.title)
        // The next message of the same chat is another event, the same words again are not.
        hear("明天下午三点组会，老地方");assertEquals(2,events().size);hear("别忘了明天下午三点组会");assertEquals(2,events().size)
        hear("哈哈哈笑死我了");assertEquals(2,events().size)
        press("来我办公室","不要这条");wait{events().size==1}
        // Thrown away stays away.
        hear("明天上午十点来我办公室一趟");assertEquals(1,events().size)
        hear("【丰巢】取件码613728，请至5栋丰巢柜取您的快递",chat="parcel");hear("后天下午四点交实验报告",chat="group")
        // Every event has its own notice.
        wait{notice("已加入：组会")!=null&&notice("包裹到了")!=null&&notice("实验报告")!=null};assertNull(notice("来我办公室"))
        assertEquals(listOf("不要这条","改时间"),notice("已加入：组会")!!.actions.map{it.title.toString()})
        shell("cmd statusbar expand-notifications");Thread.sleep(2500)
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let{image->File(File(app.filesDir,"shots").apply{mkdirs()},"60-direct-added.png").outputStream().use{image.compress(Bitmap.CompressFormat.PNG,100,it)}}
        assertTrue(runBlocking{app.database.events().observeCandidates().first()}.none{it.reviewState=="PENDING"&&it.classification !in setOf("CHAT","UNKNOWN")})
    }
    @Test fun changeMovesTheEventAndCanBeTakenBack() {
        hear("明天下午两点组会");val id=events().single().id
        hear("组会改到明天下午四点");assertEquals(tomorrow.atTime(16,0),at(events().single()));assertEquals(id,events().single().id)
        press("组会 改到","改回去");wait{at(events().single())==tomorrow.atTime(14,0)}
    }
    @Test fun cancellationAsksAndNeverRemovesByItself() {
        hear("明天下午两点组会");hear("明天组会不开了");assertEquals(1,events().size)
        press("可能取消了","取消它");wait{events().isEmpty()}
    }
    @Test fun withTheSwitchOffItStillWaitsForTheUser() {
        val id=hear("明天下午两点组会",direct=false);assertEquals(ReviewState.PENDING,state(id));assertTrue(events().isEmpty())
    }
    @Test fun shortFollowUpInTheSameChatIsUnderstood() {
        hear("明天下午三点开组会",chat="group");hear("明天下午三点去吃KFC",chat="friend");assertEquals(2,events().size)
        hear("那就四点吧",chat="group");assertEquals(tomorrow.atTime(16,0),at(events().first{it.event.title.contains("组会")}))
        hear("算了不去了",chat="stranger");hear("算了不去了",chat="friend");press("吃KFC 可能取消了","取消它");wait{events().size==1}
        assertTrue(events().single().event.title.contains("组会"))
    }
    @Test fun typedChangeMovesTheEventInsteadOfAddingAnother() {
        hear("明天下午三点开组会");ui.runOnIdle{ui.activity.nav.adding=true}
        wait{ui.onAllNodesWithTag("quick-text").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithTag("quick-text").performTextInput("组会改成明天下午四点")
        wait{ui.onAllNodesWithTag("quick-apply").fetchSemanticsNodes().isNotEmpty()};Thread.sleep(1200)
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let{image->File(File(app.filesDir,"shots").apply{mkdirs()},"61-typed-change.png").outputStream().use{image.compress(Bitmap.CompressFormat.PNG,100,it)}}
        ui.onNodeWithTag("quick-apply").performClick();wait{at(events().single())==tomorrow.atTime(16,0)}
    }
    @Test fun nextMessageIsReadWithTheOneBefore() {
        hear("明天下午四点打羽毛球",chat="ball");hear("推到五点哈",chat="ball");assertEquals(tomorrow.atTime(17,0),at(events().single()))
        hear("他今天不打了",chat="other");hear("下雨了，明天不打了",chat="ball");press("可能取消了","取消它");wait{events().isEmpty()}
    }
    @Test fun unclearChangeIsAskedAndEitherAnswerWorks() {
        hear("明天下午三点开组会");hear("明天下午五点开组会，讨论数据")
        assertEquals(tomorrow.atTime(15,0),at(events().single()));press("是改到","改过去");wait{at(events().single())==tomorrow.atTime(17,0)&&notice("是改到")==null}
        hear("明天下午六点开组会，讨论数据");press("是改到","是另一件");wait{events().size==2}
    }
}
