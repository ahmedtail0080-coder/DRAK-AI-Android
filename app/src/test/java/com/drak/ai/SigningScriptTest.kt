package com.drak.ai

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Static guards for the one-time key script (it is never executed by tests: it would touch real GitHub secrets). */
class SigningScriptTest {
    private val f = File("../tools/make-test-keystore.sh").takeIf { it.isFile } ?: File("tools/make-test-keystore.sh")
    private fun text(): String { assumeTrue(f.isFile); return f.readText() }
    private fun code() = text().lines().filterNot { it.trim().startsWith("#") }.joinToString("\n")

    @Test fun passwordNeverGoesThroughCommandLineArguments() {
        val c = code()
        assertFalse(Regex("-(store|key)pass\\s+[^:]").containsMatchIn(c)); assertTrue(c.contains("-storepass:file") && c.contains("-keypass:file"))
        assertFalse("no echo/printf of the password", Regex("(echo|printf)[^\\n]*\\\$\\{?PASS").containsMatchIn(c))
        assertFalse(c.contains("set -x") && !c.contains("set +x"))
        assertTrue(c.contains("set +x"))
    }
    @Test fun secretsAreUploadedFromFilesNotArguments() {
        val c = code(); assertTrue(c.contains("gh secret set \"\$1\" -R \"\$REPO\" < \"\$2\"")); assertFalse(c.contains("--body \"\$PASS"))
    }
    @Test fun refusesToReplaceWithoutExplicitConfirmationAndRollsBack() {
        val c = code(); assertTrue(c.contains("--replace") && c.contains("REPLACE KEY")); assertTrue(c.contains("gh secret delete")); assertTrue(c.contains("umask 077"))
        assertTrue(c.contains("chmod 600") && c.contains("chmod 700"))
    }
    @Test fun checksToolsLoginAndPermissionsFirst() {
        val c = code(); listOf("gh keytool openssl base64", "gh auth status", ".permissions.admin", "--check").forEach { assertTrue(it, c.contains(it)) }
    }
    @Test fun noKeystoreOrPasswordIsCommitted() {
        val root = generateSequence(File(".").absoluteFile) { it.parentFile }.firstOrNull { File(it, "settings.gradle.kts").isFile || File(it, "settings.gradle").isFile } ?: return
        val bad = root.walkTopDown().onEnter { it.name != ".git" && it.name != "build" && it.name != ".gradle" }.filter { it.isFile && (it.extension in setOf("jks", "keystore", "p12", "pfx")) }.toList()
        assertTrue("keystore files in the tree: $bad", bad.isEmpty())
    }
}
