package com.drak.ai

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/**
 * Runs tools/make-test-keystore.sh for real, but ONLY against a fake `gh` placed first on PATH (tools/testing/fake-gh.sh): no network,
 * no GitHub account, no real secrets. It checks the script's behavior; it says nothing about Termux or about a real GitHub account.
 */
class SigningScriptBehaviorTest {
    private val script = listOf(File("../tools/make-test-keystore.sh"), File("tools/make-test-keystore.sh")).firstOrNull { it.isFile }
    private val fakeGh = listOf(File("../tools/testing/fake-gh.sh"), File("tools/testing/fake-gh.sh")).firstOrNull { it.isFile }
    private lateinit var tmp: File
    private lateinit var home: File
    private lateinit var state: File
    private lateinit var log: File
    private lateinit var bin: File
    private val pw = "recovery-password-123"

    private fun has(cmd: String) = try { ProcessBuilder("bash", "-c", "command -v $cmd").start().waitFor() == 0 } catch (e: Exception) { false }

    @Before fun setUp() {
        assumeTrue(script != null && fakeGh != null && has("bash") && has("keytool") && has("openssl") && has("tar"))
        tmp = Files.createTempDirectory("drakai-sign-test").toFile(); home = File(tmp, "home").apply { mkdirs() }
        state = File(tmp, "state"); log = File(tmp, "gh.log").apply { writeText("") }
        bin = File(tmp, "bin").apply { mkdirs() }
        File(bin, "gh").also { fakeGh!!.copyTo(it); it.setExecutable(true) }
        File(tmp, "rp").writeText(pw)
    }

    private class R(val code: Int, val out: String)
    private fun run(vararg args: String, env: Map<String, String> = emptyMap(), rp: String? = File(tmp, "rp").path): R {
        val pb = ProcessBuilder(listOf("bash", script!!.absolutePath) + args)
        pb.environment().apply {
            put("PATH", bin.absolutePath + File.pathSeparator + System.getenv("PATH")); put("HOME", home.path); put("TMPDIR", tmp.path)
            put("FAKE_GH_STATE", state.path); put("FAKE_GH_LOG", log.path); put("DRAKAI_KEYSIZE", "2048")
            if (rp != null) put("DRAKAI_RECOVERY_PASSWORD_FILE", rp) else remove("DRAKAI_RECOVERY_PASSWORD_FILE")
            putAll(env)
        }
        pb.redirectErrorStream(true); pb.redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
        val p = pb.start(); val out = p.inputStream.bufferedReader().readText(); return R(p.waitFor(), out)
    }
    private fun names(kind: String) = File(state, kind).listFiles()?.map { it.name }?.sorted() ?: emptyList()
    private fun secretsOf() = names("secrets"); private fun varsOf() = names("vars")
    private val four = listOf("DRAKAI_TEST_KEYSTORE_B64", "DRAKAI_TEST_KEYSTORE_PASSWORD", "DRAKAI_TEST_KEY_ALIAS", "DRAKAI_TEST_KEY_PASSWORD")
    private fun seed(kind: String, name: String, value: String) { File(state, kind).mkdirs(); File(state, "$kind/$name").writeText(value) }
    private fun gh(vararg cmds: String) = log.readLines().count { l -> cmds.all { l.contains(it) } }

    @Test fun fakeGhIsReallyFirstOnPath() {
        val p = ProcessBuilder("bash", "-c", "command -v gh").also { it.environment()["PATH"] = bin.absolutePath + File.pathSeparator + System.getenv("PATH") }.start()
        assertEquals(File(bin, "gh").absolutePath, p.inputStream.bufferedReader().readText().trim())
    }

