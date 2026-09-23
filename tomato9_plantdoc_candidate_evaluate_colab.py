"""Compare the PlantDoc candidate with the baseline on untouched test splits."""

from collections import Counter
import csv
import hashlib
import json
from pathlib import Path

import numpy as np
from sklearn.metrics import accuracy_score, classification_report, confusion_matrix, f1_score
import torch
from ultralytics import YOLO


DRIVE_ROOT = Path("/content/drive/MyDrive/AgroAI")
PLANTDOC_ROOT = Path("/content/plantdoc_tomato")
PLANTVILLAGE_ROOT = Path("/content/tomato9")
PLANTVILLAGE_MANIFEST = DRIVE_ROOT / "datasets/tomato9_manifest.csv"
BASELINE_WEIGHTS = DRIVE_ROOT / "runs/tomato9_baseline/weights/best.pt"
CANDIDATE_ROOT = DRIVE_ROOT / "runs/tomato9_plantdoc_candidate"
CANDIDATE_WEIGHTS = CANDIDATE_ROOT / "weights/best.pt"
OUTPUT_ROOT = CANDIDATE_ROOT / "test_comparison"

IMAGE_SIZE = 224
BATCH_SIZE = 64
CONFIDENCE_THRESHOLD = 0.90
PLANTDOC_COMMIT = "5467f6012d78d1c446145d5f582da6096f852ae8"
PLANTDOC_ACCEPTED_FILES = 728
PLANTVILLAGE_MANIFEST_SHA256 = (
    "a181691bf0b2f61c08038ebeaa98f5fd6537c5875d922c935435e83e884f758f"
)
BASELINE_WEIGHTS_SHA256 = (
    "980a2003c95e2e47ea2ff4b3c7282c5bc7a359e86502e86b5a91d9775453ca62"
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
PLANTDOC_TEST_COUNTS = {
    "Bacterial_spot": 7,
    "Early_blight": 9,
    "Late_blight": 9,
    "Leaf_Mold": 6,
    "Septoria_leaf_spot": 10,
    "Tomato_Yellow_Leaf_Curl_Virus": 5,
    "Tomato_mosaic_virus": 10,
    "healthy": 8,
}
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".bmp", ".webp"}


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def read_csv(path: Path) -> list[dict[str, str]]:
    with path.open(encoding="utf-8", newline="") as source:
        return list(csv.DictReader(source))


def collect_test_sets() -> dict[str, list[tuple[Path, str]]]:
    plantdoc_summary_path = PLANTDOC_ROOT / "summary.json"
    if not plantdoc_summary_path.is_file():
        raise FileNotFoundError(plantdoc_summary_path)
    plantdoc_summary = json.loads(plantdoc_summary_path.read_text(encoding="utf-8"))
    if (
        plantdoc_summary.get("source_commit") != PLANTDOC_COMMIT
        or plantdoc_summary.get("accepted_files") != PLANTDOC_ACCEPTED_FILES
    ):
        raise RuntimeError("PlantDoc dataset не совпал с проверенным snapshot")

    plantdoc_test_root = PLANTDOC_ROOT / "dataset/test"
    plantdoc_paths = sorted(
        path
        for path in plantdoc_test_root.rglob("*")
        if path.is_file() and path.suffix.lower() in IMAGE_EXTENSIONS
    )
    plantdoc_counts = Counter(path.parent.name for path in plantdoc_paths)
    if dict(sorted(plantdoc_counts.items())) != PLANTDOC_TEST_COUNTS:
        raise RuntimeError(f"Неожиданный PlantDoc test: {dict(plantdoc_counts)}")

    if file_sha256(PLANTVILLAGE_MANIFEST) != PLANTVILLAGE_MANIFEST_SHA256:
        raise RuntimeError("PlantVillage manifest SHA-256 не совпал")
    plantvillage_rows = [
        row for row in read_csv(PLANTVILLAGE_MANIFEST) if row["split"] == "test"
    ]
    if len(plantvillage_rows) != 2_148:
        raise RuntimeError(f"Неожиданный PlantVillage test: {len(plantvillage_rows)}")

    plantvillage_records = []
    for row in plantvillage_rows:
        path = PLANTVILLAGE_ROOT / row["output_relpath"]
        if not path.is_file():
            raise FileNotFoundError(path)
        plantvillage_records.append((path, row["class_name"]))

    return {
        "plantdoc": [(path, path.parent.name) for path in plantdoc_paths],
        "plantvillage": plantvillage_records,
    }


