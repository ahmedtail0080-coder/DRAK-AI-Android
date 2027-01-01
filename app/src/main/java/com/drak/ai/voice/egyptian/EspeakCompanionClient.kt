package com.drak.ai.voice.egyptian

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import com.drak.ai.espeak.IEspeakService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Client for the separate GPL-3.0 eSpeak companion APK (package com.drak.ai.espeak).
 * Blocking calls: never call from the main thread. Every failure returns null or false; nothing falls back silently.
 */
class EspeakCompanionClient(private val context: Context) {
    @Volatile private var service: IEspeakService? = null
    private var connection: ServiceConnection? = null

    /** Binds and waits up to [timeoutMs]. Returns true only when the companion reports its engine ready. */
    fun connect(timeoutMs: Long = 10_000): Boolean {
        if (service != null) return ready()
        val latch = CountDownLatch(1)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                service = binder?.let { IEspeakService.Stub.asInterface(it) }
                latch.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) { service = null }
        }
        val intent = Intent().setComponent(ComponentName(PACKAGE, "$PACKAGE.EspeakService"))
        val bound = try {
            context.bindService(intent, conn, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            false
        }
        if (!bound) return false
        connection = conn
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) return false
        return ready()
    }

    fun ready(): Boolean = try {
        service?.ready() == true
    } catch (e: Exception) {
        false
    }

    /** Raw eSpeak arz IPA for one Arabic run, or null. */
    fun phonemize(run: String): String? = try {
        service?.phonemize(run)
    } catch (e: Exception) {
        null
    }

    fun disconnect() {
        connection?.let { runCatching { context.unbindService(it) } }
        connection = null
        service = null
    }

    companion object {
        const val PACKAGE = "com.drak.ai.espeak"
    }
}

/** Arabic G2P backed by the companion process and the word-level post-processing ported from the reference. */
class CompanionArabicG2p(private val client: EspeakCompanionClient) : EgyptianArabicG2p {
    override fun arabicRunToIpa(run: String): String? {
        val raw = client.phonemize(run) ?: return null
        return try {
            EgyptianArabicPostprocess.runArabic(run, raw)
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}

/**
 * Companion G2P that connects on first use. Call only from a worker thread (EgyptianTtsEngine does);
 * [close] unbinds the companion and is called when the engine shuts down.
 */
class LazyCompanionArabicG2p(context: Context) : EgyptianArabicG2p, AutoCloseable {
    private val client = EspeakCompanionClient(context.applicationContext)
    override fun arabicRunToIpa(run: String): String? {
        if (!client.connect()) return null
        return CompanionArabicG2p(client).arabicRunToIpa(run)
    }
    override fun close() = client.disconnect()
}
