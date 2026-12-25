package com.drak.ai.storage

import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts blobs before they touch the SD card. The key never leaves the device (Android Keystore) and is never written to the card. */
interface BlobCipher {
    fun encrypt(plain: ByteArray): ByteArray
    /** null when the data is corrupt, tampered with, or the key is gone. */
    fun decrypt(data: ByteArray): ByteArray?
}

/** AES-256-GCM, format: magic "DRK1" || iv(12) || ciphertext+tag. */
class AesGcmCipher(private val key: () -> SecretKey) : BlobCipher {
    private val magic = "DRK1".toByteArray()
    override fun encrypt(plain: ByteArray): ByteArray {
        // The provider must generate the IV: Android Keystore keys refuse a caller-provided IV (found by the QA bridge on emulators API 27/29/34).
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key())
        val iv = c.iv
        check(iv.size == 12) { "unexpected IV size ${iv.size}" }
        return magic + iv + c.doFinal(plain)
    }
    override fun decrypt(data: ByteArray): ByteArray? = try {
        if (data.size < 4 + 12 + 16 || !data.copyOfRange(0, 4).contentEquals(magic)) null else {
            val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 4, 12))
            c.doFinal(data, 16, data.size - 16)
        }
    } catch (e: GeneralSecurityException) { null }
}

enum class SaveResult { SAVED_PRIMARY, SAVED_FALLBACK_PENDING, FAILED }
sealed class RestoreResult {
    data class Restored(val name: String, val skippedBad: Int) : RestoreResult()
    object NothingFound : RestoreResult()
    data class AllUnreadable(val count: Int) : RestoreResult()
    data class ImportFailed(val name: String, val reason: String) : RestoreResult()
}

/**
 * Encrypted memory snapshots (the existing backup JSON) kept on SD with an internal fallback.
 * The live SQLite database stays in app-private storage (Android 8.1 cannot run it from SAF); the card holds
 * the recoverable copy. A new snapshot is verified by decrypting it back before older ones are rotated out,
 * and a restore skips unreadable snapshots and tries the next older one.
 */
class MemorySnapshots(
    private val store: ResilientStore,
    private val cipher: BlobCipher,
    private val export: () -> String,
    private val import: (String) -> Unit,
    private val keep: Int = 5,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    companion object { const val PREFIX = "drak-memory-"; const val SUFFIX = ".enc" }

    private fun snapshotNames() = store.names().filter { it.startsWith(PREFIX) && it.endsWith(SUFFIX) }.sortedDescending()

    fun snapshots(): List<String> = snapshotNames()

    fun save(): SaveResult {
        val plain = export().toByteArray(Charsets.UTF_8)
        val name = PREFIX + clock().toString().padStart(15, '0') + SUFFIX
        val out = try { store.write(name, cipher.encrypt(plain)) } catch (e: Exception) { return SaveResult.FAILED }
        val back = store.read(name)?.let { cipher.decrypt(it) }
        if (back == null || !back.contentEquals(plain)) { store.delete(name); return SaveResult.FAILED }   // never rotate old ones on an unverified copy
        snapshotNames().drop(keep).forEach { store.delete(it) }
        return if (out.where == StoreWhere.PRIMARY) SaveResult.SAVED_PRIMARY else SaveResult.SAVED_FALLBACK_PENDING
    }

    fun restoreLatest(): RestoreResult {
        val names = snapshotNames()
        if (names.isEmpty()) return RestoreResult.NothingFound
        var bad = 0
        for (n in names) {
            val plain = store.read(n)?.let { cipher.decrypt(it) }
            if (plain == null) { bad++; continue }
            return try { import(plain.toString(Charsets.UTF_8)); RestoreResult.Restored(n, bad) }
            catch (e: Exception) { RestoreResult.ImportFailed(n, e.message?.take(120) ?: e.javaClass.simpleName) }
        }
        return RestoreResult.AllUnreadable(bad)
    }
}
