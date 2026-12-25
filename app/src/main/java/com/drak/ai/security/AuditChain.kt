package com.drak.ai.security

import java.security.MessageDigest

/** One tamper-evident audit record. [hash] = SHA-256 over all fields plus [prevHash]. */
data class AuditEntry(
    val seq: Long, val ts: Long, val source: String, val task: String, val tool: String,
    val approval: String, val result: String, val detail: String, val prevHash: String, val hash: String,
)

data class AuditVerdict(val ok: Boolean, val checked: Int, val brokenAtSeq: Long?, val reason: String?)

/**
 * Hash chain over the audit log. Detects modification of any record and removal of a record from the middle.
 * It cannot, by itself, detect removal of the newest records (truncation) nor a full rewrite by someone who can
 * recompute every hash; [anchor] lets the caller keep the head hash somewhere else to narrow that gap.
 */
object AuditChain {
    const val GENESIS = "0000000000000000000000000000000000000000000000000000000000000000"

    fun hash(seq: Long, ts: Long, source: String, task: String, tool: String, approval: String, result: String, detail: String, prev: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        // length-prefixed fields so that field boundaries cannot be shifted to forge a collision
        for (f in listOf(seq.toString(), ts.toString(), source, task, tool, approval, result, detail, prev)) {
            md.update(f.length.toString().toByteArray()); md.update(':'.code.toByte()); md.update(f.toByteArray(Charsets.UTF_8))
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun verify(entries: List<AuditEntry>, anchor: String? = null): AuditVerdict {
        var prev = GENESIS
        var expectedSeq: Long? = null
        for (e in entries) {
            if (expectedSeq != null && e.seq != expectedSeq) return AuditVerdict(false, 0, e.seq, "missing record before #${e.seq}")
            if (e.prevHash != prev) return AuditVerdict(false, 0, e.seq, "chain link broken at #${e.seq}")
            val h = hash(e.seq, e.ts, e.source, e.task, e.tool, e.approval, e.result, e.detail, e.prevHash)
            if (h != e.hash) return AuditVerdict(false, 0, e.seq, "record #${e.seq} was modified")
            prev = e.hash; expectedSeq = e.seq + 1
        }
        if (anchor != null && anchor != prev) return AuditVerdict(false, entries.size, null, "head does not match saved anchor (records removed at the end)")
        return AuditVerdict(true, entries.size, null, null)
    }
}

/** Stages of a tool execution recorded as separate audit events (stored in the `result` column). */
enum class AuditStage {
    TOOL_REQUESTED, APPROVAL_REQUIRED, APPROVED, DENIED, EXECUTION_STARTED, EXECUTION_SUCCEEDED, EXECUTION_FAILED,
    EXECUTION_TIMEOUT, EXECUTION_CANCELLED, VERIFICATION_SUCCEEDED, VERIFICATION_FAILED, VERIFICATION_UNAVAILABLE,
}

/** Why a tool call did not run. Never collapsed into one vague "denied". */
enum class DenyReason(val label: String) {
    USER_DENIED("رفض المستخدم"), PERMISSION_MISSING("صلاحية Android غير ممنوحة"), READ_ONLY_MODE("وضع قراءة فقط"),
    TOOL_DISABLED("الأداة معطلة"), POLICY("سياسة الأمان"), APPROVAL_CANCELLED("أُلغيت الموافقة أو انتهت"),
    AUDIT_UNAVAILABLE("سجل التدقيق لا يعمل فلا يُنفَّذ إجراء حساس"), UNKNOWN_TOOL("أداة غير معروفة"),
}

/** Live health of audit writing. [degraded] stays true after any lost event until the app restarts or the user acknowledges. */
data class AuditHealth(val degraded: Boolean = false, val lostEvents: Int = 0, val anchorStale: Boolean = false, val lastError: String? = null)

/** Full integrity picture: chain + independent anchor + live write health. */
data class AuditReport(val chain: AuditVerdict, val anchor: AnchorStatus, val health: AuditHealth) {
    val ok get() = chain.ok && anchor.ok && !health.degraded
}
