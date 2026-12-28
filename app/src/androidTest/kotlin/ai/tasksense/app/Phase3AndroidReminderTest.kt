package ai.tasksense.app

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import ai.tasksense.app.reminder.*
import ai.tasksense.core.reminder.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class Phase3AndroidReminderTest {
    private val ctx get()=InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var scheduler:AndroidReminderScheduler
    @Before fun setup(){require(ctx.packageName.endsWith(".verification"));scheduler=AndroidReminderScheduler(ctx)}
    @After fun close(){scheduler.cancelAll()}
    private fun plan(id:String="synthetic-lane")=ReminderPlan(id,"synthetic-entity",ReminderKind.DEADLINE,"synthetic-key",
        Instant.now().plusSeconds(7200),Instant.now().plusSeconds(3600),Instant.now().plusSeconds(86400))
    private fun pending(id:String)=PendingIntent.getBroadcast(ctx,0,Intent(ctx,ReminderAlarmReceiver::class.java).apply{
        action="${ctx.packageName}.REMINDER";data=Uri.parse("tasksense://alarm/${ReminderPolicy.digest(id)}")
    },PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
    @Test fun realAlarmPendingIntentIdentityIsIdempotentAndCancelRemovesIt(){
        val p=plan();scheduler.schedule(p);val first=pending(p.id);assertNotNull(first)
        scheduler.schedule(p.copy(fireAt=p.fireAt.plusSeconds(60)));assertEquals(first,pending(p.id))
        scheduler.cancel(p.id);assertNull(pending(p.id))
    }
    @Test fun persistentAlarmRegistryAllowsNewSchedulerToClearOutstandingPlans(){
        scheduler.schedule(plan("synthetic-one"));scheduler.schedule(plan("synthetic-two"))
        assertNotNull(pending("synthetic-one"));AndroidReminderScheduler(ctx).cancelAll()
        assertNull(pending("synthetic-one"));assertNull(pending("synthetic-two"))
    }
    @Test fun actualNotificationIsPrivateSingleLaneAndUpdateIsSilent(){
        Assume.assumeTrue("No automated permission grant; test requires existing notification permission",scheduler.canNotify())
        val p=plan();assertTrue(scheduler.deliver(p,false));assertTrue(scheduler.deliver(p,false))
        val manager=ctx.getSystemService(NotificationManager::class.java)
        val records=manager.activeNotifications.filter{it.tag==p.id};assertEquals(1,records.size)
        val notification=records.single().notification
        assertEquals("一件安排，还有 2 小时",notification.extras.getString(Notification.EXTRA_TITLE));assertEquals(Notification.VISIBILITY_PRIVATE,notification.visibility)
        assertNotNull(notification.publicVersion);assertNotNull(notification.contentIntent)
        if(Build.VERSION.SDK_INT>=31)assertTrue(notification.contentIntent.isImmutable)
        scheduler.update(p.copy(entityRevision=3));assertEquals(1,manager.activeNotifications.count{it.tag==p.id})
        scheduler.cancel(p.id)
        val until=System.currentTimeMillis()+3000
        while(manager.activeNotifications.any{it.tag==p.id}&&System.currentTimeMillis()<until)Thread.sleep(25)
        assertFalse(manager.activeNotifications.any{it.tag==p.id})
    }
    @Test fun reviewHintDisabledClearsOnlyThisAppsReviewNotification(){
        scheduler.reviewHint(2,true);scheduler.reviewHint(0,false)
        val manager=ctx.getSystemService(NotificationManager::class.java);val until=System.currentTimeMillis()+3000
        while(manager.activeNotifications.any{it.tag=="review-hints"}&&System.currentTimeMillis()<until)Thread.sleep(25)
        assertFalse(manager.activeNotifications.any{it.tag=="review-hints"})
    }
}
