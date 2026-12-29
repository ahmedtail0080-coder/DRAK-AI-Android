package com.drak.ai.camera

/**
 * Decision logic for the chat camera button. The manifest declares CAMERA, so Android's capture intent throws
 * SecurityException unless the permission is currently granted (it can also be revoked later in Settings).
 * The decision is therefore taken from the *current* grant state on every tap, never remembered.
 */
object CameraGate {
    enum class Action { LAUNCH_CAMERA, REQUEST_PERMISSION }
    enum class AfterRequest { LAUNCH_CAMERA, SHOW_GALLERY_FALLBACK }

    fun onTap(permissionGranted: Boolean): Action =
        if (permissionGranted) Action.LAUNCH_CAMERA else Action.REQUEST_PERMISSION

    fun onPermissionResult(granted: Boolean): AfterRequest =
        if (granted) AfterRequest.LAUNCH_CAMERA else AfterRequest.SHOW_GALLERY_FALLBACK

    const val DENIED_MESSAGE = "إذن الكاميرا مرفوض؛ يمكنك اختيار صورة من المعرض بدلًا من ذلك"
}
