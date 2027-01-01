package com.drak.ai.voice.egyptian

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Low-memory, file-backed lookup for the pinned Dizione CMU lexicon.
 *
 * The source TSV is sorted by its lowercase UTF-8 word key. Binary search reads
 * only the candidate lines; it never expands all 124,926 entries into a Map.
 * Returned values are raw CMU phone strings. This class does not normalize
 * sentences, resolve homographs, apply morphology, or convert CMU phones to IPA.
 *
 * Source revision: 608ae27657690b44f18559a44f68b743e7c5604e
 */
class DizioneLexicon private constructor(
    private val file: RandomAccessFile,
) : Closeable {
    private val fileLength = file.length()
    private var closed = false

    /**
     * Look up one already-tokenized word and return its CMU phone string.
     * Matching is case-insensitive using Locale.ROOT. Whitespace is rejected
     * because sentence tokenization belongs to the Dizione frontend.
     */
    @Synchronized
    fun lookup(word: String): String? {
        check(!closed) { "Dizione lexicon is closed" }
        val normalized = word.lowercase(Locale.ROOT)
        require(normalized.isNotEmpty()) { "Dizione lexicon lookup word must not be empty" }
        require(normalized.none(Char::isWhitespace)) {
            "Dizione lexicon lookup accepts one token at a time"
        }
        val target = normalized.toByteArray(StandardCharsets.UTF_8)

        var low = 0L
        var high = fileLength
        while (low < high) {
            val middle = low + (high - low) / 2
            val start = lineStartAt(middle)
            if (start >= fileLength) {
                high = middle
                continue
            }
            val row = readRowAt(start)
            when {
                compareUnsigned(row.key, target) < 0 -> low = row.nextOffset
                else -> high = start
            }
        }

        if (low >= fileLength) return null
        val candidate = readRowAt(low)
        return if (compareUnsigned(candidate.key, target) == 0) candidate.phones else null
    }

    /** Look up a known word and parse its pinned Dizione IPA into model phone/stress tokens. */
    fun lookupIpaWord(word: String): EgyptianIpaWord? =
        lookup(word)?.let(DizioneIpaParser::parseWord)

    private data class Row(
        val key: ByteArray,
        val phones: String,
        val nextOffset: Long,
    )

    /** Return the first byte offset of the line containing position. */
    private fun lineStartAt(position: Long): Long {
        // Find the line containing this byte offset, not the following line.
        // Binary-search probes may land directly on a newline byte; in that case
        // the byte belongs to the preceding row.
        var cursor = position.coerceAtMost(fileLength - 1L)
        if (cursor < 0L) return 0L
        file.seek(cursor)
        if (file.read() == NEWLINE && cursor > 0L) cursor--

        // Scan backwards in small blocks. A byte-at-a-time seek is correct but
        // needlessly expensive on a 3.4 MB lexicon and on low-memory Android.
        val buffer = ByteArray(LINE_SCAN_BYTES)
        while (cursor > 0L) {
            val blockStart = maxOf(0L, cursor - buffer.size)
            val count = (cursor - blockStart).toInt()
            file.seek(blockStart)
            file.readFully(buffer, 0, count)
            for (index in count - 1 downTo 0) {
                if (buffer[index] == NEWLINE.toByte()) {
                    return blockStart + index + 1L
                }
            }
            cursor = blockStart
        }
        return 0L
    }

    /** Read exactly one UTF-8 TSV row starting at a known line boundary. */
    private fun readRowAt(start: Long): Row {
        file.seek(start)
        val bytes = ByteArrayOutputStream()
        while (true) {
            val value = file.read()
            if (value == -1 || value == NEWLINE) break
            bytes.write(value)
        }
        val nextOffset = file.filePointer
        val line = bytes.toByteArray()
        var size = line.size
        if (size > 0 && line[size - 1] == CARRIAGE_RETURN) size--

        val tab = line.indexOf(TAB)
        if (tab <= 0 || tab >= size) {
            throw IOException("Malformed Dizione lexicon TSV row at byte $start")
        }
        val key = line.copyOfRange(0, tab)
        val phones = String(line, tab + 1, size - tab - 1, StandardCharsets.UTF_8)
        return Row(key, phones, nextOffset)
    }

    private fun compareUnsigned(left: ByteArray, right: ByteArray): Int {
        val count = minOf(left.size, right.size)
        for (index in 0 until count) {
            val a = left[index].toInt() and 0xff
            val b = right[index].toInt() and 0xff
            if (a != b) return a - b
        }
        return left.size - right.size
    }

    @Synchronized
    override fun close() {
        if (!closed) {
            closed = true
            file.close()
        }
    }

    companion object {
        private const val NEWLINE = 0x0a
        private const val LINE_SCAN_BYTES = 128
        private const val TAB: Byte = 0x09
        private const val CARRIAGE_RETURN: Byte = 0x0d

        /** Open a verified, sorted lexicon.tsv file without loading it into memory. */
        @JvmStatic
        @Throws(IOException::class)
        fun open(lexiconFile: File): DizioneLexicon {
            require(lexiconFile.isFile && lexiconFile.length() > 0L) {
                "Dizione lexicon file is missing or empty"
            }
            return DizioneLexicon(RandomAccessFile(lexiconFile, "r"))
        }
    }
}
