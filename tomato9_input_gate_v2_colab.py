from __future__ import annotations

import argparse
import csv
import hashlib
import json
import platform
import shutil
import subprocess
import sys
from collections import Counter, defaultdict
from importlib.metadata import PackageNotFoundError, version
from pathlib import Path

import tomato9_input_gate_challenge_colab as open_images


ULTRALYTICS_VERSION = "8.4.150"
SEED = 42
IMAGE_SIZE = 160
BATCH_SIZE = 64
FULL_EPOCHS = 20
FULL_PATIENCE = 5
OPEN_IMAGES_TRAIN_MAX_PER_CLASS = 150
OPEN_IMAGES_TRAIN_MIN_PER_CLASS = 40

MIN_PLANTDOC_RECALL = 0.95
MIN_PLANTVILLAGE_RECALL = 0.95
MAX_DEEPWEEDS_FALSE_ACCEPT = 0.02
MAX_OPEN_IMAGES_FALSE_ACCEPT = 0.02
MAX_OPEN_IMAGES_CLASS_FALSE_ACCEPT = 0.10

DRIVE_ROOT = Path("/content/drive/MyDrive/AgroAI")
BASE_DATASET_ROOT = Path("/content/tomato9_input_gate")
DATASET_ROOT = Path("/content/tomato9_input_gate_v2")
STAGING_ROOT = Path("/content/tomato9_input_gate_v2_build")
RUNS_ROOT = DRIVE_ROOT / "runs"
V1_RUN_ROOT = RUNS_ROOT / "tomato9_input_gate"
CHALLENGE_ROOT = V1_RUN_ROOT / "unrelated_validation"
CHALLENGE_ATTRIBUTION = CHALLENGE_ROOT / "attribution.csv"
CHALLENGE_SUMMARY = CHALLENGE_ROOT / "summary.json"


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("--prepare-only", action="store_true")
    parser.add_argument("--smoke", action="store_true")
    parser.add_argument("--report", action="store_true")
    return parser.parse_args()


def ensure_package(package: str, expected_version: str) -> None:
    try:
        installed = version(package)
    except PackageNotFoundError:
        installed = None
    if installed != expected_version:
        subprocess.check_call([
            sys.executable,
            "-m",
            "pip",
            "install",
            f"{package}=={expected_version}",
        ])


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def read_csv(path: Path) -> list[dict[str, str]]:
    with path.open(encoding="utf-8", newline="") as source:
        return list(csv.DictReader(source))


def write_csv(path: Path, rows: list[dict]) -> None:
    with path.open("w", encoding="utf-8", newline="") as output:
        writer = csv.DictWriter(output, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)


def stable_key(namespace: str, value: str) -> str:
    return hashlib.sha256(f"{SEED}:{namespace}:{value}".encode()).hexdigest()


def validate_v1_challenge() -> tuple[list[dict[str, str]], dict]:
    if not CHALLENGE_ATTRIBUTION.is_file():
        raise FileNotFoundError(CHALLENGE_ATTRIBUTION)
    if not CHALLENGE_SUMMARY.is_file():
        raise FileNotFoundError(CHALLENGE_SUMMARY)

    summary = json.loads(CHALLENGE_SUMMARY.read_text(encoding="utf-8"))
    if summary.get("test_evaluated") is not False or summary.get("passed") is not False:
        raise RuntimeError("Ожидался отклонённый v1 challenge без использования test")
    if summary.get("model_sha256") != file_sha256(V1_RUN_ROOT / "weights/best.pt"):
        raise RuntimeError("V1 weights не совпали с challenge evaluation")

    rows = read_csv(CHALLENGE_ATTRIBUTION)
    counts = Counter(row["challenge_class"] for row in rows)
    expected = Counter({name: 50 for name in open_images.CHALLENGE_CLASSES.values()})
    if len(rows) != 500 or counts != expected:
        raise RuntimeError(f"Неожиданный Open Images holdout: {dict(counts)}")
    if len({row["image_id"] for row in rows}) != len(rows):
        raise RuntimeError("Open Images holdout содержит повторяющиеся image_id")
    return rows, summary


