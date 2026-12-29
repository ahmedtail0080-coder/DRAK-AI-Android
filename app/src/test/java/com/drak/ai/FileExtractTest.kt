package com.drak.ai

import com.drak.ai.files.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FileExtractTest {
    private fun zip(vararg e: Pair<String, String>): ByteArray {
        val b = ByteArrayOutputStream(); ZipOutputStream(b).use { z -> e.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() } }; return b.toByteArray()
    }

    @Test fun kinds() {
        assertEquals(FileKind.PDF, FileExtract.kindOf("a.PDF", null)); assertEquals(FileKind.CSV, FileExtract.kindOf("x.csv", null))
        assertEquals(FileKind.IMAGE, FileExtract.kindOf("p.jpg", null)); assertEquals(FileKind.UNSUPPORTED, FileExtract.kindOf("a.exe", null))
    }

    @Test fun textAndTruncationIsDeclared() {
        val r = FileExtract.extract("a.txt", null, "x".repeat(500).toByteArray(), Limits(maxChars = 100))
        assertTrue(r.supported); assertEquals(100, r.text.length); assertTrue(r.truncated); assertNotNull(r.note)
    }

    @Test fun jsonValidAndInvalid() {
        assertTrue(FileExtract.extract("a.json", null, """{"a":1}""".toByteArray()).text.contains("\"a\""))
        val bad = FileExtract.extract("a.json", null, "{oops".toByteArray()); assertTrue(bad.supported); assertTrue(bad.note!!.contains("غير صالح"))
    }

    @Test fun csvQuotesDelimitersAndRowLimit() {
        val csv = "اسم;قيمة\n\"a;b\";\"he said \"\"hi\"\"\"\nc;3\n"
        val r = FileExtract.extract("a.csv", null, csv.toByteArray())
        val t = r.tables[0].rows; assertEquals(listOf("اسم", "قيمة"), t[0]); assertEquals("a;b", t[1][0]); assertEquals("he said \"hi\"", t[1][1]); assertEquals(3, t.size)
        val big = (1..50).joinToString("\n") { "$it,x" }
        val r2 = FileExtract.extract("b.csv", null, big.toByteArray(), Limits(maxRows = 10))
        assertEquals(10, r2.tables[0].rows.size); assertEquals(50, r2.tables[0].totalRows); assertTrue(r2.truncated)
    }

    @Test fun docxTextAndTable() {
        val xml = """<w:document xmlns:w="x"><w:body><w:p><w:r><w:t>مرحبا</w:t></w:r></w:p><w:p><w:r><w:t>Hello</w:t></w:r></w:p>
            <w:tbl><w:tr><w:tc><w:p><w:r><w:t>A</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B</w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:body></w:document>"""
        val r = FileExtract.extract("a.docx", null, zip("word/document.xml" to xml))
        assertTrue(r.supported); assertTrue(r.text.contains("مرحبا")); assertTrue(r.text.contains("Hello")); assertEquals(listOf("A", "B"), r.tables[0].rows[0])
    }

    @Test fun docxMissingPartAndNotAZip() {
        assertFalse(FileExtract.extract("a.docx", null, zip("other.xml" to "<a/>")).supported)
        assertFalse(FileExtract.extract("a.docx", null, "not a zip".toByteArray()).supported)
    }

    @Test fun xxeIsNotResolved() {
        val xml = """<?xml version="1.0"?><!DOCTYPE d [<!ENTITY x SYSTEM "file:///etc/passwd">]><w:document xmlns:w="x"><w:p><w:t>&x;</w:t></w:p></w:document>"""
        val r = FileExtract.extract("a.docx", null, zip("word/document.xml" to xml))
        assertFalse(r.text.contains("root:"))
    }

    @Test fun zipBombIsRejected() {
        val huge = "A".repeat(3 * 1024 * 1024)
        val r = FileExtract.extract("a.docx", null, zip("word/document.xml" to huge), Limits(maxInflatedBytes = 1024 * 1024))
        assertFalse(r.supported); assertTrue(r.note!!.contains("الحد"))
    }

    @Test fun xlsxSharedStringsNumbersAndLimits() {
        val wb = """<workbook><sheets><sheet name="الورقة1" sheetId="1" r:id="rId1"/></sheets></workbook>"""
        val rels = """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>"""
        val ss = """<sst><si><t>اسم</t></si><si><t>x</t></si></sst>"""
        val sheet = """<worksheet><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1"><v>42</v></c></row><row r="2"><c r="A2" t="s"><v>1</v></c><c r="B2" t="b"><v>1</v></c></row></sheetData></worksheet>"""
        val r = FileExtract.extract("a.xlsx", null, zip("xl/workbook.xml" to wb, "xl/_rels/workbook.xml.rels" to rels, "xl/sharedStrings.xml" to ss, "xl/worksheets/sheet1.xml" to sheet))
        assertTrue(r.supported); val rows = r.tables[0].rows
        assertEquals(listOf("اسم", "", "42"), rows[0]); assertEquals(listOf("x", "TRUE"), rows[1]); assertEquals("الورقة1", r.tables[0].name)
        assertTrue(r.note!!.contains("الصيغ"))
    }

    private fun pdf(content: String, compress: Boolean): ByteArray {
        val raw = content.toByteArray(Charsets.ISO_8859_1)
        val data = if (compress) ByteArrayOutputStream().also { b -> DeflaterOutputStream(b, Deflater()).use { it.write(raw) } }.toByteArray() else raw
        val head = if (compress) "/Filter /FlateDecode /Length ${data.size}" else "/Length ${data.size}"
        val b = ByteArrayOutputStream()
        fun w(s: String) = b.write(s.toByteArray(Charsets.ISO_8859_1))
        w("%PDF-1.4\n1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n")
        w("3 0 obj\n<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>\nendobj\n4 0 obj\n<< $head >>\nstream\n"); b.write(data); w("\nendstream\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF")
        return b.toByteArray()
    }


    private fun pdfWithArabicToUnicode(useTjArray: Boolean = false, inheritResources: Boolean = false): ByteArray {
        val cmapText = """
            /CIDInit /ProcSet findresource begin
            12 dict begin
            begincmap
            /CMapName /DRAK-Test-UCS def
            /CMapType 2 def
            1 begincodespacerange
            <0000> <FFFF>
            endcodespacerange
            4 beginbfchar
            <0001> <0633>
            <0002> <0644>
            <0003> <0627>
            <0004> <0645>
            endbfchar
            2 beginbfrange
            <0005> <0006> <0627>
            <0007> <0008> [<062A> <062B>]
            endbfrange
            endcmap
            CMapName currentdict /CMap defineresource pop
            end
            end
        """.trimIndent().toByteArray(Charsets.ISO_8859_1)
        val cmapCompressed = ByteArrayOutputStream().also { b ->
            DeflaterOutputStream(b, Deflater()).use { it.write(cmapText) }
        }.toByteArray()
        val contentText = if (useTjArray) {
            "BT /F1 12 Tf [<0001> -250 <0002>] TJ ET"
        } else {
            "BT /F1 12 Tf <00010002000300040005000600070008> Tj ET"
        }
        val content = contentText.toByteArray(Charsets.ISO_8859_1)
        val out = ByteArrayOutputStream()
        fun w(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        fun streamObj(id: Int, dictionary: String, data: ByteArray) {
            w(id.toString() + " 0 obj\n<< " + dictionary + " /Length " + data.size + " >>\nstream\n")
            out.write(data)
            w("\nendstream\nendobj\n")
        }
        w("%PDF-1.4\n")
        w("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        val parentResources = if (inheritResources) "/Resources 8 0 R " else ""
        val pageResources = if (inheritResources) "" else "/Resources 8 0 R "
        w("2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 $parentResources>>\nendobj\n")
        w("3 0 obj\n<< /Type /Page /Parent 2 0 R $pageResources/Contents 4 0 R >>\nendobj\n")
        streamObj(4, "", content)
        w("5 0 obj\n<< /Type /Font /Subtype /Type0 /Encoding /Identity-H /ToUnicode 6 0 R >>\nendobj\n")
        streamObj(6, "/Filter /FlateDecode", cmapCompressed)
        w("8 0 obj\n<< /Font << /F1 5 0 R >> >>\nendobj\n")
        w("trailer\n<< /Root 1 0 R >>\n%%EOF")
        return out.toByteArray()
    }



    @Test fun pdfType0ArabicToUnicodeWorksWithInheritedResourcesAndTJ() {
        val result = FileExtract.extract(
            "arabic-tj.pdf",
            "application/pdf",
            pdfWithArabicToUnicode(useTjArray = true, inheritResources = true)
        )
        assertTrue("supported=${result.supported}; note=${result.note}; text=${result.text}", result.supported)
        assertTrue(result.text, result.text.contains("س ل"))
        assertFalse(result.text, result.text.contains("\\uFFFD"))
    }

    @Test fun pdfType0ArabicToUnicodeCMapBfcharAndBfrange() {
        val result = FileExtract.extract("arabic.pdf", "application/pdf", pdfWithArabicToUnicode())
        assertTrue("supported=${result.supported}; note=${result.note}; text=${result.text}", result.supported)
        assertTrue(result.text, result.text.contains("سلامابتث"))
        assertFalse(result.text, result.text.contains("\uFFFD"))
    }

    @Test fun pdfSimpleBothEncodings() {
        for (c in listOf(false, true)) {
            val r = FileExtract.extract("a.pdf", null, pdf("BT /F1 12 Tf 72 700 Td (Hello \\(PDF\\)) Tj 0 -14 Td [(Wor)-20(ld)] TJ ET", c))
            assertTrue("compress=$c ${r.note}", r.supported); assertTrue(r.text, r.text.contains("Hello (PDF)")); assertTrue(r.text.contains("World")); assertTrue(r.text.contains("[صفحة 1]"))
            assertNotNull("approximate extraction must be disclosed", r.note)
        }
    }

    @Test fun pdfEncryptedGarbageAndEmptyAreHonest() {
        assertFalse(FileExtract.extract("a.pdf", null, "%PDF-1.4\n/Encrypt 5 0 R".toByteArray()).supported)
        assertFalse(FileExtract.extract("a.pdf", null, "nope".toByteArray()).supported)
        val none = FileExtract.extract("a.pdf", null, pdf("q Q", false)); assertFalse(none.supported); assertTrue(none.note!!.contains("لم يُستخرج"))
    }

    @Test fun oversizeAndUnsupported() {
        assertFalse(FileExtract.extract("a.txt", null, ByteArray(2000), Limits(maxBytes = 1000)).supported)
        assertFalse(FileExtract.extract("a.exe", null, ByteArray(5)).supported)
        assertFalse(FileExtract.extract("a.png", null, ByteArray(5)).supported)
    }

    @Test fun searchGivesPartAndSnippet() {
        val h = FileSearch.find(listOf("one two", "three Four five"), "صفحة", "four", ctx = 5)
        assertEquals(1, h.size); assertEquals(2, h[0].partIndex); assertTrue(h[0].snippet.contains("Four"))
        assertTrue(FileSearch.find(listOf("a"), "x", "").isEmpty())
    }
}
