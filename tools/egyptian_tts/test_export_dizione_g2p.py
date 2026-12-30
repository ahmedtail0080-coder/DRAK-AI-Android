import json
import tempfile
import unittest
from pathlib import Path

import numpy as np

from export_dizione_g2p import DizioneExportError, TENSOR_ORDER, export_weights


def tiny_fixture(source: Path):
    settings = {
        "letters": "a",
        "symbols": ["AA0", "B"],
        "width": 64,
        "hidden": 127,
        "convs": 0,
        "kernel": 3,
        "layers": 2,
        "slots": 2,
        "parameters": 0,
    }
    shapes = {
        "slot": (2, 64),
        "embed__weight": (2, 64),
    }
    input_width = 64
    for layer in range(2):
        for suffix in ("", "_reverse"):
            shapes[f"gru__weight_ih_l{layer}{suffix}"] = (381, input_width)
            shapes[f"gru__weight_hh_l{layer}{suffix}"] = (381, 127)
            shapes[f"gru__bias_ih_l{layer}{suffix}"] = (381,)
            shapes[f"gru__bias_hh_l{layer}{suffix}"] = (381,)
        input_width = 254
    # Output class 0 is CTC blank, followed by the two CMU fixture symbols.
    shapes["out__weight"] = (3, 254)
    shapes["out__bias"] = (3,)
    settings["parameters"] = sum(int(np.prod(shape)) for shape in shapes.values())
    source.mkdir(parents=True, exist_ok=True)
    (source / "g2p.json").write_text(json.dumps(settings), encoding="utf-8")
    np.savez(source / "g2p.npz", **{
        name: np.zeros(shape, dtype=np.float32) for name, shape in shapes.items()
    })


class DizioneG2PExportTests(unittest.TestCase):
    def test_exports_tensors_in_stable_order_with_offsets_and_sha(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            tiny_fixture(source)
            result = export_weights(source, base / "out")
            manifest = json.loads((base / "out/DIZIONE_G2P_MANIFEST.json").read_text())
            self.assertEqual(20, result["tensor_count"])
            self.assertEqual(list(TENSOR_ORDER), manifest["tensor_order"])
            self.assertEqual(manifest["weight_bytes"], (base / "out/dizione-g2p-weights.f32le").stat().st_size)
            offsets = [entry["offset_bytes"] for entry in manifest["tensors"]]
            self.assertEqual(offsets, sorted(offsets))
            self.assertEqual(0, offsets[0])
            self.assertTrue((base / "out/SHA256SUMS.txt").is_file())

    def test_rejects_missing_tensor(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            tiny_fixture(source)
            with np.load(source / "g2p.npz") as data:
                arrays = {key: data[key] for key in data.files if key != "out__bias"}
            np.savez(source / "g2p.npz", **arrays)
            with self.assertRaisesRegex(DizioneExportError, "out__bias"):
                export_weights(source, base / "out")

    def test_rejects_non_finite_tensor(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            tiny_fixture(source)
            with np.load(source / "g2p.npz") as data:
                arrays = {key: data[key] for key in data.files}
            arrays["slot"][0, 0] = np.nan
            np.savez(source / "g2p.npz", **arrays)
            with self.assertRaisesRegex(DizioneExportError, "NaN or infinity"):
                export_weights(source, base / "out")

    def test_refuses_nonempty_output_directory(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            tiny_fixture(source)
            output = base / "out"
            output.mkdir()
            (output / "keep.txt").write_text("keep")
            with self.assertRaisesRegex(DizioneExportError, "not empty"):
                export_weights(source, output)


if __name__ == "__main__":
    unittest.main()