    @Test fun createStoresFourSecretsAndTheCertificateAndKeepsPrivateFiles() {
        val key = File(home, "k.jks"); val r = run(key.path)
        assertEquals(r.out, 0, r.code)
        assertEquals(four, secretsOf()); assertEquals(listOf("DRAKAI_TEST_CERT_SHA256"), varsOf())
        assertTrue(File(state, "vars/DRAKAI_TEST_CERT_SHA256").readText().matches(Regex("[0-9a-f]{64}")))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(key.toPath())))
        val bundle = File(home, "k-recovery.enc"); assertTrue(bundle.isFile)
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(bundle.toPath())))
        val keyPw = File(state, "secrets/DRAKAI_TEST_KEY_PASSWORD").readText()
        assertTrue(keyPw.length >= 24)
        assertFalse("password printed", r.out.contains(keyPw) || r.out.contains(pw))
        assertFalse("password in a command line", log.readText().contains(keyPw) || log.readText().contains(pw))
        assertFalse("bundle is not plaintext", String(bundle.readBytes(), Charsets.ISO_8859_1).let { it.contains(keyPw) || it.contains("drakai-test") })
        assertEquals(keyPw, File(state, "secrets/DRAKAI_TEST_KEYSTORE_PASSWORD").readText())
    }

    @Test fun recoveryBundleRestoresTheSameKeyAndRejectsWrongPasswordAndTampering() {
        val key = File(home, "k.jks"); assertEquals(0, run(key.path).code)
        val bundle = File(home, "k-recovery.enc")
        val ok = run("--restore", bundle.path, File(home, "r.jks").path); assertEquals(ok.out, 0, ok.code)
        assertArrayEquals(key.readBytes(), File(home, "r.jks").readBytes())
        assertTrue(File(home, "r.jks.credentials").readText().contains("cert_sha256=" + File(state, "vars/DRAKAI_TEST_CERT_SHA256").readText()))
        assertTrue(ok.out.contains(File(state, "vars/DRAKAI_TEST_CERT_SHA256").readText()))
        File(tmp, "bad").writeText("wrong-password-xx")
        assertNotEquals(0, run("--restore", bundle.path, File(home, "r2.jks").path, rp = File(tmp, "bad").path).code); assertFalse(File(home, "r2.jks").exists())
        val t = File(home, "t.enc"); t.writeBytes(bundle.readBytes().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0x55).toByte() })
        assertNotEquals(0, run("--restore", t.path, File(home, "r3.jks").path).code); assertFalse(File(home, "r3.jks").exists())
        assertNotEquals("never overwrite", 0, run("--restore", bundle.path, File(home, "r.jks").path).code)
    }

    @Test fun uploadFailureRollsBackOnlyWhatThisRunCreated() {
        for (n in 1..4) {
            File(state, "secrets").deleteRecursively(); File(state, "vars").deleteRecursively(); File(state, "setcount").delete(); log.writeText("")
            home.listFiles()?.forEach { it.delete() }
            seed("secrets", "UNRELATED_SECRET", "keep")
            val r = run(File(home, "k.jks").path, env = mapOf("FAKE_GH_FAIL_SET_AT" to "$n"))
            assertNotEquals("fail at $n", 0, r.code)
            assertEquals("fail at $n: only the unrelated secret remains", listOf("UNRELATED_SECRET"), secretsOf()); assertTrue(varsOf().isEmpty())
            assertEquals("keep", File(state, "secrets/UNRELATED_SECRET").readText()); assertEquals(0, gh("delete", "UNRELATED"))
            assertEquals("exactly the ${n - 1} created secrets were deleted", n - 1, gh("secret delete"))
            assertEquals("local key and bundle removed", 0, home.listFiles()!!.size)
        }
    }

    @Test fun variableFailureRemovesAllFourSecrets() {
        val r = run(File(home, "k.jks").path, env = mapOf("FAKE_GH_FAIL_VAR" to "1"))
        assertNotEquals(0, r.code); assertTrue(secretsOf().isEmpty()); assertTrue(varsOf().isEmpty()); assertEquals(0, home.listFiles()!!.size)
    }

    @Test fun partialConfigurationIsNeverDeletedReplacedOrCompletedAndCheckFails() {
        seed("secrets", "DRAKAI_TEST_KEY_ALIAS", "SENTINEL")
        val c = run("--check"); assertEquals(c.out, 3, c.code)
        assertTrue(c.out.contains("PARTIAL") && c.out.contains("present: DRAKAI_TEST_KEY_ALIAS") && c.out.contains("missing:") && c.out.contains("DRAKAI_TEST_KEYSTORE_B64"))
        val r = run(File(home, "k.jks").path); assertNotEquals(0, r.code)
        assertEquals("SENTINEL", File(state, "secrets/DRAKAI_TEST_KEY_ALIAS").readText()); assertEquals(listOf("DRAKAI_TEST_KEY_ALIAS"), secretsOf())
        assertEquals(0, gh(" secret set")); assertEquals(0, gh(" delete")); assertEquals(0, home.listFiles()!!.size)
    }

    @Test fun completeConfigurationIsReportedAndNeverTouched() {
        four.forEach { seed("secrets", it, "v-$it") }; seed("vars", "DRAKAI_TEST_CERT_SHA256", "abc")
        val c = run("--check"); assertEquals(c.out, 0, c.code); assertTrue(c.out.contains("COMPLETE"))
        val r = run(File(home, "k.jks").path); assertNotEquals(0, r.code)
        four.forEach { assertEquals("v-$it", File(state, "secrets/$it").readText()) }; assertEquals("abc", File(state, "vars/DRAKAI_TEST_CERT_SHA256").readText())
        assertEquals(0, gh(" secret set")); assertEquals(0, gh(" delete")); assertEquals(0, home.listFiles()!!.size)
    }

    @Test fun noConfigurationCheckPassesAndCreatesNothing() {
        val c = run("--check"); assertEquals(c.out, 0, c.code); assertTrue(c.out.contains("NONE")); assertTrue(secretsOf().isEmpty()); assertEquals(0, gh(" set"))
    }

    @Test fun replaceIsDisabled() {
        four.forEach { seed("secrets", it, "v") }
        val r = run("--replace"); assertNotEquals(0, r.code); assertTrue(r.out.contains("disabled")); assertEquals(0, gh(" set")); assertEquals(0, gh(" delete"))
    }

    @Test fun nonAdminLoginIsRejectedBeforeAnythingHappens() {
        val r = run(File(home, "k.jks").path, env = mapOf("FAKE_GH_ADMIN" to "false")); assertNotEquals(0, r.code); assertEquals(0, gh(" set")); assertEquals(0, home.listFiles()!!.size)
    }

    @Test fun shortRecoveryPasswordIsRejectedBeforeKeyCreation() {
        File(tmp, "short").writeText("short")
        val r = run(File(home, "k.jks").path, rp = File(tmp, "short").path); assertNotEquals(0, r.code); assertEquals(0, home.listFiles()!!.size); assertEquals(0, gh(" set"))
    }

    @Test fun existingKeyFileIsNeverOverwritten() {
        val k = File(home, "k.jks"); k.writeText("precious")
        assertNotEquals(0, run(k.path).code); assertEquals("precious", k.readText()); assertEquals(0, gh(" set"))
    }
}
