package ai.tasksense.app

import ai.tasksense.app.island.*
import ai.tasksense.app.manual.ManualEventService
import ai.tasksense.app.phonecalendar.PhoneCalendar
import ai.tasksense.app.reminder.*
import ai.tasksense.app.ui.HomeNav
import ai.tasksense.app.widget.Widgets
import ai.tasksense.core.calendar.*
import ai.tasksense.core.manual.*
import ai.tasksense.core.recognition.*
import ai.tasksense.core.reminder.*
import android.app.*
import android.content.Intent
import android.graphics.*
import android.os.Build
import android.provider.CalendarContract
import android.view.*
import android.widget.FrameLayout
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

/** System live area, phone calendar, one-sentence add, timetable and widgets. Made-up data in the isolated app only. */
@RunWith(AndroidJUnit4::class)
class StepThreeTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val app get()=ui.activity.application as TaskSenseApp
    private val manager get()=app.getSystemService(NotificationManager::class.java)
    private val automation get()=InstrumentationRegistry.getInstrumentation().uiAutomation
    private val zone=ZoneId.systemDefault()
    private fun shell(command:String)=automation.executeShellCommand(command).close()
    private fun wait(what:()->Boolean)=ui.waitUntil(40_000,what)
    private fun shot(name:String){ui.waitForIdle();Thread.sleep(1300);val image=automation.takeScreenshot()?:return
        File(File(app.filesDir,"shots").apply{mkdirs()},"$name.png").outputStream().use{image.compress(Bitmap.CompressFormat.PNG,100,it)}}
    private fun save(vararg drafts:ManualEventDraft)=runBlocking{ManualEventService(app.recognition.fusion).save(drafts.toList())}
    private fun draft(title:String,at:ZonedDateTime,category:ManualCategory,end:ZonedDateTime?=null,place:String="",lead:Int=0)=ManualEventDraft(title=title,date=at.toLocalDate().toString(),time=at.toLocalTime().toString(),
        endDate=end?.toLocalDate()?.toString().orEmpty(),endTime=end?.toLocalTime()?.toString().orEmpty(),category=category,location=place,leadMinutes="$lead")
    private fun soon(minutes:Long)=ZonedDateTime.now().plusMinutes(minutes).withSecond(0).withNano(0)
    private fun event(id:String)=runBlocking{app.recognition.fusion.snapshot(app.database.events().canonical(id)!!)}
    private fun live()=manager.activeNotifications.firstOrNull{it.id==LiveIsland.ID}?.notification
    private fun title()=live()?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    @Before fun prepare() {
        require(app.packageName=="ai.tasksense.app.verification")
        runBlocking{app.awaitReminderReady();app.recognition.clear();app.reminders.setConfig(ReminderConfig());app.reminders.updateViewPreferences{ViewPreferences()};app.reminders.setImportantTips(false)}
        app.getSharedPreferences("live_island_v1",0).edit().clear().commit();manager.cancelAll()
        ui.runOnIdle{ui.activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);ui.activity.nav.home()}
        wait{app.reminders.settingsState.value.timetable==null&&app.reminders.viewPreferences.value.island&&app.reminders.config.value.enabled}
    }
    @After fun cleanup(){shell("cmd statusbar collapse");runBlocking{app.recognition.clear()};manager.cancelAll()}

    @Test fun islandShowsWhatIsNextAsASystemLiveUpdate() {
        val id=save(draft("课题组组会",soon(20),ManualCategory.MEETING,soon(80),"理科楼 302")).single()
        wait{title()=="课题组组会"};val note=live()!!
        assertTrue(note.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("分钟，理科楼 302"));assertTrue(note.flags and Notification.FLAG_ONGOING_EVENT!=0)
        assertTrue(note.extras.getBoolean("android.requestPromotedOngoing"));assertNull(note.contentView);assertNull(note.bigContentView);assertEquals(Notification.VISIBILITY_PRIVATE,note.visibility)
        assertFalse(note.publicVersion.extras.toString().contains("组会"));assertEquals(listOf("改时间","收起"),note.actions.map{it.title.toString()})
        if(Build.VERSION.SDK_INT>=36){
            // The first Android 16 only promoted colourful notifications. Later versions, HyperOS 4 included, forbid them.
            val able=Notification::class.java.getMethod("hasPromotableCharacteristics").invoke(note) as Boolean;android.util.Log.i("TaskSenseUi","android=${Build.VERSION.SDK_INT_FULL} promotable=$able")
            if(Build.VERSION.SDK_INT_FULL>3_600_000)assertTrue(able)
            android.util.Log.i("TaskSenseUi","promoted flag=${note.flags and 0x40000!=0} allowed=${LiveIsland.promotionAllowed(app)}")
        }
        // The status bar shows the chip only while another app is in front. The pictures of Android 16.1 are kept, not replaced by the second phone.
        if(Build.VERSION.SDK_INT_FULL>3_600_000){fun picture(name:String){Thread.sleep(5000);automation.takeScreenshot()?.let{image->File(File(app.filesDir,"shots").apply{mkdirs()},"$name.png").outputStream().use{image.compress(Bitmap.CompressFormat.PNG,100,it)}}}
            // The desktop needs a while on this slow phone; the notification is posted again in case the display service had restarted.
            shell("input keyevent KEYCODE_HOME");Thread.sleep(45_000);runBlocking{app.live.refresh(now=ZonedDateTime.now().plusMinutes(1))};picture("40-chip")
            shell("cmd statusbar expand-notifications");Thread.sleep(6000);picture("41-shade-live");shell("cmd statusbar collapse");Thread.sleep(1500)}
        note.actions[1].actionIntent.send();wait{live()==null}
        runBlocking{app.live.refresh()};assertNull(live());assertEquals(EventIntent.CREATE,event(id).event.intent)
    }
    @Test fun nameIsDrawnForTheIslandAndLongNamesAreCut() {
        fun size(name:String)=LiveName.draw(app,name)!!.let{it.width.toFloat()/it.height}
        assertTrue(size("开会")<size("课题组组会"));assertEquals(size("课题组组会讨论论文修改意见"),size("课题组组会讨论论文修改意见和分工"),.3f);assertNull(LiveName.draw(app," "))
        val bar=listOf("开会","课题组组会讨论论文修改意见").map{LiveName.draw(app,it)!!};val image=Bitmap.createBitmap(bar.maxOf{it.width}+20,bar.sumOf{it.height}+30,Bitmap.Config.ARGB_8888);val canvas=Canvas(image).apply{drawColor(Color.BLACK)}
        var top=10f;bar.forEach{canvas.drawBitmap(it,10f,top,null);top+=it.height+10};File(File(app.filesDir,"shots").apply{mkdirs()},"52-island-name.png").outputStream().use{image.compress(Bitmap.CompressFormat.PNG,100,it)}
    }
    @Test fun reminderSoundsOnTheIslandInsteadOfASecondNotification() {
        val id=save(draft("导师约谈",soon(12),ManualCategory.MEETING,lead=30)).single();runBlocking{app.mutateEvent{}}
        wait{title()=="导师约谈"};Thread.sleep(1500);assertTrue(manager.activeNotifications.none{it.tag?.startsWith("$id:")==true})
    }
    @Test fun taskOnTheIslandCanBeFinishedAndTheNextOneTakesOver() {
        val (first,_)=save(draft("交实验周报",soon(8),ManualCategory.TASK),draft("给合作方回邮件",soon(25),ManualCategory.TASK))
        wait{title()=="交实验周报"};assertEquals(listOf("做完了","改时间","10 分钟后再叫"),live()!!.actions.map{it.title.toString()})
        live()!!.actions[0].actionIntent.send();wait{event(first).event.intent==EventIntent.COMPLETE};wait{title()=="给合作方回邮件"}
    }
    @Test fun switchingTheIslandOffRemovesIt() {
        save(draft("课题组组会",soon(20),ManualCategory.MEETING));wait{live()!=null}
        runBlocking{app.reminders.updateViewPreferences{it.copy(island=false)}};wait{live()==null}
    }
    @Test fun quickEditMovesTheEvent() {
        val at=soon(20);val id=save(draft("课题组组会",at,ManualCategory.MEETING,at.plusHours(1),"理科楼 302")).single()
        val monitor=InstrumentationRegistry.getInstrumentation().addMonitor(QuickEditActivity::class.java.name,null,false)
        ui.runOnIdle{ui.activity.startActivity(Intent(ui.activity,QuickEditActivity::class.java).putExtra("entityId",id))}
        val sheet=monitor.waitForActivityWithTimeout(20_000)!!
        InstrumentationRegistry.getInstrumentation().runOnMainSync{sheet.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)}
        wait{ui.onAllNodesWithTag("quick-晚30分钟").fetchSemanticsNodes().isNotEmpty()};shot("42-quick-edit")
        ui.onNodeWithTag("quick-晚30分钟").performClick()
        wait{event(id).event.meeting?.scheduledTime?.instant==at.plusMinutes(30).toInstant()};assertEquals(at.plusMinutes(90).toInstant(),event(id).event.schedule!!.end!!.instant)
    }
    @Test fun oneSentenceBecomesAnEvent() {
        ui.runOnIdle{ui.activity.testNow=LocalDate.now().atTime(13,25).atZone(zone)};ui.onNodeWithTag("add").performClick()
        wait{ui.onAllNodesWithTag("quick-text").fetchSemanticsNodes().isNotEmpty()};shot("43-add-empty")
        ui.onNodeWithTag("quick-text").performTextInput("明天下午三点去教务处交申请表，带身份证")
        wait{ui.onAllNodesWithText("交申请表").fetchSemanticsNodes().isNotEmpty()};ui.onNodeWithTag("quick-when",useUnmergedTree=true).assertTextEquals("明天 15:00");ui.onNodeWithText("教务处").assertExists();shot("44-add-read")
        ui.onNodeWithTag("quick-save").performClick()
        wait{app.recognition.fusion.entities.value.any{it.entity.event.title=="交申请表"}}
        val saved=app.recognition.fusion.entities.value.single().entity.event
        assertEquals(LocalDate.now().plusDays(1).atTime(15,0).atZone(zone).toInstant(),saved.task!!.deadline!!.instant);assertEquals("身份证",saved.schedule!!.materials)
        wait{ui.onAllNodesWithTag("notice-action").fetchSemanticsNodes().isNotEmpty()};ui.onNodeWithTag("notice-action").performClick();wait{app.recognition.fusion.entities.value.isEmpty()}
    }
    private fun table(day:LocalDate)=TimetableText.parse("周${"一二三四五六日"[day.dayOfWeek.value-1]} 1、2节 机器学习 教二105 1-16周\n周${"一二三四五六日"[day.dayOfWeek.value-1]} 14:00-15:35 学术英语 外语楼410 1-16周").courses
        .let{Timetable(day.with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString(),zone.id,it)}
    @Test fun timetableIsImportedShownAndSkipped() {
        val day=LocalDate.now().plusDays(1);ui.runOnIdle{ui.activity.testNow=day.atTime(13,25).atZone(zone);ui.activity.nav.openPage(HomeNav.TIMETABLE)}
        ui.onNodeWithTag("timetable-type").performClick();ui.onNodeWithTag("timetable-list").performScrollToNode(hasTestTag("timetable-text"))
        val week="一二三四五六日"[day.dayOfWeek.value-1]
        ui.onNodeWithTag("timetable-text").performTextInput("周$week 1、2节 机器学习 教二105 1-16周\n周$week 14:00-15:35 学术英语 外语楼410\n不是课的一行")
        ui.onNodeWithTag("timetable-list").performScrollToNode(hasTestTag("timetable-read"));ui.onNodeWithTag("timetable-read").performClick()
        wait{ui.onAllNodesWithTag("timetable-unread").fetchSemanticsNodes().isNotEmpty()};shot("45-timetable-check")
        // The start of term cannot be guessed, so saving without it changes nothing.
        ui.onNodeWithTag("timetable-list").performScrollToNode(hasTestTag("timetable-save"));ui.onNodeWithTag("timetable-save").performClick();ui.waitForIdle();assertNull(app.reminders.settingsState.value.timetable)
        val table=table(day);runBlocking{app.reminders.updateTimetable{table}};wait{app.reminders.settingsState.value.timetable!=null}
        ui.runOnIdle{ui.activity.nav.home()};wait{ui.onAllNodesWithText("学术英语").fetchSemanticsNodes().isNotEmpty()};shot("46-today-lessons")
        ui.onNodeWithTag("tab-1").performClick();ui.onNodeWithTag("calendar-周").performClick();shot("47-week-lessons");ui.onNodeWithTag("calendar-月").performClick();ui.runOnIdle{ui.activity.nav.home()}
        val lesson=Lessons.on(table,day,zone).last().id;ui.onNodeWithTag("today-$lesson").performClick();wait{ui.onAllNodesWithTag("lesson-skip").fetchSemanticsNodes().isNotEmpty()};ui.onNodeWithTag("lesson-skip").performClick()
        wait{app.reminders.settingsState.value.timetable!!.skipped.size==1};wait{ui.onAllNodesWithTag("today-$lesson").fetchSemanticsNodes().isEmpty()}
        ui.runOnIdle{ui.activity.nav.openPage(HomeNav.TIMETABLE)};shot("48-timetable")
    }
    @Test fun lessonReachesTheIslandAndRingsOnce() {
        val start=soon(9);Assume.assumeTrue(start.toLocalDate()==LocalDate.now()&&start.plusMinutes(45).toLocalDate()==start.toLocalDate())
        val table=table(LocalDate.now()).let{it.copy(courses=listOf(it.courses[0].copy(start=start.toLocalTime().toString(),end=start.plusMinutes(45).toLocalTime().toString())))}
        runBlocking{app.reminders.updateTimetable{table}};wait{title()=="机器学习"};assertEquals(listOf("知道了","这次不上"),live()!!.actions.map{it.title.toString()})
        live()!!.actions[1].actionIntent.send();wait{live()==null};assertEquals(1,app.reminders.settingsState.value.timetable!!.skipped.size)
    }
    private data class Row(val title:String,val start:Long,val end:Long,val allDay:Int)
    private fun calendars()=app.contentResolver.query(CalendarContract.Calendars.CONTENT_URI,arrayOf("_id"),"${CalendarContract.Calendars.ACCOUNT_NAME}=?",arrayOf(app.packageName),null)!!.use{buildList{while(it.moveToNext())add(it.getLong(0))}}
    private fun rows():List<Row> {val calendar=calendars().singleOrNull()?:return emptyList()
        return app.contentResolver.query(CalendarContract.Events.CONTENT_URI,arrayOf("title","dtstart","dtend","allDay"),"calendar_id=? AND deleted=0",arrayOf("$calendar"),"dtstart")!!.use{buildList{while(it.moveToNext())add(Row(it.getString(0),it.getLong(1),it.getLong(2),it.getInt(3)))}}}
    @Test fun phoneCalendarFollowsEventsAndLeavesEverythingElseAlone() {
        PhoneCalendar.PERMISSIONS.forEach{automation.grantRuntimePermission(app.packageName,it)}
        val before=app.contentResolver.query(CalendarContract.Calendars.CONTENT_URI,arrayOf("_id"),null,null,null)!!.use{it.count}
        val at=ZonedDateTime.now().plusDays(2).withHour(10).withMinute(0).withSecond(0).withNano(0)
        val id=save(draft("课题组组会",at,ManualCategory.MEETING,at.plusMinutes(90),"理科楼 302")).single();save(ManualEventDraft(title="买打印纸",date=at.toLocalDate().toString(),category=ManualCategory.TASK))
        runBlocking{app.phoneCalendar.sync()};assertTrue(calendars().isEmpty())
        runBlocking{app.reminders.updateViewPreferences{it.copy(phoneCalendar=true)}};wait{rows().size==2}
        val meeting=rows().single{it.title=="课题组组会"};assertEquals(at.toInstant().toEpochMilli() to at.plusMinutes(90).toInstant().toEpochMilli(),meeting.start to meeting.end);assertEquals(1,rows().single{it.title=="买打印纸"}.allDay)
        runBlocking{app.mutateEvent{app.recognition.fusion.editTime(id,Postpone.exact(at.plusHours(2)),moveEnd=true)}};wait{rows().any{it.start==at.plusHours(2).toInstant().toEpochMilli()}};assertEquals(2,rows().size)
        // What the user changes in the calendar app stays until the event itself changes.
        app.contentResolver.update(CalendarContract.Events.CONTENT_URI,android.content.ContentValues().apply{put("title","组会（改名）")},"title=?",arrayOf("课题组组会"));runBlocking{app.phoneCalendar.sync()};assertTrue(rows().any{it.title=="组会（改名）"})
        runBlocking{app.mutateEvent{app.recognition.fusion.archiveManual(id)}};wait{rows().size==1}
        runBlocking{app.reminders.updateViewPreferences{it.copy(phoneCalendar=false)}};wait{calendars().isEmpty()}
        assertEquals(before,app.contentResolver.query(CalendarContract.Calendars.CONTENT_URI,arrayOf("_id"),null,null,null)!!.use{it.count});assertFalse(app.phoneCalendar.failed.value)
    }
    @Test fun widgetsCanBeDrawnAtEveryTimeOfDay() {
        val date=LocalDate.now().plusDays(1);fun at(h:Int,m:Int=0)=date.atTime(h,m).atZone(zone)
        save(draft("课题组组会",at(14),ManualCategory.MEETING,at(15,30),"理科楼 302"),draft("回复导师论文修改意见",at(18),ManualCategory.TASK),draft("提交实验周报",at(22),ManualCategory.TASK))
        val entities=runBlocking{app.database.events().allCanonical().map{app.recognition.fusion.snapshot(it)}};val widgets=Widgets(app)
        ui.runOnIdle {
            val density=ui.activity.resources.displayMetrics.density;val image=Bitmap.createBitmap((350*density).toInt(),(690*density).toInt(),Bitmap.Config.ARGB_8888);val canvas=Canvas(image).apply{drawColor(Color.GRAY)};var top=10
            fun draw(views:android.widget.RemoteViews,left:Int,width:Int,height:Int){val view=views.apply(ui.activity,FrameLayout(ui.activity));fun px(v:Int)=(v*density).toInt()
                view.measure(View.MeasureSpec.makeMeasureSpec(px(width),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(px(height),View.MeasureSpec.EXACTLY));view.layout(0,0,px(width),px(height))
                canvas.save();canvas.translate(left*density,top*density);view.draw(canvas);canvas.restore()}
            listOf(at(13,25),at(18,40),at(21)).forEach{now->val day=DayTimeline.build(entities,now)
                draw(widgets.today(day,now),10,330,130);top+=140;draw(widgets.next(day,now),10,150,80);draw(widgets.quick(now),170,170,56);top+=90}
            File(File(app.filesDir,"shots").apply{mkdirs()},"49-widgets.png").outputStream().use{image.compress(Bitmap.CompressFormat.PNG,100,it)}
        }
        runBlocking{app.widgets.update()}
    }
    @Test fun settingsNameTheNewChoices() {
        ui.runOnIdle{ui.activity.nav.openPage(HomeNav.SETTINGS)};ui.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("phone-calendar"));shot("50-settings-new")
        ui.onNodeWithTag("phone-calendar").performClick();ui.onNodeWithTag("confirm-phone-calendar").assertExists();shot("51-phone-calendar")
        assertFalse(app.reminders.viewPreferences.value.phoneCalendar)
    }
    @Test fun exactAlarmsAreAllowed(){assertTrue(ExactAlarms.allowed(app.getSystemService(AlarmManager::class.java)))}
}
