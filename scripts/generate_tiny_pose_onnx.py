"""
Generates a compact, spec-compliant ONNX (IR v8, opset 13) SimCC pose test graph
for verifying end-to-end ONNX Runtime tensor preprocessing, inference, and SimCC decoding
without committing multi-megabyte pretrained weights to Git.

Graph signature:
  Input:  `input`   float32 [1, 3, 256, 192]
  Output: `simcc_x` float32 [1, 17, 384]
  Output: `simcc_y` float32 [1, 17, 512]
"""

from __future__ import annotations

import struct
from pathlib import Path
from typing import Iterable, List

import numpy as np
import onnxruntime as ort


def _varint(val: int) -> bytes:
    out = bytearray()
    v = val & 0xFFFFFFFFFFFFFFFF
    while v >= 0x80:
        out.append((v & 0x7F) | 0x80)
        v >>= 7
    out.append(v)
    return bytes(out)


def _tag(field_num: int, wire_type: int) -> bytes:
    return _varint((field_num << 3) | wire_type)


def _field_varint(field_num: int, val: int) -> bytes:
    return _tag(field_num, 0) + _varint(val)


def _field_bytes(field_num: int, payload: bytes) -> bytes:
    return _tag(field_num, 2) + _varint(len(payload)) + payload


def _field_str(field_num: int, text: str) -> bytes:
    return _field_bytes(field_num, text.encode("utf-8"))


def _tensor_proto_float(name: str, dims: Iterable[int], values: np.ndarray) -> bytes:
    # TensorProto: dims=1 (repeated int64), data_type=2 (FLOAT=1), name=8, raw_data=9
    arr = np.asarray(values, dtype="<f4")
    buf = bytearray()
    for d in dims:
        buf += _field_varint(1, int(d))
    buf += _field_varint(2, 1)  # FLOAT = 1
    buf += _field_str(8, name)
    buf += _field_bytes(9, arr.tobytes())
    return bytes(buf)


def _value_info_float(name: str, dims: Iterable[int]) -> bytes:
    # TensorShapeProto.Dimension: dim_value = 1
    shape_buf = bytearray()
    for d in dims:
        dim_msg = _field_varint(1, int(d))
        shape_buf += _field_bytes(1, dim_msg)

    # TypeProto.Tensor: elem_type=1 (FLOAT=1), shape=2
    tensor_type = _field_varint(1, 1) + _field_bytes(2, bytes(shape_buf))
    # TypeProto: tensor_type=1
    type_proto = _field_bytes(1, tensor_type)
    # ValueInfoProto: name=1, type=2
    return _field_str(1, name) + _field_bytes(2, type_proto)


def _attr_ints(name: str, values: Iterable[int]) -> bytes:
    # AttributeProto: name=1, ints=8, type=20 (INTS=7)
    buf = bytearray()
    buf += _field_str(1, name)
    for v in values:
        buf += _field_varint(8, int(v))
    buf += _field_varint(20, 7)
    return bytes(buf)


def _node_proto(op_type: str, inputs: List[str], outputs: List[str], name: str, attrs: List[bytes] = ()) -> bytes:
    # NodeProto: input=1, output=2, name=3, op_type=4, attribute=5
    buf = bytearray()
    for inp in inputs:
        buf += _field_str(1, inp)
    for out in outputs:
        buf += _field_str(2, out)
    buf += _field_str(3, name)
    buf += _field_str(4, op_type)
    for a in attrs:
        buf += _field_bytes(5, a)
    return bytes(buf)


