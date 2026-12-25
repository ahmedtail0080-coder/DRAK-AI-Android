package com.drak.ai.tools.impl

import android.content.Intent
import android.net.Uri
import com.drak.ai.tools.*
import org.json.JSONObject

/** Opens the SMS composer pre-filled. DRAK never sends: the user presses Send in their messaging app. */
class PrepareSmsTool : Tool {
    override val spec = ToolSpec(
        "prepare_sms", "Open the messaging app with a pre-filled SMS (recipient + text). The user reviews and sends it manually.",
        objectSchema(Triple("number", "string", "phone number"), Triple("text", "string", "message text"), required = listOf("number", "text")),
        Risk.HIGH, requiresApproval = true,
        preconditions = "User approves after seeing recipient and text.",
        verification = "Cannot verify sending; DRAK does not send.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val n = args.optString("number").filter { it.isDigit() || it == '+' }
        if (n.length < 5) return ToolOutput(false, "رقم غير صالح")
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$n")).putExtra("sms_body", args.optString("text"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { ctx.context.startActivity(i); ToolOutput(true, "فُتحت الرسالة للمراجعة؛ لم تُرسَل") }
        catch (e: Exception) { ToolOutput(false, "لا يوجد تطبيق رسائل") }
    }
}
