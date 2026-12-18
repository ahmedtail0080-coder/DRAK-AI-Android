package com.drak.ai.files

import org.json.JSONObject
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory

enum class FileKind { TEXT, CSV, JSON, DOCX, XLSX, PDF, IMAGE, AUDIO, UNSUPPORTED }

data class Limits(
    val maxBytes: Long = 8L * 1024 * 1024, val maxChars: Int = 200_000, val maxInflatedBytes: Long = 20L * 1024 * 1024,
    val maxRows: Int = 200, val maxCols: Int = 30, val maxZipEntries: Int = 5000,
)
data class Table(val name: String, val rows: List<List<String>>, val totalRows: Int)

/**
 * @param parts what the content is split into for display/search (PDF pages, spreadsheet sheets, text chunks)
 * @param truncated true whenever what is stored is LESS than the file contains (chars, rows or unreadable parts): never claim a full read then
 */
data class Extracted(
    val kind: FileKind, val supported: Boolean, val text: String, val parts: List<String>, val partLabel: String,
    val tables: List<Table>, val truncated: Boolean, val note: String?,
)

class LimitExceeded(msg: String) : Exception(msg)

object FileExtract {
    fun kindOf(name: String, mime: String?): FileKind {
        val n = name.lowercase(); val m = (mime ?: "").lowercase()
        return when {
            n.endsWith(".pdf") || m == "application/pdf" -> FileKind.PDF
            n.endsWith(".docx") || m.contains("wordprocessingml") -> FileKind.DOCX
            n.endsWith(".xlsx") || m.contains("spreadsheetml") -> FileKind.XLSX
            n.endsWith(".csv") || m == "text/csv" -> FileKind.CSV
            n.endsWith(".json") || m == "application/json" -> FileKind.JSON
            n.endsWith(".txt") || n.endsWith(".md") || m.startsWith("text/") -> FileKind.TEXT
            m.startsWith("image/") || Regex(".*\\.(png|jpe?g|webp|gif|bmp)$").matches(n) -> FileKind.IMAGE
            m.startsWith("audio/") || Regex(".*\\.(mp3|m4a|wav|ogg|aac|flac|opus)$").matches(n) -> FileKind.AUDIO
            else -> FileKind.UNSUPPORTED
        }
    }

    private fun unsupported(kind: FileKind, why: String) = Extracted(kind, false, "", emptyList(), "جزء", emptyList(), false, why)

    fun extract(name: String, mime: String?, bytes: ByteArray, limits: Limits = Limits()): Extracted {
        val kind = kindOf(name, mime)
        if (bytes.size > limits.maxBytes) return unsupported(kind, "الملف أكبر من الحد المسموح (${limits.maxBytes / 1024 / 1024} ميغابايت): لم يُقرأ")
        return try {
            when (kind) {
                FileKind.TEXT -> text(kind, String(bytes, Charsets.UTF_8), limits, null)
                FileKind.JSON -> json(String(bytes, Charsets.UTF_8), limits)
                FileKind.CSV -> csv(String(bytes, Charsets.UTF_8), limits)
                FileKind.DOCX -> docx(bytes, limits)
                FileKind.XLSX -> xlsx(bytes, limits)
                FileKind.PDF -> PdfText.extract(bytes, limits)
                FileKind.IMAGE -> unsupported(kind, "الصور لا تُستخرج كنص هنا؛ استخدم التحليل البصري بعد موافقتك")
                FileKind.AUDIO -> unsupported(kind, "تفريغ الملفات الصوتية غير مدعوم؛ تُعرض بياناتها الوصفية فقط")
                FileKind.UNSUPPORTED -> unsupported(kind, "نوع الملف غير مدعوم")
            }
        } catch (e: LimitExceeded) { unsupported(kind, e.message ?: "تجاوز حدًّا آمنًا") }
        catch (e: Exception) { unsupported(kind, "تعذّرت قراءة الملف (${e.javaClass.simpleName}): قد يكون تالفًا أو بصيغة غير معتادة") }
    }

    private fun chunk(text: String, size: Int = 4000): List<String> {
        if (text.isEmpty()) return emptyList()
        val out = mutableListOf<String>(); var i = 0
        while (i < text.length) {
            var end = minOf(i + size, text.length)
            if (end < text.length) { val nl = text.lastIndexOf('\n', end); if (nl > i + size / 2) end = nl + 1 }
            out += text.substring(i, end); i = end
        }
        return out
    }

