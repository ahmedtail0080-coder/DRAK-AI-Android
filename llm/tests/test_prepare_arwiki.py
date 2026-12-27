import bz2, json, os, sys, tempfile, unittest
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "tools"))
import prepare_arwiki as pa
from xml.sax.saxutils import escape

PROSE = "القاهرة هي عاصمة جمهورية مصر العربية وأكبر مدنها، وتقع على ضفاف نهر النيل في شمال البلاد."
WIKI = ("{{صندوق معلومات|اسم=س}}\n'''القاهرة''' [[مدينة|مدينة كبيرة]] " + PROSE + "<ref>مرجع</ref>\n"
        "== تاريخ ==\n* عنصر قصير\n{| class=\"wikitable\"\n| خلية\n|}\n[[تصنيف:مدن]]\n"
        "English only line that is long enough to pass the length filter but is not arabic at all here.\n" + PROSE + "\n")
XML = """<mediawiki xmlns="http://www.mediawiki.org/xml/export-0.11/">
<page><title>القاهرة</title><ns>0</ns><revision><text>%s</text></revision></page>
<page><title>تحويل</title><ns>0</ns><redirect title="x"/><revision><text>#تحويل [[القاهرة]]</text></revision></page>
<page><title>نقاش:س</title><ns>1</ns><revision><text>%s</text></revision></page>
</mediawiki>""" % (escape(WIKI), PROSE)


class Prep(unittest.TestCase):
    def test_clean_wikitext_keeps_only_arabic_prose(self):
        paras = pa.clean_wikitext(WIKI)
        self.assertEqual(len(paras), 2)  # first paragraph (links/templates/ref stripped) + PROSE
        self.assertTrue(paras[0].endswith("شمال البلاد."))
        self.assertNotIn("القاهرة مدينة كبيرة مدينة", paras[0])
        for p in paras:
            for bad in "{}[]|<>=":
                self.assertNotIn(bad, p)

    def test_build_from_local_dump_records_provenance_and_dedupes(self):
        d = tempfile.mkdtemp()
        src = os.path.join(d, "x.xml.bz2")
        with open(src, "wb") as f:
            f.write(bz2.compress(XML.encode("utf-8")))
        prov = pa.build("file://" + src, os.path.join(d, "out"), 10**6, retrieved_at="2026-01-01T00:00:00Z")
        self.assertEqual(prov["pages_seen"], 3)
        self.assertEqual(prov["pages_skipped"]["redirect"], 1)
        self.assertEqual(prov["pages_skipped"]["non_article"], 1)
        self.assertEqual(prov["paragraphs_unique"], 2)
        self.assertEqual(prov["license"], "CC-BY-SA-4.0")
        self.assertFalse(prov["model_generated_text_included"])
        self.assertEqual(len(prov["cleaned_text_sha256"]), 64)
        man = json.load(open(os.path.join(d, "out", "manifest.json"), encoding="utf-8"))
        from drakllm import data
        self.assertIsNone(data.check_source(man[0]))

    def test_multiple_parts_share_budget_and_dedupe_across_parts(self):
        d = tempfile.mkdtemp()
        srcs = []
        for i in range(2):
            src = os.path.join(d, "p%d.xml.bz2" % i)
            with open(src, "wb") as f:
                f.write(bz2.compress(XML.encode("utf-8")))
            srcs.append("file://" + src)
        prov = pa.build(srcs, os.path.join(d, "out"), 10**6)
        self.assertEqual(len(prov["parts"]), 2)
        self.assertEqual(prov["paragraphs_unique"], 2)           # identical second part adds nothing new
        self.assertEqual(prov["paragraph_duplicates_removed"], 2)
        self.assertEqual(prov["compressed_bytes_consumed"], sum(x["compressed_bytes_consumed"] for x in prov["parts"]))


if __name__ == "__main__":
    unittest.main()
