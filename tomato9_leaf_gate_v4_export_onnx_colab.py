"""Export the frozen leaf-gate V4 to FP32 ONNX and verify runtime parity."""

from __future__ import annotations

import hashlib
import importlib.util
import json
import shutil
import subprocess
import sys
from importlib.metadata import PackageNotFoundError, version
from pathlib import Path

import tomato9_leaf_gate_v4_colab as gate


RUN_ROOT = gate.RUNS_ROOT / "tomato9_leaf_gate_v4-2"
BEST_WEIGHTS = RUN_ROOT / "weights/best.pt"
FINAL_TEST_SUMMARY = RUN_ROOT / "final_test/summary.json"
FINAL_TEST_PREDICTIONS = RUN_ROOT / "final_test/predictions.csv"
DATASET_ROOT = gate.DATASET_ROOT
DATASET_MANIFEST = DATASET_ROOT / "manifest.csv"
OUTPUT_ROOT = RUN_ROOT / "export"
FINAL_ONNX = OUTPUT_ROOT / "tomato_leaf_gate_v4_yolo26n_cls_fp32.onnx"
CONTRACT_PATH = OUTPUT_ROOT / "tomato_leaf_gate_v4_contract.json"
REFERENCE_IMAGES_ROOT = OUTPUT_ROOT / "reference_images"

ONNX_RUNTIME_VERSION = "1.29.0"
OPSET = 17
IMAGE_SIZE = 160
REFERENCE_IMAGES_PER_SOURCE = 3
MAX_ABSOLUTE_DIFFERENCE = 1e-4
FROZEN_THRESHOLD = 0.46
SUPPORTED_CLASS_INDEX = 1

EXPECTED_WEIGHTS_SHA256 = (
    "68d8bda3fea434aa6bf677fbaf8b2a57d90b084384e1c7ed0c63ad622929b2ec"
)
EXPECTED_MANIFEST_SHA256 = (
    "c965681187f18468bc84503bf493f4a42a09fa56baa6db123dde9f18832114dc"
)
EXPECTED_VALIDATION_SUMMARY_SHA256 = (
    "839a9b677df1088e0f0516326d9326d4116f9ff71943e9feba2f15e332f5f81e"
)
EXPECTED_TEST_MANIFEST_SHA256 = (
    "925131fd36e8327637fc4246ac53eafecf7b4e104ec9008281ccfa1aa222a829"
)
EXPECTED_TEST_PREDICTIONS_SHA256 = (
    "e96a3e05af970c742d7e51113de75b7e62f383c0995c952451646f8e6f43183e"
)
EXPECTED_CLASSES = ["reject", "supported"]
REFERENCE_SOURCES = (
    "plantdoc",
    "plantvillage",
    "spider_mite",
    "deepweeds",
    "openimages",
)


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def first_tensor(value):
    while isinstance(value, (list, tuple)):
        value = value[0]
    return value


def validate_frozen_artifacts() -> dict[str, object]:
    for required in (
        BEST_WEIGHTS,
        FINAL_TEST_SUMMARY,
        FINAL_TEST_PREDICTIONS,
        DATASET_MANIFEST,
    ):
        if not required.is_file():
            raise FileNotFoundError(required)
    if file_sha256(BEST_WEIGHTS) != EXPECTED_WEIGHTS_SHA256:
        raise RuntimeError("Leaf-gate V4 best.pt SHA-256 изменился")
    if file_sha256(DATASET_MANIFEST) != EXPECTED_MANIFEST_SHA256:
        raise RuntimeError("Leaf-gate V4 development manifest SHA-256 изменился")
    if file_sha256(FINAL_TEST_PREDICTIONS) != EXPECTED_TEST_PREDICTIONS_SHA256:
        raise RuntimeError("Leaf-gate V4 final predictions SHA-256 изменился")

    summary = json.loads(FINAL_TEST_SUMMARY.read_text(encoding="utf-8"))
    if not summary.get("test_evaluated") or not summary.get("passed"):
        raise RuntimeError("Leaf-gate V4 final test не пройден")
    if summary.get("model_sha256") != EXPECTED_WEIGHTS_SHA256:
        raise RuntimeError("Final test относится к другой модели")
    if summary.get("threshold") != FROZEN_THRESHOLD:
        raise RuntimeError("Final test threshold изменился")
    if summary.get("development_manifest_sha256") != EXPECTED_MANIFEST_SHA256:
        raise RuntimeError("Final test development manifest изменился")
    if summary.get("validation_summary_sha256") != EXPECTED_VALIDATION_SUMMARY_SHA256:
        raise RuntimeError("Final test validation summary изменился")
    if summary.get("test_manifest_sha256") != EXPECTED_TEST_MANIFEST_SHA256:
        raise RuntimeError("Final test manifest изменился")
    if summary.get("predictions_sha256") != EXPECTED_TEST_PREDICTIONS_SHA256:
        raise RuntimeError("Final test predictions metadata изменились")
    return summary


