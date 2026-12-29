package com.drak.ai

import com.drak.ai.camera.CameraGate
import com.drak.ai.camera.CameraGate.Action
import com.drak.ai.camera.CameraGate.AfterRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraGateTest {
    @Test fun withoutPermissionTheCameraIsNeverLaunchedDirectly() =
        assertEquals(Action.REQUEST_PERMISSION, CameraGate.onTap(false))

    @Test fun grantedPermissionOpensTheCamera() = assertEquals(Action.LAUNCH_CAMERA, CameraGate.onTap(true))

    @Test fun approvingTheRequestOpensTheCamera() = assertEquals(AfterRequest.LAUNCH_CAMERA, CameraGate.onPermissionResult(true))

    @Test fun denyingTheRequestFallsBackToTheGalleryWithoutLaunching() {
        assertEquals(AfterRequest.SHOW_GALLERY_FALLBACK, CameraGate.onPermissionResult(false))
        assertTrue(CameraGate.DENIED_MESSAGE.contains("المعرض"))
    }

    @Test fun revokedPermissionIsAskedAgainOnTheNextTap() {
        // granted -> works; revoked in Settings -> the next tap must ask again instead of crashing.
        assertEquals(Action.LAUNCH_CAMERA, CameraGate.onTap(true))
        assertEquals(Action.REQUEST_PERMISSION, CameraGate.onTap(false))
        // and after a denial the next tap asks again (the decision is not remembered)
        assertEquals(AfterRequest.SHOW_GALLERY_FALLBACK, CameraGate.onPermissionResult(false))
        assertEquals(Action.REQUEST_PERMISSION, CameraGate.onTap(false))
    }
}
