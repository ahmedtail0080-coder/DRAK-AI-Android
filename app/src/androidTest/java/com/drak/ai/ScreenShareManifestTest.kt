package com.drak.ai

import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Checks the real installed manifest: the share service is private, typed as mediaProjection, and permissions are declared. */
@RunWith(AndroidJUnit4::class)
class ScreenShareManifestTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun serviceIsPrivateAndTyped() {
        val info = ctx.packageManager.getServiceInfo(ComponentName(ctx.packageName, "com.drak.ai.screen.ScreenShareService"), 0)
        assertFalse(info.exported)
        if (Build.VERSION.SDK_INT >= 29) assertTrue(info.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION != 0)
    }
    @Test fun permissionsDeclared() {
        val req = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!.toList()
        assertTrue(req.contains("android.permission.FOREGROUND_SERVICE"))
        if (Build.VERSION.SDK_INT >= 34) assertTrue(req.contains("android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION"))
    }
    @Test fun controllerStartsIdleAndRefusesCapture() {
        val c = (ctx.applicationContext as com.drak.ai.core.DrakApp).container.screenShare
        assertEquals(com.drak.ai.screen.ShareState.IDLE, c.status.value.state)
        assertTrue(c.captureFrame().isFailure)
    }
}
