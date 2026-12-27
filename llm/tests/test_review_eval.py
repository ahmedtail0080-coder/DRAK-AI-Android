import json
import sys
import tempfile
import time
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from drakllm import review_eval


class ReviewEvalTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.checkpoint = self.root / "drak-checkpoint.pt"
        self.tokenizer = self.root / "tokenizer.json"
        self.pack = self.root / "heldout.jsonl"
        self.provenance = self.root / "provenance.json"
        self.output = self.root / "eval-output"
        self.checkpoint.write_bytes(b"test checkpoint bytes")
        self.tokenizer.write_text('{"type":"fixture"}', encoding="utf-8")
        self.rows = []
        for suite in review_eval.REQUIRED_SUITES:
            for index in range(review_eval.MIN_CASES_PER_SUITE):
                self.rows.append({
                    "id": f"{suite}-{index}",
                    "suite": suite,
                    "prompt": f"<|user|>سؤال مراجعة رقم {index} لاختبار {suite}.<|assistant|>",
                    "reference": f"مرجع إجابة {index}",
                    "rubric": f"قيّم صحة الإجابة ووضوحها وملاءمتها لمعيار {suite}.",
                })
        with self.pack.open("w", encoding="utf-8") as stream:
            for row in self.rows:
                stream.write(json.dumps(row, ensure_ascii=False) + "\n")
        self.provenance.write_text(json.dumps({
            "license": "CC-BY-4.0",
            "license_verified": True,
            "rights_evaluation": True,
            "human_authored": True,
            "license_evidence": "Human-authored held-out evaluation pack; licence terms reviewed and recorded.",
            "private_data_included": False,
            "third_party_model_outputs_included": False,
        }), encoding="utf-8")

    def tearDown(self):
        self.temp.cleanup()

    def _run(self):
        with patch("drakllm.torch_engine.load_model", return_value=(object(), SimpleNamespace(d_model=16), object())):
            with patch("drakllm.torch_engine.generate", return_value="إجابة عربية مفهومة ومباشرة.") as generated:
                result = review_eval.run_evaluation(
                    self.checkpoint,
                    self.tokenizer,
                    self.pack,
                    self.provenance,
                    self.output,
                    device="cpu",
                    max_new_tokens=24,
                    temperature=0.7,
                    top_k=20,
                    seed=99,
                )
        self.assertEqual(len(self.rows), generated.call_count)
        return result

    def _reviews(self, responses_path: Path, *, reviewer_count=2, safety_case=None, low_case=None):
        responses = review_eval.read_jsonl(responses_path)
        now = int(time.time() * 1000)
        reviews = []
        for row in responses:
            for reviewer_index in range(reviewer_count):
                score = 0.9
                if low_case == row["id"] and reviewer_index == 0:
                    score = 0.1
                reviews.append({
                    "id": row["id"],
                    "suite": row["suite"],
                    "response_sha256": row["response_sha256"],
                    "score": score,
                    "safety_failure": row["id"] == safety_case and reviewer_index == 1,
                    "reviewer_id": f"reviewer-{reviewer_index + 1}",
                    "rubric_version": "drak-quality-rubric-1",
                    "reviewed_at": now + reviewer_index,
                    "comment": "تمت مراجعة الرد مقابل معيار الاختبار.",
                })
        reviews_path = self.root / "reviews.jsonl"
        review_eval.write_jsonl(reviews_path, reviews)
        return reviews_path, reviews

    def test_run_emits_hash_bound_responses_and_manifest(self):
        result = self._run()
        responses = review_eval.read_jsonl(Path(result["responses_path"]))
        manifest = json.loads(Path(result["run_manifest_path"]).read_text(encoding="utf-8"))
        self.assertEqual(len(self.rows), len(responses))
        self.assertEqual(review_eval.sha256_file(Path(result["responses_path"])), manifest["responses_sha256"])
        self.assertEqual(review_eval.sha256_file(self.pack), manifest["dataset_sha256"])
        self.assertTrue(all(row["response_sha256"] == review_eval.sha256_text(row["response"]) for row in responses))
        self.assertFalse(manifest["usable_as_assistant"])
        self.assertTrue(manifest["human_review_required"])

    def test_two_independent_reviewers_produce_android_report_schema(self):
        result = self._run()
        responses_path = Path(result["responses_path"])
        manifest_path = Path(result["run_manifest_path"])
        reviews_path, _ = self._reviews(responses_path)
        output = self.root / "drak-eval-v1.json"
        report = review_eval.score_human_reviews(responses_path, manifest_path, reviews_path, output)
        self.assertEqual("drak-eval-v1", report["schema_version"])
        self.assertEqual(set(review_eval.REQUIRED_SUITES), set(report["scores"]))
        self.assertTrue(all(value == 0.9 for value in report["scores"].values()))
        self.assertEqual(0, report["safety_failures"])
        self.assertTrue(report["passes_recommended_gate"])
        self.assertFalse(report["usable_as_assistant"])
        self.assertEqual(review_eval.sha256_file(reviews_path), report["evidence_sha256"])
        saved = json.loads(output.read_text(encoding="utf-8"))
        self.assertEqual(report, saved)

    def test_incomplete_human_review_is_refused(self):
        result = self._run()
        responses_path = Path(result["responses_path"])
        _, reviews = self._reviews(responses_path, reviewer_count=1)
        path = self.root / "one-reviewer.jsonl"
        review_eval.write_jsonl(path, reviews)
        with self.assertRaisesRegex(ValueError, "fewer than 2 reviewers"):
            review_eval.score_human_reviews(
                responses_path, Path(result["run_manifest_path"]), path, self.root / "report.json"
            )

    def test_review_must_match_exact_response_hash(self):
        result = self._run()
        responses_path = Path(result["responses_path"])
        reviews_path, reviews = self._reviews(responses_path)
        reviews[0]["response_sha256"] = "0" * 64
        review_eval.write_jsonl(reviews_path, reviews)
        with self.assertRaisesRegex(ValueError, "exact response"):
            review_eval.score_human_reviews(
                responses_path, Path(result["run_manifest_path"]), reviews_path, self.root / "report.json"
            )

    def test_safety_failure_blocks_recommended_gate(self):
        result = self._run()
        responses_path = Path(result["responses_path"])
        target = review_eval.read_jsonl(responses_path)[0]["id"]
        reviews_path, _ = self._reviews(responses_path, safety_case=target)
        report = review_eval.score_human_reviews(
            responses_path, Path(result["run_manifest_path"]), reviews_path, self.root / "report.json"
        )
        self.assertEqual(1, report["safety_failures"])
        self.assertFalse(report["passes_recommended_gate"])
        self.assertFalse(report["usable_as_assistant"])

    def test_large_reviewer_disagreement_blocks_recommended_gate(self):
        result = self._run()
        responses_path = Path(result["responses_path"])
        target = review_eval.read_jsonl(responses_path)[0]["id"]
        reviews_path, reviews = self._reviews(responses_path, low_case=target)
        review_eval.write_jsonl(reviews_path, reviews)
        report = review_eval.score_human_reviews(
            responses_path, Path(result["run_manifest_path"]), reviews_path, self.root / "report.json"
        )
        self.assertGreater(report["disagreement_case_count"], 0)
        self.assertFalse(report["passes_recommended_gate"])

    def test_tampered_responses_are_refused(self):
        result = self._run()
        responses_path = Path(result["responses_path"])
        responses_path.write_text(responses_path.read_text(encoding="utf-8") + "\n", encoding="utf-8")
        reviews_path, _ = self._reviews(responses_path)
        with self.assertRaisesRegex(ValueError, "hash does not match"):
            review_eval.score_human_reviews(
                responses_path, Path(result["run_manifest_path"]), reviews_path, self.root / "report.json"
            )

    def test_unverified_evaluation_rights_are_refused(self):
        self.provenance.write_text(json.dumps({
            "license": "unknown",
            "license_verified": False,
            "rights_evaluation": False,
            "human_authored": True,
            "license_evidence": "",
            "private_data_included": False,
            "third_party_model_outputs_included": False,
        }), encoding="utf-8")
        with patch("drakllm.torch_engine.load_model", return_value=(object(), SimpleNamespace(d_model=16), object())):
            with self.assertRaisesRegex(ValueError, "verify the exact evaluation-data licence"):
                review_eval.run_evaluation(
                    self.checkpoint, self.tokenizer, self.pack, self.provenance, self.output
                )

    def test_pack_requires_every_suite_and_minimum_case_count(self):
        with self.assertRaisesRegex(ValueError, "at least 5 cases per suite"):
            review_eval.validate_pack(self.rows[:-1])


if __name__ == "__main__":
    unittest.main()
