package com.drak.ai.tools

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

data class AppInfo(val label: String, val packageName: String, val category: Int)

interface AppCatalog {
    fun all(): List<AppInfo>
    fun search(query: String): List<AppInfo>
    fun launch(packageName: String): Boolean
}

/**
 * Lists only apps that expose a launcher activity, using a <queries> entry in the manifest
 * (no QUERY_ALL_PACKAGES permission). Loaded on demand and cached until [refresh].
 */
class AndroidAppCatalog(private val context: Context) : AppCatalog {
    @Volatile private var cache: List<AppInfo>? = null

    fun refresh() { cache = null }

    override fun all(): List<AppInfo> = cache ?: load().also { cache = it }

    private fun load(): List<AppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .mapNotNull { ri ->
                val ai = ri.activityInfo ?: return@mapNotNull null
                if (ai.packageName == context.packageName) return@mapNotNull null
                val cat = if (android.os.Build.VERSION.SDK_INT >= 26) ai.applicationInfo.category else ApplicationInfo.CATEGORY_UNDEFINED
                AppInfo(ri.loadLabel(pm).toString(), ai.packageName, cat)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    override fun search(query: String): List<AppInfo> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return all()
        return all().filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
    }

    override fun launch(packageName: String): Boolean {
        val i = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        return try {
            context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        } catch (e: Exception) { false }
    }
}
