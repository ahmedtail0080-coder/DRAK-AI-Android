import tempfile
import unittest
import zipfile
from pathlib import Path

from tools.prepare_arabic_ebooks import prepare_corpus


class ArabicEbooksPreparationTests(unittest.TestCase):
    def test_extracts_only_plain_text_and_records_cc_by_provenance(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            archive = root / "fixture.zip"
            paragraph = "هذا نص عربي طويل للاختبار يشرح اللغة والعلوم والتاريخ والمعرفة بطريقة مفهومة ومفيدة للقراء والباحثين. " * 3
            with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_DEFLATED) as output:
                for book in range(6):
                    output.writestr(f"books/book-{book}.txt", "".join(paragraph + f" رقم الكتاب {book} ورقم الفقرة {index} ومعلومة فريدة للتأكد من إزالة التكرار.\n\n" for index in range(40)))
                output.writestr("documentation/metadata.tsv", "name\tprivate metadata must not be ingested\n")
                output.writestr("html/book.html", "<html><body>HTML must not be ingested</body></html>")
                output.writestr("books/english-only.txt", ("This English paragraph is deliberately long enough to exceed the minimum paragraph size and should be filtered from an Arabic training corpus.\\n\\n") * 40)

            report = prepare_corpus(archive, root / "prepared", max_text_bytes=150_000, max_books=10)
            corpus = (root / "prepared" / "corpus.txt").read_text(encoding="utf-8")
            manifest = __import__("json").loads((root / "prepared" / "manifest.json").read_text(encoding="utf-8"))
            self.assertIn("هذا نص عربي طويل", corpus)
            self.assertNotIn("private metadata", corpus)
            self.assertNotIn("HTML must not be ingested", corpus)
            self.assertEqual("CC-BY-4.0", manifest["sources"][0]["license"])
            self.assertTrue(manifest["sources"][0]["license_verified"])
            self.assertIn("researchdata.se", manifest["sources"][0]["license_evidence"])
            self.assertLessEqual(report["cleaned_text_bytes"], 150_000)
            self.assertGreaterEqual(report["unique_paragraphs"], 100)
            self.assertEqual(report["cleaned_text_sha256"], __import__("hashlib").sha256(corpus.encode("utf-8")).hexdigest())
            self.assertEqual(report["archive_sha256"], __import__("hashlib").sha256(archive.read_bytes()).hexdigest())
            self.assertGreater(report["paragraphs_rejected_below_arabic_ratio"], 0)
            self.assertEqual("drak-arabic-ebooks-v2-20261227", report["selection_seed"])
            second = prepare_corpus(archive, root / "prepared-again", max_text_bytes=150_000, max_books=10)
            second_corpus = (root / "prepared-again" / "corpus.txt").read_text(encoding="utf-8")
            self.assertEqual(report["cleaned_text_sha256"], second["cleaned_text_sha256"])
            self.assertEqual(corpus, second_corpus)

    def test_rejects_archive_without_plain_text_members(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            archive = root / "no-text.zip"
            with zipfile.ZipFile(archive, "w") as output:
                output.writestr("metadata.tsv", "name\tvalue\n")
            with self.assertRaisesRegex(ValueError, "no .txt"):
                prepare_corpus(archive, root / "prepared", max_text_bytes=150_000)


if __name__ == "__main__":
    unittest.main()
