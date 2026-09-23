"""Select the candidate confidence threshold using validation data only."""

import csv
import hashlib
import json
from pathlib import Path

import numpy as np
from ultralytics import YOLO


DRIVE_ROOT = Path("/content/drive/MyDrive/AgroAI")
COMBINED_ROOT = Path("/content/tomato9_plantdoc_finetune")
CANDIDATE_ROOT = DRIVE_ROOT / "runs/tomato9_plantdoc_candidate"
CANDIDATE_WEIGHTS = CANDIDATE_ROOT / "weights/best.pt"
TEST_COMPARISON_ROOT = CANDIDATE_ROOT / "test_comparison/candidate"
OUTPUT_ROOT = CANDIDATE_ROOT / "calibration"

EXPECTED_CANDIDATE_SHA256 = (
    "1fe3dfb1d8f1f2299fe91c0d170b0cc9b17542b32367b2fb8cda69d21cd72dc9"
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
IMAGE_SIZE = 224
BATCH_SIZE = 64
TARGET_ACCEPTED_ACCURACY = 0.90
MIN_ACCEPTED_PLANTDOC = 20


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def read_csv(path: Path) -> list[dict[str, str]]:
    with path.open(encoding="utf-8", newline="") as source:
        return list(csv.DictReader(source))


def action_metrics(records: list[dict[str, object]], threshold: float) -> dict[str, object]:
    confidence = np.array([float(record["confidence"]) for record in records])
    correct = np.array([bool(record["correct"]) for record in records])
    predicted_disease = np.array([
        record["predicted_class"] != "healthy" for record in records
    ])
    accepted = (confidence >= threshold) & predicted_disease
    accepted_count = int(accepted.sum())
    return {
        "threshold": threshold,
        "image_count": len(records),
        "accepted": accepted_count,
        "coverage": float(accepted.mean()),
        "accepted_accuracy": (
            float(correct[accepted].mean()) if accepted_count else None
        ),
        "accepted_errors": int((accepted & ~correct).sum()),
    }


def parse_saved_predictions(path: Path) -> list[dict[str, object]]:
    records = read_csv(path)
    return [
        {
            "confidence": float(record["confidence"]),
            "predicted_class": record["predicted_class"],
            "correct": record["correct"].lower() == "true",
        }
        for record in records
    ]


def main() -> None:
    if OUTPUT_ROOT.exists():
        raise FileExistsError(f"Calibration уже существует: {OUTPUT_ROOT}")
    if file_sha256(CANDIDATE_WEIGHTS) != EXPECTED_CANDIDATE_SHA256:
        raise RuntimeError("Candidate weights SHA-256 не совпал")

    manifest_path = COMBINED_ROOT / "manifest.csv"
    validation_rows = [
        row for row in read_csv(manifest_path) if row["output_split"] == "val"
    ]
    if len(validation_rows) != 280:
        raise RuntimeError(f"Ожидалось 280 validation-файлов, найдено {len(validation_rows)}")

    model = YOLO(str(CANDIDATE_WEIGHTS))
    names = (
        [model.names[index] for index in sorted(model.names)]
        if isinstance(model.names, dict)
        else list(model.names)
    )
    if names != EXPECTED_CLASSES:
        raise RuntimeError(f"Неверные классы модели: {names}")

    paths = [COMBINED_ROOT / row["output_relpath"] for row in validation_rows]
    for path in paths:
        if not path.is_file():
            raise FileNotFoundError(path)

    predictions = []
    stream = model.predict(
        source=[str(path) for path in paths],
        imgsz=IMAGE_SIZE,
        batch=BATCH_SIZE,
        device=0,
        stream=True,
        verbose=False,
    )
    for row, result in zip(validation_rows, stream, strict=True):
        probabilities = result.probs.data.detach().cpu().numpy()
        predicted_id = int(np.argmax(probabilities))
        true_class = row["class_name"]
        predictions.append({
            "source": row["source"].lower(),
            "true_class": true_class,
            "predicted_class": EXPECTED_CLASSES[predicted_id],
            "confidence": float(probabilities[predicted_id]),
            "correct": EXPECTED_CLASSES[predicted_id] == true_class,
        })

    plantdoc_validation = [
        record for record in predictions if record["source"] == "plantdoc"
    ]
    plantvillage_validation = [
        record for record in predictions if record["source"] == "plantvillage"
    ]
    if len(plantdoc_validation) != 100 or len(plantvillage_validation) != 180:
        raise RuntimeError("Неверный состав validation по источникам")

    threshold_rows = []
    for threshold in np.arange(0.50, 1.00, 0.01):
        value = round(float(threshold), 2)
        row = {"threshold": value}
        for name, records in (
            ("plantdoc", plantdoc_validation),
            ("plantvillage", plantvillage_validation),
        ):
            metrics = action_metrics(records, value)
            row[f"{name}_accepted"] = metrics["accepted"]
            row[f"{name}_coverage"] = metrics["coverage"]
            row[f"{name}_accepted_accuracy"] = metrics["accepted_accuracy"]
            row[f"{name}_accepted_errors"] = metrics["accepted_errors"]
        threshold_rows.append(row)

    eligible = [
        row
        for row in threshold_rows
        if row["plantdoc_accepted"] >= MIN_ACCEPTED_PLANTDOC
        and row["plantdoc_accepted_accuracy"] >= TARGET_ACCEPTED_ACCURACY
    ]
    selected = max(
        eligible,
        key=lambda row: (row["plantdoc_accepted"], -row["threshold"]),
        default=None,
    )

    OUTPUT_ROOT.mkdir(parents=True)
    with (OUTPUT_ROOT / "validation_predictions.csv").open(
        "w", encoding="utf-8", newline=""
    ) as output:
        writer = csv.DictWriter(output, fieldnames=list(predictions[0]))
        writer.writeheader()
        writer.writerows(predictions)
    with (OUTPUT_ROOT / "thresholds.csv").open(
        "w", encoding="utf-8", newline=""
    ) as output:
        writer = csv.DictWriter(output, fieldnames=list(threshold_rows[0]))
        writer.writeheader()
        writer.writerows(threshold_rows)

    test_results = None
    if selected is not None:
        threshold = float(selected["threshold"])
        test_results = {
            dataset: action_metrics(
                parse_saved_predictions(
                    TEST_COMPARISON_ROOT / dataset / "predictions.csv"
                ),
                threshold,
            )
            for dataset in ("plantdoc", "plantvillage")
        }

    summary = {
        "selection_data": "validation only",
        "policy": {
            "target_accepted_accuracy": TARGET_ACCEPTED_ACCURACY,
            "minimum_accepted_plantdoc": MIN_ACCEPTED_PLANTDOC,
            "healthy_predictions_are_not_actions": True,
        },
        "selected_validation_metrics": selected,
        "test_metrics_at_selected_threshold": test_results,
    }
    summary_path = OUTPUT_ROOT / "summary.json"
    summary_path.write_text(
        json.dumps(summary, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    print(f"Полный отчёт: {summary_path}")


if __name__ == "__main__":
    main()
