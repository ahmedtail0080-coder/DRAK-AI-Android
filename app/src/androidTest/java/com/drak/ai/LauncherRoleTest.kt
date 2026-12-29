package com.drak.ai

import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.security.PermissionCenter
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** DRAK AI must be a normal app: not a home-screen candidate and not auto-started, unless the owner opts in. */
@RunWith(AndroidJUnit4::class)
class LauncherRoleTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun homeCandidates() = ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_ALL).map { it.activityInfo.packageName }
    @After fun reset() = PermissionCenter(ctx).setHomeRole(false)

    @Test fun notAHomeCandidateByDefault() { assertFalse(ctx.packageName in homeCandidates()) }

    @Test fun optInMakesCandidateAndOptOutRemovesIt() {
        val p = PermissionCenter(ctx)
        p.setHomeRole(true); assertTrue(p.homeRoleEnabled()); assertTrue(ctx.packageName in homeCandidates())
        p.setHomeRole(false); assertFalse(p.homeRoleEnabled()); assertFalse(ctx.packageName in homeCandidates())
    }

    @Test fun noBootOrAutoStartReceivers() {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_RECEIVERS or PackageManager.GET_SERVICES)
        val boot = info.receivers.orEmpty().filter { r -> ctx.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(ctx.packageName), 0).any { it.activityInfo.name == r.name } }
        assertTrue("no boot receiver", boot.isEmpty())
    }

    @Test fun launcherIconStillExists() {
        val l = ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(ctx.packageName), 0)
        assertTrue(l.isNotEmpty())
    }

    @Test fun onlyTheLauncherEntryIsExported() {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS or PackageManager.MATCH_DISABLED_COMPONENTS)
        // androidx.activity.ComponentActivity is exported by debug-only ui-test-manifest (Compose tests); it is not in release builds
        val exported = info.activities.orEmpty().filter { it.exported && !it.name.startsWith("androidx.") }.map { it.name.substringAfterLast('.') }.toSet()
        // QaActivity (DRAK Device QA Bridge) exists ONLY in debug builds (src/debug manifest), has its own launcher entry, does nothing until the user taps "ابدأ الفحص" and reads no user content.
        assertTrue("HomeActivity must stay exported", "HomeActivity" in exported)
        assertTrue("MainActivity is the standard public app launcher", "MainActivity" in exported)
        assertTrue("unexpected exported: $exported", exported.all { it in setOf("MainActivity", "HomeActivity", "HomeLauncherAlias", "QaActivity") })
        // library components (androidx.*, e.g. ProfileInstallReceiver, which is protected by the system DUMP permission) are not app code
        assertEquals("exported services", emptyList<String>(), info.services.orEmpty().filter { it.exported && !it.name.startsWith("androidx.") }.map { it.name })
        assertEquals("exported receivers", emptyList<String>(), info.receivers.orEmpty().filter { it.exported && !it.name.startsWith("androidx.") }.map { it.name })
        assertEquals("exported providers", emptyList<String>(), info.providers.orEmpty().filter { it.exported && !it.name.startsWith("androidx.") }.map { it.name })
    }
}
