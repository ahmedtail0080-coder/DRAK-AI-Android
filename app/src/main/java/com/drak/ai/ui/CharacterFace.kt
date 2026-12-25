package com.drak.ai.ui

import androidx.compose.foundation.clickable
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.drak.ai.core.AppContainer
import com.drak.ai.orb.*

/**
 * The face of the app: Dahrooga while the persona switch is on, the plain holographic DRAK Core face when it is off.
 * Expressions come from the real [CoreState] plus short hints; curiosity follows a real camera/screen-share condition.
 */
@Composable
fun CharacterFace(c: AppContainer, state: CoreState, level: Float, levelReal: Boolean, animated: Boolean, size: Dp, modifier: Modifier = Modifier) {
    val persona by c.persona.collectAsState()
    if (com.drak.ai.BuildConfig.DEBUG) SideEffect { android.util.Log.i("DRAK_UI", "CharacterFace composed persona=$persona flow=${c.persona.value}") }
    // if/else with separate composables (no early return): each branch has its own state and effects, so a persona flip always swaps the whole subtree.
    if (persona) DahroogaBranch(c, state, level, levelReal, animated, size, modifier)
    else CoreFace(state, level, levelReal, animated, size, modifier)
}

@Composable
private fun DahroogaBranch(c: AppContainer, state: CoreState, level: Float, levelReal: Boolean, animated: Boolean, size: Dp, modifier: Modifier) {
    if (com.drak.ai.BuildConfig.DEBUG) SideEffect { android.util.Log.i("DRAK_UI", "DahroogaBranch composed") }
    val hints by c.director.hints.collectAsState()
    val cam by c.vision.status.collectAsState()
    val share by c.screenShare.status.collectAsState()
    LaunchedEffect(Unit) { c.director.welcomeOnce() }
    LaunchedEffect(cam.cameraOn, share.active) { c.director.curious(cam.cameraOn || share.active) }
    val gaze by c.gazeTracker.gaze.collectAsState()
    DahroogaFace(moodFor(state, hints), level, levelReal, animated, size, modifier.clickable { c.director.touch() }, gaze)
}