    private fun text(kind: FileKind, raw: String, limits: Limits, note: String?, tables: List<Table> = emptyList(), parts: List<String>? = null, label: String = "جزء", extraTruncated: Boolean = false): Extracted {
        val cut = raw.length > limits.maxChars
        val t = if (cut) raw.substring(0, limits.maxChars) else raw
        val notes = listOfNotNull(note, if (cut) "قُطع النص عند ${limits.maxChars} حرفًا من ${raw.length}" else null).joinToString(" — ").ifBlank { null }
        val p = if (parts != null && !cut) parts else chunk(t)
        return Extracted(kind, true, t, p, if (parts != null && !cut) label else "جزء", tables, cut || extraTruncated, notes)
    }

    private fun json(raw: String, l: Limits): Extracted {
        val t = raw.trim()
        val pretty = try { if (t.startsWith("[")) org.json.JSONArray(t).toString(2) else JSONObject(t).toString(2) } catch (e: Exception) { null }
        return text(FileKind.JSON, pretty ?: raw, l, if (pretty == null) "JSON غير صالح: عُرض النص كما هو" else null)
    }

    // ---- CSV ------------------------------------------------------------------------------------
    fun parseCsv(text: String, delim: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>(); val row = mutableListOf<String>(); val cell = StringBuilder(); var q = false; var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                q && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { cell.append('"'); i++ }
                c == '"' -> q = !q
                !q && c == delim -> { row += cell.toString(); cell.setLength(0) }
                !q && (c == '\n' || c == '\r') -> { if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++; row += cell.toString(); cell.setLength(0); if (row.any { it.isNotEmpty() } || row.size > 1) rows += row.toList(); row.clear() }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); rows += row.toList() }
        return rows
    }

    private fun csv(raw: String, l: Limits): Extracted {
        val body = raw.removePrefix("\uFEFF"); val first = body.lineSequence().firstOrNull() ?: ""
        val delim = listOf(',', ';', '\t').maxByOrNull { d -> first.count { it == d } }!!.takeIf { first.contains(it) } ?: ','
        val all = parseCsv(body, delim)
        val tbl = Table("CSV", all.take(l.maxRows).map { it.take(l.maxCols) }, all.size)
        val cut = all.size > l.maxRows || all.any { it.size > l.maxCols }
        val txt = all.joinToString("\n") { it.joinToString("\t") }
        return text(FileKind.CSV, txt, l, if (cut) "الجدول المعروض أول ${l.maxRows} صفًا و${l.maxCols} عمودًا من ${all.size} صفًا" else null, listOf(tbl), extraTruncated = cut)
    }

    // ---- zip / xml helpers ----------------------------------------------------------------------
    private fun readZip(bytes: ByteArray, wanted: (String) -> Boolean, l: Limits): Map<String, ByteArray> {
        val out = HashMap<String, ByteArray>(); var entries = 0; var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (++entries > l.maxZipEntries) throw LimitExceeded("عدد عناصر الأرشيف كبير جدًا")
                if (e.isDirectory || !wanted(e.name)) continue
                val buf = ByteArrayOutputStream(); val tmp = ByteArray(8192); var n: Int
                while (z.read(tmp).also { n = it } > 0) { total += n; if (total > l.maxInflatedBytes) throw LimitExceeded("المحتوى بعد فك الضغط يتجاوز الحد الآمن"); buf.write(tmp, 0, n) }
                out[e.name] = buf.toByteArray()
            }
        }
        return out
    }

    private fun sax(xml: ByteArray, h: DefaultHandler) {
        val f = SAXParserFactory.newInstance()
        listOf("http://apache.org/xml/features/disallow-doctype-decl" to true, "http://xml.org/sax/features/external-general-entities" to false, "http://xml.org/sax/features/external-parameter-entities" to false)
            .forEach { (k, v) -> try { f.setFeature(k, v) } catch (_: Exception) {} }
        f.newSAXParser().parse(InputSource(ByteArrayInputStream(xml)), h)
    }

    // ---- DOCX -----------------------------------------------------------------------------------
    private fun docx(bytes: ByteArray, l: Limits): Extracted {
        val xml = readZip(bytes, { it == "word/document.xml" }, l)["word/document.xml"] ?: return unsupported(FileKind.DOCX, "ليس ملف DOCX صالحًا (لا يوجد word/document.xml)")
        val main = StringBuilder(); val tables = mutableListOf<Table>()
        var inT = false; val tb = StringBuilder(); var tblDepth = 0
        var rows = mutableListOf<MutableList<String>>(); var row: MutableList<String>? = null; val cell = StringBuilder()
        sax(xml, object : DefaultHandler() {
            override fun startElement(u: String?, ln: String?, q: String, a: Attributes?) {
                when (q) { "w:t" -> inT = true; "w:tab" -> (if (tblDepth > 0) cell else main).append('\t'); "w:br" -> (if (tblDepth > 0) cell else main).append(if (tblDepth > 0) " " else "\n")
                    "w:tbl" -> { tblDepth++; if (tblDepth == 1) rows = mutableListOf() }
                    "w:tr" -> if (tblDepth == 1) row = mutableListOf()
                    "w:tc" -> if (tblDepth == 1) cell.setLength(0) }
            }
            override fun characters(ch: CharArray, s: Int, len: Int) { if (inT) (if (tblDepth > 0) cell else main).append(ch, s, len) }
            override fun endElement(u: String?, ln: String?, q: String) {
                when (q) {
                    "w:t" -> inT = false
                    "w:p" -> if (tblDepth > 0) cell.append(' ') else main.append('\n')
                    "w:tc" -> if (tblDepth == 1) row?.add(cell.toString().trim())
                    "w:tr" -> if (tblDepth == 1) row?.let { rows.add(it); main.append(it.joinToString(" | ")).append('\n') }
                    "w:tbl" -> { tblDepth--; if (tblDepth == 0) { tables += Table("جدول ${tables.size + 1}", rows.take(l.maxRows).map { it.take(l.maxCols) }, rows.size) } }
                }
            }
        })
        val t = main.toString().trim()
        return if (t.isEmpty()) Extracted(FileKind.DOCX, true, "", emptyList(), "جزء", tables, false, "المستند لا يحتوي نصًا قابلًا للاستخراج")
        else text(FileKind.DOCX, t, l, "الصور والمخططات داخل المستند لا تُستخرج", tables)
    }

    // ---- XLSX -----------------------------------------------------------------------------------
    private fun colIndex(ref: String): Int { var n = 0; for (c in ref) { if (c in 'A'..'Z') n = n * 26 + (c - 'A' + 1) else break }; return n - 1 }

    private fun xlsx(bytes: ByteArray, l: Limits): Extracted {
        val files = readZip(bytes, { it == "xl/workbook.xml" || it == "xl/sharedStrings.xml" || it == "xl/_rels/workbook.xml.rels" || it.startsWith("xl/worksheets/") }, l)
        val wb = files["xl/workbook.xml"] ?: return unsupported(FileKind.XLSX, "ليس ملف XLSX صالحًا")
        val shared = mutableListOf<String>()
        files["xl/sharedStrings.xml"]?.let { x -> val sb = StringBuilder(); var inT = false; var inSi = false
            sax(x, object : DefaultHandler() {
                override fun startElement(u: String?, ln: String?, q: String, a: Attributes?) { if (q == "si") { inSi = true; sb.setLength(0) } else if (q == "t" && inSi) inT = true }
                override fun characters(ch: CharArray, s: Int, len: Int) { if (inT) sb.append(ch, s, len) }
                override fun endElement(u: String?, ln: String?, q: String) { if (q == "t") inT = false else if (q == "si") { shared += sb.toString(); inSi = false } }
            }) }
        val rels = HashMap<String, String>()
        files["xl/_rels/workbook.xml.rels"]?.let { x -> sax(x, object : DefaultHandler() { override fun startElement(u: String?, ln: String?, q: String, a: Attributes?) { if (q == "Relationship") rels[a!!.getValue("Id")] = a.getValue("Target") } }) }
        val sheets = mutableListOf<Pair<String, String>>()
        sax(wb, object : DefaultHandler() { override fun startElement(u: String?, ln: String?, q: String, a: Attributes?) {
            if (q == "sheet") { val rid = a!!.getValue("r:id"); val tgt = rels[rid] ?: ""; sheets += (a.getValue("name") ?: "Sheet") to (if (tgt.startsWith("/")) tgt.removePrefix("/") else "xl/$tgt") } } })
        val tables = mutableListOf<Table>(); val parts = mutableListOf<String>(); var cutAny = false
        sheets.forEach { (name, path) ->
            val x = files[path] ?: return@forEach
            val rowsOut = mutableListOf<List<String>>(); var cur: MutableList<String>? = null
            var type = ""; var ref = ""; val v = StringBuilder(); var inV = false; var inIs = false; var totalRows = 0
            sax(x, object : DefaultHandler() {
                override fun startElement(u: String?, ln: String?, q: String, a: Attributes?) {
                    when (q) { "row" -> { totalRows++; cur = if (rowsOut.size < l.maxRows) mutableListOf() else null }
                        "c" -> { type = a!!.getValue("t") ?: "n"; ref = a.getValue("r") ?: ""; v.setLength(0) }
                        "v" -> inV = true; "is" -> inIs = true; "t" -> if (inIs) inV = true }
                }
                override fun characters(ch: CharArray, s: Int, len: Int) { if (inV) v.append(ch, s, len) }
                override fun endElement(u: String?, ln: String?, q: String) {
                    when (q) { "v", "t" -> inV = false; "is" -> inIs = false
                        "c" -> cur?.let { r ->
                            val ci = colIndex(ref); if (ci in 0 until l.maxCols) {
                                while (r.size < ci) r += ""
                                r += when (type) { "s" -> shared.getOrNull(v.toString().trim().toIntOrNull() ?: -1) ?: ""; "b" -> if (v.toString().trim() == "1") "TRUE" else "FALSE"; else -> v.toString() }
                            } else if (ci >= l.maxCols) cutAny = true }
                        "row" -> cur?.let { rowsOut += it } }
                }
            })
            if (totalRows > l.maxRows) cutAny = true
            tables += Table(name, rowsOut, totalRows); parts += "== $name ==\n" + rowsOut.joinToString("\n") { it.joinToString("\t") }
        }
        if (tables.isEmpty()) return unsupported(FileKind.XLSX, "لم يُعثر على أوراق قابلة للقراءة")
        return text(FileKind.XLSX, parts.joinToString("\n\n"), l, "القيم المخزنة فقط (الصيغ لا تُحسب)" + if (cutAny) "؛ عُرض أول ${l.maxRows} صفًا و${l.maxCols} عمودًا من كل ورقة" else "", tables, parts, "ورقة", cutAny)
    }
}

