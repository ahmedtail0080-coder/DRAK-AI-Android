#!/usr/bin/env python3
"""Summarise an ONNX model's graph with the Python standard library only.

Reads the protobuf wire format directly (no ``onnx`` package needed). Reports:
graph inputs and outputs with element types and shapes, operator types with counts,
initializer (weight) count, total parameter count and byte size by data type.

This is an inspection tool. It does not run the model and does not judge its quality.
Field numbers follow onnx/onnx.proto (ModelProto.graph = 7, GraphProto.node = 1,
.initializer = 5, .input = 11, .output = 12, NodeProto.op_type = 4, TensorProto.dims = 1,
.data_type = 2, .raw_data = 9, ValueInfoProto.name = 1, .type = 2).
"""

from __future__ import annotations

import argparse
import json
import struct
import sys
from collections import Counter
from pathlib import Path
from typing import Any

DTYPE_NAMES = {
    1: ("float32", 4), 2: ("uint8", 1), 3: ("int8", 1), 4: ("uint16", 2), 5: ("int16", 2),
    6: ("int32", 4), 7: ("int64", 8), 9: ("bool", 1), 10: ("float16", 2), 11: ("float64", 8),
    12: ("uint32", 4), 13: ("uint64", 8), 16: ("bfloat16", 2),
}


def _varint(buf: bytes, pos: int) -> tuple[int, int]:
    result = shift = 0
    while True:
        byte = buf[pos]
        pos += 1
        result |= (byte & 0x7F) << shift
        if not byte & 0x80:
            return result, pos
        shift += 7


def _fields(buf: bytes):
    """Yield (field_number, wire_type, value) for a protobuf message."""
    pos = 0
    while pos < len(buf):
        key, pos = _varint(buf, pos)
        number, wire = key >> 3, key & 7
        if wire == 0:
            value, pos = _varint(buf, pos)
        elif wire == 1:
            value, pos = buf[pos:pos + 8], pos + 8
        elif wire == 2:
            length, pos = _varint(buf, pos)
            value, pos = buf[pos:pos + length], pos + length
        elif wire == 5:
            value, pos = buf[pos:pos + 4], pos + 4
        else:
            raise ValueError(f"unsupported protobuf wire type {wire}")
        yield number, wire, value


def _text(value: bytes) -> str:
    return value.decode("utf-8", errors="replace")


def _value_info(buf: bytes) -> dict[str, Any]:
    info: dict[str, Any] = {"name": "", "elem_type": None, "shape": []}
    for number, _, value in _fields(buf):
        if number == 1:
            info["name"] = _text(value)
        elif number == 2:  # TypeProto
            for tnum, _, tval in _fields(value):
                if tnum != 1:  # only tensor_type is summarised
                    continue
                for snum, _, sval in _fields(tval):
                    if snum == 1:
                        info["elem_type"] = DTYPE_NAMES.get(sval, (str(sval), 0))[0]
                    elif snum == 2:  # TensorShapeProto
                        for dnum, _, dval in _fields(sval):
                            if dnum != 1:
                                continue
                            dim: Any = "?"
                            for vnum, _, vval in _fields(dval):
                                if vnum == 1:
                                    dim = vval
                                elif vnum == 2:
                                    dim = _text(vval)
                            info["shape"].append(dim)
    return info


def summarise(path: Path) -> dict[str, Any]:
    data = path.read_bytes()
    graph_bytes = None
    producer = ""
    for number, _, value in _fields(data):
        if number == 7:
            graph_bytes = value
        elif number == 2:
            producer = _text(value)
    if graph_bytes is None:
        raise ValueError("no GraphProto in model")

    op_counts: Counter[str] = Counter()
    inputs, outputs = [], []
    initializers = 0
    params = 0
    bytes_by_dtype: Counter[str] = Counter()
    params_by_dtype: Counter[str] = Counter()
    for number, _, value in _fields(graph_bytes):
        if number == 1:
            for nn, _, nv in _fields(value):
                if nn == 4:
                    op_counts[_text(nv)] += 1
        elif number == 5:
            initializers += 1
            dims: list[int] = []
            dtype = 0
            raw = 0
            for tn, tw, tv in _fields(value):
                if tn == 1:
                    dims.append(tv)
                elif tn == 2:
                    dtype = tv
                elif tn == 9:
                    raw = len(tv)
            name, size = DTYPE_NAMES.get(dtype, (f"type{dtype}", 0))
            count = 1
            for d in dims:
                count *= d
            params += count
            params_by_dtype[name] += count
            bytes_by_dtype[name] += raw or count * size
        elif number == 11:
            inputs.append(_value_info(value))
        elif number == 12:
            outputs.append(_value_info(value))

    return {
        "file": path.name,
        "bytes": len(data),
        "producer": producer,
        "inputs": inputs,
        "outputs": outputs,
        "operator_types": dict(sorted(op_counts.items())),
        "operator_count": sum(op_counts.values()),
        "initializers": initializers,
        "parameters": params,
        "parameters_by_dtype": dict(params_by_dtype),
        "weight_bytes_by_dtype": dict(bytes_by_dtype),
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("model", type=Path)
    parser.add_argument("--json", type=Path)
    args = parser.parse_args(argv)
    summary = summarise(args.model)
    text = json.dumps(summary, ensure_ascii=False, indent=2)
    print(text)
    if args.json:
        args.json.write_text(text + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
