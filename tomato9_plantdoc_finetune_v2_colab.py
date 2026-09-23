"""Controlled tomato9 v2 fine-tuning using train and validation only.

The v1 combined dataset is used as an audited source. PlantDoc train classes are
balanced by deterministic replay, while validation remains byte-for-byte the
same. The script never opens either test split.
"""

from collections import Counter, defaultdict
from importlib.metadata import PackageNotFoundError, version
from pathlib import Path
import argparse
import csv
import hashlib
import json
import platform
import shutil
import subprocess
import sys


ULTRALYTICS_VERSION = "8.4.150"
SEED = 42
IMAGE_SIZE = 224
BATCH_SIZE = 32
PLANTDOC_TRAIN_TARGET_PER_CLASS = 115
FULL_EPOCHS = 30
FULL_PATIENCE = 8
LEARNING_RATE = 0.0003
WEIGHT_DECAY = 0.0005
DROPOUT = 0.2
TARGET_ACCEPTED_ACCURACY = 0.90
MIN_ACCEPTED_PLANTDOC = 20

DRIVE_ROOT = Path("/content/drive/MyDrive/AgroAI")
V1_ROOT = Path("/content/tomato9_plantdoc_finetune")
V2_ROOT = Path("/content/tomato9_plantdoc_finetune_v2")
BASELINE_WEIGHTS = DRIVE_ROOT / "runs/tomato9_baseline/weights/best.pt"
RUNS_ROOT = DRIVE_ROOT / "runs"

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
REAL_PLANTDOC_CLASSES = [
    class_name for class_name in EXPECTED_CLASSES if class_name != "Target_Spot"
]


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("--prepare-only", action="store_true")
    parser.add_argument("--smoke", action="store_true")
    return parser.parse_args()


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def read_csv(path: Path) -> list[dict[str, str]]:
    with path.open(encoding="utf-8", newline="") as source:
        return list(csv.DictReader(source))


def copy_row(row: dict[str, str], output_relpath: str) -> None:
    source = V1_ROOT / row["output_relpath"]
    destination = V2_ROOT / output_relpath
    if not source.is_file():
        raise FileNotFoundError(source)
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source, destination)


