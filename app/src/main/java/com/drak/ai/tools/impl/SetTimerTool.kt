package com.drak.ai.tools.impl

import android.content.Intent
import android.provider.AlarmClock
import com.drak.ai.tools.*
import org.json.JSONObject

class SetTimerTool : Tool {
    override val spec = ToolSpec(
        "set_timer", "Start a countdown timer in the phone's clock app (1 to 86400 seconds).",
        objectSchema(Triple("seconds", "number", "duration in seconds"), Triple("label", "string", "optional label"), required = listOf("seconds")),
        Risk.LOW, permissions = listOf("com.android.alarm.permission.SET_ALARM"),
        verification = "The clock app owns the timer; DRAK cannot read it back, so result is UNVERIFIED.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val s = args.optInt("seconds", -1)
        if (s !in 1..86400) return ToolOutput(false, "المدة يجب أن تكون بين 1 و86400 ثانية")
        val i = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, s)
            .putExtra(AlarmClock.EXTRA_MESSAGE, args.optString("label", "DRAK"))
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { ctx.context.startActivity(i); ToolOutput(true, "أُرسل طلب مؤقت لمدة $s ثانية") }
        catch (e: Exception) { ToolOutput(false, "لا يوجد تطبيق ساعة يدعم المؤقت") }
    }
}
