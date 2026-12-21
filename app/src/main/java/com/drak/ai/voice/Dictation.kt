package com.drak.ai.voice

import com.drak.ai.orb.CoreController
import com.drak.ai.orb.CoreState

/**
 * The microphone path of one dictation attempt, separated from Activity/Compose so it can be tested:
 * permission result -> (only if granted) LISTENING + recognizer launch -> result/cancel/failure clears LISTENING.
 * It never asks for permission itself and never invents text: only what the recognizer returned is passed on.
 */
class Dictation(
    private val core: CoreController,
    private val launchRecognizer: () -> Unit,
    private val notify: (String) -> Unit,
    private val log: (String) -> Unit = {},
) {
    fun onPermissionResult(granted: Boolean) {
        if (!granted) { log("microphone permission denied"); notify(DENIED); return }
        core.begin(SOURCE, CoreState.LISTENING)
        try { launchRecognizer() } catch (e: Exception) { core.end(SOURCE); notify(NO_RECOGNIZER) }
    }

    /** @return the recognized text, or null if the user cancelled or nothing was recognized. */
    fun onRecognizerResult(results: List<String>?): String? {
        core.end(SOURCE)
        return results?.firstOrNull()?.takeIf { it.isNotBlank() }
    }

    companion object {
        const val SOURCE = "dictation"
        const val DENIED = "إذن الميكروفون مرفوض؛ يمكنك منحه من تبويب الأمان، والكتابة تعمل كالمعتاد"
        const val NO_RECOGNIZER = "التعرف على الكلام غير متاح على هذا الجهاز؛ يمكنك الكتابة بدلًا منه"
    }
}