def select_open_images_train(
    annotations_path: Path,
    holdout_ids: set[str],
) -> list[dict[str, str]]:
    candidates: dict[str, set[str]] = defaultdict(set)
    for row in open_images.read_csv(annotations_path):
        label_id = row["LabelName"]
        if label_id in open_images.CHALLENGE_CLASSES and row["Confidence"] == "1":
            candidates[label_id].add(row["ImageID"])

    selected = []
    used_ids = set(holdout_ids)
    for label_id, class_name in open_images.CHALLENGE_CLASSES.items():
        ordered = sorted(
            candidates[label_id],
            key=lambda image_id: stable_key(
                f"open-images-v2-train:{label_id}", image_id
            ),
        )
        class_ids = [image_id for image_id in ordered if image_id not in used_ids]
        class_ids = class_ids[:OPEN_IMAGES_TRAIN_MAX_PER_CLASS]
        if len(class_ids) < OPEN_IMAGES_TRAIN_MIN_PER_CLASS:
            raise RuntimeError(
                f"Недостаточно Open Images train для {class_name}: {len(class_ids)}"
            )
        for image_id in class_ids:
            selected.append({
                "image_id": image_id,
                "label_id": label_id,
                "challenge_class": class_name,
            })
            used_ids.add(image_id)
    return selected


def download_open_images(
    records: list[dict[str, str]],
    expected_hashes: dict[str, str] | None = None,
) -> None:
    images_root = open_images.CACHE_ROOT / "images"
    images_root.mkdir(parents=True, exist_ok=True)

    from PIL import Image

    for index, record in enumerate(records, start=1):
        image_path = images_root / f"{record['image_id']}.jpg"
        open_images.download(
            open_images.OPEN_IMAGES_IMAGE_URL.format(image_id=record["image_id"]),
            image_path,
        )
        try:
            with Image.open(image_path) as image:
                image.verify()
        except Exception:
            image_path.unlink(missing_ok=True)
            raise
        sha256 = file_sha256(image_path)
        if expected_hashes is not None and sha256 != expected_hashes[record["image_id"]]:
            raise RuntimeError(f"Open Images SHA-256 изменился: {record['image_id']}")
        with Image.open(image_path) as image:
            grayscale = image.convert("L").resize((9, 8))
            pixels = list(grayscale.getdata())
        difference_hash = 0
        for row_index in range(8):
            offset = row_index * 9
            for column_index in range(8):
                difference_hash <<= 1
                difference_hash |= (
                    pixels[offset + column_index]
                    > pixels[offset + column_index + 1]
                )
        record["image_path"] = str(image_path)
        record["sha256"] = sha256
        record["dhash64"] = f"{difference_hash:016x}"
        if index % 100 == 0 or index == len(records):
            print(f"Open Images v2: {index}/{len(records)}")


def copy_base_record(row: dict[str, str]) -> dict[str, str]:
    source = BASE_DATASET_ROOT / row["output_relpath"]
    if not source.is_file():
        raise FileNotFoundError(source)
    destination = STAGING_ROOT / row["output_relpath"]
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source, destination)
    return dict(row)


def copy_open_images_record(
    row: dict[str, str], split: str, index: int
) -> dict[str, str]:
    source = Path(row["image_path"])
    output_relpath = (
        Path(split)
        / "reject"
        / f"openimages_{index:05d}_{row['sha256'][:20]}.jpg"
    ).as_posix()
    destination = STAGING_ROOT / output_relpath
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source, destination)
    return {
        "split": split,
        "label": "reject",
        "source": "openimages",
        "source_path": row["image_id"],
        "sha256": row["sha256"],
        "output_relpath": output_relpath,
        "original_label": row["challenge_class"],
    }


