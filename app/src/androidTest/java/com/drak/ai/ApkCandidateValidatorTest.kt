package com.drak.ai

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.qa.ApkCandidateValidator
import com.drak.ai.qa.ApkValidationState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ApkCandidateValidatorTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun missingApkIsRejectedWithoutAttemptingInstallation() {
        val missing = File(context.cacheDir, "missing-candidate-${System.nanoTime()}.apk")
        val report = ApkCandidateValidator(
            packageManager = context.packageManager,
            expectedPackage = context.packageName,
            expectedCertificateSha256 = "",
        ).validate(missing)

        assertEquals(ApkValidationState.INVALID, report.state)
        assertFalse(report.canInstall)
        assertNull(report.sha256)
        assertTrue(report.reasons.any { it.contains("غير موجود") })
    }

    @Test fun packageAndShaMismatchRejectAnExistingApkArchive() {
        val installedApk = File(context.applicationInfo.sourceDir)
        assertTrue("test APK must be readable", installedApk.isFile && installedApk.canRead())

        val report = ApkCandidateValidator(
            packageManager = context.packageManager,
            expectedPackage = "com.drak.invalid-candidate",
            expectedCertificateSha256 = "",
            expectedSha256 = "0".repeat(64),
            deviceSdk = Build.VERSION.SDK_INT,
        ).validate(installedApk)

        assertEquals(ApkValidationState.INVALID, report.state)
        assertFalse(report.canInstall)
        assertEquals(context.packageName, report.packageName)
        assertNotNull(report.sha256)
        assertTrue(report.reasons.any { it.contains("اسم الحزمة") })
        assertTrue(report.reasons.any { it.contains("SHA-256") })
    }
}
