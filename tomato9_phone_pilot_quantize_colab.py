"""Static INT8 QDQ candidate for Android, using TRAIN-only calibration.

Run after tomato9_phone_pilot_export_colab.py. Both artifacts stay in
MyDrive/AgroAI/runs/tomato9_phone_pilot_v1/export; neither replaces the current
Android model. Validation compares FP32 and INT8 on the SAME phone/PV photos.
The opened six-image holdout is never used for calibration or model selection.
"""

import argparse
from collections import Counter
import csv
import hashlib
import json
from pathlib import Path

from tomato9_phone_pilot_colab import CLASSES, DATASET, sha256, source_path, validate_phone
from tomato9_phone_pilot_evaluate_colab import records_for_evaluation, summarize
from tomato9_phone_pilot_export_colab import (
    CONTRACT as FP32_CONTRACT, EXPORT, ONNX_FILE as FP32, REFERENCE_INPUTS,
    frozen_candidate_sha,
)


INT8 = EXPORT / "tomato9_phone_pilot_int8_qdq.onnx"
INT8_CONTRACT = EXPORT / "tomato9_phone_pilot_int8_contract.json"
CALIBRATION_MANIFEST = EXPORT / "int8_calibration_manifest.csv"
VAL_PREDICTIONS = EXPORT / "int8_validation_predictions.csv"
SEED = 42
IMAGE_SIZE = 224
PV_CALIBRATION_PER_CLASS = 64
PV_REPLAY_PER_CLASS = 100
PHONE_HEALTHY_CALIBRATION = 14
PHONE_LATE_CALIBRATION = 56
THRESHOLD = 0.90  # Frozen existing Android policy, never tuned on holdout.


def calibration_records(phone_root: Path, phone_manifest: Path) -> list[tuple[Path, str, str]]:
    phone_rows = validate_phone(phone_manifest, phone_root)
    selected = []
    for cls in CLASSES:
        pv = sorted((DATASET / "train" / cls).glob("pv_*"),
                    key=lambda p: hashlib.sha256(f"{SEED}:{p.name}".encode()).hexdigest())
        if len(pv) != PV_REPLAY_PER_CLASS:
            raise ValueError(f"Unexpected PlantVillage train count: {cls}={len(pv)}")
        selected.extend((path, cls, "PlantVillage_train") for path in pv[:PV_CALIBRATION_PER_CLASS])
    for cls, limit in (("healthy", PHONE_HEALTHY_CALIBRATION), ("Late_blight", PHONE_LATE_CALIBRATION)):
        rows = sorted((row for row in phone_rows
                       if row["split"] == "train" and row["provisional_class"] == cls),
                      key=lambda row: hashlib.sha256(f"{SEED}:{row['sha256']}".encode()).hexdigest())
        if len(rows) < limit:
            raise ValueError(f"Not enough distinct phone train images: {cls}")
        selected.extend((source_path(phone_root, row["source_relpath"]), cls, "phone_train")
                        for row in rows[:limit])
    if len({sha256(path) for path, _, _ in selected}) != len(selected):
        raise ValueError("Duplicate calibration image across sources")
    return selected


def preprocess_image(path: Path):
    import numpy as np
    from PIL import Image
    from torchvision import transforms

    transform = transforms.Compose([
        transforms.Resize(IMAGE_SIZE, interpolation=transforms.InterpolationMode.BILINEAR, antialias=True),
        transforms.CenterCrop((IMAGE_SIZE, IMAGE_SIZE)),
        transforms.ToTensor(),
    ])
    with Image.open(path) as image:
        tensor = transform(image.convert("RGB"))
    return tensor.unsqueeze(0).numpy().astype(np.float32, copy=False)


