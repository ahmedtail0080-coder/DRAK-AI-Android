#!/usr/bin/env python3
"""Export Dizione's tiny English unknown-word G2P weights to portable float32 data.

The output is only the unknown-word neural model and its configuration. It is
not the complete Dizione English frontend: lexicon, text normalization,
homographs, morphology, aligner and punctuation rules remain separate assets.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import tempfile
from pathlib import Path
from typing import Any

TENSOR_ORDER = (
    "slot",
    "embed__weight",
    "gru__weight_ih_l0",
    "gru__weight_hh_l0",
    "gru__bias_ih_l0",
    "gru__bias_hh_l0",
    "gru__weight_ih_l0_reverse",
    "gru__weight_hh_l0_reverse",
    "gru__bias_ih_l0_reverse",
    "gru__bias_hh_l0_reverse",
    "gru__weight_ih_l1",
    "gru__weight_hh_l1",
    "gru__bias_ih_l1",
    "gru__bias_hh_l1",
    "gru__weight_ih_l1_reverse",
    "gru__weight_hh_l1_reverse",
    "gru__bias_ih_l1_reverse",
    "gru__bias_hh_l1_reverse",
    "out__weight",
    "out__bias",
)


class DizioneExportError(RuntimeError):
    """Raised when the pinned Dizione G2P weights do not match their config."""


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def expected_shapes(settings: dict[str, Any]) -> dict[str, tuple[int, ...]]:
    width = int(settings["width"])
    hidden = int(settings["hidden"])
    slots = int(settings["slots"])
    layers = int(settings["layers"])
    symbols = len(settings["symbols"])
    letters = len(settings["letters"])
    if int(settings["convs"]) != 0:
        raise DizioneExportError("portable Kotlin G2P v1 supports the pinned convs=0 architecture only")
    if layers != 2:
        raise DizioneExportError(f"expected the pinned two-layer bidirectional GRU, found layers={layers}")
    if slots != 2 or width != 64 or hidden != 127:
        raise DizioneExportError("unexpected Dizione G2P v1 architecture dimensions")

    shapes: dict[str, tuple[int, ...]] = {
        "slot": (slots, width),
        "embed__weight": (letters + 1, width),
    }
    input_width = width
    for layer in range(layers):
        for suffix in ("", "_reverse"):
            shapes[f"gru__weight_ih_l{layer}{suffix}"] = (3 * hidden, input_width)
            shapes[f"gru__weight_hh_l{layer}{suffix}"] = (3 * hidden, hidden)
            shapes[f"gru__bias_ih_l{layer}{suffix}"] = (3 * hidden,)
            shapes[f"gru__bias_hh_l{layer}{suffix}"] = (3 * hidden,)
        input_width = 2 * hidden
    # Dizione reserves output class 0 for CTC blank; CMU symbols use IDs 1..N.
    shapes["out__weight"] = (symbols + 1, 2 * hidden)
    shapes["out__bias"] = (symbols + 1,)
    return shapes


def export_weights(phonemizer_dir: Path, output_dir: Path, numpy_module=None) -> dict[str, Any]:
    if numpy_module is None:
        try:
            import numpy as np
        except ImportError as exc:
            raise RuntimeError("Dizione G2P export requires numpy") from exc
    else:
        np = numpy_module

    source = Path(phonemizer_dir).resolve(strict=True)
    config_path = source / "g2p.json"
    archive_path = source / "g2p.npz"
    if not config_path.is_file() or not archive_path.is_file():
        raise DizioneExportError("phonemizer source must contain g2p.json and g2p.npz")
    settings = json.loads(config_path.read_text(encoding="utf-8"))
    shapes = expected_shapes(settings)
    output = Path(output_dir)
    if output.exists() and any(output.iterdir()):
        raise DizioneExportError(f"output directory is not empty: {output}")
    output.mkdir(parents=True, exist_ok=True)

    with np.load(archive_path, allow_pickle=False) as source_arrays:
        actual_names = set(source_arrays.files)
        expected_names = set(TENSOR_ORDER)
        missing = sorted(expected_names - actual_names)
        extra = sorted(actual_names - expected_names)
        if missing or extra:
            raise DizioneExportError(
                f"unexpected NPZ tensors: missing={missing}, extra={extra}"
            )

        arrays: dict[str, Any] = {}
        for name in TENSOR_ORDER:
            array = source_arrays[name]
            if tuple(array.shape) != shapes[name]:
                raise DizioneExportError(
                    f"{name} shape {tuple(array.shape)} does not match {shapes[name]}"
                )
            if array.dtype != np.float32:
                raise DizioneExportError(f"{name} must be float32, got {array.dtype}")
            if not np.isfinite(array).all():
                raise DizioneExportError(f"{name} contains NaN or infinity")
            arrays[name] = np.ascontiguousarray(array.astype("<f4", copy=False))

        parameter_count = sum(int(array.size) for array in arrays.values())
        configured_count = int(settings["parameters"])
        if parameter_count != configured_count:
            raise DizioneExportError(
                f"parameter count mismatch: config={configured_count}, tensors={parameter_count}"
            )

        raw_path = output / "dizione-g2p-weights.f32le"
        temp_path: Path | None = None
        try:
            descriptor, temp_name = tempfile.mkstemp(
                prefix=".dizione-g2p-", suffix=".part", dir=str(output)
            )
            temp_path = Path(temp_name)
            with os.fdopen(descriptor, "wb") as stream:
                offset = 0
                records = []
                for name in TENSOR_ORDER:
                    array = arrays[name]
                    payload = array.tobytes(order="C")
                    stream.write(payload)
                    records.append({
                        "name": name,
                        "shape": list(array.shape),
                        "float_count": int(array.size),
                        "offset_bytes": offset,
                        "byte_length": len(payload),
                        "sha256": hashlib.sha256(payload).hexdigest(),
                    })
                    offset += len(payload)
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(temp_path, raw_path)
            temp_path = None
        finally:
            if temp_path is not None:
                try:
                    temp_path.unlink(missing_ok=True)
                except OSError:
                    pass

    config_out = output / "dizione-g2p.json"
    config_out.write_text(json.dumps(settings, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    raw_bytes = raw_path.stat().st_size
    manifest = {
        "schema_version": 1,
        "format": "raw-float32-little-endian",
        "upstream": "oddadmix/tiny-voca-neural-egyptian-code-switching",
        "revision": "608ae27657690b44f18559a44f68b743e7c5604e",
        "component": "Dizione unknown-word English G2P",
        "version": "0.1.0",
        "parameters": parameter_count,
        "weight_file": raw_path.name,
        "weight_bytes": raw_bytes,
        "weight_sha256": sha256_file(raw_path),
        "tensor_order": list(TENSOR_ORDER),
        "tensors": records,
        "config_file": config_out.name,
        "config_sha256": sha256_file(config_out),
        "supported_architecture": {
            "width": settings["width"],
            "hidden": settings["hidden"],
            "slots": settings["slots"],
            "layers": settings["layers"],
            "convs": settings["convs"],
        },
        "boundary": (
            "Unknown-word spelling-to-CMU-phone model only; not the full Dizione "
            "text frontend, lexicon, normalizer, homograph, morphology or aligner."
        ),
    }
    manifest_path = output / "DIZIONE_G2P_MANIFEST.json"
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    (output / "SHA256SUMS.txt").write_text(
        f"{manifest['weight_sha256']}  {raw_path.name}\n"
        f"{manifest['config_sha256']}  {config_out.name}\n",
        encoding="ascii",
    )
    return {
        "output_directory": str(output),
        "parameters": parameter_count,
        "weight_bytes": raw_bytes,
        "weight_sha256": manifest["weight_sha256"],
        "tensor_count": len(records),
        "architecture": manifest["supported_architecture"],
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--phonemizer-dir", required=True, type=Path)
    parser.add_argument("--output-dir", required=True, type=Path)
    args = parser.parse_args(argv)
    result = export_weights(args.phonemizer_dir, args.output_dir)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
