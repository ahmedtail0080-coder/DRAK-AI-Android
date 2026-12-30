import unittest

from generate_frontend_stages_golden import b64, encode_runs


class FrontendStageGoldenTests(unittest.TestCase):
    def test_base64_is_urlsafe_and_padding_free(self):
        value = b64("النهارده؟")
        self.assertNotIn("=", value)
        self.assertNotIn("+", value)
        self.assertNotIn("/", value)

    def test_runs_encode_kind_text_and_order(self):
        expected = ",".join((
            "~".join(("ar", b64("الكتاب"), "-", "-")),
            "~".join(("en", b64("OpenAI"), "-", "-")),
        ))
        self.assertEqual(expected, encode_runs((
            ("ar", "الكتاب", None),
            ("en", "OpenAI", None),
        )))

    def test_article_metadata_is_preserved(self):
        expected = "~".join(("en", b64("meeting"), b64("و"), b64("ال")))
        self.assertEqual(expected, encode_runs((("en", "meeting", ("و", "ال")),)))


if __name__ == "__main__":
    unittest.main()
