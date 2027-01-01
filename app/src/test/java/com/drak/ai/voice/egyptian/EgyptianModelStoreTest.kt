package com.drak.ai.voice.egyptian

import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class EgyptianModelStoreTest {
    @Test
    fun modelStoreAndVoiceGateUseTheSamePrivateFile() {
        val root = createTempDir(prefix = "drak-model-path-")
        val context = TestContext(root)
        try {
            val stored = EgyptianModelStore.modelFileFor(context)
            val gated = EgyptianVoiceGate.modelFile(context)
            assertEquals(stored.absolutePath, gated.absolutePath)
            assertEquals(
                File(root, "models/egyptian/${EgyptianModelStore.MODEL_FILE_NAME}").absolutePath,
                stored.absolutePath,
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun downloadsVerifiesAndReusesPrivateModelFile() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(MODEL_BYTES.toString(Charsets.UTF_8)))
        server.start()
        val root = createTempDir(prefix = "drak-model-store-")
        val store = EgyptianModelStore(
            context = TestContext(root),
            selectedTree = { null },
            downloadUrl = server.url("/model").toString(),
            expectedSha256 = sha256(MODEL_BYTES),
            modelDirectoryOverride = root,
        )
        try {
            val first = store.ensureAvailable()
            assertArrayEquals(MODEL_BYTES, first.readBytes())
            val second = store.ensureAvailable()
            assertEquals(first.absolutePath, second.absolutePath)
            assertEquals(1, server.requestCount)
            assertEquals(EgyptianModelState.Ready, store.state.value)
        } finally {
            root.deleteRecursively()
            server.shutdown()
        }
    }

    @Test
    fun checksumFailureDoesNotReplaceExistingFile() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("tampered-model"))
        server.start()
        val root = createTempDir(prefix = "drak-model-store-")
        val destination = File(root, EgyptianModelStore.MODEL_FILE_NAME)
        val original = "previous-copy".toByteArray()
        destination.writeBytes(original)
        val store = EgyptianModelStore(
            context = TestContext(root),
            selectedTree = { null },
            downloadUrl = server.url("/model").toString(),
            expectedSha256 = sha256(MODEL_BYTES),
            modelDirectoryOverride = root,
        )
        try {
            var failed = false
            try { store.ensureAvailable() } catch (_: IllegalArgumentException) { failed = true }
            assertTrue("tampered download must be rejected", failed)
            assertArrayEquals(original, destination.readBytes())
            assertFalse(File(root, "${destination.name}.part").exists())
        } finally {
            root.deleteRecursively()
            server.shutdown()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class TestContext(root: File) : ContextWrapper(null) {
        private val files = root
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = files
    }

    private companion object {
        val MODEL_BYTES = "tiny-test-onnx-payload".toByteArray()
    }
}