def evaluate(
    model: YOLO,
    records: list[tuple[Path, str]],
    output_root: Path,
) -> dict[str, object]:
    class_to_id = {name: index for index, name in enumerate(EXPECTED_CLASSES)}
    predictions = []
    stream = model.predict(
        source=[str(path) for path, _ in records],
        imgsz=IMAGE_SIZE,
        batch=BATCH_SIZE,
        device=0,
        stream=True,
        verbose=False,
    )
    for (image_path, true_class), result in zip(records, stream, strict=True):
        probabilities = result.probs.data.detach().cpu().numpy()
        predicted_id = int(np.argmax(probabilities))
        true_id = class_to_id[true_class]
        predictions.append({
            "image_path": str(image_path),
            "true_id": true_id,
            "true_class": true_class,
            "predicted_id": predicted_id,
            "predicted_class": EXPECTED_CLASSES[predicted_id],
            "confidence": float(probabilities[predicted_id]),
            "correct": predicted_id == true_id,
        })

    y_true = np.array([row["true_id"] for row in predictions], dtype=np.int64)
    y_pred = np.array([row["predicted_id"] for row in predictions], dtype=np.int64)
    confidence = np.array([row["confidence"] for row in predictions])
    correct = y_true == y_pred
    accepted = confidence >= CONFIDENCE_THRESHOLD
    labels = list(range(len(EXPECTED_CLASSES)))
    supported_labels = sorted(set(y_true.tolist()))
    report = classification_report(
        y_true,
        y_pred,
        labels=labels,
        target_names=EXPECTED_CLASSES,
        output_dict=True,
        zero_division=0,
    )
    matrix = confusion_matrix(y_true, y_pred, labels=labels)

    output_root.mkdir(parents=True)
    with (output_root / "predictions.csv").open(
        "w", encoding="utf-8", newline=""
    ) as output:
        writer = csv.DictWriter(output, fieldnames=list(predictions[0]))
        writer.writeheader()
        writer.writerows(predictions)
    with (output_root / "confusion_matrix.csv").open(
        "w", encoding="utf-8", newline=""
    ) as output:
        writer = csv.writer(output)
        writer.writerow(["true/predicted", *EXPECTED_CLASSES])
        for class_name, row in zip(EXPECTED_CLASSES, matrix, strict=True):
            writer.writerow([class_name, *row.tolist()])

    accepted_count = int(accepted.sum())
    return {
        "image_count": len(predictions),
        "accuracy": float(accuracy_score(y_true, y_pred)),
        "macro_f1_all_nine_outputs": float(report["macro avg"]["f1-score"]),
        "macro_f1_supported_classes": float(f1_score(
            y_true,
            y_pred,
            labels=supported_labels,
            average="macro",
            zero_division=0,
        )),
        "weighted_f1": float(report["weighted avg"]["f1-score"]),
        "confidence_threshold": CONFIDENCE_THRESHOLD,
        "coverage": float(accepted.mean()),
        "accepted_accuracy": (
            float(correct[accepted].mean()) if accepted_count else None
        ),
        "accepted_errors": int((accepted & ~correct).sum()),
        "per_class": {
            class_name: report[class_name] for class_name in EXPECTED_CLASSES
        },
    }


def model_class_names(model: YOLO) -> list[str]:
    if isinstance(model.names, dict):
        return [model.names[index] for index in sorted(model.names)]
    return list(model.names)


def main() -> None:
    if OUTPUT_ROOT.exists():
        raise FileExistsError(f"Evaluation уже существует: {OUTPUT_ROOT}")
    if file_sha256(BASELINE_WEIGHTS) != BASELINE_WEIGHTS_SHA256:
        raise RuntimeError("Baseline weights SHA-256 не совпал")
    if not CANDIDATE_WEIGHTS.is_file():
        raise FileNotFoundError(CANDIDATE_WEIGHTS)

    test_sets = collect_test_sets()
    weights = {
        "baseline": BASELINE_WEIGHTS,
        "candidate": CANDIDATE_WEIGHTS,
    }
    results = {}
    model_hashes = {}
    for model_name, weights_path in weights.items():
        model = YOLO(str(weights_path))
        if model_class_names(model) != EXPECTED_CLASSES:
            raise RuntimeError(f"Неверные классы модели: {model_name}")
        model_hashes[model_name] = file_sha256(weights_path)
        results[model_name] = {}
        for dataset_name, records in test_sets.items():
            results[model_name][dataset_name] = evaluate(
                model,
                records,
                OUTPUT_ROOT / model_name / dataset_name,
            )
        del model
        torch.cuda.empty_cache()

    summary = {
        "test_evaluated": True,
        "model_sha256": model_hashes,
        "results": results,
        "deltas_candidate_minus_baseline": {
            dataset_name: {
                metric: (
                    results["candidate"][dataset_name][metric]
                    - results["baseline"][dataset_name][metric]
                )
                for metric in (
                    "accuracy",
                    "macro_f1_all_nine_outputs",
                    "macro_f1_supported_classes",
                    "weighted_f1",
                    "coverage",
                    "accepted_accuracy",
                )
            }
            for dataset_name in test_sets
        },
    }
    summary_path = OUTPUT_ROOT / "summary.json"
    summary_path.write_text(
        json.dumps(summary, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )

    compact = {
        model_name: {
            dataset_name: {
                "accuracy": metrics["accuracy"],
                "macro_f1": metrics["macro_f1_supported_classes"],
                "coverage_at_0_90": metrics["coverage"],
                "accepted_accuracy": metrics["accepted_accuracy"],
            }
            for dataset_name, metrics in datasets.items()
        }
        for model_name, datasets in results.items()
    }
    print(json.dumps(compact, ensure_ascii=False, indent=2))
    print(f"Полный отчёт: {summary_path}")


if __name__ == "__main__":
    main()
