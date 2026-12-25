import unittest

from drakllm.data import check_source, prepare


class TrainingDataPolicyTests(unittest.TestCase):
    def setUp(self):
        self.fixture = {
            "id": "fixture-synthetic",
            "license": "project-owned synthetic test fixture",
            "origin": "synthetic_fixture",
            "rights_training": True,
            "kind": "synthetic_fixture",
        }

    def test_synthetic_fixture_is_rejected_by_production_default(self):
        self.assertIsNotNone(check_source(self.fixture))

    def test_synthetic_fixture_is_allowed_only_in_explicit_fixture_mode(self):
        self.assertIsNone(check_source(self.fixture, allow_synthetic_fixtures=True))

    def test_fixture_mode_does_not_allow_model_generated_corpus(self):
        source = dict(self.fixture, id="assistant-generated", origin="model_generated", kind="text")
        self.assertIsNotNone(check_source(source, allow_synthetic_fixtures=True))

    def test_fixture_mode_does_not_allow_private_device_data(self):
        source = dict(self.fixture, id="phone-export", kind="device_file")
        self.assertEqual(
            "private user data needs explicit owner approval",
            check_source(source, allow_synthetic_fixtures=True),
        )

    def test_missing_license_and_training_rights_are_rejected(self):
        self.assertEqual("license missing or unknown", check_source(dict(self.fixture, license="")))
        self.assertEqual("no training rights", check_source(dict(self.fixture, rights_training=False)))

    def test_prepare_reports_fixture_provenance_without_calling_it_human(self):
        docs = ["symbol sequence one", "symbol sequence two", "symbol sequence three"]
        splits, report = prepare(
            [self.fixture],
            lambda _source: docs,
            val=0.2,
            test=0.2,
            allow_synthetic_fixtures=True,
        )
        self.assertEqual({}, report["rejected"])
        self.assertIn("fixture-synthetic", report["sources"])
        self.assertEqual(len(docs), sum(report["counts"].values()))
        self.assertNotIn("origin", report["sources"]["fixture-synthetic"])


if __name__ == "__main__":
    unittest.main()
