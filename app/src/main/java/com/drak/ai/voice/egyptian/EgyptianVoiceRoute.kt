package com.drak.ai.voice.egyptian

import android.content.Context
import android.content.pm.PackageManager
import android.speech.tts.TextToSpeech
import com.drak.ai.voice.AndroidTts
import com.drak.ai.voice.TtsFactory
import java.io.File

/**
 * Chooses the engine behind ReplySpeaker, once per speaker start. The Egyptian engine is used only when
 * [EgyptianVoiceGate.open] holds: the eSpeak companion is installed with this app's signature AND the model
 * is on the device at its pinned size. Otherwise the device TTS is used, and ReplySpeaker states which engine
 * is active. A runtime failure of the Egyptian engine is reported to the user; it never switches engines silently.
 */
object EgyptianVoiceRoute {
    fun factory(context: Context): TtsFactory = { onInit, events ->
        if (EgyptianVoiceGate.open(context)) {
            EgyptianTtsEngine(
                modelFile = { EgyptianVoiceGate.modelFile(context) },
                g2p = LazyCompanionArabicG2p(context),
                events = events,
            ).also { onInit(TextToSpeech.SUCCESS) }
        } else {
            AndroidTts(context, onInit, events)
        }
    }
}

object EgyptianVoiceGate {
    const val MODEL_FILE_NAME = "tiny-voca-neural-egyptian-fp32.onnx"

    /** The model is not shipped in the APK. It must be placed in the app's private files dir, under egyptian/. */
    fun modelFile(context: Context): File = File(File(context.filesDir, "egyptian"), MODEL_FILE_NAME)

    /** Pure decision, unit-tested. */
    fun decide(companionInstalled: Boolean, signatureMatches: Boolean, modelExists: Boolean, modelBytes: Long): Boolean =
        companionInstalled && signatureMatches && modelExists && modelBytes == EgyptianOnnxContract.MODEL_BYTES

    fun open(context: Context): Boolean {
        val pm = context.packageManager
        val installed = try {
            pm.getPackageInfo(EspeakCompanionClient.PACKAGE, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
        val signature = pm.checkSignatures(context.packageName, EspeakCompanionClient.PACKAGE) ==
            PackageManager.SIGNATURE_MATCH
        val model = modelFile(context)
        return decide(installed, signature, model.isFile, if (model.isFile) model.length() else -1L)
    }
}
