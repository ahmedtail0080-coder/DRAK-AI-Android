package com.drak.ai

import android.os.Debug
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.lifecycle.Lifecycle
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
        ActivityScenario.launch(HomeActivity::class.java).use { s ->
            val startMs = (System.nanoTime() - t0) / 1_000_000
            Thread.sleep(3000)
            val mi = Debug.MemoryInfo(); Debug.getMemoryInfo(mi)
            Log.i("DRAK_PERF", "api=${android.os.Build.VERSION.SDK_INT} home_start_ms=$startMs pss_kb=${mi.totalPss} " +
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
