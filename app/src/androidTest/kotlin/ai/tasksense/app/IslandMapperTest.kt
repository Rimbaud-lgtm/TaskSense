package ai.tasksense.app

import android.app.Notification
import android.os.UserHandle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ai.tasksense.app.notification.NotificationMapper
import ai.tasksense.core.*
import ai.tasksense.core.recognition.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IslandMapperTest {
    @Test fun explicitDirectStableSenderSeparatesIncomingOutgoingAndUnknownPlainText() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext;require(ctx.packageName.endsWith(".verification"))
        val self=Person.Builder().setName("模拟本人").setKey("stable-self").build()
        val sender=Person.Builder().setName("模拟来信人").setKey("stable-sender").build()
        fun mapped(person:Person?,group:Boolean?,style:Boolean=true):MessageContext {
            val builder=NotificationCompat.Builder(ctx,"mapper-test").setSmallIcon(android.R.drawable.ic_dialog_info).setContentText("模拟事项")
            if(style){val messaging=NotificationCompat.MessagingStyle(self)
                if(group!=null)messaging.setGroupConversation(group)
                messaging.addMessage("请于5分钟后提交模拟报告",System.currentTimeMillis(),person);builder.setStyle(messaging)
            }
            val sbn=StatusBarNotification("fixture.android",ctx.packageName,4,"test",10001,0,0,builder.build(),android.os.Process.myUserHandle(),System.currentTimeMillis())
            return NotificationMapper().map(sbn,CaptureAction.POSTED).messageContext
        }
        assertEquals(MessageDirection.INCOMING,mapped(sender,false).direction)
        assertTrue(mapped(sender,false).reliable)
        assertEquals(MessageDirection.OUTGOING,mapped(self,false).direction)
        assertFalse(mapped(sender,true).reliable)
        assertEquals(MessageDirection.UNKNOWN,mapped(null,null,false).direction)
    }
}
