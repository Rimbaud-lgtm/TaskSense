package ai.tasksense.app

import ai.tasksense.app.diagnostics.*
import ai.tasksense.app.ui.*
import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private var permissions by mutableStateOf(PermissionSnapshot())
    private var unlocked by mutableStateOf(false)
    /** Tests move around through this instead of tapping hidden pages. */
    internal val nav=HomeNav()
    /** Only UI tests set this, to look at another time of day. */
    internal var testNow by mutableStateOf<java.time.ZonedDateTime?>(null)
    private val app get() = application as TaskSenseApp
    private val notificationRequest=registerForActivityResult(ActivityResultContracts.RequestPermission()){
        permissions=PermissionDiagnostics.snapshot(this);app.refreshReminderPermissions()
    }
    private var afterCalendar:((Boolean)->Unit)?=null
    private val calendarRequest=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){answer->
        afterCalendar?.invoke(answer.values.all{it});afterCalendar=null
    }
    private fun route(intent:Intent) {
        val entity=intent.getStringExtra("entityId");val candidate=intent.getStringExtra("candidateId")
        val text=if(intent.action==Intent.ACTION_SEND&&intent.type=="text/plain")intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.take(4096)?.toString()else null
        intent.removeExtra(Intent.EXTRA_TEXT)
        val lesson=intent.getStringExtra("lessonId")
        when {
            intent.getBooleanExtra("openAdd",false)->{nav.home();nav.adding=true}
            lesson!=null->{nav.home();nav.lesson=lesson}
            intent.getBooleanExtra("openReminderSettings",false)->{nav.home();nav.openPage(HomeNav.SETTINGS)}
            text!=null->{nav.home();nav.sharedText=text;nav.openPage(HomeNav.INPUT)}
            candidate!=null->{nav.home(HomeNav.REVIEW);nav.openCandidate(candidate,intent.getStringExtra("eventAction"))}
            intent.getBooleanExtra("openReview",false)->nav.home(HomeNav.REVIEW)
            intent.getBooleanExtra("openWrap",false)->{nav.home();nav.openPage(HomeNav.WRAP)}
            entity!=null->{nav.home(if(intent.getBooleanExtra("openCalendar",false))HomeNav.CALENDAR else HomeNav.TODAY);nav.openDetail(entity,action=intent.getStringExtra("eventAction"))}
            else->nav.home()
        }
    }
    override fun onSaveInstanceState(outState:Bundle){super.onSaveInstanceState(outState);nav.save(outState)}
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        if(savedInstanceState==null)route(intent)else nav.restore(savedInstanceState)
        setContent {
            HomeShell(app,nav,HostState(permissions,unlocked),HostActions(
                    requestNotifications={
                        val asked=getSharedPreferences("reminder_permission_guide",MODE_PRIVATE)
                        val runtimeDenied=Build.VERSION.SDK_INT>=33&&ContextCompat.checkSelfPermission(this,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED
                        if(runtimeDenied&&(!asked.getBoolean("asked",false)||shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))){
                            asked.edit().putBoolean("asked",true).apply();notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }else runCatching{startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))}
                            .onFailure{Toast.makeText(this,"系统通知设置暂时不可用",Toast.LENGTH_LONG).show()}
                    },
                    requestCalendar={done->if(app.phoneCalendar.allowed())done(true)else{afterCalendar=done;calendarRequest.launch(ai.tasksense.app.phonecalendar.PhoneCalendar.PERMISSIONS)}},
                    openNotificationAccess = {
                        runCatching { startActivity(PermissionDiagnostics.accessIntent()) }
                            .onFailure { Toast.makeText(this, "系统未提供通知访问设置入口", Toast.LENGTH_LONG).show() }
                    },
                    reconnect = {
                        runCatching {
                            if (permissions.notificationAccess)
                                NotificationListenerService.requestRebind(PermissionDiagnostics.component(this))
                        }.onFailure { Toast.makeText(this, "无法请求重连，请检查系统授权", Toast.LENGTH_LONG).show() }
                    }),testNow)
        }
    }
    override fun onResume() {
        super.onResume()
        val next = PermissionDiagnostics.snapshot(this)
        app.observations.setNotificationAccess(next.notificationAccess)
        permissions = next
        unlocked = !getSystemService(KeyguardManager::class.java).isDeviceLocked
        app.setActivityVisible(true);app.refreshReminderPermissions()
        app.listenerRecovery.request()
    }
    override fun onPause() {
        unlocked = false
        app.setActivityVisible(false)
        super.onPause()
    }
    override fun onNewIntent(intent:Intent){super.onNewIntent(intent);setIntent(intent);route(intent)}
}
