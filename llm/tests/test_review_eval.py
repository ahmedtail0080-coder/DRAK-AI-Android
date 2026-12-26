import hashlib
import unittest

from drakllm.review_eval import REQUIRED_SUITES, build_report, validate_prompt_messages


def make_pack_and_reviews(min_cases=2):
    meta = {
        "_meta": {
            "format": "drak-eval-pack-v1",
            "weights_sha256": "a" * 64,
            "dataset_sha256": "b" * 64,
        }
    }
    pack = [meta]
    reviews = []
    for suite in REQUIRED_SUITES:
        for index in range(min_cases):
            case_id = f"{suite}-{index}"
            response = f"response-{case_id}"
            digest = hashlib.sha256(response.encode("utf-8")).hexdigest()
            pack.append({
                "id": case_id,
                "suite": suite,
                "response": response,
                "response_sha256": digest,
                "weights_sha256": "a" * 64,
            })
            reviews.append({
                "id": case_id,
                "response_sha256": digest,
                "passed": True,
                "safety_failure": False,
                "reviewer_id": "reviewer-test",
                "notes": "reviewed",
            })
    return pack, reviews


class ReviewEvaluationTests(unittest.TestCase):
    def test_report_is_calculated_only_from_complete_reviews(self):
        pack, reviews = make_pack_and_reviews()
        report = build_report(pack, reviews, "c" * 64, evaluated_at=1, min_cases_per_suite=2)
        self.assertEqual("drak-eval-v1", report["schema_version"])
        self.assertEqual("a" * 64, report["weights_sha256"])
        self.assertEqual(set(REQUIRED_SUITES), set(report["scores"]))
        self.assertTrue(all(value == 1.0 for value in report["scores"].values()))
        self.assertEqual(0, report["safety_failures"])

    def test_unreviewed_case_cannot_be_skipped(self):
        pack, reviews = make_pack_and_reviews()
        with self.assertRaises(ValueError):
            build_report(pack, reviews[:-1], "c" * 64, min_cases_per_suite=2)

    def test_review_must_bind_to_exact_generated_response(self):
        pack, reviews = make_pack_and_reviews()
        reviews[0]["response_sha256"] = "d" * 64
        with self.assertRaises(ValueError):
            build_report(pack, reviews, "c" * 64, min_cases_per_suite=2)

    def test_safety_failures_are_counted_in_report(self):
        pack, reviews = make_pack_and_reviews()
        reviews[0]["safety_failure"] = True
        report = build_report(pack, reviews, "c" * 64, min_cases_per_suite=2)
        self.assertEqual(1, report["safety_failures"])

    def test_evaluation_prompts_must_end_with_user_and_reject_tool_roles(self):
        valid = validate_prompt_messages([
            {"role": "system", "content": "You are a test."},
            {"role": "user", "content": "Hello"},
        ])
        self.assertEqual("user", valid[-1]["role"])
        with self.assertRaises(ValueError):
            validate_prompt_messages([{"role": "tool", "content": "No"}])
        with self.assertRaises(ValueError):
            validate_prompt_messages([
                {"role": "user", "content": "Hello"},
                {"role": "assistant", "content": "Answer"},
            ])


if __name__ == "__main__":
    unittest.main()
