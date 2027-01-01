package com.drak.ai.espeak

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import com.drak.ai.voice.egyptian.NativeEgyptianEspeak
import java.io.File

/**
 * Bound service in the companion process. Calls are serialised because eSpeak keeps process-global state.
 * Every failure is reported to the caller as null or false; nothing is silently replaced by another voice.
 */
class EspeakService : Service() {
    private val lock = Any()
    private var initialized = false
    private var initError: String? = null

    private val binder = object : IEspeakService.Stub() {
        override fun ready(): Boolean = ensureInitialized()

        override fun phonemize(text: String?): String? {
            if (text.isNullOrBlank()) return null
            if (!ensureInitialized()) return null
            return synchronized(lock) {
                try {
                    NativeEgyptianEspeak.nativePhonemize(text)
                } catch (e: Throwable) {
                    Log.w(TAG, "phonemize failed", e)
                    null
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun ensureInitialized(): Boolean {
        synchronized(lock) {
            if (initialized) return true
            if (initError != null) return false
            try {
                val parent = File(filesDir, "espeak")
                val marker = File(parent, "espeak-ng-data/phontab")
                if (!marker.isFile) {
                    assets.open(DATA_ASSET).use { DataExtractor.extract(it, parent) }
                }
                check(marker.isFile) { "data marker missing after extraction: ${marker.path}" }
                val rc = NativeEgyptianEspeak.nativeInitialize(parent.absolutePath)
                check(rc > 0) { "nativeInitialize returned $rc" }
                initialized = true
                return true
            } catch (e: Throwable) {
                initError = "${e.javaClass.simpleName}: ${e.message}"
                Log.e(TAG, "eSpeak init failed: $initError", e)
                return false
            }
        }
    }

    private companion object {
        const val TAG = "DrakEspeak"
        // Not ".gz": AAPT silently gunzips *.gz assets (run 53043... showed assets/...tar at 42 MB).
        // The file is still the gzip tar written by package_espeak_data.py.
        const val DATA_ASSET = "espeak-ng-arz-data.bin"
    }
}
