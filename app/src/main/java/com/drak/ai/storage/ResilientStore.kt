package com.drak.ai.storage

/** A place where named blobs can be stored (SD card via SAF, or app-private storage). */
interface BlobStore {
    /** False when the medium is missing, revoked or unwritable (e.g. SD card removed). */
    fun isAvailable(): Boolean
    fun freeBytes(): Long
    /** Must be atomic: a reader sees either the old complete content or the new complete content, never a partial file. */
    fun writeAtomic(name: String, data: ByteArray)
    fun read(name: String): ByteArray?
    fun delete(name: String)
    fun list(): List<String>
}

enum class StoreWhere { PRIMARY, FALLBACK }
data class WriteOutcome(val where: StoreWhere, val reason: String?)

/**
 * Primary (SD) first, internal fallback when the card is missing, full or failing. Data written to the
 * fallback is remembered as pending and copied to the primary by [sync] once it is back, so recent
 * conversations and meeting results are never lost. Nothing here ever throws because a card vanished.
 */
class ResilientStore(
    private val primary: BlobStore,
    private val fallback: BlobStore,
    private val reserveBytes: Long = 1L * 1024 * 1024,
) {
    private val pending = LinkedHashSet<String>()
    fun pendingNames(): Set<String> = pending.toSet()

    fun write(name: String, data: ByteArray): WriteOutcome {
        val why = primaryProblem(data.size.toLong())
        if (why == null) {
            try { primary.writeAtomic(name, data); pending.remove(name); return WriteOutcome(StoreWhere.PRIMARY, null) }
            catch (e: Exception) { return toFallback(name, data, "primary write failed: ${e.javaClass.simpleName}") }
        }
        return toFallback(name, data, why)
    }

    private fun primaryProblem(size: Long): String? = try {
        when {
            !primary.isAvailable() -> "primary unavailable"
            primary.freeBytes() < size + reserveBytes -> "primary full"
            else -> null
        }
    } catch (e: Exception) { "primary check failed" }

    private fun toFallback(name: String, data: ByteArray, reason: String): WriteOutcome {
        fallback.writeAtomic(name, data)       // the fallback must work; if it does not the caller must know
        pending += name
        return WriteOutcome(StoreWhere.FALLBACK, reason)
    }

    /** Reads the newest copy: pending names live in the fallback, others prefer the primary. */
    fun read(name: String): ByteArray? {
        if (name in pending) return fallback.read(name)
        return try { if (primary.isAvailable()) primary.read(name) ?: fallback.read(name) else fallback.read(name) }
        catch (e: Exception) { fallback.read(name) }
    }

    /** Copies pending items to the primary. Returns the number synced; failures stay pending. */
    fun sync(): Int {
        if (primaryProblem(0) != null) return 0
        var n = 0
        for (name in pending.toList()) {
            val d = fallback.read(name) ?: run { pending.remove(name); null } ?: continue
            if (primaryProblem(d.size.toLong()) != null) break
            try { primary.writeAtomic(name, d); if (primary.read(name)?.contentEquals(d) == true) { pending.remove(name); n++ } }
            catch (e: Exception) { break }
        }
        return n
    }
}

/** Snapshot of memory usage for the user-facing memory screen. */
data class StorageStatus(val primaryAvailable: Boolean, val primaryFree: Long, val items: Int, val pending: Int, val bytes: Long)
