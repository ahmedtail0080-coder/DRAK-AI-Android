package com.drak.ai

import android.content.Intent
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.launcher.HomeActivity
import com.drak.ai.launcher.SystemLauncher
import com.drak.ai.security.PermState
import com.drak.ai.security.PermissionCenter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LauncherAndPerfTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext

    private fun sh(cmd: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).bufferedReader().use { it.readText() }

    @Test fun homeActivityStarts() {
        ActivityScenario.launch(HomeActivity::class.java).use { assertEquals(Lifecycle.State.RESUMED, it.state) }
    }


    @Test fun normalAppIconOpensTheAssistantNotTheOptionalPhoneHome() {
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(ctx.packageName)
        // MAIN/LAUNCHER filters do not need CATEGORY_DEFAULT. MATCH_DEFAULT_ONLY incorrectly hides
        // the real launcher activity. Debug builds also contain a separate QA-only launcher entry.
        val matches = ctx.packageManager.queryIntentActivities(launch, 0)
            .map { it.activityInfo.name }
            .toSet()
        assertTrue("the standard app icon must open the assistant", MainActivity::class.java.name in matches)
        assertFalse("the optional phone-home screen must not be the standard launcher", HomeActivity::class.java.name in matches)
        assertFalse("the opt-in HOME alias must not appear as a normal app icon", "com.drak.ai.launcher.HomeLauncherAlias" in matches)
    }

    @Test fun exportedLauncherIgnoresUntrustedExternalCommandAndCannotStealQueuedCommand() {
        val externalMarker = "DRAK_EXTERNAL_COMMAND_MUST_NOT_EXECUTE_9274"
        val trustedCommand = "DRAK_TRUSTED_INTERNAL_COMMAND_STAYS_9274"
        val token = "trusted-one-time-token-9274"
        val db = (ctx.applicationContext as com.drak.ai.core.DrakApp).container.db
        db.setSetting("launcher.pending_command", trustedCommand)
        db.setSetting("launcher.pending_command_at", System.currentTimeMillis().toString())
        db.setSetting("launcher.pending_command_token", token)
        val intent = Intent(ctx, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_COMMAND, externalMarker)
            .putExtra(MainActivity.EXTRA_INTERNAL_COMMAND_TOKEN, "forged-token")
        try {
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    val vm = ViewModelProvider(activity)[com.drak.ai.ui.MeetingViewModel::class.java]
                    assertFalse("an external intent must never run its own command",
                        vm.agent.lines.value.any { it.text.contains(externalMarker) })
                    assertFalse("a forged token must not consume the private command",
                        vm.agent.lines.value.any { it.text.contains(trustedCommand) })
                    assertEquals(trustedCommand, db.getSetting("launcher.pending_command"))
                    assertEquals(token, db.getSetting("launcher.pending_command_token"))
                }
            }
        } finally {
            db.setSetting("launcher.pending_command", "")
            db.setSetting("launcher.pending_command_at", "")
            db.setSetting("launcher.pending_command_token", "")
        }
    }

    @Test fun matchingOneTimeTokenDeliversOnlyThePrivateQueuedCommand() {
        val trustedCommand = "DRAK_TRUSTED_INTERNAL_COMMAND_9275"
        val token = "private-one-time-token-9275"
        val db = (ctx.applicationContext as com.drak.ai.core.DrakApp).container.db
        db.setSetting("launcher.pending_command", trustedCommand)
        db.setSetting("launcher.pending_command_at", System.currentTimeMillis().toString())
        db.setSetting("launcher.pending_command_token", token)
        val intent = Intent(ctx, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_CHAT)
            .putExtra(MainActivity.EXTRA_INTERNAL_COMMAND_TOKEN, token)
        try {
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                var delivered = false
                val deadline = android.os.SystemClock.elapsedRealtime() + 10_000
                while (!delivered && android.os.SystemClock.elapsedRealtime() < deadline) {
                    inst.waitForIdleSync()
                    scenario.onActivity { activity ->
                        val vm = ViewModelProvider(activity)[com.drak.ai.ui.MeetingViewModel::class.java]
                        delivered = vm.agent.lines.value.any { it.fromUser && it.text == trustedCommand }
                    }
                    if (!delivered) android.os.SystemClock.sleep(40)
                }
                assertTrue("matching internal one-time token should deliver its queued command", delivered)
                assertEquals("", db.getSetting("launcher.pending_command"))
                assertEquals("", db.getSetting("launcher.pending_command_token"))
            }
        } finally {
            db.setSetting("launcher.pending_command", "")
            db.setSetting("launcher.pending_command_at", "")
            db.setSetting("launcher.pending_command_token", "")
        }
    }

    @Test fun originalLauncherCanBeFound() {
        // On a stock emulator image there is a system launcher besides DRAK.
        assertTrue("another HOME app should exist to return to", SystemLauncher.others(ctx).isNotEmpty())
    }

    @Test fun permissionTableIsConsistent() {
        val pc = PermissionCenter(ctx)
        assertTrue(pc.all.isNotEmpty())
        assertTrue(pc.all.all { it.purpose.isNotBlank() && it.reason.isNotBlank() && it.enableHow.isNotBlank() })
        assertEquals(PermState.GRANTED, pc.state(pc.all.first { it.id == "internet" }))
        assertFalse("DRAK must not be the default launcher unless the user chose it", pc.isDefaultLauncher())
    }

    @Test fun measureStartupMemoryAndFrames() {
        val t0 = System.nanoTime()
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            val startMs = (System.nanoTime() - t0) / 1_000_000
            Thread.sleep(3000)
            val mi = Debug.MemoryInfo(); Debug.getMemoryInfo(mi)
            Log.i("DRAK_PERF", "api=${android.os.Build.VERSION.SDK_INT} assistant_start_ms=$startMs pss_kb=${mi.totalPss} " +
                "java_heap_kb=${mi.getMemoryStat("summary.java-heap")} native_heap_kb=${mi.getMemoryStat("summary.native-heap")}")
            sh("dumpsys meminfo ${ctx.packageName}").lines().filter { it.contains("TOTAL") || it.contains("Java Heap") }
                .forEach { Log.i("DRAK_PERF", "meminfo: ${it.trim()}") }
            sh("dumpsys gfxinfo ${ctx.packageName}").lines().filter { it.contains("Total frames") || it.contains("Janky") || it.contains("90th") }
                .forEach { Log.i("DRAK_PERF", "gfx: ${it.trim()}") }
            sh("dumpsys batterystats ${ctx.packageName}").lines().filter { it.contains("Uid") || it.contains("Computed drain") }.take(4)
                .forEach { Log.i("DRAK_PERF", "battery: ${it.trim()}") }
            assertTrue("home screen PSS too high: ${mi.totalPss} KB", mi.totalPss < 250_000)
            assertEquals(Lifecycle.State.RESUMED, s.state)
        }
    }
}
