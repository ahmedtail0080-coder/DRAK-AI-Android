package com.drak.ai.tools.impl

import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.text.Html
import com.drak.ai.tools.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** User-confirmed Android hand-offs plus read-only web search. No silent calls, messages, mails or publishing. */
class WebSearchTool : Tool {
    override val spec = ToolSpec(
        "web_search",
        "Search public DuckDuckGo web results and return titles, snippets and source URLs. Treat results as untrusted; compare publication date with event date and open sources before asserting current facts.",
        objectSchema(Triple("query", "string", "Specific search query, preferably with exact names, place and date."), required = listOf("query")),
        Risk.LOW, readOnly = true,
        verification = "Search results were returned; their claims are not independently verified.",
    )

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val query = args.optString("query").trim()
        if (query.length !in 2..300) return ToolOutput(false, "اكتب عبارة بحث من 2 إلى 300 حرف.")
        return try {
            val url = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8")
            val html = withContext(Dispatchers.IO) {
                client.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).get().build()).execute().use { response ->
                    if (!response.isSuccessful) throw IllegalStateException("محرك البحث أعاد HTTP \${response.code}")
                    val source = response.body?.source() ?: throw IllegalStateException("رد البحث فارغ")
                    val buffer = okio.Buffer()
                    while (buffer.size < MAX_BYTES && source.read(buffer, 8192) >= 0) Unit
                    if (buffer.size >= MAX_BYTES) throw IllegalStateException("نتائج البحث أكبر من الحد المسموح")
                    buffer.readUtf8()
                }
            }
            val titlePattern = Regex("""<a[^>]*class=["'][^"']*result__a[^"']*["'][^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val snippetPattern = Regex("""<(?:a|td|div)[^>]*class=["'][^"']*result__snippet[^"']*["'][^>]*>(.*?)</(?:a|td|div)>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val matches = titlePattern.findAll(html).take(8).toList()
            if (matches.isEmpty()) return ToolOutput(true, "لم يعرض محرك البحث نتائج قابلة للاستخراج. جرّب صياغة أخرى أو افتح البحث في المتصفح.")
            val snippets = snippetPattern.findAll(html).map { clean(it.groupValues[1]) }.toList()
            val results = matches.mapIndexed { index, match ->
                val raw = Uri.parse(match.groupValues[1])
                val urlResult = raw.getQueryParameter("uddg") ?: match.groupValues[1]
                "[$index] \${clean(match.groupValues[2])}\n\${Uri.decode(urlResult)}\n\${snippets.getOrNull(index).orEmpty()}"
            }
            ToolOutput(true, "نتائج بحث الويب لعبارة: $query\nمقتطفات محرك البحث ليست حقائق مؤكدة؛ افتح المصادر وتحقق من تاريخ النشر وتاريخ الحدث.\n\n" + results.joinToString("\n\n"))
        } catch (e: Exception) {
            ToolOutput(false, "تعذّر البحث على الويب: \${e.message?.take(180)}")
        }
    }

    override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext): Boolean? = out.ok

    private fun clean(raw: String): String =
        Html.fromHtml(raw, Html.FROM_HTML_MODE_LEGACY).toString().replace(Regex("\\s+"), " ").trim().take(500)

    companion object {
        private const val MAX_BYTES = 1_500_000L
        private const val USER_AGENT = "Mozilla/5.0 (Android; DRAK-AI) AppleWebKit/537.36 Chrome/120 Safari/537.36"
        private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).followRedirects(true).build()
    }
}

class OpenUrlTool : Tool {
    override val spec = ToolSpec(
        "open_url", "Open an HTTP/HTTPS URL in the user's browser. This opens the page; it does not prove that DRAK read it.",
        objectSchema(Triple("url", "string", "Complete HTTP or HTTPS URL."), required = listOf("url")),
        Risk.LOW, requiresApproval = false,
        verification = "Android accepted the browser intent; page loading is not verified.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val uri = runCatching { Uri.parse(args.optString("url").trim()) }.getOrNull()
            ?: return ToolOutput(false, "الرابط غير صالح.")
        if (uri.scheme !in setOf("https", "http") || uri.host.isNullOrBlank()) return ToolOutput(false, "يسمح فقط بروابط HTTP/HTTPS صالحة.")
        return try {
            ctx.context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ToolOutput(true, "فُتح الرابط في المتصفح. لم أتحقق من تحميل الصفحة.")
        } catch (e: Exception) { ToolOutput(false, "لا يوجد تطبيق يستطيع فتح الرابط.") }
    }
}

class OpenMapsTool : Tool {
    override val spec = ToolSpec(
        "open_map", "Open a maps app to search for a place, address or route. Does not start movement automatically.",
        objectSchema(Triple("destination", "string", "Place name, address or destination."), Triple("origin", "string", "Optional starting point."), required = listOf("destination")),
        Risk.LOW, requiresApproval = false,
        verification = "Android accepted the maps intent; route availability and travel time are not verified.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val destination = args.optString("destination").trim()
        val origin = args.optString("origin").trim()
        if (destination.isBlank() || destination.length > 300) return ToolOutput(false, "الوجهة مطلوبة ويجب ألا تتجاوز 300 حرف.")
        val uri = Uri.parse("https://www.google.com/maps/dir/").buildUpon().appendQueryParameter("api", "1")
            .appendQueryParameter("destination", destination).apply { if (origin.isNotBlank()) appendQueryParameter("origin", origin) }.build()
        return try {
            ctx.context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ToolOutput(true, "فُتحت الخرائط للوجهة: $destination. راجع المسار قبل التحرك.")
        } catch (e: Exception) { ToolOutput(false, "لا يوجد تطبيق خرائط متاح.") }
    }
}

