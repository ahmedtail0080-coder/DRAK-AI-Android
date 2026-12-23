package com.drak.ai.qa

import com.drak.ai.security.Redactor
import org.json.JSONArray
import org.json.JSONObject

/** PASS = a real check ran and succeeded. BLOCKED = cannot run here (missing permission/key/hardware/user setup). NOT_RUN = deliberately not executed by this tool. */
enum class QaStatus { PASS, FAIL, BLOCKED, NOT_RUN }

data class QaCheck(val id: String, val area: String, val name: String, val status: QaStatus, val detail: String, val ms: Long = 0, val fixHint: String? = null)

data class QaDevice(val model: String, val sdk: Int, val release: String, val ramMb: Long, val lowRam: Boolean)

data class QaReport(
    val device: QaDevice, val appVersion: String, val commit: String, val generatedAt: Long,
    val checks: List<QaCheck>, val perf: Map<String, String>,
) {
    fun count(s: QaStatus) = checks.count { it.status == s }
    /** The run is only "clean" when nothing FAILed; BLOCKED/NOT_RUN are never counted as success. */
    val hasFailures get() = count(QaStatus.FAIL) > 0
}

/**
 * Serialises a report. It carries only check names, statuses and short technical details: never chat text, voice, images or files.
 * Every string passes the redactor and is length-capped, so a check cannot accidentally leak content.
 */
object QaReportWriter {
    private fun clean(s: String, max: Int = 300) = Redactor.redact(s).replace(Regex("[\\r\\n]+"), " ").take(max)

    fun toJson(r: QaReport): String = JSONObject().apply {
        put("device", JSONObject().put("model", clean(r.device.model)).put("sdk", r.device.sdk).put("release", clean(r.device.release)).put("ramMb", r.device.ramMb).put("lowRam", r.device.lowRam))
        put("appVersion", clean(r.appVersion)); put("commit", clean(r.commit)); put("generatedAt", r.generatedAt)
        put("summary", JSONObject().apply { QaStatus.values().forEach { put(it.name, r.count(it)) } })
        put("perf", JSONObject().apply { r.perf.forEach { (k, v) -> put(clean(k, 60), clean(v, 80)) } })
        put("checks", JSONArray().apply { r.checks.forEach { c ->
            put(JSONObject().put("id", c.id).put("area", clean(c.area, 60)).put("name", clean(c.name, 120)).put("status", c.status.name).put("detail", clean(c.detail)).put("ms", c.ms).put("fix", c.fixHint?.let { clean(it) } ?: JSONObject.NULL))
        } })
    }.toString(2)

    fun toText(r: QaReport): String = buildString {
        appendLine("DRAK Device QA report")
        appendLine("commit: ${clean(r.commit)}  app: ${clean(r.appVersion)}  device: ${clean(r.device.model)} (API ${r.device.sdk}, Android ${clean(r.device.release)}, RAM ${r.device.ramMb} MB, lowRam=${r.device.lowRam})")
        appendLine("PASS=${r.count(QaStatus.PASS)} FAIL=${r.count(QaStatus.FAIL)} BLOCKED=${r.count(QaStatus.BLOCKED)} NOT_RUN=${r.count(QaStatus.NOT_RUN)}")
        r.perf.forEach { (k, v) -> appendLine("perf $k = ${clean(v, 80)}") }
        r.checks.forEach { c -> appendLine("[${c.status}] ${c.area} / ${clean(c.name, 120)} — ${clean(c.detail)}" + (c.fixHint?.let { " | fix: ${clean(it)}" } ?: "")) }
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    fun toHtml(r: QaReport): String = buildString {
        append("<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'><title>DRAK QA</title><body dir=rtl style='font-family:sans-serif'>")
        append("<h2>DRAK Device QA</h2><pre>").append(esc(toText(r).lines().take(3).joinToString("\n"))).append("</pre><table border=1 cellpadding=4>")
        r.checks.forEach { c -> append("<tr><td>${c.status}</td><td>${esc(clean(c.area, 60))}</td><td>${esc(clean(c.name, 120))}</td><td>${esc(clean(c.detail))}</td></tr>") }
        append("</table></body>")
    }
}
