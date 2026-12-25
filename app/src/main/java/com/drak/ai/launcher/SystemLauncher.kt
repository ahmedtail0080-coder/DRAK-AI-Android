package com.drak.ai.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings

/** Hand-off to the phone's original launcher. DRAK never changes system settings; it only opens other launchers. */
object SystemLauncher {
    /** Other installed HOME apps (not DRAK), system ones first. */
    fun others(context: Context): List<android.content.pm.ResolveInfo> {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return context.packageManager.queryIntentActivities(home, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .sortedByDescending { it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
    }

    /** @return true if another launcher was opened; otherwise opens the default-home chooser settings. */
    fun openOriginal(context: Context): Boolean {
        val target = others(context).firstOrNull()
        return try {
            if (target != null) {
                context.startActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .setComponent(ComponentName(target.activityInfo.packageName, target.activityInfo.name))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                true
            } else {
                context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); false
            }
        } catch (e: Exception) { false }
    }
}
