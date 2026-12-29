package com.drak.ai.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.drak.ai.camera.GazePolicy
import com.drak.ai.core.AppContainer

/**
 * Runs the opt-in face-position tracking only while this composable is on screen AND the app is RESUMED, and shows a visible
 * indicator whenever the front camera is on. Leaving the screen, pausing the app, Lite mode, the user's switch, a missing permission
 * or the Vision screen using the camera all stop it. Lite mode uses lower resolution and one analysis frame/second.
 */
@Composable
fun FaceTrackingEffect(c: AppContainer, lite: Boolean, characterVisible: Boolean) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val enabled by c.gazeEnabled.collectAsState()
    val persona by c.persona.collectAsState()
    val cam by c.vision.status.collectAsState()
    var resumed by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var error by remember { mutableStateOf<String?>(null) }
    DisposableEffect(owner) {
        val ob = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumed = true else if (e == Lifecycle.Event.ON_PAUSE) resumed = false }
        owner.lifecycle.addObserver(ob); onDispose { owner.lifecycle.removeObserver(ob) }
    }
    val perm = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val run = persona && GazePolicy.shouldRun(enabled, perm, c.faceGaze.hasFrontCamera(), resumed && characterVisible, cam.mustShowIndicator)
    DisposableEffect(run, lite) {
        if (run) c.faceGaze.start(owner, onError = { error = it; c.setGaze(false) }, lowPower = lite)
        onDispose { c.faceGaze.stop() }
    }
    if (run) Text(
        if (lite) "📷 تتبّع الوجه شغّال بوضع خفيف (إطار/ثانية، محلي، بدون حفظ)"
        else "📷 تتبّع الوجه شغّال (الكاميرا الأمامية، محلي، بدون حفظ)",
        fontSize = 11.sp
    )
    error?.let { Text(it, fontSize = 11.sp) }
}
