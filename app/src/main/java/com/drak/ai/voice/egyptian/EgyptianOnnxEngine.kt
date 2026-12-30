package com.drak.ai.voice.egyptian

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.LinkedHashMap

/**
 * CPU-only adapter for the pinned Egyptian phoneme-to-waveform ONNX graph.
 *
 * The model is deliberately not packaged in the APK. The caller must first place
 * the verified model file in app-private storage (or copy it there from the
 * owner's SAF-selected SD-card folder), then call [load] off the main thread.
 *
 * This accepts an already-tokenized 84-symbol sequence. It does not implement
 * the missing complete Arabic/English frontend and is not wired into ReplySpeaker.
 */
class EgyptianOnnxEngine : AutoCloseable {
    data class Audio(
        val samples: FloatArray,
        val sampleRateHz: Int = EgyptianOnnxContract.SAMPLE_RATE_HZ,
        val durations: LongArray,
    )

    private val lock = Any()
    private var session: OrtSession? = null
    private var loadedModelSha256: String? = null

    /** Verify the exact immutable asset and create a single-threaded CPU session. */
    fun load(modelFile: File) = synchronized(lock) {
        require(modelFile.isFile) { "Egyptian ONNX model file is missing" }
        require(modelFile.length() in 1L..MAX_MODEL_BYTES) { "Egyptian ONNX model size is invalid" }

        val digest = sha256(modelFile)
        require(digest == EgyptianOnnxContract.MODEL_SHA256) {
            "Egyptian ONNX model SHA-256 mismatch"
        }
        if (session != null && loadedModelSha256 == digest) return@synchronized

        val environment = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions()
        var candidate: OrtSession? = null
        try {
            // OPPO A3s is low-RAM: begin with serialized single-thread CPU inference.
            options.setIntraOpNumThreads(1)
            options.setInterOpNumThreads(1)
            candidate = environment.createSession(modelFile.absolutePath, options)

            require(candidate.inputNames == EXPECTED_INPUTS) {
                "Unexpected Egyptian ONNX inputs: ${candidate.inputNames}"
            }
            require(candidate.outputNames == EXPECTED_OUTPUTS) {
                "Unexpected Egyptian ONNX outputs: ${candidate.outputNames}"
            }

            session?.close()
            session = candidate
            loadedModelSha256 = digest
            candidate = null
        } finally {
            candidate?.close()
            options.close()
        }
    }

    /**
     * Run one utterance. Call from Dispatchers.Default/IO, never the UI thread.
     * Inference calls are serialized to cap peak memory on low-RAM devices.
     */
    fun synthesize(
        tokenIds: LongArray,
        stressIds: LongArray,
        voice: EgyptianOnnxContract.Voice = EgyptianOnnxContract.Voice.MALE,
        speed: Float = 1.0f,
    ): Audio = synchronized(lock) {
        EgyptianOnnxContract.validateInputs(tokenIds, stressIds, voice, speed)
        val activeSession = session ?: throw IllegalStateException("Egyptian ONNX model is not loaded")
        val environment = OrtEnvironment.getEnvironment()
        val tensors = LinkedHashMap<String, OnnxTensor>(4)
        try {
            tensors[EgyptianOnnxContract.INPUT_TOKENS] =
                OnnxTensor.createTensor(environment, arrayOf(tokenIds))
            tensors[EgyptianOnnxContract.INPUT_STRESS] =
                OnnxTensor.createTensor(environment, arrayOf(stressIds))
            tensors[EgyptianOnnxContract.INPUT_VOICE] =
                OnnxTensor.createTensor(environment, longArrayOf(voice.onnxIndex))
            tensors[EgyptianOnnxContract.INPUT_SPEED] =
                OnnxTensor.createTensor(environment, floatArrayOf(speed))

            val result = activeSession.run(tensors)
            try {
                val audioTensor = result.get(EgyptianOnnxContract.OUTPUT_AUDIO).orElse(null) as? OnnxTensor
                    ?: throw IllegalStateException("Egyptian ONNX graph did not return an audio tensor")
                val durationTensor = result.get(EgyptianOnnxContract.OUTPUT_DURATIONS).orElse(null) as? OnnxTensor
                    ?: throw IllegalStateException("Egyptian ONNX graph did not return a durations tensor")

                val audioBuffer = audioTensor.floatBuffer
                    ?: throw IllegalStateException("Egyptian ONNX audio output is not float32")
                val durationBuffer = durationTensor.longBuffer
                    ?: throw IllegalStateException("Egyptian ONNX durations output is not int64")

                val sampleCount = audioBuffer.remaining()
                require(sampleCount in 1..MAX_AUDIO_SAMPLES) {
                    "Egyptian ONNX audio output length is outside the safe limit: $sampleCount"
                }
                require(durationBuffer.remaining() == tokenIds.size) {
                    "Egyptian ONNX duration count does not match token count"
                }

                val samples = FloatArray(sampleCount)
                audioBuffer.get(samples)
                require(samples.all { it.isFinite() }) { "Egyptian ONNX audio contains non-finite samples" }

                val durations = LongArray(durationBuffer.remaining())
                durationBuffer.get(durations)
                require(durations.all { it >= 0L }) { "Egyptian ONNX returned a negative duration" }

                Audio(samples = samples, durations = durations)
            } finally {
                result.close()
            }
        } finally {
            tensors.values.forEach { runCatching { it.close() } }
        }
    }

    override fun close() = synchronized(lock) {
        session?.close()
        session = null
        loadedModelSha256 = null
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(FileInputStream(file)).use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val BUFFER_BYTES = 64 * 1024
        const val MAX_MODEL_BYTES = 40L * 1024L * 1024L
        const val MAX_AUDIO_SAMPLES =
            EgyptianOnnxContract.MAX_FRAMES * EgyptianOnnxContract.HOP_LENGTH

        val EXPECTED_INPUTS = setOf(
            EgyptianOnnxContract.INPUT_TOKENS,
            EgyptianOnnxContract.INPUT_STRESS,
            EgyptianOnnxContract.INPUT_VOICE,
            EgyptianOnnxContract.INPUT_SPEED,
        )
        val EXPECTED_OUTPUTS = setOf(
            EgyptianOnnxContract.OUTPUT_AUDIO,
            EgyptianOnnxContract.OUTPUT_DURATIONS,
        )
    }
}
