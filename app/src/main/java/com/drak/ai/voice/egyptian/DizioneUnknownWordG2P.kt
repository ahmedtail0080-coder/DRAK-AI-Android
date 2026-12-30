package com.drak.ai.voice.egyptian

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import kotlin.math.exp
import kotlin.math.tanh

/**
 * Portable implementation of Dizione's pinned unknown-word spelling-to-CMU G2P.
 *
 * This is only the neural unknown-word model. It is not the complete Dizione
 * English frontend: callers must still handle the lexicon, text normalization,
 * abbreviations, morphology, homographs, phrase rules and CMU-to-IPA conversion.
 *
 * Upstream revision: 608ae27657690b44f18559a44f68b743e7c5604e
 * Reference: code/dizione/g2p.py
 */
class DizioneUnknownWordG2P private constructor(
    private val letters: String,
    private val symbols: List<String>,
    private val width: Int,
    private val hidden: Int,
    private val slots: Int,
    private val layers: Int,
    private val weights: Map<String, FloatArray>,
) {
    private val letterIds = letters.withIndex().associate { it.value to it.index + 1 }
    private val outputClasses = symbols.size + 1 // CTC blank is class 0.

    /** Matches Python Model.spellable(): NFKD, lowercase, keep known letters, trim edge apostrophes. */
    fun spellable(word: String): String {
        val normalized = Normalizer.normalize(word.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
        val retained = buildString(normalized.length) {
            normalized.forEach { if (letterIds.containsKey(it)) append(it) }
        }
        return retained.trim('\'')
    }

    /**
     * Predict CMUdict phones with stress digits for an unknown English word.
     * Output is the same token sequence returned by the pinned Python Model.predict().
     */
    fun predictCmu(word: String): List<String> {
        val normalized = spellable(word)
        if (normalized.isEmpty()) return emptyList()

        val timeSteps = normalized.length * slots
        val input = Array(timeSteps) { FloatArray(width) }
        val embedding = weights.getValue("embed__weight")
        val slotEmbedding = weights.getValue("slot")

        var frame = 0
        normalized.forEach { character ->
            val letterId = letterIds[character]
                ?: throw IllegalStateException("Normalized Dizione word contains an unknown letter")
            val letterOffset = letterId * width
            for (slotIndex in 0 until slots) {
                val slotOffset = slotIndex * width
                val vector = input[frame++]
                for (channel in 0 until width) {
                    vector[channel] = embedding[letterOffset + channel] +
                        slotEmbedding[slotOffset + channel]
                }
            }
        }

        var recurrentInput = input
        for (layer in 0 until layers) {
            val forward = runGru(recurrentInput, layer, reverse = false)
            val backward = runGru(recurrentInput, layer, reverse = true)
            recurrentInput = Array(timeSteps) { t ->
                FloatArray(hidden * 2).also { combined ->
                    System.arraycopy(forward[t], 0, combined, 0, hidden)
                    System.arraycopy(backward[t], 0, combined, hidden, hidden)
                }
            }
        }

        val projection = weights.getValue("out__weight")
        val projectionBias = weights.getValue("out__bias")
        val projectionWidth = hidden * 2
        val phones = ArrayList<String>()
        var previousLabel = 0

        for (t in recurrentInput.indices) {
            val state = recurrentInput[t]
            var bestLabel = 0
            var bestScore = Float.NEGATIVE_INFINITY
            for (label in 0 until outputClasses) {
                val offset = label * projectionWidth
                var score = projectionBias[label]
                for (column in 0 until projectionWidth) {
                    score += projection[offset + column] * state[column]
                }
                if (score > bestScore) {
                    bestScore = score
                    bestLabel = label
                }
            }

            if (bestLabel != previousLabel && bestLabel != 0) {
                phones += symbols[bestLabel - 1]
            }
            previousLabel = bestLabel
        }
        return phones
    }

    private fun runGru(input: Array<FloatArray>, layer: Int, reverse: Boolean): Array<FloatArray> {
        val suffix = if (reverse) "_reverse" else ""
        val weightInput = weights.getValue("gru__weight_ih_l$layer$suffix")
        val weightHidden = weights.getValue("gru__weight_hh_l$layer$suffix")
        val biasInput = weights.getValue("gru__bias_ih_l$layer$suffix")
        val biasHidden = weights.getValue("gru__bias_hh_l$layer$suffix")
        val inputWidth = input.first().size
        val gateWidth = hidden * 3
        val projectedInput = Array(input.size) { FloatArray(gateWidth) }

        // Exact reference operation: inputs = x @ w_ih.T + b_ih.
        for (t in input.indices) {
            val frame = input[t]
            val projected = projectedInput[t]
            for (row in 0 until gateWidth) {
                val rowOffset = row * inputWidth
                var sum = biasInput[row]
                for (column in 0 until inputWidth) {
                    sum += weightInput[rowOffset + column] * frame[column]
                }
                projected[row] = sum
            }
        }

        val state = FloatArray(hidden)
        val output = Array(input.size) { FloatArray(hidden) }
        val timeOrder = if (reverse) input.indices.reversed() else input.indices

        for (t in timeOrder) {
            // Exact reference operation: recurrent = w_hh @ state + b_hh.
            val recurrent = FloatArray(gateWidth)
            for (row in 0 until gateWidth) {
                val rowOffset = row * hidden
                var sum = biasHidden[row]
                for (column in 0 until hidden) {
                    sum += weightHidden[rowOffset + column] * state[column]
                }
                recurrent[row] = sum
            }

            val projected = projectedInput[t]
            val nextState = FloatArray(hidden)
            for (unit in 0 until hidden) {
                val reset = sigmoid(projected[unit] + recurrent[unit])
                val update = sigmoid(projected[hidden + unit] + recurrent[hidden + unit])
                val candidate = tanh(
                    (projected[2 * hidden + unit] +
                        reset * recurrent[2 * hidden + unit]).toDouble()
                ).toFloat()
                nextState[unit] = (1f - update) * candidate + update * state[unit]
            }
            System.arraycopy(nextState, 0, state, 0, hidden)
            System.arraycopy(state, 0, output[t], 0, hidden)
        }
        return output
    }

    private fun sigmoid(value: Float): Float =
        (1.0 / (1.0 + exp(-value.toDouble()))).toFloat()

    companion object {
        private const val EXPECTED_REVISION = "608ae27657690b44f18559a44f68b743e7c5604e"
        private val tensorOrder = listOf(
            "slot",
            "embed__weight",
            "gru__weight_ih_l0",
            "gru__weight_hh_l0",
            "gru__bias_ih_l0",
            "gru__bias_hh_l0",
            "gru__weight_ih_l0_reverse",
            "gru__weight_hh_l0_reverse",
            "gru__bias_ih_l0_reverse",
            "gru__bias_hh_l0_reverse",
            "gru__weight_ih_l1",
            "gru__weight_hh_l1",
            "gru__bias_ih_l1",
            "gru__bias_hh_l1",
            "gru__weight_ih_l1_reverse",
            "gru__weight_hh_l1_reverse",
            "gru__bias_ih_l1_reverse",
            "gru__bias_hh_l1_reverse",
            "out__weight",
            "out__bias",
        )

        /** Load and verify the portable little-endian float32 export. */
        fun load(weightsFile: File, configFile: File, manifestFile: File): DizioneUnknownWordG2P {
            require(weightsFile.isFile && configFile.isFile && manifestFile.isFile) {
                "Dizione G2P weights, config and manifest must all exist"
            }

            val configBytes = configFile.readBytes()
            val configSha = sha256(configBytes)
            val config = JSONObject(String(configBytes, StandardCharsets.UTF_8))
            val manifestBytes = manifestFile.readBytes()
            val manifest = JSONObject(String(manifestBytes, StandardCharsets.UTF_8))

            require(manifest.optString("revision") == EXPECTED_REVISION) {
                "Dizione G2P source revision mismatch"
            }
            require(manifest.optString("component") == "Dizione unknown-word English G2P") {
                "Unexpected Dizione portable model component"
            }
            require(manifest.optString("format") == "raw-float32-little-endian") {
                "Unsupported Dizione weight format"
            }
            require(manifest.optString("weight_file") == weightsFile.name) {
                "Dizione weight filename does not match the manifest"
            }
            require(manifest.optString("config_file") == configFile.name) {
                "Dizione config filename does not match the manifest"
            }
            require(manifest.optString("config_sha256") == configSha) {
                "Dizione G2P config SHA-256 mismatch"
            }

            val raw = weightsFile.readBytes()
            require(raw.size.toLong() == manifest.getLong("weight_bytes")) {
                "Dizione G2P weight file size mismatch"
            }
            require(sha256(raw) == manifest.getString("weight_sha256")) {
                "Dizione G2P weight SHA-256 mismatch"
            }

            val width = config.getInt("width")
            val hidden = config.getInt("hidden")
            val slots = config.getInt("slots")
            val layers = config.getInt("layers")
            require(width == 64 && hidden == 127 && slots == 2 && layers == 2) {
                "Unsupported Dizione G2P architecture"
            }
            require(config.getInt("convs") == 0) {
                "Dizione G2P portable v1 supports the pinned convs=0 architecture only"
            }

            val letters = config.getString("letters")
            val symbolsJson = config.getJSONArray("symbols")
            val symbols = List(symbolsJson.length()) { index -> symbolsJson.getString(index) }
            require(letters.isNotEmpty() && symbols.isNotEmpty()) { "Dizione alphabet is empty" }

            val expectedShapes = expectedShapes(letters.length, symbols.size, width, hidden, slots, layers)
            val records = manifest.getJSONArray("tensors")
            require(records.length() == tensorOrder.size) {
                "Dizione G2P tensor manifest count mismatch"
            }
            val tensors = LinkedHashMap<String, FloatArray>()
            var expectedOffset = 0L
            var parameterCount = 0L
            for (index in 0 until records.length()) {
                val record = records.getJSONObject(index)
                val name = record.getString("name")
                require(name == tensorOrder[index]) {
                    "Dizione tensor order mismatch at index $index: expected ${tensorOrder[index]}, got $name"
                }
                val shapeJson = record.getJSONArray("shape")
                val actualShape = IntArray(shapeJson.length()) { i -> shapeJson.getInt(i) }
                val expectedShape = expectedShapes[name]
                    ?: throw IllegalArgumentException("Unexpected Dizione tensor: $name")
                require(actualShape.contentEquals(expectedShape)) {
                    "Dizione tensor $name shape mismatch"
                }

                val floatCount = record.getLong("float_count")
                val byteLength = record.getLong("byte_length")
                val offset = record.getLong("offset_bytes")
                val expectedCount = actualShape.fold(1L) { total, dimension -> total * dimension }
                require(floatCount == expectedCount && byteLength == expectedCount * 4L) {
                    "Dizione tensor $name byte/element count mismatch"
                }
                require(offset == expectedOffset) { "Dizione tensor offsets are not contiguous" }
                require(offset >= 0 && byteLength >= 0 && offset + byteLength <= raw.size.toLong()) {
                    "Dizione tensor $name points outside the weight file"
                }

                val tensorBytes = raw.copyOfRange(offset.toInt(), (offset + byteLength).toInt())
                require(sha256(tensorBytes) == record.getString("sha256")) {
                    "Dizione tensor $name SHA-256 mismatch"
                }
                val buffer = ByteBuffer.wrap(tensorBytes).order(ByteOrder.LITTLE_ENDIAN)
                val values = FloatArray(floatCount.toInt()) { buffer.float }
                require(values.all { it.isFinite() }) {
                    "Dizione tensor $name contains a non-finite value"
                }
                tensors[name] = values
                parameterCount += floatCount
                expectedOffset += byteLength
            }

            require(expectedOffset == raw.size.toLong()) { "Dizione weight file contains trailing bytes" }
            require(parameterCount == manifest.getLong("parameters")) {
                "Dizione parameter count mismatch"
            }
            require(parameterCount == config.getLong("parameters")) {
                "Dizione config and exported weight parameter counts differ"
            }

            return DizioneUnknownWordG2P(
                letters = letters,
                symbols = symbols,
                width = width,
                hidden = hidden,
                slots = slots,
                layers = layers,
                weights = tensors,
            )
        }

        private fun expectedShapes(
            letterCount: Int,
            symbolCount: Int,
            width: Int,
            hidden: Int,
            slots: Int,
            layers: Int,
        ): Map<String, IntArray> {
            val shapes = linkedMapOf<String, IntArray>()
            shapes["slot"] = intArrayOf(slots, width)
            shapes["embed__weight"] = intArrayOf(letterCount + 1, width)
            var inputWidth = width
            for (layer in 0 until layers) {
                for (suffix in listOf("", "_reverse")) {
                    shapes["gru__weight_ih_l$layer$suffix"] = intArrayOf(3 * hidden, inputWidth)
                    shapes["gru__weight_hh_l$layer$suffix"] = intArrayOf(3 * hidden, hidden)
                    shapes["gru__bias_ih_l$layer$suffix"] = intArrayOf(3 * hidden)
                    shapes["gru__bias_hh_l$layer$suffix"] = intArrayOf(3 * hidden)
                }
                inputWidth = hidden * 2
            }
            // Dizione uses label 0 for the CTC blank plus one class per CMU phone.
            shapes["out__weight"] = intArrayOf(symbolCount + 1, hidden * 2)
            shapes["out__bias"] = intArrayOf(symbolCount + 1)
            return shapes
        }

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { byte -> "%02x".format(byte) }
    }
}
