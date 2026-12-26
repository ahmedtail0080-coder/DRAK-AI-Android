import json
import tempfile
import unittest
from dataclasses import asdict
from pathlib import Path

try:
    import torch
except ImportError:
    torch = None

from drakllm.tokenizer import BPE
from drakllm import torch_engine


@unittest.skipIf(torch is None, "PyTorch CPU backend is not installed in this test job")
class AssistantOnlySFTTests(unittest.TestCase):
    def _make_sources(self, root: Path):
        rows = []
        for index in range(140):
            rows.append({
                "messages": [
                    {"role": "user", "content": f"سؤال عربي رقم {index} عن اللغة والمعرفة وكيف أتعلم بطريقة صحيحة."},
                    {"role": "assistant", "content": f"إجابة عربية رقم {index} تشرح الفكرة بخطوات واضحة ومثال مناسب."},
                    {"role": "user", "content": f"هل يمكن توضيح المثال رقم {index} بمزيد من التفاصيل؟"},
                    {"role": "assistant", "content": f"بالطبع، المثال رقم {index} يوضح ذلك بصورة مبسطة ومفهومة."},
                ]
            })
        source = root / "dialogue.jsonl"
        with source.open("w", encoding="utf-8") as stream:
            for row in rows:
                stream.write(json.dumps(row, ensure_ascii=False) + "\n")
        manifest = root / "manifest.json"
        manifest.write_text(json.dumps({
            "sources": [{
                "id": "aeconvs-fixture",
                "path": "dialogue.jsonl",
                "license": "CC-BY-4.0",
                "license_verified": True,
                "license_evidence": "Test fixture asserting the source-manifest licence gate; not a claim about production data.",
                "rights_training": True,
                "origin": "human",
                "kind": "chat_jsonl",
            }]
        }, ensure_ascii=False), encoding="utf-8")
        return source, manifest, rows

    def _base(self, root: Path, rows):
        tokenizer_path = root / "tokenizer.json"
        texts = [
            message["content"]
            for row in rows[:100]
            for message in row["messages"]
        ]
        tokenizer = BPE.train(texts, 300)
        tokenizer.save(str(tokenizer_path))
        cfg = torch_engine.TorchConfig(
            vocab_size=tokenizer.vocab_size,
            d_model=16,
            n_layers=1,
            n_heads=2,
            d_ff=32,
            context=8,
        )
        model = torch_engine.build_model(cfg, seed=17)
        checkpoint_path = root / "base.pt"
        torch.save({
            "format": "drak-llm-pytorch",
            "version": 1,
            "config": asdict(cfg),
            "model_state": model.state_dict(),
            "weights_origin": "random-init",
            "pretrained_weights_used": False,
            "third_party_model_outputs_used": False,
            "training_seed": 17,
            "step": 100,
        }, checkpoint_path)
        import hashlib
        base_card = {
            "checkpoint_sha256": hashlib.sha256(checkpoint_path.read_bytes()).hexdigest(),
            "tokenizer_sha256": hashlib.sha256(tokenizer_path.read_bytes()).hexdigest(),
            "weights_origin": "random-init",
            "pretrained_weights_used": False,
            "usable_as_assistant": False,
        }
        (root / "model-card.json").write_text(json.dumps(base_card), encoding="utf-8")
        return checkpoint_path, tokenizer_path, tokenizer

    def _run(self, base, tokenizer, manifest, output, *, resume=False, stop_at=None, learning_rate=1e-3):
        return torch_engine.train_sft_from_manifest(
            str(base), str(tokenizer), str(manifest), str(output),
            steps=4,
            batch_size=1,
            learning_rate=learning_rate,
            warmup_steps=1,
            weight_decay=0.0,
            grad_clip=1.0,
            eval_every=2,
            checkpoint_every=2,
            eval_batches=1,
            seed=31,
            device_name="cpu",
            resume=resume,
            stop_at=stop_at,
        )

    def test_mask_marks_only_assistant_body_and_eos(self):
        tokenizer = BPE.train(["سؤال عربي المستخدم إجابة المساعد"], 300)
        tokens, mask = torch_engine._encode_assistant_only([
            {"role": "user", "content": "سؤال عربي المستخدم"},
            {"role": "assistant", "content": "إجابة المساعد"},
        ], tokenizer)
        user_marker = tokenizer.special("<|user|>")
        assistant_marker = tokenizer.special("<|assistant|>")
        self.assertEqual(0, mask[tokens.index(user_marker)])
        self.assertEqual(0, mask[tokens.index(assistant_marker)])
        assistant_start = tokens.index(assistant_marker)
        assistant_end = tokens.index(tokenizer.special("<eos>"), assistant_start)
        self.assertTrue(all(value == 1 for value in mask[assistant_start + 1:assistant_end + 1]))
        self.assertTrue(all(value == 0 for value in mask[:assistant_start + 1]))

    def test_sft_split_resume_is_bit_identical_and_uses_assistant_only_targets(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            _, manifest, rows = self._make_sources(root)
            base, tokenizer, _ = self._base(root, rows)
            full_out = root / "full"
            split_out = root / "split"

            full_card = self._run(base, tokenizer, manifest, full_out)
            partial = self._run(base, tokenizer, manifest, split_out, stop_at=2)
            self.assertEqual("PARTIAL_RESUMABLE", partial["status"])
            resumed_card = self._run(base, tokenizer, manifest, split_out, resume=True)

            self.assertEqual("assistant-only-supervised-dialogue", resumed_card["training_phase"])
            self.assertEqual(4, resumed_card["training"]["finished_step"])
            self.assertFalse(resumed_card["usable_as_assistant"])
            self.assertGreater(resumed_card["token_counts"]["train"]["assistant_targets"], 0)
            self.assertGreater(resumed_card["validation"]["assistant_targets"], 0)
            self.assertGreater(resumed_card["test"]["assistant_targets"], 0)

            full = torch.load(full_out / "drak-llm-sft.pt", map_location="cpu", weights_only=True)
            split = torch.load(split_out / "drak-llm-sft.pt", map_location="cpu", weights_only=True)
            self.assertEqual(full["step"], split["step"])
            for name in full["model_state"]:
                self.assertTrue(torch.equal(full["model_state"][name], split["model_state"][name]), name)
            self.assertEqual(full["step"], split["step"])

    def test_sft_rejects_tokenizer_not_bound_to_base_model_card(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            _, manifest, rows = self._make_sources(root)
            base, tokenizer, _ = self._base(root, rows)
            wrong_tokenizer = root / "different-tokenizer.json"
            BPE.train(["مجموعة كلمات عربية مختلفة تماما عن بيانات الأساس"], 300).save(str(wrong_tokenizer))
            with self.assertRaisesRegex(ValueError, "base tokenizer SHA-256 does not match"):
                self._run(base, wrong_tokenizer, manifest, root / "must-not-train")

    def test_sft_resume_refuses_changed_learning_rate(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            _, manifest, rows = self._make_sources(root)
            base, tokenizer, _ = self._base(root, rows)
            output = root / "mismatch"
            partial = self._run(base, tokenizer, manifest, output, stop_at=2)
            self.assertEqual("PARTIAL_RESUMABLE", partial["status"])
            with self.assertRaisesRegex(RuntimeError, "base weights, source data, masks, or training settings changed"):
                self._run(base, tokenizer, manifest, output, resume=True, learning_rate=2e-3)


if __name__ == "__main__":
    unittest.main()
