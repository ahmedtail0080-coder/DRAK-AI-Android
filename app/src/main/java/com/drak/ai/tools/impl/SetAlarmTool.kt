package com.drak.ai.tools.impl

import android.content.Intent
import android.provider.AlarmClock
import com.drak.ai.tools.*
import org.json.JSONObject

/** Hands alarm creation to Android Clock; the owner reviews/confirms there. */
class SetAlarmTool : Tool {
    override val spec = ToolSpec(
        "set_alarm",
        "Prepare an alarm in the Android clock app using 24-hour time. Optional repeat days are ISO weekdays 1=Monday through 7=Sunday, comma-separated. The owner confirms in the clock app.",
        objectSchema(
            Triple("hour", "number", "Hour from 0 to 23."),
            Triple("minute", "number", "Minute from 0 to 59."),
            Triple("label", "string", "Optional alarm label."),
            Triple("days", "string", "Optional comma-separated repeat days: 1=Monday through 7=Sunday."),
            required = listOf("hour", "minute"),
        ),
        Risk.MEDIUM,
        permissions = listOf("com.android.alarm.permission.SET_ALARM"),
        verification = "Only the Android alarm editor/clock hand-off is requested; actual alarm creation is not verified by DRAK.",
    )

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val hour = args.optInt("hour", -1)
        val minute = args.optInt("minute", -1)
        val label = args.optString("label").trim().take(80)
        if (hour !in 0..23 || minute !in 0..59) return ToolOutput(false, "وقت المنبّه غير صالح؛ الساعة 0–23 والدقيقة 0–59.")
        val dayText = args.optString("days").trim()
        val days = if (dayText.isBlank()) emptyList() else dayText.split(",").mapNotNull { it.trim().toIntOrNull() }
        if (dayText.isNotBlank() && (days.isEmpty() || days.size != dayText.split(",").size || days.any { it !in 1..7 } || days.distinct().size != days.size)) {
            return ToolOutput(false, "أيام التكرار يجب أن تكون أرقامًا من 1 إلى 7 دون تكرار.")
        }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "DRAK" })
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (days.isNotEmpty()) intent.putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(days.map { if (it == 7) 1 else it + 1 }))
        return try {
            ctx.context.startActivity(intent)
            val repeat = if (days.isEmpty()) "مرة واحدة" else "أيام الأسبوع: " + days.joinToString(",")
            ToolOutput(true, "فُتح إعداد المنبّه على ${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')} ($repeat). راجع الإعداد واحفظه في تطبيق الساعة.")
        } catch (e: Exception) {
            ToolOutput(false, "لم أتمكن من فتح تطبيق الساعة لإعداد المنبّه.")
        }
    }
}