/**
 * Best-effort PDF text. Handles classic (non-encrypted) PDFs whose pages use simple fonts and Flate/uncompressed content streams.
 * It does NOT handle encrypted files, object streams (PDF 1.5+ compressed objects), embedded/CID fonts (Arabic documents usually) or scans.
 * It says so instead of returning garbage as if it were a full reading.
 */
object PdfText {
    private fun inflate(b: ByteArray, max: Long): ByteArray {
        val inf = Inflater(); inf.setInput(b); val out = ByteArrayOutputStream(); val buf = ByteArray(8192); var total = 0L
        try { while (!inf.finished()) { val n = inf.inflate(buf); if (n == 0) { if (inf.needsInput() || inf.needsDictionary()) break }; total += n; if (total > max) throw LimitExceeded("محتوى PDF بعد فك الضغط يتجاوز الحد الآمن"); out.write(buf, 0, n) } }
        finally { inf.end() }
        return out.toByteArray()
    }

    private class Obj(val dict: String, val stream: ByteArray?)

    fun extract(bytes: ByteArray, l: Limits): Extracted {
        val s = String(bytes, Charsets.ISO_8859_1)
        if (!s.startsWith("%PDF")) return Extracted(FileKind.PDF, false, "", emptyList(), "صفحة", emptyList(), false, "ليس ملف PDF صالحًا")
        if (Regex("/Encrypt\\b").containsMatchIn(s)) return Extracted(FileKind.PDF, false, "", emptyList(), "صفحة", emptyList(), false, "ملف PDF مشفّر: غير مدعوم")
        val objs = HashMap<Int, Obj>(); val order = mutableListOf<Int>()
        Regex("(\\d+)\\s+(\\d+)\\s+obj\\b").findAll(s).forEach { m ->
            val num = m.groupValues[1].toInt(); val bodyStart = m.range.last + 1; val end = s.indexOf("endobj", bodyStart).let { if (it < 0) s.length else it }
            val body = s.substring(bodyStart, end); val si = body.indexOf("stream")
            if (si >= 0 && body.contains("endstream")) {
                var st = bodyStart + si + 6; if (s.startsWith("\r\n", st)) st += 2 else if (s.startsWith("\n", st) || s.startsWith("\r", st)) st += 1
                val en = s.lastIndexOf("endstream", end).let { if (it < st) st else it }
                objs[num] = Obj(body.substring(0, si), bytes.copyOfRange(st, en))
            } else objs[num] = Obj(body, null)
            order += num
        }
        val pageNums = pagesInOrder(objs, order)
        if (pageNums.isEmpty()) return Extracted(FileKind.PDF, false, "", emptyList(), "صفحة", emptyList(), false,
            if (s.contains("/ObjStm")) "هذا PDF يستخدم أجسامًا مضغوطة (PDF 1.5+): غير مدعوم في هذا المستخرج" else "لم يُعثر على صفحات قابلة للقراءة")
        val pages = mutableListOf<String>(); var unreadable = 0
        pageNums.forEach { pn ->
            val d = objs[pn]!!.dict; val refs = contentRefs(d)
            val sb = StringBuilder()
            refs.forEach { r -> objs[r]?.let { o ->
                val data = o.stream ?: return@let
                val dec = when { o.dict.contains("/FlateDecode") -> try { inflate(data, l.maxInflatedBytes) } catch (e: LimitExceeded) { throw e } catch (e: Exception) { null }
                    o.dict.contains("/Filter") -> null; else -> data }
                if (dec == null) unreadable++ else sb.append(contentText(String(dec, Charsets.ISO_8859_1))).append('\n')
            } }
            pages += sb.toString().trim()
        }
        val joined = pages.mapIndexed { i, t -> "[صفحة ${i + 1}]\n$t" }.joinToString("\n\n")
        val letters = joined.count { it.isLetter() }; val weird = joined.count { it.code < 32 && it != '\n' && it != '\t' || it == '\uFFFD' }
        if (pages.all { it.isBlank() }) return Extracted(FileKind.PDF, false, "", emptyList(), "صفحة", emptyList(), false, "لم يُستخرج أي نص (قد يكون الملف ممسوحًا ضوئيًا أو يستخدم خطوطًا مضمّنة لا يدعمها المستخرج)")
        val warn = buildList {
            add("استخراج تقريبي لملفات PDF البسيطة"); if (unreadable > 0) add("$unreadable جزء(أجزاء) محتوى بترميز غير مدعوم تم تخطيها")
            if (weird > letters / 10 + 5) add("النص المستخرج قد يكون غير مقروء (خطوط مضمّنة)")
        }.joinToString(" — ")
        val cut = joined.length > l.maxChars
        return Extracted(FileKind.PDF, true, if (cut) joined.take(l.maxChars) else joined, if (cut) listOf(joined.take(l.maxChars)) else pages.mapIndexed { i, t -> "[صفحة ${i + 1}]\n$t" }, "صفحة", emptyList(),
            cut || unreadable > 0, warn + if (cut) " — قُطع النص عند ${l.maxChars} حرفًا" else "")
    }