def prepare_v2_dataset() -> dict[str, object]:
    config_path = V2_ROOT / "config.json"
    if config_path.is_file():
        config = json.loads(config_path.read_text(encoding="utf-8"))
        expected = {
            "seed": SEED,
            "classes": EXPECTED_CLASSES,
            "plantdoc_train_target_per_class": PLANTDOC_TRAIN_TARGET_PER_CLASS,
            "v1_manifest_sha256": file_sha256(V1_ROOT / "manifest.csv"),
            "test_used": False,
        }
        if any(config.get(key) != value for key, value in expected.items()):
            raise RuntimeError(f"Существующий v2 dataset несовместим: {config_path}")
        return config
    if V2_ROOT.exists():
        raise RuntimeError(f"Незавершённый v2 dataset уже существует: {V2_ROOT}")

    # This call creates or validates the audited v1 train/validation dataset.
    import tomato9_plantdoc_finetune_colab as v1

    v1_config = v1.prepare_combined_dataset()
    if v1_config.get("plantdoc_test_used") is not False:
        raise RuntimeError("v1 dataset нарушает test boundary")

    v1_manifest = V1_ROOT / "manifest.csv"
    rows = read_csv(v1_manifest)
    if not rows or any(row["output_split"] == "test" for row in rows):
        raise RuntimeError("v1 manifest пуст или содержит test")

    output_rows = []
    for row in rows:
        output_relpath = row["output_relpath"]
        copy_row(row, output_relpath)
        output_rows.append({**row, "replica_index": "0", "output_relpath": output_relpath})

    plantdoc_train = defaultdict(list)
    for row in rows:
        if row["output_split"] == "train" and row["source"] == "PlantDoc":
            plantdoc_train[row["class_name"]].append(row)

    for class_name in REAL_PLANTDOC_CLASSES:
        class_rows = sorted(
            plantdoc_train[class_name],
            key=lambda row: (row["sha256"], row["source_path"]),
        )
        if not class_rows:
            raise RuntimeError(f"Нет PlantDoc train для {class_name}")
        missing = PLANTDOC_TRAIN_TARGET_PER_CLASS - len(class_rows)
        if missing < 0:
            raise RuntimeError(
                f"PlantDoc train для {class_name} уже больше target: {len(class_rows)}"
            )
        for index in range(missing):
            row = class_rows[index % len(class_rows)]
            source_suffix = Path(row["output_relpath"]).suffix.lower()
            filename = f"pd_bal_{index + 1:03d}_{row['sha256'][:24]}{source_suffix}"
            output_relpath = (Path("train") / class_name / filename).as_posix()
            copy_row(row, output_relpath)
            output_rows.append({
                **row,
                "replica_index": str(index // len(class_rows) + 1),
                "output_relpath": output_relpath,
            })

    actual_classes = {
        split: sorted(path.name for path in (V2_ROOT / split).iterdir())
        for split in ("train", "val")
    }
    if any(classes != EXPECTED_CLASSES for classes in actual_classes.values()):
        raise RuntimeError(f"Неверные классы v2 dataset: {actual_classes}")

    counts = Counter(
        (row["output_split"], row["class_name"], row["source"])
        for row in output_rows
    )
    for class_name in REAL_PLANTDOC_CLASSES:
        if counts[("train", class_name, "PlantDoc")] != PLANTDOC_TRAIN_TARGET_PER_CLASS:
            raise RuntimeError(f"PlantDoc balancing не выполнен для {class_name}")

    manifest_path = V2_ROOT / "manifest.csv"
    with manifest_path.open("w", encoding="utf-8", newline="") as output:
        writer = csv.DictWriter(output, fieldnames=list(output_rows[0]))
        writer.writeheader()
        writer.writerows(sorted(
            output_rows,
            key=lambda row: (
                row["output_split"],
                row["class_name"],
                row["source"],
                row["output_relpath"],
            ),
        ))

    config = {
        "seed": SEED,
        "classes": EXPECTED_CLASSES,
        "plantdoc_train_target_per_class": PLANTDOC_TRAIN_TARGET_PER_CLASS,
        "v1_manifest_sha256": file_sha256(v1_manifest),
        "test_used": False,
        "counts": {
            f"{split}/{class_name}/{source}": count
            for (split, class_name, source), count in sorted(counts.items())
        },
    }
    config_path.write_text(
        json.dumps(config, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    return config


def ensure_training_environment() -> None:
    try:
        installed = version("ultralytics")
    except PackageNotFoundError:
        installed = None
    if installed != ULTRALYTICS_VERSION:
        subprocess.check_call([
            sys.executable,
            "-m",
            "pip",
            "install",
            f"ultralytics=={ULTRALYTICS_VERSION}",
        ])


def calibration_metrics(
    records: list[dict[str, object]],
    threshold: float,
) -> dict[str, object]:
    accepted = [
        record
        for record in records
        if float(record["confidence"]) >= threshold
        and record["predicted_class"] != "healthy"
    ]
    correct = sum(bool(record["correct"]) for record in accepted)
    return {
        "threshold": threshold,
        "accepted": len(accepted),
        "coverage": len(accepted) / len(records),
        "accepted_accuracy": correct / len(accepted) if accepted else None,
        "accepted_errors": len(accepted) - correct,
    }


def probability_metrics(records: list[dict[str, object]]) -> dict[str, float]:
    bin_count = 10
    ece = 0.0
    for index in range(bin_count):
        lower = index / bin_count
        upper = (index + 1) / bin_count
        members = [
            record
            for record in records
            if lower <= float(record["confidence"]) < upper
            or (index == bin_count - 1 and float(record["confidence"]) == 1.0)
        ]
        if not members:
            continue
        accuracy = sum(bool(record["correct"]) for record in members) / len(members)
        mean_confidence = sum(float(record["confidence"]) for record in members) / len(members)
        ece += len(members) / len(records) * abs(accuracy - mean_confidence)

    brier = 0.0
    for record in records:
        true_class = str(record["true_class"])
        brier += sum(
            (
                float(record[f"prob_{class_name}"])
                - (1.0 if class_name == true_class else 0.0)
            ) ** 2
            for class_name in EXPECTED_CLASSES
        )
    return {"ece_10_bins": ece, "multiclass_brier": brier / len(records)}


def evaluate_validation(model, save_dir: Path) -> dict[str, object]:
    import numpy as np
    from sklearn.metrics import accuracy_score, f1_score

    validation_rows = [
        row for row in read_csv(V2_ROOT / "manifest.csv")
        if row["output_split"] == "val"
    ]
    paths = [V2_ROOT / row["output_relpath"] for row in validation_rows]
    stream = model.predict(
        source=[str(path) for path in paths],
        imgsz=IMAGE_SIZE,
        batch=64,
        device=0,
        stream=True,
        verbose=False,
    )
    predictions = []
    for row, result in zip(validation_rows, stream, strict=True):
        probabilities = result.probs.data.detach().cpu().numpy()
        predicted_id = int(np.argmax(probabilities))
        predicted_class = EXPECTED_CLASSES[predicted_id]
        record = {
            "source": row["source"].lower(),
            "image_relpath": row["output_relpath"],
            "true_class": row["class_name"],
            "predicted_class": predicted_class,
            "confidence": float(probabilities[predicted_id]),
            "correct": predicted_class == row["class_name"],
        }
        for class_id, class_name in enumerate(EXPECTED_CLASSES):
            record[f"prob_{class_name}"] = float(probabilities[class_id])
        predictions.append(record)

    by_source = {
        source: [record for record in predictions if record["source"] == source]
        for source in ("plantdoc", "plantvillage")
    }
    if len(by_source["plantdoc"]) != 100 or len(by_source["plantvillage"]) != 180:
        raise RuntimeError("Неверный validation split по источникам")

    classification = {}
    for source, records in by_source.items():
        y_true = [EXPECTED_CLASSES.index(str(record["true_class"])) for record in records]
        y_pred = [EXPECTED_CLASSES.index(str(record["predicted_class"])) for record in records]
        classification[source] = {
            "image_count": len(records),
            "accuracy": float(accuracy_score(y_true, y_pred)),
            "macro_f1": float(f1_score(
                y_true,
                y_pred,
                labels=list(range(len(EXPECTED_CLASSES))),
                average="macro",
                zero_division=0,
            )),
            **probability_metrics(records),
        }

    threshold_rows = []
    for threshold_value in np.arange(0.50, 1.00, 0.01):
        threshold = round(float(threshold_value), 2)
        row = {"threshold": threshold}
        for source, records in by_source.items():
            metrics = calibration_metrics(records, threshold)
            for key in ("accepted", "coverage", "accepted_accuracy", "accepted_errors"):
                row[f"{source}_{key}"] = metrics[key]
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

    output_root = save_dir / "validation_gate"
    output_root.mkdir()
    with (output_root / "predictions.csv").open(
        "w", encoding="utf-8", newline=""
    ) as output:
        writer = csv.DictWriter(output, fieldnames=list(predictions[0]))
        writer.writeheader()
        writer.writerows(predictions)
    with (output_root / "thresholds.csv").open(
        "w", encoding="utf-8", newline=""
    ) as output:
        writer = csv.DictWriter(output, fieldnames=list(threshold_rows[0]))
        writer.writeheader()
        writer.writerows(threshold_rows)

    summary = {
        "test_evaluated": False,
        "policy": {
            "target_accepted_accuracy": TARGET_ACCEPTED_ACCURACY,
            "minimum_accepted_plantdoc": MIN_ACCEPTED_PLANTDOC,
            "healthy_predictions_are_not_actions": True,
        },
        "classification": classification,
        "selected_threshold": selected,
        "passed": selected is not None,
    }
    (output_root / "summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    return summary


def main() -> None:
    arguments = parse_args()
    dataset_config = prepare_v2_dataset()
    print(json.dumps(dataset_config, ensure_ascii=False, indent=2))
    if arguments.prepare_only:
        print("v2 dataset проверен; обучение не запускалось.")
        return

    if file_sha256(BASELINE_WEIGHTS) != BASELINE_WEIGHTS_SHA256:
        raise RuntimeError("PlantVillage baseline best.pt SHA-256 не совпал")
    ensure_training_environment()

    import torch
    import ultralytics
    from ultralytics import YOLO

    if not torch.cuda.is_available():
        raise RuntimeError("CUDA недоступна")

    epochs = 2 if arguments.smoke else FULL_EPOCHS
    patience = 2 if arguments.smoke else FULL_PATIENCE
    run_name = (
        "tomato9_plantdoc_candidate_v2_smoke"
        if arguments.smoke
        else "tomato9_plantdoc_candidate_v2"
    )
    model = YOLO(str(BASELINE_WEIGHTS))
    model.train(
        data=str(V2_ROOT),
        epochs=epochs,
        imgsz=IMAGE_SIZE,
        batch=BATCH_SIZE,
        patience=patience,
        seed=SEED,
        deterministic=True,
        device=0,
        optimizer="AdamW",
        lr0=LEARNING_RATE,
        weight_decay=WEIGHT_DECAY,
        dropout=DROPOUT,
        project=str(RUNS_ROOT),
        name=run_name,
        exist_ok=False,
        save=True,
        plots=True,
        verbose=True,
    )

    save_dir = Path(model.trainer.save_dir)
    environment = {
        "purpose": "v2 smoke" if arguments.smoke else "PlantDoc candidate v2",
        "python": platform.python_version(),
        "pytorch": torch.__version__,
        "ultralytics": ultralytics.__version__,
        "cuda_runtime": torch.version.cuda,
        "gpu": torch.cuda.get_device_name(0),
        "baseline_weights_sha256": BASELINE_WEIGHTS_SHA256,
        "epochs": epochs,
        "patience": patience,
        "optimizer": "AdamW",
        "lr0": LEARNING_RATE,
        "weight_decay": WEIGHT_DECAY,
        "dropout": DROPOUT,
        "imgsz": IMAGE_SIZE,
        "batch": BATCH_SIZE,
        "seed": SEED,
        "dataset_config": dataset_config,
        "test_evaluated": False,
        "model_names": model.names,
    }
    (save_dir / "environment.json").write_text(
        json.dumps(environment, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )

    if arguments.smoke:
        print(f"v2 smoke завершён: {save_dir}")
        return

    best_model = YOLO(str(save_dir / "weights/best.pt"))
    validation_summary = evaluate_validation(best_model, save_dir)
    print(json.dumps(validation_summary, ensure_ascii=False, indent=2))
    print(f"v2 run завершён: {save_dir}")
    if validation_summary["passed"]:
        print("Validation gate пройден. Test всё ещё не открывался.")
    else:
        print("Validation gate не пройден. Test запускать нельзя.")


if __name__ == "__main__":
    main()
