from __future__ import annotations

import unittest

from dataset_split import assign_split, leakage, split_rows


def row(i: int, speaker: str, group: str, eligible: bool = True) -> dict:
    return {
        "file": f"f{i}.wav", "sha256": f"{i:064x}", "speaker_id": speaker,
        "group_id": group, "training_eligible": eligible,
    }


class SplitTests(unittest.TestCase):
    def test_assignment_is_deterministic_and_covers_all_splits(self) -> None:
        names = {assign_split(f"spk-{i}") for i in range(200)}
        self.assertEqual(names, {"train", "val", "test"})
        self.assertEqual(assign_split("spk-7"), assign_split("spk-7"))

    def test_roughly_80_10_10_on_many_speakers(self) -> None:
        counts = {"train": 0, "val": 0, "test": 0}
        for i in range(2000):
            counts[assign_split(f"speaker-{i}")] += 1
        self.assertAlmostEqual(counts["train"] / 2000, 0.8, delta=0.04)
        self.assertAlmostEqual(counts["val"] / 2000, 0.1, delta=0.03)
        self.assertAlmostEqual(counts["test"] / 2000, 0.1, delta=0.03)

    def test_speakers_never_span_splits(self) -> None:
        rows = [row(i, f"spk-{i % 40}", f"g{i}") for i in range(400)]
        splits = split_rows(rows, by="speaker")
        self.assertEqual(leakage(splits).get("speaker_id", {}), {})
        self.assertEqual(sum(len(v) for v in splits.values()), 400)

    def test_same_sentence_never_spans_splits_when_split_by_text(self) -> None:
        rows = [row(i, f"spk-{i}", f"sentence-{i % 50}") for i in range(300)]
        splits = split_rows(rows, by="text")
        self.assertEqual(leakage(splits).get("group_id", {}), {})

    def test_ineligible_rows_never_enter_a_split(self) -> None:
        rows = [row(1, "spk-a", "g1", eligible=False), row(2, "spk-b", "g2", eligible=True)]
        splits = split_rows(rows, by="speaker")
        placed = [r["file"] for items in splits.values() for r in items]
        self.assertEqual(placed, ["f2.wav"])

    def test_leakage_detector_catches_a_shared_speaker(self) -> None:
        splits = {"train": [row(1, "spk-x", "g1")], "val": [row(2, "spk-x", "g2")], "test": []}
        self.assertIn("speaker_id", leakage(splits))

    def test_leakage_detector_catches_a_duplicate_audio_hash(self) -> None:
        same = row(1, "spk-a", "g1")
        splits = {"train": [same], "val": [dict(same, speaker_id="spk-b", group_id="g9")], "test": []}
        self.assertIn("sha256", leakage(splits))

    def test_unknown_split_key_is_rejected(self) -> None:
        with self.assertRaises(ValueError):
            split_rows([], by="file")


if __name__ == "__main__":
    unittest.main()