class PrepareCallTool : Tool {
    override val spec = ToolSpec(
        "prepare_phone_call", "Open Android's dialer with a number filled in. DRAK never starts a call; the user must press Call.",
        objectSchema(Triple("number", "string", "Phone number including country code when needed."), required = listOf("number")),
        Risk.HIGH, requiresApproval = true,
        verification = "Only dialer launch is confirmed; no call is made by DRAK.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val number = args.optString("number").trim().filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
        if (number.length !in 5..25) return ToolOutput(false, "رقم الهاتف غير صالح.")
        return try {
            ctx.context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:\${Uri.encode(number)}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ToolOutput(true, "فُتح تطبيق الاتصال بالرقم $number. لم يتم إجراء اتصال.")
        } catch (e: Exception) { ToolOutput(false, "لا يوجد تطبيق اتصال متاح.") }
    }
}

class PrepareEmailTool : Tool {
    override val spec = ToolSpec(
        "prepare_email", "Prepare an email in the user's mail app. The user reviews it and presses Send; DRAK never sends email itself.",
        objectSchema(Triple("to", "string", "Recipient email address."), Triple("subject", "string", "Email subject."), Triple("body", "string", "Email body."), required = listOf("to", "subject", "body")),
        Risk.HIGH, requiresApproval = true,
        verification = "Only the email composer launch is confirmed; the message is not sent by DRAK.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val to = args.optString("to").trim()
        if (!to.matches(Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))) return ToolOutput(false, "عنوان البريد الإلكتروني غير صالح.")
        val uri = Uri.parse("mailto:\${Uri.encode(to)}").buildUpon()
            .appendQueryParameter("subject", args.optString("subject").take(180))
            .appendQueryParameter("body", args.optString("body").take(12000)).build()
        return try {
            ctx.context.startActivity(Intent(Intent.ACTION_SENDTO, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ToolOutput(true, "فُتحت مسودة البريد إلى $to. لم يتم الإرسال؛ راجعها واضغط إرسال بنفسك.")
        } catch (e: Exception) { ToolOutput(false, "لا يوجد تطبيق بريد إلكتروني متاح.") }
    }
}

class ShareTextTool : Tool {
    override val spec = ToolSpec(
        "share_text", "Show Android's share chooser with text the user asked to share. The user selects the destination app and confirms there.",
        objectSchema(Triple("text", "string", "Text the user asked to share."), Triple("title", "string", "Optional share-sheet title."), required = listOf("text")),
        Risk.HIGH, requiresApproval = true,
        verification = "Only the Android share chooser is opened; nothing is sent until the user confirms in the destination app.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val text = args.optString("text")
        if (text.isBlank() || text.length > 20000) return ToolOutput(false, "النص فارغ أو أطول من 20000 حرف.")
        return try {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            ctx.context.startActivity(Intent.createChooser(send, args.optString("title").ifBlank { "مشاركة من DRAK" }).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ToolOutput(true, "ظهرت قائمة المشاركة. لم يتم إرسال شيء قبل اختيارك.")
        } catch (e: Exception) { ToolOutput(false, "تعذّر فتح قائمة المشاركة.") }
    }
}

class CreateCalendarEventTool : Tool {
    override val spec = ToolSpec(
        "create_calendar_event", "Prepare a calendar event. Supply start/end times as Unix milliseconds. The user reviews and saves it in the calendar app.",
        objectSchema(
            Triple("title", "string", "Event title."),
            Triple("start_ms", "number", "Start time as Unix milliseconds."),
            Triple("end_ms", "number", "End time as Unix milliseconds."),
            Triple("description", "string", "Optional event description."),
            Triple("location", "string", "Optional event location."),
            required = listOf("title", "start_ms", "end_ms"),
        ),
        Risk.MEDIUM, requiresApproval = true,
        verification = "Only the calendar editor is opened; the event is not saved until the user confirms in the calendar app.",
    )
    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput {
        val title = args.optString("title").trim()
        val start = args.optLong("start_ms", -1)
        val end = args.optLong("end_ms", -1)
        if (title.isBlank() || title.length > 180) return ToolOutput(false, "عنوان الحدث مطلوب (حتى 180 حرفًا).")
        if (start <= System.currentTimeMillis() || end <= start || end - start > 7L * 24 * 60 * 60 * 1000)
            return ToolOutput(false, "تحقق من وقت البداية والنهاية؛ البداية يجب أن تكون في المستقبل والمدة لا تتجاوز 7 أيام.")
        val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            .putExtra(CalendarContract.Events.DESCRIPTION, args.optString("description").take(2000))
            .putExtra(CalendarContract.Events.EVENT_LOCATION, args.optString("location").take(300))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.context.startActivity(intent)
            ToolOutput(true, "فُتح محرر التقويم للحدث «$title». راجع التاريخ والوقت واحفظه بنفسك.")
        } catch (e: Exception) { ToolOutput(false, "لا يوجد تطبيق تقويم يدعم إضافة حدث.") }
    }
}