def select_reference_rows() -> list[dict[str, str]]:
    rows = gate.gate_v3.gate_v2.read_csv(DATASET_MANIFEST)
    selected = []
    for source_name in REFERENCE_SOURCES:
        candidates = sorted(
            (
                row for row in rows
                if row["split"] == "val" and row["source"] == source_name
            ),
            key=lambda row: row["output_relpath"],
        )
        if len(candidates) < REFERENCE_IMAGES_PER_SOURCE:
            raise RuntimeError(f"Недостаточно reference images: {source_name}")
        indexes = (0, len(candidates) // 2, len(candidates) - 1)
        selected.extend(candidates[index] for index in indexes)
    return selected


def main() -> None:
    if CONTRACT_PATH.is_file():
        raise RuntimeError(
            "Leaf-gate ONNX уже экспортирован:\n"
            + CONTRACT_PATH.read_text(encoding="utf-8")
        )
    final_test_summary = validate_frozen_artifacts()

    requirements = []
    if importlib.util.find_spec("onnx") is None:
        requirements.append("onnx")
    try:
        installed_ort = version("onnxruntime")
    except PackageNotFoundError:
        installed_ort = None
    if installed_ort != ONNX_RUNTIME_VERSION:
        requirements.append(f"onnxruntime=={ONNX_RUNTIME_VERSION}")
    if requirements:
        subprocess.check_call([sys.executable, "-m", "pip", "install", *requirements])

    import cv2
    import numpy as np
    import onnx
    import onnxruntime as ort
    import torch
    import ultralytics
    from ultralytics import YOLO

    if ort.__version__ != ONNX_RUNTIME_VERSION:
        raise RuntimeError(
            f"ONNX Runtime {ort.__version__} != {ONNX_RUNTIME_VERSION}; "
            "перезапустите runtime"
        )

    OUTPUT_ROOT.mkdir(parents=True, exist_ok=True)
    export_model = YOLO(str(BEST_WEIGHTS))
    if export_model.names != {0: "reject", 1: "supported"}:
        raise RuntimeError(f"Неверный class order: {export_model.names}")
    exported_path = Path(export_model.export(
        format="onnx",
        imgsz=IMAGE_SIZE,
        batch=1,
        dynamic=False,
        half=False,
        simplify=False,
        opset=OPSET,
        device="cpu",
    ))
    shutil.copy2(exported_path, FINAL_ONNX)
    if exported_path.resolve() != FINAL_ONNX.resolve():
        exported_path.unlink()

    onnx_model = onnx.load(str(FINAL_ONNX))
    onnx.checker.check_model(onnx_model)
    actual_opsets = {
        item.domain or "ai.onnx": item.version
        for item in onnx_model.opset_import
    }
    if actual_opsets.get("ai.onnx") != OPSET:
        raise RuntimeError(f"Неожиданный ONNX opset: {actual_opsets}")
    softmax_nodes = [
        node.name or f"Softmax_{index}"
        for index, node in enumerate(onnx_model.graph.node)
        if node.op_type == "Softmax"
    ]
    if not softmax_nodes:
        raise RuntimeError("ONNX graph не содержит Softmax")

    session = ort.InferenceSession(
        str(FINAL_ONNX), providers=["CPUExecutionProvider"]
    )
    if len(session.get_inputs()) != 1 or len(session.get_outputs()) != 1:
        raise RuntimeError("ONNX должен иметь ровно один вход и один выход")
    input_meta = session.get_inputs()[0]
    output_meta = session.get_outputs()[0]
    if input_meta.shape != [1, 3, IMAGE_SIZE, IMAGE_SIZE]:
        raise RuntimeError(f"Неожиданная input shape: {input_meta.shape}")
    if output_meta.shape != [1, len(EXPECTED_CLASSES)]:
        raise RuntimeError(f"Неожиданная output shape: {output_meta.shape}")
    if input_meta.type != "tensor(float)" or output_meta.type != "tensor(float)":
        raise RuntimeError("ONNX input/output должны быть float32")

    reference_rows = select_reference_rows()
    pt_model = YOLO(str(BEST_WEIGHTS))
    first_path = DATASET_ROOT / reference_rows[0]["output_relpath"]
    pt_model.predict(source=str(first_path), imgsz=IMAGE_SIZE, device="cpu", verbose=False)
    predictor = pt_model.predictor
    if pt_model.names != {0: "reject", 1: "supported"}:
        raise RuntimeError(f"Неверный PyTorch class order: {pt_model.names}")

    shutil.rmtree(REFERENCE_IMAGES_ROOT, ignore_errors=True)
    REFERENCE_IMAGES_ROOT.mkdir(parents=True)
    reference_inputs = {}
    reference_outputs = []
    all_onnx_probabilities = []
    maximum_absolute_difference = 0.0
    for sample_index, row in enumerate(reference_rows):
        image_path = DATASET_ROOT / row["output_relpath"]
        if not image_path.is_file() or file_sha256(image_path) != row["sha256"]:
            raise RuntimeError(f"Reference image не совпал с manifest: {image_path}")
        bgr_image = cv2.imread(str(image_path), cv2.IMREAD_COLOR)
        if bgr_image is None:
            raise RuntimeError(f"OpenCV не прочитал {image_path}")
        if predictor.host_transforms is not None:
            input_tensor = predictor.preprocess(predictor.pre_transform([bgr_image]))
        else:
            input_tensor = predictor.preprocess([bgr_image])
        input_array = input_tensor.detach().cpu().numpy().astype(
            np.float32, copy=False
        )
        if input_array.shape != (1, 3, IMAGE_SIZE, IMAGE_SIZE):
            raise RuntimeError(f"Неожиданный reference input: {input_array.shape}")

        with torch.inference_mode():
            pytorch_output = first_tensor(predictor.model(input_tensor))
        pytorch_probabilities = (
            pytorch_output.detach().cpu().numpy().astype(np.float32, copy=False)[0]
        )
        onnx_probabilities = session.run(
            [output_meta.name], {input_meta.name: input_array}
        )[0][0]
        sample_difference = float(
            np.abs(pytorch_probabilities - onnx_probabilities).max()
        )
        maximum_absolute_difference = max(
            maximum_absolute_difference, sample_difference
        )
        pytorch_top1 = int(np.argmax(pytorch_probabilities))
        onnx_top1 = int(np.argmax(onnx_probabilities))
        if pytorch_top1 != onnx_top1:
            raise RuntimeError(
                f"PyTorch/ONNX top-1 mismatch: {row['output_relpath']}"
            )

        sample_id = f"sample_{sample_index:02d}"
        copied_name = (
            f"{sample_id}_{row['source']}_{Path(row['output_relpath']).name}"
        )
        shutil.copy2(image_path, REFERENCE_IMAGES_ROOT / copied_name)
        reference_inputs[sample_id] = input_array
        reference_outputs.append({
            "sample_id": sample_id,
            "image_file": copied_name,
            "source": row["source"],
            "expected_label": row["label"],
            "pytorch_top1": pytorch_top1,
            "onnx_top1": onnx_top1,
            "pytorch_supported_probability": float(
                pytorch_probabilities[SUPPORTED_CLASS_INDEX]
            ),
            "onnx_supported_probability": float(
                onnx_probabilities[SUPPORTED_CLASS_INDEX]
            ),
            "maximum_absolute_difference": sample_difference,
        })
        all_onnx_probabilities.append(onnx_probabilities)

    if maximum_absolute_difference > MAX_ABSOLUTE_DIFFERENCE:
        raise RuntimeError(
            f"PyTorch/ONNX max abs diff {maximum_absolute_difference} > "
            f"{MAX_ABSOLUTE_DIFFERENCE}"
        )
    probability_matrix = np.stack(all_onnx_probabilities)
    if probability_matrix.min() < -1e-6 or probability_matrix.max() > 1.0 + 1e-6:
        raise RuntimeError("ONNX output выходит за [0, 1]")
    if not np.allclose(probability_matrix.sum(axis=1), 1.0, atol=1e-5):
        raise RuntimeError("ONNX probabilities не суммируются в 1")

    np.savez_compressed(
        OUTPUT_ROOT / "reference_inputs_nchw_float32.npz", **reference_inputs
    )
    (OUTPUT_ROOT / "reference_outputs.json").write_text(
        json.dumps(reference_outputs, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    onnx_sha256 = file_sha256(FINAL_ONNX)
    contract = {
        "purpose": "tomato-leaf suitability gate; not disease support detection",
        "model": {
            "file": FINAL_ONNX.name,
            "format": "ONNX FP32",
            "sha256": onnx_sha256,
            "source_best_pt_sha256": EXPECTED_WEIGHTS_SHA256,
            "development_manifest_sha256": EXPECTED_MANIFEST_SHA256,
            "opsets": actual_opsets,
            "onnx_version": onnx.__version__,
            "onnxruntime_python_version": ort.__version__,
            "onnxruntime_android_version": ONNX_RUNTIME_VERSION,
            "ultralytics_version": ultralytics.__version__,
        },
        "input": {
            "name": input_meta.name,
            "shape": input_meta.shape,
            "dtype": input_meta.type,
            "layout": "NCHW",
            "color": "RGB",
            "resize": "bilinear, preserve aspect ratio, shortest edge = 160",
            "crop": "center crop 160x160",
            "value_range": "float32 [0, 1]",
            "mean": [0.0, 0.0, 0.0],
            "std": [1.0, 1.0, 1.0],
            "ultralytics_transforms": repr(predictor.transforms),
            "ultralytics_host_transforms": repr(predictor.host_transforms),
            "ultralytics_device_transform": repr(predictor.device_transform),
        },
        "output": {
            "name": output_meta.name,
            "shape": output_meta.shape,
            "dtype": output_meta.type,
            "semantics": "probabilities",
            "classes": EXPECTED_CLASSES,
            "softmax_in_graph": True,
            "softmax_nodes": softmax_nodes,
            "apply_softmax_on_android": False,
        },
        "decision": {
            "supported_class_index": SUPPORTED_CLASS_INDEX,
            "supported_probability_threshold": FROZEN_THRESHOLD,
            "rule": "supported_probability >= threshold",
            "reject_action": "do not run disease classifier",
        },
        "final_test": {
            "passed": True,
            "summary_sha256": file_sha256(FINAL_TEST_SUMMARY),
            "validation_summary_sha256": EXPECTED_VALIDATION_SUMMARY_SHA256,
            "test_manifest_sha256": EXPECTED_TEST_MANIFEST_SHA256,
            "predictions_sha256": EXPECTED_TEST_PREDICTIONS_SHA256,
            "field_tomato_recall": final_test_summary["metrics"]["field_tomato"][
                "acceptance"
            ],
            "deepweeds_false_accept": final_test_summary["metrics"]["deepweeds"][
                "false_accept_rate"
            ],
        },
        "verification": {
            "reference_count": len(reference_outputs),
            "reference_sources": list(REFERENCE_SOURCES),
            "maximum_absolute_difference": maximum_absolute_difference,
            "allowed_maximum_absolute_difference": MAX_ABSOLUTE_DIFFERENCE,
            "all_top1_equal": True,
            "probabilities_sum_to_one": True,
            "reference_images_directory": REFERENCE_IMAGES_ROOT.name,
            "reference_inputs": "reference_inputs_nchw_float32.npz",
            "reference_outputs": "reference_outputs.json",
        },
        "onnx_metadata": {
            item.key: item.value for item in onnx_model.metadata_props
        },
    }
    CONTRACT_PATH.write_text(
        json.dumps(contract, ensure_ascii=False, indent=2), encoding="utf-8"
    )

    print("Leaf-gate V4 ONNX export завершён.")
    print(f"Модель: {FINAL_ONNX}")
    print(f"ONNX SHA-256: {onnx_sha256}")
    print(f"Контракт: {CONTRACT_PATH}")
    print(f"PyTorch/ONNX max abs diff: {maximum_absolute_difference}")


if __name__ == "__main__":
    main()
