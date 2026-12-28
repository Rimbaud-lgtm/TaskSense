package ai.tasksense.app.diagnostics

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

data class InstalledSource(val packageName: String, val label: String, val version: String)
@Suppress("DEPRECATION")
fun installedSources(context: Context): List<InstalledSource> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolved = if (Build.VERSION.SDK_INT >= 33)
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    else pm.queryIntentActivities(intent, 0)
    return resolved.mapNotNull {
        val pkg = it.activityInfo?.packageName ?: return@mapNotNull null
        if (pkg == context.packageName) return@mapNotNull null
        try {
            val info = if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            else pm.getPackageInfo(pkg, 0)
            InstalledSource(pkg, it.loadLabel(pm).toString(), info.versionName ?: "UNKNOWN")
        } catch (_: PackageManager.NameNotFoundException) { null }
    }.distinctBy { it.packageName }.sortedBy { it.label }
}