def build_tiny_rtmpose_onnx(out_path: Path) -> Path:
    # Standing T-pose canonical COCO-17 normalized (x, y) coordinates
    coco_xy = [
        (0.50, 0.16),  # 0 nose
        (0.52, 0.14), (0.48, 0.14),  # 1,2 eyes
        (0.54, 0.16), (0.46, 0.16),  # 3,4 ears
        (0.59, 0.28), (0.41, 0.28),  # 5,6 shoulders
        (0.72, 0.28), (0.28, 0.28),  # 7,8 elbows
        (0.84, 0.28), (0.16, 0.28),  # 9,10 wrists
        (0.55, 0.53), (0.45, 0.53),  # 11,12 hips
        (0.56, 0.73), (0.44, 0.73),  # 13,14 knees
        (0.56, 0.92), (0.44, 0.92),  # 15,16 ankles
    ]

    bins_x = np.arange(384, dtype=np.float32)
    bins_y = np.arange(512, dtype=np.float32)
    base_simcc_x = np.zeros((1, 17, 384), dtype=np.float32)
    base_simcc_y = np.zeros((1, 17, 512), dtype=np.float32)

    for k, (nx, ny) in enumerate(coco_xy):
        cx = nx * 384.0
        cy = ny * 512.0
        base_simcc_x[0, k, :] = 8.0 * np.exp(-0.5 * ((bins_x - cx) / 4.0) ** 2)
        base_simcc_y[0, k, :] = 8.0 * np.exp(-0.5 * ((bins_y - cy) / 4.0) ** 2)

    # Graph: mean_scalar = ReduceMean(input, axes=[1,2,3], keepdims=1) -> Reshape to [1,1,1] * 0.0001 + base_simcc_x/y
    # Opset 11 ReduceMean uses attribute `axes`
    n_mean = _node_proto(
        "ReduceMean",
        ["input"],
        ["img_mean_4d"],
        "reduce_input",
        attrs=[_attr_ints("axes", [1, 2, 3]), _field_str(1, "keepdims") + _field_varint(3, 1) + _field_varint(20, 2)],
    )
    n_squeeze_shape = _tensor_proto_float("scale_zero", [1, 1, 1], np.array([[[1e-4]]], dtype=np.float32))
    shape_int64 = bytearray()
    for d in (1, 1, 1):
        shape_int64 += _field_varint(1, 3)  # wait: TensorProto int64 raw_data is cleaner:
    shape_tensor = (
        _field_varint(1, 3)
        + _field_varint(2, 7)  # INT64 = 7
        + _field_str(8, "shape_111")
        + _field_bytes(9, struct.pack("<3q", 1, 1, 1))
    )

    n_reshape = _node_proto("Reshape", ["img_mean_4d", "shape_111"], ["img_mean_3d"], "reshape_mean")
    n_mul = _node_proto("Mul", ["img_mean_3d", "scale_zero"], ["img_delta"], "scale_delta")
    n_add_x = _node_proto("Add", ["img_delta", "bias_simcc_x"], ["simcc_x"], "out_simcc_x")
    n_add_y = _node_proto("Add", ["img_delta", "bias_simcc_y"], ["simcc_y"], "out_simcc_y")

    init_x = _tensor_proto_float("bias_simcc_x", [1, 17, 384], base_simcc_x)
    init_y = _tensor_proto_float("bias_simcc_y", [1, 17, 512], base_simcc_y)

    # GraphProto: node=1, name=2, initializer=5, input=11, output=12
    graph = bytearray()
    for node in (n_mean, n_reshape, n_mul, n_add_x, n_add_y):
        graph += _field_bytes(1, node)
    graph += _field_str(2, "tiny_rtmpose_simcc_graph")
    for init in (n_squeeze_shape, shape_tensor, init_x, init_y):
        graph += _field_bytes(5, init)
    graph += _field_bytes(11, _value_info_float("input", [1, 3, 256, 192]))
    graph += _field_bytes(12, _value_info_float("simcc_x", [1, 17, 384]))
    graph += _field_bytes(12, _value_info_float("simcc_y", [1, 17, 512]))

    # OperatorSetIdProto: domain=1 (""), version=2 (11)
    opset = _field_str(1, "") + _field_varint(2, 11)
    # ModelProto: ir_version=1 (7), producer_name=2, graph=7, opset_import=8
    model = (
        _field_varint(1, 7)
        + _field_str(2, "kineticcap-test-generator")
        + _field_bytes(7, bytes(graph))
        + _field_bytes(8, opset)
    )

    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_bytes(model)

    # Validate in real ONNX Runtime immediately
    sess = ort.InferenceSession(str(out_path), providers=["CPUExecutionProvider"])
    dummy = np.zeros((1, 3, 256, 192), dtype=np.float32)
    sx, sy = sess.run(None, {"input": dummy})
    assert sx.shape == (1, 17, 384), f"Unexpected sx shape {sx.shape}"
    assert sy.shape == (1, 17, 512), f"Unexpected sy shape {sy.shape}"
    return out_path


if __name__ == "__main__":
    dest = Path(__file__).resolve().parent.parent / "app" / "src" / "test" / "resources" / "models" / "tiny_rtmpose_simcc.onnx"
    built = build_tiny_rtmpose_onnx(dest)
    print(f"Verified valid SimCC ONNX graph ({built.stat().st_size} bytes) at {built}")
