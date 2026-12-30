package com.drak.ai.voice.egyptian

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class EgyptianModelStoreTest {
    @Test
    fun downloadsVerifiesAndReusesPrivateModelFile() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(MODEL_BYTES.toString(Charsets.UTF_8)))
        server.start()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(context.filesDir, "model-store-test-${System.nanoTime()}")
        val store = EgyptianModelStore(
            context = context,
            selectedTree = { null },
            downloadUrl = server.url("/model").toString(),
            expectedSha256 = sha256(MODEL_BYTES),
        )
        try {
            val first = store.ensureAvailable()
            assertArrayEquals(MODEL_BYTES, first.readBytes())
            val second = store.ensureAvailable()
            assertEquals(first.absolutePath, second.absolutePath)
            assertEquals(1, server.requestCount)
            assertEquals(EgyptianModelState.Ready, store.state.value)
        } finally {
            File(context.filesDir, "models/egyptian/${EgyptianModelStore.MODEL_FILE_NAME}").delete()
            dir.deleteRecursively()
            server.shutdown()
        }
    }

    @Test
    fun checksumFailureDoesNotReplaceExistingFile() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("tampered-model"))
        server.start()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val destination = File(context.filesDir, "models/egyptian/${EgyptianModelStore.MODEL_FILE_NAME}")
        destination.parentFile?.mkdirs()
        val original = "previous-copy".toByteArray()
        destination.writeBytes(original)
        val store = EgyptianModelStore(
            context = context,
            selectedTree = { null },
            downloadUrl = server.url("/model").toString(),
            expectedSha256 = sha256(MODEL_BYTES),
        )
        try {
            var failed = false
            try { store.ensureAvailable() } catch (_: IllegalArgumentException) { failed = true }
            assertTrue("tampered download must be rejected", failed)
            assertArrayEquals(original, destination.readBytes())
            assertEquals(false, File(destination.parentFile, "${destination.name}.part").exists())
        } finally {
            destination.delete()
            server.shutdown()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        val MODEL_BYTES = "tiny-test-onnx-payload".toByteArray()
    }
}