    private fun refs(text: String) = Regex("(\\d+)\\s+\\d+\\s+R").findAll(text).map { it.groupValues[1].toInt() }.toList()
    private fun contentRefs(dict: String): List<Int> {
        val arr = Regex("/Contents\\s*\\[(.*?)]", RegexOption.DOT_MATCHES_ALL).find(dict)
        if (arr != null) return refs(arr.groupValues[1])
        return Regex("/Contents\\s*(\\d+)\\s+\\d+\\s+R").find(dict)?.let { listOf(it.groupValues[1].toInt()) } ?: emptyList()
    }

    private fun pagesInOrder(objs: Map<Int, Obj>, order: List<Int>): List<Int> {
        fun isPage(d: String) = Regex("/Type\\s*/Page(?![a-zA-Z])").containsMatchIn(d)
        val root = order.firstOrNull { Regex("/Type\\s*/Catalog").containsMatchIn(objs[it]!!.dict) }?.let { Regex("/Pages\\s+(\\d+)\\s+\\d+\\s+R").find(objs[it]!!.dict)?.groupValues?.get(1)?.toInt() }
        val out = mutableListOf<Int>(); val seen = HashSet<Int>()
        fun walk(n: Int, depth: Int) {
            if (depth > 20 || !seen.add(n)) return; val d = objs[n]?.dict ?: return
            val kids = Regex("/Kids\\s*\\[(.*?)]", RegexOption.DOT_MATCHES_ALL).find(d)
            if (kids != null) refs(kids.groupValues[1]).forEach { walk(it, depth + 1) } else if (isPage(d)) out += n
        }
        if (root != null) walk(root, 0)
        if (out.isEmpty()) order.filter { isPage(objs[it]!!.dict) }.forEach { out += it }
        return out
    }

