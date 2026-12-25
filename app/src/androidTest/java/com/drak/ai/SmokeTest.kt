package com.drak.ai

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Environment smoke test: proves the APK installs and the main screen starts on the emulator. */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    @Test
    fun packageName() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.drak.ai", ctx.packageName)
    }

    @Test
    fun mainActivityLaunches() {
        ActivityScenario.launch(MainActivity::class.java).use {
            assertEquals(Lifecycle.State.RESUMED, it.state)
        }
    }
}
