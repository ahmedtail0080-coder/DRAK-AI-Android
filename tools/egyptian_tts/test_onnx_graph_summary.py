"""Tests for the stdlib ONNX graph summary. A tiny ModelProto is encoded by hand, so no model file is needed."""

from __future__ import annotations

import os
import tempfile
import unittest
from pathlib import Path

from onnx_graph_summary import DTYPE_NAMES, summarise

INT64, FLOAT32 = 7, 1


def _varint(n: int) -> bytes:
    out = bytearray()
    while True:
        byte = n & 0x7F
        n >>= 7
        if n:
            out.append(byte | 0x80)
        else:
            out.append(byte)
            return bytes(out)


def _field(number: int, wire: int, payload: bytes) -> bytes:
    return _varint((number << 3) | wire) + payload


def _int(number: int, value: int) -> bytes:
    return _field(number, 0, _varint(value))


def _bytes(number: int, value: bytes) -> bytes:
    return _field(number, 2, _varint(len(value)) + value)


def _str(number: int, value: str) -> bytes:
    return _bytes(number, value.encode("utf-8"))


def _dim(value: int | str) -> bytes:
    if isinstance(value, int):
        return _int(1, value)  # dim_value
    return _str(2, value)  # dim_param


def _value_info(name: str, elem_type: int, dims: list[int | str]) -> bytes:
    shape = b"".join(_bytes(1, _dim(d)) for d in dims)  # TensorShapeProto.dim
    tensor = _int(1, elem_type) + _bytes(2, shape)  # TypeProto.Tensor
    type_proto = _bytes(1, tensor)
    return _str(1, name) + _bytes(2, type_proto)


def _initializer(name: str, dims: list[int], dtype: int, raw: bytes) -> bytes:
    body = b"".join(_int(1, d) for d in dims) + _int(2, dtype) + _str(8, name) + _bytes(9, raw)
    return body


def _node(op_type: str) -> bytes:
    return _str(4, op_type)


def build_model(path: Path, ops: list[str], with_graph: bool = True) -> None:
    graph = b"".join(_bytes(1, _node(op)) for op in ops)
    graph += _bytes(5, _initializer("w", [2, 3], FLOAT32, b"\x00" * 24))  # 6 float32 = 24 bytes
    graph += _bytes(5, _initializer("ids", [4], INT64, b"\x00" * 32))  # 4 int64 = 32 bytes
    graph += _bytes(11, _value_info("tokens", INT64, [1, "n_tokens"]))
    graph += _bytes(11, _value_info("speed", FLOAT32, [1]))
    graph += _bytes(12, _value_info("audio", FLOAT32, [1, "n_samples"]))
    model = _int(1, 8) + _str(2, "pytorch")
    if with_graph:
        model += _bytes(7, graph)
    path.write_bytes(model)


class OnnxGraphSummaryTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self._tmp.name)

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def test_counts_operators_by_type(self) -> None:
        path = self.dir / "tiny.onnx"
        build_model(path, ["Add", "Add", "MatMul"])
        summary = summarise(path)
        self.assertEqual(summary["operator_types"], {"Add": 2, "MatMul": 1})
        self.assertEqual(summary["operator_count"], 3)

    def test_counts_initializers_and_parameters(self) -> None:
        path = self.dir / "tiny.onnx"
        build_model(path, ["Add"])
        summary = summarise(path)
        self.assertEqual(summary["initializers"], 2)
        self.assertEqual(summary["parameters"], 2 * 3 + 4)
        self.assertEqual(summary["parameters_by_dtype"][DTYPE_NAMES[FLOAT32][0]], 6)
        self.assertEqual(summary["parameters_by_dtype"][DTYPE_NAMES[INT64][0]], 4)

    def test_weight_bytes_come_from_raw_data(self) -> None:
        path = self.dir / "tiny.onnx"
        build_model(path, ["Add"])
        summary = summarise(path)
        self.assertEqual(summary["weight_bytes_by_dtype"][DTYPE_NAMES[FLOAT32][0]], 24)
        self.assertEqual(summary["weight_bytes_by_dtype"][DTYPE_NAMES[INT64][0]], 32)

    def test_reports_inputs_and_outputs_with_dynamic_dims(self) -> None:
        path = self.dir / "tiny.onnx"
        build_model(path, ["Add"])
        summary = summarise(path)
        inputs = {i["name"]: i for i in summary["inputs"]}
        outputs = {o["name"]: o for o in summary["outputs"]}
        self.assertEqual(inputs["tokens"]["elem_type"], DTYPE_NAMES[INT64][0])
        self.assertEqual(inputs["tokens"]["shape"], [1, "n_tokens"])
        self.assertEqual(inputs["speed"]["shape"], [1])
        self.assertEqual(outputs["audio"]["elem_type"], DTYPE_NAMES[FLOAT32][0])
        self.assertEqual(outputs["audio"]["shape"], [1, "n_samples"])

    def test_records_producer_and_file_name(self) -> None:
        path = self.dir / "tiny.onnx"
        build_model(path, ["Add"])
        summary = summarise(path)
        self.assertEqual(summary["producer"], "pytorch")
        self.assertEqual(summary["file"], "tiny.onnx")
        self.assertEqual(summary["bytes"], path.stat().st_size)

    def test_model_without_graph_is_rejected(self) -> None:
        path = self.dir / "empty.onnx"
        build_model(path, [], with_graph=False)
        with self.assertRaises(ValueError):
            summarise(path)

    @unittest.skipUnless(os.environ.get("DRAK_ONNX_MODEL"), "set DRAK_ONNX_MODEL to a local model to run")
    def test_real_model_summary_matches_the_known_structure(self) -> None:
        summary = summarise(Path(os.environ["DRAK_ONNX_MODEL"]))
        self.assertEqual(summary["parameters"], 5_731_159)
        self.assertEqual(summary["operator_count"], 1_539)
        self.assertEqual(summary["initializers"], 226)


if __name__ == "__main__":
    unittest.main()
