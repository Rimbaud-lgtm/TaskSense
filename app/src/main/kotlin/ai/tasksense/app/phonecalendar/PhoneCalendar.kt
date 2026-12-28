package ai.tasksense.app.phonecalendar

import ai.tasksense.app.TaskSenseApp
import ai.tasksense.core.calendar.*
import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.*
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZonedDateTime

/**
 * Copies confirmed events and lessons into the phone's calendar, off until the user turns it on.
 * Everything lives in one separate calendar named TaskSense. Calendars and events of other apps are never read or changed.
 */
class PhoneCalendar(private val app:TaskSenseApp) {
    private val resolver=app.contentResolver;private val gate=Mutex()
    private val _failed=MutableStateFlow(false);val failed=_failed.asStateFlow()
    fun allowed()=PERMISSIONS.all{ContextCompat.checkSelfPermission(app,it)==PackageManager.PERMISSION_GRANTED}
    /** A local calendar is owned by the app that made it, so it may also use the private columns for its own keys. */
    private fun own(uri:android.net.Uri)=uri.buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER,"true")
        .appendQueryParameter(Calendars.ACCOUNT_NAME,app.packageName).appendQueryParameter(Calendars.ACCOUNT_TYPE,CalendarContract.ACCOUNT_TYPE_LOCAL).build()
    private fun find():Long? = resolver.query(own(Calendars.CONTENT_URI),arrayOf(Calendars._ID),"${Calendars.ACCOUNT_NAME}=? AND ${Calendars.ACCOUNT_TYPE}=? AND ${Calendars.NAME}=?",
        arrayOf(app.packageName,CalendarContract.ACCOUNT_TYPE_LOCAL,NAME),null)?.use{if(it.moveToFirst())it.getLong(0)else null}
    private fun create():Long=ContentUris.parseId(requireNotNull(resolver.insert(own(Calendars.CONTENT_URI),ContentValues().apply {
        put(Calendars.ACCOUNT_NAME,app.packageName);put(Calendars.ACCOUNT_TYPE,CalendarContract.ACCOUNT_TYPE_LOCAL);put(Calendars.NAME,NAME);put(Calendars.CALENDAR_DISPLAY_NAME,"TaskSense")
        put(Calendars.CALENDAR_COLOR,0xFF1F5FD9.toInt());put(Calendars.CALENDAR_ACCESS_LEVEL,Calendars.CAL_ACCESS_OWNER);put(Calendars.OWNER_ACCOUNT,app.packageName)
        put(Calendars.VISIBLE,1);put(Calendars.SYNC_EVENTS,1)
    })))
    private fun values(entry:PhoneEntry)=ContentValues().apply {
        put(Events.TITLE,entry.title);put(Events.DTSTART,entry.start);put(Events.DTEND,entry.end);put(Events.ALL_DAY,if(entry.allDay)1 else 0);put(Events.EVENT_TIMEZONE,entry.zone)
        put(Events.EVENT_LOCATION,entry.place);put(Events.DESCRIPTION,entry.note);put(Events.HAS_ALARM,0);put(Events.SYNC_DATA1,entry.key);put(Events.SYNC_DATA2,entry.digest)
    }
    suspend fun sync(now:ZonedDateTime=ZonedDateTime.now())=gate.withLock {
        if(!allowed())return@withLock
        try {
            val on=app.reminders.viewPreferences.value.phoneCalendar;val existing=find()
            if(!on){existing?.let{resolver.delete(ContentUris.withAppendedId(own(Calendars.CONTENT_URI),it),null,null)};_failed.value=false;return@withLock}
            val calendar=existing?:create()
            val rows=resolver.query(own(Events.CONTENT_URI),arrayOf(Events._ID,Events.SYNC_DATA1,Events.SYNC_DATA2),"${Events.CALENDAR_ID}=?",arrayOf("$calendar"),null)?.use{cursor->
                buildList{while(cursor.moveToNext())cursor.getString(1)?.let{add(PhoneRow(cursor.getLong(0),it,cursor.getString(2).orEmpty()))}}}.orEmpty()
            val entities=app.database.events().allCanonical().mapNotNull{row->runCatching{app.recognition.fusion.snapshot(row)}.getOrNull()}
            val wanted=PhoneMirror.wanted(entities,Lessons.all(app.reminders.settingsState.value.timetable,now.zone),now)
            val change=PhoneMirror.plan(rows,wanted);if(change.none){_failed.value=false;return@withLock}
            val work=ArrayList<ContentProviderOperation>();val events=own(Events.CONTENT_URI)
            change.add.forEach{work+=ContentProviderOperation.newInsert(events).withValues(values(it).apply{put(Events.CALENDAR_ID,calendar)}).build()}
            change.replace.forEach{(row,entry)->work+=ContentProviderOperation.newUpdate(ContentUris.withAppendedId(events,row)).withValues(values(entry)).build()}
            change.remove.forEach{work+=ContentProviderOperation.newDelete(ContentUris.withAppendedId(events,it)).build()}
            work.chunked(100).forEach{resolver.applyBatch(CalendarContract.AUTHORITY,ArrayList(it))}
            _failed.value=false
        }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:Exception){_failed.value=true}
    }
    companion object {const val NAME="tasksense";val PERMISSIONS=arrayOf(Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR)}
}
