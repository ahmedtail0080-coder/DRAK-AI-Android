package com.drak.ai.tools.impl

import android.app.ActivityManager
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.drak.ai.tools.*
import org.json.JSONObject
import java.util.Locale

class DeviceInfoTool : Tool {
    override val spec = ToolSpec(
        "device_info",
        "Read device model, Android/API level, battery, RAM, internal storage and removable SD-card availability/free space. Read-only and uses app-accessible storage paths only.",
        objectSchema(), Risk.LOW, readOnly = true, verification = "Read-only Android system metrics.",
    )

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val app = ctx.context.applicationContext
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val internal = StatFs(Environment.getDataDirectory().path)
        val internalFree = internal.availableBytes / 1e9
        val internalTotal = internal.totalBytes / 1e9

        val activity = app.getSystemService(android.content.Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also(activity::getMemoryInfo)
        val ramFreeMb = memory.availMem / (1024.0 * 1024.0)
        val ramTotalMb = if (Build.VERSION.SDK_INT >= 16) memory.totalMem / (1024.0 * 1024.0) else -1.0

        val sd = app.getExternalFilesDirs(null)
            .filterNotNull()
            .firstOrNull { Environment.isExternalStorageRemovable(it) && Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED }
        val sdDescription = if (sd == null) {
            "unavailable"
        } else {
            runCatching {
                val stats = StatFs(sd.path)
                "mounted free=%.1fGB/%.1fGB".format(Locale.US, stats.availableBytes / 1e9, stats.totalBytes / 1e9)
            }.getOrDefault("mounted capacity_unknown")
        }

        val batteryPct = if (level >= 0 && scale > 0) "${level * 100 / scale}%" else "unknown"
        val totalRam = if (ramTotalMb >= 0) "%.0fMB".format(Locale.US, ramTotalMb) else "unknown"
        val abis = Build.SUPPORTED_ABIS.take(4).joinToString(",")
        val report = buildString {
            append("battery=").append(batteryPct).append(" charging=").append(charging)
            append(" storage_free=%.1fGB/%.1fGB".format(Locale.US, internalFree, internalTotal))
            append(" ram_free=%.0fMB/".format(Locale.US, ramFreeMb)).append(totalRam)
            append(" app_memory_class=${activity.memoryClass}MB")
            append(" sd_storage=").append(sdDescription)
            append(" model=").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
            append(" android=").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")")
            if (abis.isNotBlank()) append(" abis=").append(abis)
        }
        return ToolOutput(true, report)
    }

    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext) = true
}
