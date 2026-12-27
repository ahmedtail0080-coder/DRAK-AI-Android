import json
import os
import tempfile
from pathlib import Path
import unittest

import numpy as np
from drakllm.tokenizer import BPE
from drakllm import torch_engine

try:
    import torch
except ImportError:
    torch = None


class TorchConfigTests(unittest.TestCase):
    def test_rejects_odd_rotary_head_dimension(self):
        cfg = torch_engine.TorchConfig(vocab_size=300, d_model=15, n_layers=1, n_heads=3, d_ff=32, context=16)
        with self.assertRaises(ValueError):
            cfg.validate()

    def test_rejects_invalid_context(self):
        cfg = torch_engine.TorchConfig(vocab_size=300, d_model=16, n_layers=1, n_heads=2, d_ff=32, context=4)
        with self.assertRaises(ValueError):
            cfg.validate()

    def test_token_stream_roundtrip_uses_project_tokenizer(self):
        tok = BPE.train(["السلام عليكم يا DRAK" * 10, "ازيك يا صاحبي عامل ايه" * 10], 300)
        with tempfile.TemporaryDirectory() as directory:
            path = os.path.join(directory, "tokens.bin")
            count = torch_engine._write_token_stream(path, ["السلام عليكم", "ازيك يا صاحبي"], tok)
            ids = np.memmap(path, dtype=np.int32, mode="r")
            self.assertEqual(count, len(ids))
            self.assertEqual(tok.decode(ids[:-1].tolist()), "السلام عليكم\nازيك يا صاحبي\n")
            self.assertEqual(int(ids[-1]), tok.special("<eos>"))
            self.assertEqual(int(np.count_nonzero(ids == tok.special("<eos>"))), 2)


    def test_token_stream_accepts_path_objects_and_creates_parent_directories(self):
        tok = BPE.train(["نص عربي " * 20], 300)
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "nested" / "tokens.bin"
            count = torch_engine._write_token_stream(path, ["اختبار مسار"], tok)
            ids = np.memmap(path, dtype=np.int32, mode="r")
            self.assertEqual(count, len(ids))
            self.assertEqual(int(ids[-1]), tok.special("<eos>"))

    def test_chat_jsonl_reader_formats_checked_assistant_conversations(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "dialogs.jsonl"
            record = {"messages": [
                {"role": "system", "content": "أنت دحروجة."},
                {"role": "user", "content": "ازيك؟"},
                {"role": "assistant", "content": "أنا بخير."},
                {"role": "user", "content": "ساعدني."},
                {"role": "assistant", "content": "حاضر."},
            ]}
            path.write_text(json.dumps(record, ensure_ascii=False) + "\n", encoding="utf-8")
            docs = list(torch_engine._documents_for({"id": "licensed-dialogs", "path": str(path), "kind": "chat_jsonl"}))
            self.assertEqual(docs, ["<|system|>أنت دحروجة.\n<|user|>ازيك؟\n<|assistant|>أنا بخير.\n<|user|>ساعدني.\n<|assistant|>حاضر.\n"])
            with self.assertRaises(ValueError):
                torch_engine.render_training_conversation([{"role": "user", "content": "سؤال فقط"}])
            with self.assertRaises(ValueError):
                torch_engine.render_training_conversation([{"role": "user", "content": "سؤال"}, {"role": "tool", "content": "غير مسموح"}])

    def test_rejected_private_source_path_is_not_opened_or_hashed(self):
        rejected = {
            "id": "private-chat",
            "path": "/this/path/must/never/be/opened/private-chat.txt",
            "license": "owner",
            "license_verified": True,
            "license_evidence": "owner declaration",
            "rights_training": True,
            "origin": "human",
            "kind": "user_chat",
        }
        accepted = {
            "id": "public-text",
            "path": "/this/path/is-not-opened-by-eligibility-filter.txt",
            "license": "CC-BY-4.0",
            "license_verified": True,
            "license_evidence": "reviewed licence",
            "rights_training": True,
            "origin": "human",
            "kind": "public",
        }
        eligible = torch_engine._eligible_sources([rejected, accepted], approvals=set())
        self.assertEqual(["public-text"], [s["id"] for s in eligible])
        # A path that does not exist is harmless here: eligibility must not touch the filesystem.

    def test_manifest_paths_are_resolved_relative_to_manifest(self):
        with tempfile.TemporaryDirectory() as directory:
            data_path = os.path.join(directory, "corpus.txt")
            with open(data_path, "w", encoding="utf-8") as handle:
                handle.write("نص عربي\n")
            manifest = os.path.join(directory, "sources.json")
            with open(manifest, "w", encoding="utf-8") as handle:
                json.dump({"sources": [{
                    "id": "licensed",
                    "path": "corpus.txt",
                    "license": "CC-BY-4.0",
                    "license_verified": True,
                    "license_evidence": "reviewed source licence documentation",
                    "rights_training": True,
                    "origin": "human",
                    "kind": "public",
                }]}, handle)
            sources = torch_engine._read_manifest(__import__("pathlib").Path(manifest))
            self.assertEqual(sources[0]["path"], data_path)

    def test_manifest_without_verified_licence_is_refused(self):
        with tempfile.TemporaryDirectory() as directory:
            data_path = os.path.join(directory, "corpus.txt")
            with open(data_path, "w", encoding="utf-8") as handle:
                handle.write("نص عربي\n")
            manifest = os.path.join(directory, "sources.json")
            with open(manifest, "w", encoding="utf-8") as handle:
                json.dump({"sources": [{
                    "id": "unverified",
                    "path": "corpus.txt",
                    "license": "CC-BY-4.0",
                    "rights_training": True,
                    "origin": "human",
                    "kind": "public",
                }]}, handle)
            from pathlib import Path
            sources = torch_engine._read_manifest(Path(manifest))
            splits, report = __import__("drakllm.data", fromlist=["prepare"]).prepare(sources, torch_engine._documents_for)
            self.assertIn("unverified", report["rejected"])
            self.assertEqual(sum(report["counts"].values()), 0)


@unittest.skipIf(torch is None, "Optional PyTorch backend is not installed in this CI job")
class TorchModelTests(unittest.TestCase):
    def test_random_init_model_forward_shape_and_causality(self):
        cfg = torch_engine.TorchConfig(vocab_size=300, d_model=16, n_layers=1, n_heads=2, d_ff=32, context=8)
        model = torch_engine.build_model(cfg, seed=12).eval()
        a = torch.tensor([[1, 2, 3, 4, 5, 6]], dtype=torch.long)
        b = a.clone(); b[0, 5] = 7
        with torch.inference_mode():
            la, lb = model(a), model(b)
        self.assertEqual(tuple(la.shape), (1, 6, 300))
        self.assertTrue(torch.allclose(la[:, :5], lb[:, :5], atol=1e-6, rtol=1e-6))

    def test_same_seed_creates_same_initial_weights(self):
        cfg = torch_engine.TorchConfig(vocab_size=300, d_model=16, n_layers=1, n_heads=2, d_ff=32, context=8)
        a = torch_engine.build_model(cfg, seed=71)
        b = torch_engine.build_model(cfg, seed=71)
        for key, value in a.state_dict().items():
            self.assertTrue(torch.equal(value, b.state_dict()[key]), key)

    def test_generation_is_deterministic_for_same_seed(self):
        cfg = torch_engine.TorchConfig(vocab_size=300, d_model=16, n_layers=1, n_heads=2, d_ff=32, context=8)
        model = torch_engine.build_model(cfg, seed=4).eval()
        tok = BPE.train(["hello world " * 30], 300)
        prompt = "hello"
        a = torch_engine.generate(model, cfg, tok, prompt, max_new_tokens=5, temperature=0.8, seed=91)
        b = torch_engine.generate(model, cfg, tok, prompt, max_new_tokens=5, temperature=0.8, seed=91)
        self.assertEqual(a, b)


if __name__ == "__main__":
    unittest.main()



@unittest.skipIf(torch is None, "Optional PyTorch backend is not installed in this CI job")
class TorchCheckpointProvenanceTests(unittest.TestCase):
    def _write_checkpoint(self, directory, *, third_party_outputs=False, include_flag=True):
        cfg = torch_engine.TorchConfig(vocab_size=300, d_model=16, n_layers=1, n_heads=2, d_ff=32, context=8)
        model = torch_engine.build_model(cfg, seed=14)
        tokenizer = BPE.train(["مرحبا باللغة العربية " * 40], 300)
        # Keep the test model vocabulary exactly aligned with its tokenizer.
        cfg = torch_engine.TorchConfig(
            vocab_size=tokenizer.vocab_size, d_model=16, n_layers=1, n_heads=2, d_ff=32, context=8
        )
        model = torch_engine.build_model(cfg, seed=14)
        checkpoint = Path(directory) / "checkpoint.pt"
        tokenizer_path = Path(directory) / "tokenizer.json"
        tokenizer.save(str(tokenizer_path))
        payload = {
            "format": "drak-llm-pytorch",
            "version": 1,
            "config": cfg.__dict__,
            "model_state": model.state_dict(),
            "weights_origin": "random-init",
            "pretrained_weights_used": False,
            "training_seed": 14,
        }
        if include_flag:
            payload["third_party_model_outputs_used"] = third_party_outputs
        torch.save(payload, checkpoint)
        return checkpoint, tokenizer_path

    def test_load_model_accepts_random_init_checkpoint_with_no_third_party_outputs(self):
        with tempfile.TemporaryDirectory() as directory:
            checkpoint, tokenizer_path = self._write_checkpoint(directory, third_party_outputs=False)
            model, cfg, tokenizer = torch_engine.load_model(str(checkpoint), str(tokenizer_path), "cpu")
            self.assertEqual(cfg.vocab_size, tokenizer.vocab_size)
            self.assertTrue(model.training is False)

    def test_load_model_rejects_third_party_model_outputs(self):
        with tempfile.TemporaryDirectory() as directory:
            checkpoint, tokenizer_path = self._write_checkpoint(directory, third_party_outputs=True)
            with self.assertRaisesRegex(ValueError, "no-third-party-outputs"):
                torch_engine.load_model(str(checkpoint), str(tokenizer_path), "cpu")

    def test_load_model_rejects_missing_third_party_provenance_flag(self):
        with tempfile.TemporaryDirectory() as directory:
            checkpoint, tokenizer_path = self._write_checkpoint(directory, include_flag=False)
            with self.assertRaisesRegex(ValueError, "no-third-party-outputs"):
                torch_engine.load_model(str(checkpoint), str(tokenizer_path), "cpu")
