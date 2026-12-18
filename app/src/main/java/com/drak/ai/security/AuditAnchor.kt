package com.drak.ai.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/** Non-exportable HMAC key. */
interface MacKey {
    fun exists(): Boolean
    fun create()
    /** null when the key does not exist or cannot be used. */
    fun mac(data: ByteArray): ByteArray?
    fun delete()
}

/** Where the anchor lives: deliberately NOT in SQLite. */
interface AnchorStorage {
    fun read(): StoredAnchor?
    fun write(a: StoredAnchor)
    fun clear()
}

data class StoredAnchor(val seq: Long, val hash: String, val mac: String)

enum class AnchorStatus(val ok: Boolean, val label: String) {
    OK(true, "النقطة المرجعية سليمة"),
    EMPTY_LOG(true, "لا سجلات بعد"),
    NOT_CONFIGURED(false, "النقطة المرجعية غير مفعّلة"),
    NO_ANCHOR(false, "لا توجد نقطة مرجعية رغم وجود سجلات (حُذفت أو لم تُنشأ)"),
    KEY_LOST(false, "مفتاح التحقق مفقود (إعادة تثبيت أو مسح مفاتيح): لا يمكن إثبات سلامة السجل"),
    ANCHOR_TAMPERED(false, "النقطة المرجعية معدّلة أو تالفة"),
    TRUNCATED(false, "سجلات حُذفت من النهاية (النقطة المرجعية أحدث من السلسلة)"),
    REWRITTEN(false, "سجل مختلف عند النقطة المرجعية: أُعيدت كتابة السلسلة"),
}

/**
 * Keeps the newest chain head (seq + hash) authenticated by an HMAC whose key lives in the Android Keystore and is
 * never exportable. Someone who edits only the SQLite file (even recomputing every hash) cannot forge the anchor.
 *
 * Limits, stated honestly: on a fully compromised device (root, or code running as this app) an attacker can
 * ask the Keystore to compute the HMAC, or can restore an older valid anchor together with an older database.
 * This detects tampering of the database file, not a compromised device.
 */
class AuditAnchor(private val key: MacKey, private val storage: AnchorStorage) {
    private fun payload(seq: Long, hash: String) = "DRAK-AUDIT-ANCHOR|$seq|$hash".toByteArray(Charsets.UTF_8)
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Returns false if the anchor could not be advanced (including a lost key: it is never silently regenerated). */
    @Synchronized fun update(seq: Long, hash: String): Boolean {
        if (!key.exists()) {
            if (storage.read() != null) return false          // key lost while an anchor exists
            key.create()
        }
        val mac = key.mac(payload(seq, hash)) ?: return false
        storage.write(StoredAnchor(seq, hash, hex(mac)))
        return true
    }

    @Synchronized fun check(entries: List<AuditEntry>): AnchorStatus {
        val a = storage.read()
        if (a == null) return if (entries.isEmpty()) AnchorStatus.EMPTY_LOG else AnchorStatus.NO_ANCHOR
        if (!key.exists()) return AnchorStatus.KEY_LOST
        val expected = key.mac(payload(a.seq, a.hash)) ?: return AnchorStatus.KEY_LOST
        if (!MessageDigest.isEqual(hex(expected).toByteArray(), a.mac.toByteArray())) return AnchorStatus.ANCHOR_TAMPERED
        val e = entries.firstOrNull { it.seq == a.seq } ?: return AnchorStatus.TRUNCATED
        return if (e.hash == a.hash) AnchorStatus.OK else AnchorStatus.REWRITTEN
    }

    /** Explicit user action after KEY_LOST / data restore: new key, anchor = current head. The caller must audit this. */
    @Synchronized fun reset(head: AuditEntry?) {
        key.delete(); storage.clear()
        if (head != null) update(head.seq, head.hash) else key.create()
    }
}

class KeystoreMacKey(private val alias: String) : MacKey {
    private val ks get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    override fun exists() = runCatching { ks.containsAlias(alias) }.getOrDefault(false)
    override fun create() {
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN).build())
        g.generateKey()
    }
    override fun mac(data: ByteArray): ByteArray? = runCatching {
        val k = ks.getKey(alias, null) as? SecretKey ?: return null
        Mac.getInstance("HmacSHA256").apply { init(k) }.doFinal(data)
    }.getOrNull()
    override fun delete() { runCatching { ks.deleteEntry(alias) } }
}

class PrefsAnchorStorage(context: Context, name: String = "drak_audit_anchor") : AnchorStorage {
    private val p = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    override fun read(): StoredAnchor? {
        val s = p.getString("seq", null)?.toLongOrNull() ?: return null
        return StoredAnchor(s, p.getString("hash", null) ?: return null, p.getString("mac", null) ?: return null)
    }
    override fun write(a: StoredAnchor) { p.edit().putString("seq", a.seq.toString()).putString("hash", a.hash).putString("mac", a.mac).commit() }
    override fun clear() { p.edit().clear().commit() }
}
