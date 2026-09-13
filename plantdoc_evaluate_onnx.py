"""Evaluate the exported tomato9 ONNX model on cleaned PlantDoc test images."""

from pathlib import Path
import argparse
import csv
import hashlib
import json
import os
from collections import Counter

import numpy as np
import onnxruntime as ort
from PIL import Image
from sklearn.metrics import accuracy_score, classification_report, confusion_matrix, f1_score


DATASET_ROOT = Path(
    os.environ.get("PLANTDOC_DATASET", "/content/plantdoc_tomato/dataset")
)
MODEL_PATH = Path(os.environ.get(
    "TOMATO9_ONNX",
    "/content/drive/MyDrive/AgroAI/runs/tomato9_baseline/export/"
    "tomato9_yolo26n_cls_int8_qdq.onnx",
))
OUTPUT_ROOT = Path(
    os.environ.get("PLANTDOC_EVAL_OUTPUT", "/content/plantdoc_tomato/evaluation")
)

IMAGE_SIZE = 224
CONFIDENCE_THRESHOLD = 0.90
EXPECTED_ONNX_RUNTIME_VERSION = "1.29.0"
EXPECTED_PLANTDOC_COMMIT = "5467f6012d78d1c446145d5f582da6096f852ae8"
EXPECTED_PLANTDOC_ACCEPTED_FILES = 728
EXPECTED_MODEL_SHA256 = (
    "7d9e0335e658524b8f74c3e556d18c0e3adbcdfd005f0756113e81c572c160ba"
)
EXPECTED_CLASSES = [
    "Bacterial_spot",
    "Early_blight",
    "Late_blight",
    "Leaf_Mold",
    "Septoria_leaf_spot",
    "Target_Spot",
    "Tomato_Yellow_Leaf_Curl_Virus",
    "Tomato_mosaic_virus",
    "healthy",
]
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp", ".bmp"}
EXPECTED_TEST_CLASS_COUNTS = {
    "Bacterial_spot": 7,
    "Early_blight": 9,
    "Late_blight": 9,
    "Leaf_Mold": 6,
    "Septoria_leaf_spot": 10,
    "Tomato_Yellow_Leaf_Curl_Virus": 5,
    "Tomato_mosaic_virus": 10,
    "healthy": 8,
}


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def preprocess(path: Path) -> np.ndarray:
    with Image.open(path) as source:
        image = source.convert("RGB")
    scale = IMAGE_SIZE / min(image.width, image.height)
    resized_width = int(image.width * scale)
    resized_height = int(image.height * scale)
    image = image.resize(
        (resized_width, resized_height),
        Image.Resampling.BILINEAR,
    )
    left = round((resized_width - IMAGE_SIZE) / 2)
    top = round((resized_height - IMAGE_SIZE) / 2)
    image = image.crop((left, top, left + IMAGE_SIZE, top + IMAGE_SIZE))
    array = np.asarray(image, dtype=np.float32) / 255.0
    return np.transpose(array, (2, 0, 1))[None, ...]


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dataset", type=Path, default=DATASET_ROOT)
    parser.add_argument("--model", type=Path, default=MODEL_PATH)
    parser.add_argument("--output", type=Path, default=OUTPUT_ROOT)
    return parser.parse_args()