    private fun contentText(c: String): String {
        val out = StringBuilder(); var i = 0; var inText = false
        val stack = ArrayList<Any>()   // String (text), Double, or List<Any> (array)
        fun readLiteral(): String {
            val sb = StringBuilder(); var depth = 1; i++
            while (i < c.length && depth > 0) {
                val ch = c[i]
                when {
                    ch == '\\' && i + 1 < c.length -> { i++; val e = c[i]
                        when (e) { 'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000c'); '(' , ')' , '\\' -> sb.append(e)
                            in '0'..'7' -> { var v = e - '0'; var k = 0; while (k < 2 && i + 1 < c.length && c[i + 1] in '0'..'7') { i++; v = v * 8 + (c[i] - '0'); k++ }; sb.append(v.toChar()) }
                            '\n' -> {}; '\r' -> { if (i + 1 < c.length && c[i + 1] == '\n') i++ }
                            else -> sb.append(e) } }
                    ch == '(' -> { depth++; sb.append(ch) }
                    ch == ')' -> { depth--; if (depth > 0) sb.append(ch) }
                    else -> sb.append(ch)
                }
                i++
            }
            i--   // leave i ON the closing ')' so callers' own i++ steps past it
            val raw = sb.toString()
            return if (raw.length >= 2 && raw[0] == '\u00FE' && raw[1] == '\u00FF') String(raw.substring(2).toByteArray(Charsets.ISO_8859_1), Charsets.UTF_16BE) else raw
        }
        fun strings(a: Any): String = when (a) { is String -> a; is List<*> -> a.joinToString("") { x -> when (x) { is String -> x; is Double -> if (x < -200) " " else ""; else -> "" } }; else -> "" }
        while (i < c.length) {
            val ch = c[i]
            when {
                ch == '(' -> stack += readLiteral()
                ch == '[' -> { val arr = ArrayList<Any>(); i++
                    while (i < c.length && c[i] != ']') { when {
                        c[i] == '(' -> arr += readLiteral()
                        c[i] == '-' || c[i] == '.' || c[i].isDigit() -> { val st = i; i++; while (i < c.length && (c[i].isDigit() || c[i] == '.')) i++; arr += (c.substring(st, i).toDoubleOrNull() ?: 0.0); i-- }
                        else -> {} }; i++ }
                    stack.add(arr) }
                ch == '-' || ch == '.' || ch.isDigit() -> { val st = i; i++; while (i < c.length && (c[i].isDigit() || c[i] == '.')) i++; stack += (c.substring(st, i).toDoubleOrNull() ?: 0.0); i-- }
                ch == '/' -> { i++; while (i < c.length && !c[i].isWhitespace() && c[i] !in "/[]()<>") i++; i-- }
                ch == '<' && i + 1 < c.length && c[i + 1] == '<' -> { i++ }
                ch == '<' -> { i = c.indexOf('>', i).let { if (it < 0) c.length else it } }
                ch.isLetter() || ch == '\'' || ch == '"' || ch == '*' -> {
                    val st = i; i++; while (i < c.length && (c[i].isLetter() || c[i] == '*')) i++
                    val op = c.substring(st, i); i--
                    when (op) {
                        "BT" -> inText = true
                        "ET" -> { inText = false; out.append('\n') }
                        "Tj", "'", "\"" -> { if (inText && stack.isNotEmpty()) out.append(strings(stack.last())); if (op != "Tj") out.append('\n') }
                        "TJ" -> if (inText && stack.isNotEmpty()) out.append(strings(stack.last()))
                        "Td", "TD" -> if (inText) { val ty = (stack.getOrNull(stack.size - 1) as? Double) ?: 0.0; if (ty != 0.0) out.append('\n') else out.append(' ') }
                        "T*" -> if (inText) out.append('\n')
                        "Tm" -> if (inText) out.append('\n')
                    }
                    stack.clear()
                }
            }
            i++
        }
        return out.toString().replace(Regex("[ \\t]+\\n"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim()
    }
}

object FileSearch {
    data class Hit(val partIndex: Int, val partLabel: String, val snippet: String)
    /** Case-insensitive literal search over the parts; snippets show ±[ctx] chars. */
    fun find(parts: List<String>, label: String, query: String, ctx: Int = 60, max: Int = 50): List<Hit> {
        if (query.isBlank()) return emptyList(); val out = mutableListOf<Hit>()
        parts.forEachIndexed { pi, p ->
            var from = 0
            while (out.size < max) {
                val at = p.indexOf(query, from, ignoreCase = true); if (at < 0) break
                out += Hit(pi + 1, label, p.substring(maxOf(0, at - ctx), minOf(p.length, at + query.length + ctx)).replace('\n', ' ')); from = at + query.length
            }
        }
        return out
    }
}