def decision(probabilities) -> dict[str, object]:
    import numpy as np

    index = int(np.argmax(probabilities))
    confidence = float(probabilities[index])
    predicted = CLASSES[index]
    return {
        "predicted": predicted,
        "confidence": confidence,
        "decision": "uncertain" if confidence < THRESHOLD else predicted,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--phone-root", type=Path, required=True)
    parser.add_argument("--phone-manifest", type=Path, required=True)
    args = parser.parse_args()
    if INT8.exists() or INT8_CONTRACT.exists() or CALIBRATION_MANIFEST.exists():
        raise FileExistsError("INT8 experiment already exists; do not overwrite it")
    if not FP32_CONTRACT.is_file() or not REFERENCE_INPUTS.is_file() or not FP32.is_file():
        raise FileNotFoundError("Run the candidate FP32 export first")
    pt_hash = frozen_candidate_sha(args.phone_manifest)
    fp32_contract = json.loads(FP32_CONTRACT.read_text(encoding="utf-8"))
    if (fp32_contract["source_best_pt_sha256"] != pt_hash
            or fp32_contract["onnx_sha256"] != sha256(FP32)
            or fp32_contract["classes"] != list(CLASSES)):
        raise ValueError("FP32 artifact does not match the frozen candidate")

    import numpy as np
    import onnx
    import onnxruntime as ort
    from onnxruntime.quantization import (
        CalibrationDataReader, CalibrationMethod, QuantFormat, QuantType, quantize_static,
    )

    if ort.__version__ != "1.29.0":
        raise ValueError(f"Expected onnxruntime==1.29.0, got {ort.__version__}")
    references = np.load(REFERENCE_INPUTS)
    max_preprocess_diff = 0.0
    for row in fp32_contract["reference_images"]:
        path = source_path(args.phone_root, str(Path(row["path"]).relative_to(args.phone_root)))
        if sha256(path) != row["sha256"]:
            raise ValueError(f"Reference image changed: {path}")
        actual = preprocess_image(path)
        diff = float(np.max(np.abs(actual - references[row["name"]])))
        max_preprocess_diff = max(max_preprocess_diff, diff)
        if diff > 1e-7:
            raise ValueError(f"Calibration preprocessing differs from PyTorch on {path}: {diff}")

    selected = calibration_records(args.phone_root, args.phone_manifest)
    fp_session = ort.InferenceSession(str(FP32), providers=["CPUExecutionProvider"])

    class Reader(CalibrationDataReader):
        def __init__(self, paths):
            self.paths = paths
            self.rewind()

        def get_next(self):
            path = next(self.iterator, None)
            return None if path is None else {"images": preprocess_image(path)}

        def rewind(self):
            self.iterator = iter(self.paths)

    graph = onnx.load(str(FP32))
    softmax_names = [node.name for node in graph.graph.node if node.op_type == "Softmax" and node.name]
    quantize_static(
        model_input=str(FP32), model_output=str(INT8),
        calibration_data_reader=Reader([path for path, _, _ in selected]),
        quant_format=QuantFormat.QDQ, activation_type=QuantType.QInt8,
        weight_type=QuantType.QInt8, per_channel=True, reduce_range=False,
        op_types_to_quantize=["Conv", "MatMul", "Gemm"],
        nodes_to_exclude=softmax_names, calibrate_method=CalibrationMethod.MinMax,
    )
    quant_graph = onnx.load(str(INT8))
    onnx.checker.check_model(quant_graph)
    node_counts = Counter(node.op_type for node in quant_graph.graph.node)
    if (not node_counts["QuantizeLinear"] or not node_counts["DequantizeLinear"]
            or not node_counts["Softmax"]):
        raise ValueError("QDQ or Softmax nodes missing from the INT8 graph")
    int_session = ort.InferenceSession(str(INT8), providers=["CPUExecutionProvider"])
    fp_input, int_input = fp_session.get_inputs()[0], int_session.get_inputs()[0]
    fp_output, int_output = fp_session.get_outputs()[0], int_session.get_outputs()[0]
    if (int_input.name != fp_input.name or int_input.shape != fp_input.shape
            or int_input.type != fp_input.type or int_output.name != fp_output.name
            or int_output.shape != fp_output.shape):
        raise ValueError("INT8 model breaks the FP32/Android input-output contract")

    sets = records_for_evaluation(args.phone_root, args.phone_manifest, "val")
    reports = {}
    predictions = []
    max_probability_diff = 0.0
    for set_name, samples in sets.items():
        by_model = {"fp32": [], "int8": []}
        same_top1 = 0
        for path, expected in samples:
            tensor = preprocess_image(path)
            fp = fp_session.run([fp_output.name], {fp_input.name: tensor})[0][0]
            quantized = int_session.run([int_output.name], {int_input.name: tensor})[0][0]
            if not np.isclose(float(quantized.sum()), 1.0, atol=1e-5):
                raise ValueError(f"INT8 outputs are not probabilities: {path}")
            max_probability_diff = max(max_probability_diff, float(np.max(np.abs(fp - quantized))))
            same_top1 += int(int(np.argmax(fp)) == int(np.argmax(quantized)))
            for model_name, values in (("fp32", fp), ("int8", quantized)):
                entry = {"expected": expected, **decision(values)}
                by_model[model_name].append(entry)
                predictions.append({"set": set_name, "model": model_name, "image": str(path), **entry})
        reports[set_name] = {
            "image_count": len(samples),
            "fp32": summarize(by_model["fp32"]),
            "int8": summarize(by_model["int8"]),
            "fp32_int8_top1_agreement": same_top1 / len(samples),
        }

    healthy_fp = reports["phone_val"]["fp32"]["by_class"]["healthy"]["disease_actions"]
    healthy_int = reports["phone_val"]["int8"]["by_class"]["healthy"]["disease_actions"]
    late_fp = reports["phone_val"]["fp32"]["by_class"]["Late_blight"]["accepted_correct"]
    late_int = reports["phone_val"]["int8"]["by_class"]["Late_blight"]["accepted_correct"]
    pv_fp = sum(row["top1_correct"] for row in reports["plantvillage_val"]["fp32"]["by_class"].values())
    pv_int = sum(row["top1_correct"] for row in reports["plantvillage_val"]["int8"]["by_class"].values())
    quality_gate_passed = healthy_int <= healthy_fp and late_int >= late_fp - 1 and pv_int >= pv_fp - 1

    contract = {
        "model": {"file": INT8.name, "sha256": sha256(INT8), "format": "ONNX static INT8 QDQ",
                  "source_fp32_sha256": sha256(FP32), "source_best_pt_sha256": pt_hash},
        "calibration": {"split": "train", "seed": SEED, "count": len(selected),
                        "by_source_class": dict(sorted(Counter(f"{source}/{cls}" for _, cls, source in selected).items())),
                        "preprocess_max_abs_diff": max_preprocess_diff,
                        "manifest": CALIBRATION_MANIFEST.name},
        "quantization": {"format": "QDQ", "activation": "QInt8", "weight": "QInt8",
                         "per_channel": True, "calibrate_method": "MinMax",
                         "qdq_nodes": {key: node_counts[key] for key in ("QuantizeLinear", "DequantizeLinear")},
                         "softmax_excluded": True},
        "input": fp32_contract["input"], "output": fp32_contract["output"],
        "classes": list(CLASSES), "threshold": THRESHOLD,
        "validation_comparison": reports,
        "max_fp32_int8_probability_difference": max_probability_diff,
        "quality_gate_passed": quality_gate_passed,
        "holdout_evaluated_for_int8": False,
        "ready_for_android_rollout": False,
        "automatic_rag_allowed": False,
    }
    with CALIBRATION_MANIFEST.open("x", encoding="utf-8", newline="") as target:
        writer = csv.DictWriter(target, fieldnames=["relative_path", "class_name", "source", "sha256"])
        writer.writeheader()
        writer.writerows({"relative_path": str(path.relative_to(DATASET if source.startswith("PlantVillage") else args.phone_root)),
                          "class_name": cls, "source": source, "sha256": sha256(path)}
                         for path, cls, source in selected)
    contract["calibration"]["manifest_sha256"] = sha256(CALIBRATION_MANIFEST)
    with VAL_PREDICTIONS.open("x", encoding="utf-8", newline="") as target:
        writer = csv.DictWriter(target, fieldnames=list(predictions[0]))
        writer.writeheader()
        writer.writerows(predictions)
    INT8_CONTRACT.write_text(json.dumps(contract, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(contract, ensure_ascii=False, indent=2))
    print(f"Experimental Android INT8: {INT8}")


if __name__ == "__main__":
    main()
