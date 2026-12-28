package ai.tasksense.app.notification

import android.app.Notification
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import ai.tasksense.core.*
import java.time.Instant
import java.time.ZoneId
import ai.tasksense.core.recognition.*

/** Snapshot only. No package lookups, hashing, disk or network work in callbacks. */
class NotificationMapper : SourceAdapter {
    override val kind = SourceKind.SYSTEM_NOTIFICATION
    fun map(sbn: StatusBarNotification, action: CaptureAction, receivedAt: Instant = Instant.now()): RawNotification {
        val n = sbn.notification
        if (action == CaptureAction.REMOVED) return RawNotification(
            packageName = sbn.packageName, notificationKey = sbn.key,
            postedAt = Instant.ofEpochMilli(sbn.postTime), receivedAt = receivedAt,
            timezone = ZoneId.systemDefault().id, action = action,
        )
        val extras = n.extras ?: Bundle.EMPTY
        var oversized = false
        fun bounded(value: CharSequence?): String? {
            if (value == null) return null
            if (value.length > 4096) oversized = true
            return value.take(4096).toString()
        }
        @Suppress("DEPRECATION")
        val bundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if ((bundles?.size ?: 0) > 32) oversized = true
        val style = if(bundles!=null&&bundles.size<=32)NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)else null
        val styleMessages=style?.messages.orEmpty()
        // Explicit direct-chat metadata and stable Person identities only. Plain WeChat text has unknown direction.
        val sender=styleMessages.lastOrNull()?.person
        val senderId=sender?.key?.takeIf(String::isNotBlank)?:sender?.uri?.takeIf(String::isNotBlank)
        val own=style?.user
        val ownId=own?.key?.takeIf(String::isNotBlank)?:own?.uri?.takeIf(String::isNotBlank)
        val direct=extras.containsKey("android.isGroupConversation")&&!extras.getBoolean("android.isGroupConversation",true)
        val messageContext=if(direct&&senderId!=null&&ownId!=null)MessageContext(
            if(senderId==ownId)MessageDirection.OUTGOING else MessageDirection.INCOMING,RecipientScope.DIRECT_CURRENT_USER,true)else MessageContext()
        val messages = styleMessages.take(32).map { message ->
            MessagePart(bounded(message.text), message.timestamp.takeIf { it > 0 }?.let(Instant::ofEpochMilli))
        }
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if ((lines?.size ?: 0) > 32) oversized = true
        val textLines = lines?.take(32)?.mapNotNull(::bounded).orEmpty()
        val title = bounded(extras.getCharSequence(Notification.EXTRA_TITLE))
        val text = bounded(extras.getCharSequence(Notification.EXTRA_TEXT))
        val bigText = bounded(extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
        return RawNotification(
            packageName = sbn.packageName, notificationKey = sbn.key,
            postedAt = Instant.ofEpochMilli(sbn.postTime), receivedAt = receivedAt,
            timezone = ZoneId.systemDefault().id, title = title, text = text, bigText = bigText,
            messages = messages, textLines = textLines,
            isGroupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            action = action, oversized = oversized,messageContext=messageContext,
        )
    }
}
