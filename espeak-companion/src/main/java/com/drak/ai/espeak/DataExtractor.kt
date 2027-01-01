package com.drak.ai.espeak

import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * Extracts the bundled espeak-ng-arz-data.tar.gz (deterministic tar written by package_espeak_data.py)
 * into [destination]. Only regular files and directories are accepted; absolute paths and ".." are refused.
 */
object DataExtractor {
    private const val BLOCK = 512

    fun extract(source: InputStream, destination: File) {
        destination.mkdirs()
        val root = destination.canonicalFile
        GZIPInputStream(source).use { gz ->
            val header = ByteArray(BLOCK)
            while (true) {
                if (!readFully(gz, header)) break
                if (header.all { it == 0.toByte() }) break
                val name = cString(header, 0, 100)
                val prefix = cString(header, 345, 155)
                val fullName = if (prefix.isNotEmpty()) "$prefix/$name" else name
                val size = octal(header, 124, 12)
                val type = header[156].toInt().toChar()
                val target = File(root, fullName).canonicalFile
                require(fullName.isNotEmpty() && !fullName.startsWith("/") && !fullName.contains("..")) {
                    "unsafe tar entry: $fullName"
                }
                require(target.path.startsWith(root.path + File.separator)) { "tar entry escapes root: $fullName" }
                when (type) {
                    '5' -> target.mkdirs()
                    '0', '\u0000' -> {
                        target.parentFile?.mkdirs()
                        target.outputStream().use { out -> copy(gz, out, size) }
                    }
                    'x', 'g' -> skip(gz, size)        // pax headers: names here are ASCII and short
                    else -> skip(gz, size)            // links and devices are never part of the data
                }
                val padding = (BLOCK - size % BLOCK) % BLOCK
                skip(gz, padding.toLong())
            }
        }
    }

    private fun readFully(input: InputStream, buffer: ByteArray): Boolean {
        var read = 0
        while (read < buffer.size) {
            val n = input.read(buffer, read, buffer.size - read)
            if (n < 0) return false
            read += n
        }
        return true
    }

    private fun copy(input: InputStream, out: java.io.OutputStream, size: Long) {
        var remaining = size
        val buf = ByteArray(8192)
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
            require(n >= 0) { "truncated tar" }
            out.write(buf, 0, n)
            remaining -= n
        }
    }

    private fun skip(input: InputStream, count: Long) {
        var remaining = count
        val buf = ByteArray(8192)
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
            require(n >= 0) { "truncated tar" }
            remaining -= n
        }
    }

    private fun cString(buf: ByteArray, offset: Int, length: Int): String {
        var end = offset
        while (end < offset + length && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    private fun octal(buf: ByteArray, offset: Int, length: Int): Long {
        val text = cString(buf, offset, length).trim()
        return if (text.isEmpty()) 0L else text.toLong(8)
    }
}