def prepare_dataset() -> dict[str, object]:
    config_path = DATASET_ROOT / "config.json"
    if config_path.is_file():
        return json.loads(config_path.read_text(encoding="utf-8"))
    if DATASET_ROOT.exists():
        raise RuntimeError(f"Незавершённый v2 dataset уже существует: {DATASET_ROOT}")
    if not (BASE_DATASET_ROOT / "manifest.csv").is_file():
        raise FileNotFoundError(BASE_DATASET_ROOT / "manifest.csv")

    holdout, challenge_summary = validate_v1_challenge()
    open_images.CACHE_ROOT.mkdir(parents=True, exist_ok=True)
    metadata_path = open_images.CACHE_ROOT / "validation-images-with-rotation.csv"
    annotations_path = open_images.CACHE_ROOT / "validation-image-labels.csv"
    open_images.download(open_images.OPEN_IMAGES_METADATA_URL, metadata_path)
    open_images.download(open_images.OPEN_IMAGES_ANNOTATIONS_URL, annotations_path)

    holdout_ids = {row["image_id"] for row in holdout}
    train_open_images = select_open_images_train(annotations_path, holdout_ids)
    train_open_images = open_images.attach_metadata(train_open_images, metadata_path)
    download_open_images(train_open_images)
    download_open_images(
        holdout,
        expected_hashes={row["image_id"]: row["sha256"] for row in holdout},
    )
    holdout_hashes = [int(row["dhash64"], 16) for row in holdout]
    train_count_before_deduplication = len(train_open_images)
    train_open_images = [
        row for row in train_open_images
        if all(
            (int(row["dhash64"], 16) ^ holdout_hash).bit_count() > 4
            for holdout_hash in holdout_hashes
        )
    ]
    train_class_counts = Counter(
        row["challenge_class"] for row in train_open_images
    )
    for class_name in open_images.CHALLENGE_CLASSES.values():
        if train_class_counts[class_name] < OPEN_IMAGES_TRAIN_MIN_PER_CLASS:
            raise RuntimeError(
                f"После near-duplicate audit недостаточно {class_name}: "
                f"{train_class_counts[class_name]}"
            )

    base_rows = read_csv(BASE_DATASET_ROOT / "manifest.csv")
    supported = {
        split: [
            row for row in base_rows
            if row["split"] == split and row["label"] == "supported"
        ]
        for split in ("train", "val")
    }
    deepweeds = {
        split: sorted(
            [
                row for row in base_rows
                if row["split"] == split and row["source"] == "deepweeds"
            ],
            key=lambda row: stable_key(f"deepweeds:{split}", row["source_path"]),
        )
        for split in ("train", "val")
    }
    deepweeds_train_count = len(supported["train"]) - len(train_open_images)
    if deepweeds_train_count <= 0 or len(deepweeds["train"]) < deepweeds_train_count:
        raise RuntimeError("Недостаточно DeepWeeds для сбалансированного v2 train")

    shutil.rmtree(STAGING_ROOT, ignore_errors=True)
    STAGING_ROOT.mkdir(parents=True)
    output_rows = []
    for split in ("train", "val"):
        output_rows.extend(copy_base_record(row) for row in supported[split])
    output_rows.extend(
        copy_base_record(row) for row in deepweeds["train"][:deepweeds_train_count]
    )
    output_rows.extend(copy_base_record(row) for row in deepweeds["val"])
    output_rows.extend(
        copy_open_images_record(row, "train", index)
        for index, row in enumerate(train_open_images)
    )
    output_rows.extend(
        copy_open_images_record(row, "val", index)
        for index, row in enumerate(holdout)
    )

    hash_splits = {}
    for row in output_rows:
        previous = hash_splits.setdefault(row["sha256"], row["split"])
        if previous != row["split"]:
            raise RuntimeError(f"Exact duplicate пересекает split: {row['sha256']}")

    counts = Counter((row["split"], row["label"], row["source"]) for row in output_rows)
    train_supported = sum(
        count for (split, label, _), count in counts.items()
        if split == "train" and label == "supported"
    )
    train_rejected = sum(
        count for (split, label, _), count in counts.items()
        if split == "train" and label == "reject"
    )
    if train_supported != train_rejected:
        raise RuntimeError(f"V2 train несбалансирован: {train_supported} != {train_rejected}")

    write_csv(
        STAGING_ROOT / "manifest.csv",
        sorted(output_rows, key=lambda row: row["output_relpath"]),
    )
    attribution_rows = []
    for split, rows in (("train", train_open_images), ("val", holdout)):
        for row in rows:
            attribution_rows.append({"v2_split": split, **row})
    write_csv(STAGING_ROOT / "openimages_attribution.csv", attribution_rows)

    config = {
        "seed": SEED,
        "classes": ["reject", "supported"],
        "test_used": False,
        "provenance": {
            "base_dataset_config_sha256": file_sha256(
                BASE_DATASET_ROOT / "config.json"
            ),
            "v1_challenge_summary_sha256": file_sha256(CHALLENGE_SUMMARY),
            "v1_challenge_model_sha256": challenge_summary["model_sha256"],
            "openimages_metadata_sha256": file_sha256(metadata_path),
            "openimages_annotations_sha256": file_sha256(annotations_path),
        },
        "openimages_train_per_class": dict(sorted(Counter(
            row["challenge_class"] for row in train_open_images
        ).items())),
        "openimages_train_near_duplicates_excluded": (
            train_count_before_deduplication - len(train_open_images)
        ),
        "openimages_validation_per_class": dict(sorted(Counter(
            row["challenge_class"] for row in holdout
        ).items())),
        "counts": {
            f"{split}/{label}/{source}": count
            for (split, label, source), count in sorted(counts.items())
        },
        "licenses": {
            "Open Images": open_images.OPEN_IMAGES_LICENSE,
            "DeepWeeds": "CC BY 4.0",
            "PlantDoc": "CC BY 4.0",
            "PlantVillage": "existing project source; attribution retained",
        },
    }
    (STAGING_ROOT / "config.json").write_text(
        json.dumps(config, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    STAGING_ROOT.replace(DATASET_ROOT)
    return config


def evaluate_validation(model, save_dir: Path) -> dict[str, object]:
    import numpy as np

    rows = [row for row in read_csv(DATASET_ROOT / "manifest.csv") if row["split"] == "val"]
    paths = [DATASET_ROOT / row["output_relpath"] for row in rows]
    stream = model.predict(
        source=[str(path) for path in paths],
        imgsz=IMAGE_SIZE,
        batch=BATCH_SIZE,
        device=0,
        stream=True,
        verbose=False,
    )
    predictions = []
    for row, result in zip(rows, stream, strict=True):
        support_probability = float(result.probs.data.detach().cpu().numpy()[1])
        predictions.append({
            "source": row["source"],
            "source_class": row["original_label"],
            "expected": row["label"],
            "support_probability": support_probability,
            "image_relpath": row["output_relpath"],
        })

    by_source = {
        source: [row for row in predictions if row["source"] == source]
        for source in ("plantdoc", "plantvillage", "deepweeds", "openimages")
    }
    open_images_classes = sorted({
        row["source_class"] for row in by_source["openimages"]
    })
    threshold_rows = []
    for raw_threshold in np.arange(0.50, 1.00, 0.01):
        threshold = round(float(raw_threshold), 2)
        metrics = {"threshold": threshold}
        for source, source_rows in by_source.items():
            accepted = sum(
                row["support_probability"] >= threshold for row in source_rows
            )
            metrics[f"{source}_count"] = len(source_rows)
            metrics[f"{source}_acceptance"] = accepted / len(source_rows)
        class_acceptance = {}
        for class_name in open_images_classes:
            class_rows = [
                row for row in by_source["openimages"]
                if row["source_class"] == class_name
            ]
            class_acceptance[class_name] = sum(
                row["support_probability"] >= threshold for row in class_rows
            ) / len(class_rows)
        metrics["openimages_max_class_acceptance"] = max(class_acceptance.values())
        metrics["openimages_per_class"] = class_acceptance
        threshold_rows.append(metrics)

    eligible = [
        row for row in threshold_rows
        if row["plantdoc_acceptance"] >= MIN_PLANTDOC_RECALL
        and row["plantvillage_acceptance"] >= MIN_PLANTVILLAGE_RECALL
        and row["deepweeds_acceptance"] <= MAX_DEEPWEEDS_FALSE_ACCEPT
        and row["openimages_acceptance"] <= MAX_OPEN_IMAGES_FALSE_ACCEPT
        and row["openimages_max_class_acceptance"]
        <= MAX_OPEN_IMAGES_CLASS_FALSE_ACCEPT
    ]
    selected = min(eligible, key=lambda row: row["threshold"], default=None)

    output_root = save_dir / "validation_gate"
    output_root.mkdir()
    write_csv(output_root / "predictions.csv", predictions)
    serializable_thresholds = [
        {**row, "openimages_per_class": json.dumps(
            row["openimages_per_class"], ensure_ascii=False, sort_keys=True
        )}
        for row in threshold_rows
    ]
    write_csv(output_root / "thresholds.csv", serializable_thresholds)
    summary = {
        "test_evaluated": False,
        "scope": (
            "development validation only; the former v1 Open Images challenge is a "
            "fixed disjoint v2 holdout"
        ),
        "policy": {
            "minimum_plantdoc_recall": MIN_PLANTDOC_RECALL,
            "minimum_plantvillage_recall": MIN_PLANTVILLAGE_RECALL,
            "maximum_deepweeds_false_accept": MAX_DEEPWEEDS_FALSE_ACCEPT,
            "maximum_openimages_false_accept": MAX_OPEN_IMAGES_FALSE_ACCEPT,
            "maximum_openimages_class_false_accept": (
                MAX_OPEN_IMAGES_CLASS_FALSE_ACCEPT
            ),
        },
        "selected_threshold": selected,
        "passed": selected is not None,
        "remaining_gap": "unsupported-tomato challenge set is still required",
    }
    (output_root / "summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    return summary


def report_validation() -> None:
    validation_root = RUNS_ROOT / "tomato9_input_gate_v2/validation_gate"
    summary_path = validation_root / "summary.json"
    thresholds_path = validation_root / "thresholds.csv"
    predictions_path = validation_root / "predictions.csv"
    if not summary_path.is_file():
        raise FileNotFoundError(summary_path)
    if not thresholds_path.is_file():
        raise FileNotFoundError(thresholds_path)
    if not predictions_path.is_file():
        raise FileNotFoundError(predictions_path)

    rows = read_csv(thresholds_path)
    numeric_fields = (
        "threshold",
        "plantdoc_acceptance",
        "plantvillage_acceptance",
        "deepweeds_acceptance",
        "openimages_acceptance",
        "openimages_max_class_acceptance",
    )
    for row in rows:
        for field in numeric_fields:
            row[field] = float(row[field])
        row["openimages_per_class"] = json.loads(row["openimages_per_class"])

    def compact(row: dict | None) -> dict | None:
        if row is None:
            return None
        worst_class, worst_rate = max(
            row["openimages_per_class"].items(), key=lambda item: item[1]
        )
        return {
            "threshold": row["threshold"],
            "plantdoc_recall": row["plantdoc_acceptance"],
            "plantvillage_recall": row["plantvillage_acceptance"],
            "deepweeds_false_accept": row["deepweeds_acceptance"],
            "openimages_false_accept": row["openimages_acceptance"],
            "worst_openimages_class": worst_class,
            "worst_openimages_class_false_accept": worst_rate,
        }

    support_feasible = [
        row for row in rows
        if row["plantdoc_acceptance"] >= MIN_PLANTDOC_RECALL
        and row["plantvillage_acceptance"] >= MIN_PLANTVILLAGE_RECALL
    ]
    rejection_feasible = [
        row for row in rows
        if row["deepweeds_acceptance"] <= MAX_DEEPWEEDS_FALSE_ACCEPT
        and row["openimages_acceptance"] <= MAX_OPEN_IMAGES_FALSE_ACCEPT
        and row["openimages_max_class_acceptance"]
        <= MAX_OPEN_IMAGES_CLASS_FALSE_ACCEPT
    ]
    at_half = next(row for row in rows if row["threshold"] == 0.5)
    predictions = read_csv(predictions_path)
    for row in predictions:
        row["support_probability"] = float(row["support_probability"])
    predictions_by_source = {
        source: [row for row in predictions if row["source"] == source]
        for source in ("plantdoc", "plantvillage", "deepweeds", "openimages")
    }
    open_images_classes = sorted({
        row["source_class"] for row in predictions_by_source["openimages"]
    })
    extended_rows = []
    for threshold_step in range(5, 100):
        threshold = threshold_step / 100
        row = {"threshold": threshold}
        for source, source_rows in predictions_by_source.items():
            accepted = sum(
                prediction["support_probability"] >= threshold
                for prediction in source_rows
            )
            row[f"{source}_acceptance"] = accepted / len(source_rows)
        row["openimages_per_class"] = {}
        for class_name in open_images_classes:
            class_rows = [
                prediction for prediction in predictions_by_source["openimages"]
                if prediction["source_class"] == class_name
            ]
            row["openimages_per_class"][class_name] = sum(
                prediction["support_probability"] >= threshold
                for prediction in class_rows
            ) / len(class_rows)
        row["openimages_max_class_acceptance"] = max(
            row["openimages_per_class"].values()
        )
        extended_rows.append(row)
    extended_eligible = [
        row for row in extended_rows
        if row["plantdoc_acceptance"] >= MIN_PLANTDOC_RECALL
        and row["plantvillage_acceptance"] >= MIN_PLANTVILLAGE_RECALL
        and row["deepweeds_acceptance"] <= MAX_DEEPWEEDS_FALSE_ACCEPT
        and row["openimages_acceptance"] <= MAX_OPEN_IMAGES_FALSE_ACCEPT
        and row["openimages_max_class_acceptance"]
        <= MAX_OPEN_IMAGES_CLASS_FALSE_ACCEPT
    ]
    report = {
        "test_evaluated": False,
        "at_threshold_0_50": compact(at_half),
        "strictest_threshold_preserving_support_recall": compact(
            max(support_feasible, key=lambda row: row["threshold"], default=None)
        ),
        "lowest_threshold_passing_rejection_policy": compact(
            min(rejection_feasible, key=lambda row: row["threshold"], default=None)
        ),
        "extended_search_0_05_to_0_99": {
            "lowest_eligible": compact(
                min(extended_eligible, key=lambda row: row["threshold"], default=None)
            ),
            "strictest_eligible": compact(
                max(extended_eligible, key=lambda row: row["threshold"], default=None)
            ),
        },
        "saved_summary": json.loads(summary_path.read_text(encoding="utf-8")),
    }
    print(json.dumps(report, ensure_ascii=False, indent=2))


def main() -> None:
    arguments = parse_args()
    if arguments.report:
        report_validation()
        return
    dataset_config = prepare_dataset()
    print(json.dumps(dataset_config, ensure_ascii=False, indent=2))
    if arguments.prepare_only:
        print("Input-gate v2 dataset проверен; обучение не запускалось.")
        return

    ensure_package("ultralytics", ULTRALYTICS_VERSION)
    import torch
    import ultralytics
    from ultralytics import YOLO

    if not torch.cuda.is_available():
        raise RuntimeError("CUDA недоступна")
    epochs = 2 if arguments.smoke else FULL_EPOCHS
    patience = 2 if arguments.smoke else FULL_PATIENCE
    run_name = "tomato9_input_gate_v2_smoke" if arguments.smoke else "tomato9_input_gate_v2"
    model = YOLO("yolo26n-cls.pt")
    model.train(
        data=str(DATASET_ROOT),
        epochs=epochs,
        imgsz=IMAGE_SIZE,
        batch=BATCH_SIZE,
        patience=patience,
        seed=SEED,
        deterministic=True,
        device=0,
        optimizer="AdamW",
        lr0=0.001,
        dropout=0.2,
        project=str(RUNS_ROOT),
        name=run_name,
        exist_ok=False,
        save=True,
        plots=True,
        verbose=True,
    )

    save_dir = Path(model.trainer.save_dir)
    environment = {
        "purpose": "input gate v2 smoke" if arguments.smoke else "input gate v2 candidate",
        "python": platform.python_version(),
        "pytorch": torch.__version__,
        "ultralytics": ultralytics.__version__,
        "cuda_runtime": torch.version.cuda,
        "gpu": torch.cuda.get_device_name(0),
        "epochs": epochs,
        "patience": patience,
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
        print(f"Input-gate v2 smoke завершён: {save_dir}")
        return

    best_model = YOLO(str(save_dir / "weights/best.pt"))
    if best_model.names != {0: "reject", 1: "supported"}:
        raise RuntimeError(f"Неверный gate class order: {best_model.names}")
    summary = evaluate_validation(best_model, save_dir)
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    if summary["passed"]:
        print("Input-gate v2 validation пройден. Test не открывался.")
    else:
        print("Input-gate v2 validation не пройден. Test запускать нельзя.")


if __name__ == "__main__":
    main()