def main() -> None:
    global DATASET_ROOT, MODEL_PATH, OUTPUT_ROOT
    arguments = parse_args()
    DATASET_ROOT = arguments.dataset
    MODEL_PATH = arguments.model
    OUTPUT_ROOT = arguments.output

    if ort.__version__ != EXPECTED_ONNX_RUNTIME_VERSION:
        raise RuntimeError(
            f"Ожидался ONNX Runtime {EXPECTED_ONNX_RUNTIME_VERSION}, "
            f"получен {ort.__version__}"
        )

    test_root = DATASET_ROOT / "test"
    if not test_root.is_dir():
        raise FileNotFoundError(f"Не найден PlantDoc test: {test_root}")
    summary_path = DATASET_ROOT.parent / "summary.json"
    if not summary_path.is_file():
        raise FileNotFoundError(f"Не найден PlantDoc audit summary: {summary_path}")
    dataset_summary = json.loads(summary_path.read_text(encoding="utf-8"))
    if (
        dataset_summary.get("source_commit") != EXPECTED_PLANTDOC_COMMIT
        or dataset_summary.get("accepted_files") != EXPECTED_PLANTDOC_ACCEPTED_FILES
    ):
        raise RuntimeError("PlantDoc dataset не совпал с проверенным audit snapshot")
    if not MODEL_PATH.is_file():
        raise FileNotFoundError(f"Не найдена ONNX-модель: {MODEL_PATH}")
    actual_model_sha256 = file_sha256(MODEL_PATH)
    if actual_model_sha256 != EXPECTED_MODEL_SHA256:
        raise RuntimeError(
            "Проверяется не выбранная INT8-модель: "
            f"ожидался {EXPECTED_MODEL_SHA256}, получен {actual_model_sha256}"
        )
    if OUTPUT_ROOT.exists():
        raise FileExistsError(f"Evaluation output уже существует: {OUTPUT_ROOT}")

    session = ort.InferenceSession(
        str(MODEL_PATH),
        providers=["CPUExecutionProvider"],
    )
    input_meta = session.get_inputs()
    output_meta = session.get_outputs()
    if (
        len(input_meta) != 1
        or input_meta[0].name != "images"
        or input_meta[0].shape != [1, 3, IMAGE_SIZE, IMAGE_SIZE]
        or len(output_meta) != 1
        or output_meta[0].name != "output0"
        or output_meta[0].shape != [1, len(EXPECTED_CLASSES)]
    ):
        raise RuntimeError("ONNX input/output contract не совпал с tomato9")

    class_to_id = {name: index for index, name in enumerate(EXPECTED_CLASSES)}
    image_paths = sorted(
        path
        for path in test_root.rglob("*")
        if path.is_file() and path.suffix.lower() in IMAGE_EXTENSIONS
    )
    actual_test_class_counts = Counter(path.parent.name for path in image_paths)
    if dict(sorted(actual_test_class_counts.items())) != EXPECTED_TEST_CLASS_COUNTS:
        raise RuntimeError(
            "PlantDoc test counts не совпали с проверенным split: "
            f"{dict(sorted(actual_test_class_counts.items()))}"
        )
    records = []
    for index, image_path in enumerate(image_paths, start=1):
        true_class = image_path.parent.name
        if true_class not in class_to_id:
            raise RuntimeError(f"Неожиданный PlantDoc-класс: {true_class}")
        probabilities = session.run(
            [output_meta[0].name],
            {input_meta[0].name: preprocess(image_path)},
        )[0][0]
        if not np.isclose(probabilities.sum(), 1.0, atol=1e-5):
            raise RuntimeError(f"Выход не является probabilities: {image_path}")
        predicted_id = int(np.argmax(probabilities))
        confidence = float(probabilities[predicted_id])
        records.append({
            "image_relpath": image_path.relative_to(DATASET_ROOT).as_posix(),
            "true_id": class_to_id[true_class],
            "true_class": true_class,
            "predicted_id": predicted_id,
            "predicted_class": EXPECTED_CLASSES[predicted_id],
            "confidence": confidence,
            "accepted_at_0_90": confidence >= CONFIDENCE_THRESHOLD,
            "correct": predicted_id == class_to_id[true_class],
        })
        if index % 25 == 0:
            print(f"Оценено изображений: {index}/{len(image_paths)}")

    y_true = np.array([int(record["true_id"]) for record in records])
    y_pred = np.array([int(record["predicted_id"]) for record in records])
    accepted = np.array([bool(record["accepted_at_0_90"]) for record in records])
    correct = y_true == y_pred
    labels = list(range(len(EXPECTED_CLASSES)))
    report = classification_report(
        y_true,
        y_pred,
        labels=labels,
        target_names=EXPECTED_CLASSES,
        output_dict=True,
        zero_division=0,
    )
    matrix = confusion_matrix(y_true, y_pred, labels=labels)
    supported_labels = sorted(set(y_true.tolist()))

    OUTPUT_ROOT.mkdir(parents=True)
    with (OUTPUT_ROOT / "predictions.csv").open(
        "w", encoding="utf-8", newline=""
    ) as output:
        writer = csv.DictWriter(output, fieldnames=list(records[0]))
        writer.writeheader()
        writer.writerows(records)
    with (OUTPUT_ROOT / "confusion_matrix.csv").open(
        "w", encoding="utf-8", newline=""
    ) as output:
        writer = csv.writer(output)
        writer.writerow(["true/predicted", *EXPECTED_CLASSES])
        for class_name, row in zip(EXPECTED_CLASSES, matrix, strict=True):
            writer.writerow([class_name, *row.tolist()])

    accepted_count = int(accepted.sum())
    summary = {
        "dataset": "PlantDoc cleaned official test",
        "image_count": len(records),
        "model_sha256": actual_model_sha256,
        "onnxruntime": ort.__version__,
        "accuracy": float(accuracy_score(y_true, y_pred)),
        "macro_f1_all_nine_outputs": float(report["macro avg"]["f1-score"]),
        "macro_f1_supported_plantdoc_classes": float(f1_score(
            y_true,
            y_pred,
            labels=supported_labels,
            average="macro",
            zero_division=0,
        )),
        "weighted_f1": float(report["weighted avg"]["f1-score"]),
        "confidence_threshold": CONFIDENCE_THRESHOLD,
        "accepted": accepted_count,
        "rejected": int((~accepted).sum()),
        "coverage": float(accepted.mean()),
        "accepted_accuracy": (
            float(correct[accepted].mean()) if accepted_count else None
        ),
        "accepted_errors": int((accepted & ~correct).sum()),
        "per_class": {
            class_name: report[class_name]
            for class_name in EXPECTED_CLASSES
        },
    }
    (OUTPUT_ROOT / "summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    print(json.dumps(summary, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
