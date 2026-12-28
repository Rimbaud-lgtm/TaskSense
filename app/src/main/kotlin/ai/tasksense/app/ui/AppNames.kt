package ai.tasksense.app.ui

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

/** Turns a package name into the name people know. Results are kept because lookups cross a process border. */
class AppNames(context:Context) {
    private val manager=context.packageManager;private val known=mutableMapOf("local.input" to "你贴的文字","local.share" to "你分享的文字","local.user" to "你")
    fun of(packageName:String)=known.getOrPut(packageName){
        if(packageName.startsWith("fixture."))"模拟消息" else runCatching{manager.getApplicationLabel(manager.getApplicationInfo(packageName,0)).toString()}.getOrDefault("其他应用")}
}
@Composable fun rememberAppNames():AppNames {val context=LocalContext.current;return remember{AppNames(context.applicationContext)}}
