package com.drak.ai.tools.impl

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.drak.ai.tools.*
import org.json.JSONObject

class DeviceInfoTool : Tool {
    override val spec = ToolSpec(
        "device_info", "Battery level, free storage, device model and Android version.",
        objectSchema(), Risk.LOW, readOnly = true, verification = "Read-only.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val b = ctx.context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = b?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val st = StatFs(Environment.getDataDirectory().path)
        val freeGb = st.availableBytes / 1e9; val totalGb = st.totalBytes / 1e9
        return ToolOutput(
            true,
            "battery=${if (level >= 0) level * 100 / scale else "?"}% charging=$charging " +
                "storage_free=%.1fGB/%.1fGB model=${Build.MANUFACTURER} ${Build.MODEL} android=${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})".format(freeGb, totalGb),
        )
    }
    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext) = true
}
