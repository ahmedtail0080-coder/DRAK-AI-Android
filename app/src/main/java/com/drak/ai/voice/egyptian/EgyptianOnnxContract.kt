package com.drak.ai.voice.egyptian

/**
 * Public inference contract for the official Egyptian neural ONNX graph.
 *
 * Source revision: 608ae27657690b44f18559a44f68b743e7c5604e
 * Source: config.json and code/export_neural_onnx.py
 */
object EgyptianOnnxContract {
    const val SAMPLE_RATE_HZ = 24_000
    const val HOP_LENGTH = 256
    const val MAX_TOKENS = 512
    const val MAX_FRAMES = 3_000
    const val ONNX_OPSET = 17
    const val MODEL_SHA256 = "f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64"
    const val MODEL_BYTES = 27_285_164L

    const val INPUT_TOKENS = "tokens"
    const val INPUT_STRESS = "stress"
    const val INPUT_VOICE = "voice"
    const val INPUT_SPEED = "speed"
    const val OUTPUT_AUDIO = "audio"
    const val OUTPUT_DURATIONS = "durations"

    /** Speaker order is checkpoint-defined: male first, female second. */
    enum class Voice(val onnxIndex: Long) {
        MALE(0L),
        FEMALE(1L),
    }

    /**
     * Validates the four inputs accepted by ExportableNeural.forward().
     * This is a structural guard only; it does not claim the IDs came from
     * the Egyptian frontend or that the ONNX model has been loaded.
     */
    fun validateInputs(
        tokenIds: LongArray,
        stressIds: LongArray,
        voice: Voice,
        speed: Float,
    ) {
        require(tokenIds.size in 2..MAX_TOKENS) {
            "Egyptian TTS requires 2..$MAX_TOKENS tokens including BOS/EOS"
        }
        require(stressIds.size == tokenIds.size) {
            "Stress vector length must equal token vector length"
        }
        require(tokenIds.first() == EgyptianSymbolInventory.BOS_ID.toLong()) {
            "First token must be BOS"
        }
        require(tokenIds.last() == EgyptianSymbolInventory.EOS_ID.toLong()) {
            "Last token must be EOS"
        }
        require(tokenIds.all { it in 0L until EgyptianSymbolInventory.VOCAB_SIZE.toLong() }) {
            "Token ID is outside the 84-symbol Egyptian vocabulary"
        }
        require(tokenIds.drop(1).dropLast(1).none {
            it == EgyptianSymbolInventory.PAD_ID.toLong() ||
                it == EgyptianSymbolInventory.BOS_ID.toLong() ||
                it == EgyptianSymbolInventory.EOS_ID.toLong()
        }) {
            "PAD/BOS/EOS may not appear inside a single utterance"
        }
        require(stressIds.all { it in 0L..2L }) {
            "Stress IDs must be 0 (none), 1 (primary), or 2 (secondary)"
        }
        require(speed.isFinite() && speed > 0f) {
            "Speed must be a finite positive number"
        }
        // 'voice' is an enum so callers cannot pass an unverified speaker index.
        require(voice.onnxIndex == Voice.MALE.onnxIndex || voice.onnxIndex == Voice.FEMALE.onnxIndex)
    }
}
