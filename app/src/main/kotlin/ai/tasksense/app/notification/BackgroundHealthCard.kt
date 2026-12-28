package ai.tasksense.app.notification

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import ai.tasksense.app.TaskSenseApp
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable fun BackgroundHealthCard(app:TaskSenseApp) {
    val diagnostics by app.observations.diagnostics.collectAsStateWithLifecycle()
    var refresh by remember{mutableIntStateOf(0)}
    val lifecycle=androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle){val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_RESUME)refresh++};lifecycle.addObserver(observer);onDispose{lifecycle.removeObserver(observer)}}
    val optimized=remember(refresh){!app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)}
    val exit=remember(refresh){if(Build.VERSION.SDK_INT>=30)runCatching{
        app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(app.packageName,0,1).firstOrNull()?.reason
    }.getOrNull()else null}
    val reason=if(Build.VERSION.SDK_INT>=30)when(exit){
        ApplicationExitInfo.REASON_LOW_MEMORY->"系统内存不足";ApplicationExitInfo.REASON_USER_REQUESTED->"用户或系统管理操作"
        ApplicationExitInfo.REASON_CRASH,ApplicationExitInfo.REASON_CRASH_NATIVE->"应用异常退出";ApplicationExitInfo.REASON_ANR->"应用无响应"
        ApplicationExitInfo.REASON_SIGNALED->"进程被外部信号终止（系统未给出具体来源）"
        null->"系统未提供记录";else->"系统退出记录（原因码 $exit）"
    }else "当前系统不提供退出原因"
    Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        Text("后台运行与恢复",style=MaterialTheme.typography.titleMedium)
        Text("通知监听：${diagnostics.listener} · ${if(optimized)"受系统电池优化约束"else "已允许忽略电池优化"}")
        Text("最近退出：$reason")
        Text("已开启采集时会请求断连重绑并定期检查；开机、更新后恢复提醒。系统省电可能延迟恢复，强行停止后需再次打开应用。锁定最近任务不能保证后台存活。",style=MaterialTheme.typography.bodySmall)
        Text("如系统仍限制后台，请在电池设置允许后台活动，并在系统应用启动管理中允许自启动。",style=MaterialTheme.typography.bodySmall)
        Row {
            TextButton(onClick={app.listenerRecovery.request();refresh++}){Text("立即检查重连")}
            TextButton(onClick={runCatching{app.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}}){Text("电池优化设置")}
            TextButton(onClick={runCatching{app.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}}){Text("应用设置")}
        }
    }}
}
