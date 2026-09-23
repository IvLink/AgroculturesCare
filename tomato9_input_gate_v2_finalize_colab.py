from __future__ import annotations

import argparse
import csv
import hashlib
import json
from collections import Counter, defaultdict
from pathlib import Path

import tomato9_input_gate_v2_colab as gate


CALIBRATION_ROOT = gate.RUNS_ROOT / "tomato9_input_gate_v2/validation_calibration"
VALIDATION_ROOT = gate.RUNS_ROOT / "tomato9_input_gate_v2/validation_gate"
WEIGHTS = gate.RUNS_ROOT / "tomato9_input_gate_v2/weights/best.pt"
FINAL_TEST_ROOT = gate.RUNS_ROOT / "tomato9_input_gate_v2/final_test"

PLANTDOC_ROOT = Path("/content/plantdoc_tomato")
PLANTDOC_COMMIT = "5467f6012d78d1c446145d5f582da6096f852ae8"
PLANTDOC_ACCEPTED_FILES = 728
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

OPEN_IMAGES_TEST_METADATA_URL = (
    "https://storage.googleapis.com/openimages/2018_04/test/"
    "test-images-with-rotation.csv"
)
OPEN_IMAGES_TEST_ANNOTATIONS_URL = (
    "https://storage.googleapis.com/openimages/v5/"
    "test-annotations-human-imagelabels-boxable.csv"
)
OPEN_IMAGES_TEST_IMAGE_URL = (
    "https://open-images-dataset.s3.amazonaws.com/test/{image_id}.jpg"
)
OPEN_IMAGES_TEST_CACHE = Path("/content/open_images_gate_final_test")
OPEN_IMAGES_TEST_PER_CLASS = 50

MIN_PLANTDOC_TEST_RECALL = 0.95
MAX_OPEN_IMAGES_TEST_FALSE_ACCEPT = 0.02
MAX_OPEN_IMAGES_TEST_CLASS_FALSE_ACCEPT = 0.10
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".bmp", ".webp"}


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("--calibrate-only", action="store_true")
    return parser.parse_args()


def threshold_metrics(
    predictions: list[dict], threshold: float
) -> dict[str, object]:
    by_source = {
        source: [row for row in predictions if row["source"] == source]
        for source in ("plantdoc", "plantvillage", "deepweeds", "openimages")
    }
    metrics: dict[str, object] = {"threshold": threshold}
    for source, rows in by_source.items():
        accepted = sum(row["support_probability"] >= threshold for row in rows)
        metrics[f"{source}_count"] = len(rows)
        metrics[f"{source}_acceptance"] = accepted / len(rows)

    per_class = {}
    for class_name in sorted({
        row["source_class"] for row in by_source["openimages"]
    }):
        rows = [
            row for row in by_source["openimages"]
            if row["source_class"] == class_name
        ]
        per_class[class_name] = sum(
            row["support_probability"] >= threshold for row in rows
        ) / len(rows)
    metrics["openimages_per_class"] = per_class
    metrics["openimages_max_class_acceptance"] = max(per_class.values())
    return metrics


def calibration_eligible(row: dict[str, object]) -> bool:
    return (
        row["plantdoc_acceptance"] >= gate.MIN_PLANTDOC_RECALL
        and row["plantvillage_acceptance"] >= gate.MIN_PLANTVILLAGE_RECALL
        and row["deepweeds_acceptance"] <= gate.MAX_DEEPWEEDS_FALSE_ACCEPT
        and row["openimages_acceptance"] <= gate.MAX_OPEN_IMAGES_FALSE_ACCEPT
        and row["openimages_max_class_acceptance"]
        <= gate.MAX_OPEN_IMAGES_CLASS_FALSE_ACCEPT
    )


def calibrate() -> dict:
    summary_path = CALIBRATION_ROOT / "summary.json"
    predictions_path = VALIDATION_ROOT / "predictions.csv"
    if not WEIGHTS.is_file():
        raise FileNotFoundError(WEIGHTS)
    if not predictions_path.is_file():
        raise FileNotFoundError(predictions_path)

    model_sha256 = gate.file_sha256(WEIGHTS)
    predictions_sha256 = gate.file_sha256(predictions_path)
    if summary_path.is_file():
        summary = json.loads(summary_path.read_text(encoding="utf-8"))
        if (
            summary.get("model_sha256") != model_sha256
            or summary.get("validation_predictions_sha256") != predictions_sha256
        ):
            raise RuntimeError("Существующая calibration не совпала с artifacts")
        return summary
    if CALIBRATION_ROOT.exists():
        raise RuntimeError(f"Незавершённая calibration: {CALIBRATION_ROOT}")

    predictions = gate.read_csv(predictions_path)
    for row in predictions:
        row["support_probability"] = float(row["support_probability"])
    threshold_rows = [
        threshold_metrics(predictions, threshold_step / 100)
        for threshold_step in range(5, 100)
    ]
    eligible = [row for row in threshold_rows if calibration_eligible(row)]
    selected = max(eligible, key=lambda row: row["threshold"], default=None)
    lowest = min(eligible, key=lambda row: row["threshold"], default=None)
    if selected is None or lowest is None:
        raise RuntimeError("Нет допустимого validation threshold")

    summary = {
        "purpose": "frozen input-gate v2 validation calibration",
        "test_evaluated": False,
        "selection_rule": "strictest eligible threshold",
        "model_sha256": model_sha256,
        "validation_predictions_sha256": predictions_sha256,
        "eligible_threshold_range": {
            "minimum": lowest["threshold"],
            "maximum": selected["threshold"],
        },
        "selected_threshold": selected,
        "passed": True,
        "remaining_gap": "unsupported-tomato challenge set is still required",
    }
    CALIBRATION_ROOT.mkdir()
    serializable_rows = [
        {**row, "openimages_per_class": json.dumps(
            row["openimages_per_class"], ensure_ascii=False, sort_keys=True
        )}
        for row in threshold_rows
    ]
    gate.write_csv(CALIBRATION_ROOT / "thresholds.csv", serializable_rows)
    summary_path.write_text(
        json.dumps(summary, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    return summary


def difference_hash(image_path: Path) -> str:
    from PIL import Image

    with Image.open(image_path) as image:
        grayscale = image.convert("L").resize((9, 8))
        pixels = list(grayscale.getdata())
    result = 0
    for row_index in range(8):
        offset = row_index * 9
        for column_index in range(8):
            result <<= 1
            result |= pixels[offset + column_index] > pixels[offset + column_index + 1]
    return f"{result:016x}"


def collect_plantdoc_test() -> list[dict[str, str]]:
    summary_path = PLANTDOC_ROOT / "summary.json"
    if not summary_path.is_file():
        raise FileNotFoundError(summary_path)
    summary = json.loads(summary_path.read_text(encoding="utf-8"))
    if (
        summary.get("source_commit") != PLANTDOC_COMMIT
        or summary.get("accepted_files") != PLANTDOC_ACCEPTED_FILES
    ):
        raise RuntimeError("PlantDoc dataset не совпал с проверенным snapshot")

    paths = sorted(
        path
        for path in (PLANTDOC_ROOT / "dataset/test").rglob("*")
        if path.is_file() and path.suffix.lower() in IMAGE_EXTENSIONS
    )
    counts = Counter(path.parent.name for path in paths)
    if dict(sorted(counts.items())) != PLANTDOC_TEST_COUNTS:
        raise RuntimeError(f"Неожиданный PlantDoc test: {dict(counts)}")
    return [
        {
            "source": "plantdoc_test",
            "source_class": path.parent.name,
            "image_id": path.name,
            "image_path": str(path),
            "sha256": gate.file_sha256(path),
        }
        for path in paths
    ]


def load_open_images_test_sources() -> tuple[Path, Path, dict[str, str]]:
    OPEN_IMAGES_TEST_CACHE.mkdir(parents=True, exist_ok=True)
    metadata_path = OPEN_IMAGES_TEST_CACHE / "test-images-with-rotation.csv"
    annotations_path = OPEN_IMAGES_TEST_CACHE / "test-image-labels.csv"
    gate.open_images.download(OPEN_IMAGES_TEST_METADATA_URL, metadata_path)
    gate.open_images.download(OPEN_IMAGES_TEST_ANNOTATIONS_URL, annotations_path)
    return metadata_path, annotations_path, {
        "metadata_sha256": gate.file_sha256(metadata_path),
        "annotations_sha256": gate.file_sha256(annotations_path),
    }


def open_images_candidates(annotations_path: Path) -> dict[str, list[str]]:
    candidates: dict[str, set[str]] = defaultdict(set)
    for row in gate.open_images.read_csv(annotations_path):
        label_id = row["LabelName"]
        if label_id in gate.open_images.CHALLENGE_CLASSES and row["Confidence"] == "1":
            candidates[label_id].add(row["ImageID"])
    return {
        label_id: sorted(
            image_ids,
            key=lambda image_id: hashlib.sha256(
                f"{gate.SEED}:open-images-final-test:{label_id}:{image_id}".encode()
            ).hexdigest(),
        )
        for label_id, image_ids in candidates.items()
    }


def open_images_metadata(
    metadata_path: Path, required_ids: set[str]
) -> dict[str, dict[str, str]]:
    result = {}
    for row in gate.open_images.read_csv(metadata_path):
        if row["ImageID"] not in required_ids:
            continue
        license_url = row["License"]
        if not license_url.rstrip("/").endswith("/licenses/by/2.0"):
            raise RuntimeError(
                f"Неожиданная Open Images license {row['ImageID']}: {license_url}"
            )
        result[row["ImageID"]] = row
    return result


def collect_open_images_test() -> tuple[list[dict[str, str]], dict[str, object]]:
    development_attribution_path = gate.DATASET_ROOT / "openimages_attribution.csv"
    if not development_attribution_path.is_file():
        raise FileNotFoundError(development_attribution_path)
    development = gate.read_csv(development_attribution_path)
    development_ids = {row["image_id"] for row in development}
    development_hashes = [int(row["dhash64"], 16) for row in development]

    metadata_path, annotations_path, source_hashes = load_open_images_test_sources()
    candidates = open_images_candidates(annotations_path)
    required_ids = {
        image_id for image_ids in candidates.values() for image_id in image_ids
    }
    metadata = open_images_metadata(metadata_path, required_ids)
    images_root = OPEN_IMAGES_TEST_CACHE / "images"
    images_root.mkdir(exist_ok=True)

    selected = []
    selected_ids = set()
    selected_hashes: list[int] = []
    near_duplicates_excluded = 0
    for label_id, class_name in gate.open_images.CHALLENGE_CLASSES.items():
        class_count = 0
        for image_id in candidates[label_id]:
            if image_id in development_ids or image_id in selected_ids:
                continue
            image_metadata = metadata.get(image_id)
            if image_metadata is None:
                continue
            image_path = images_root / f"{image_id}.jpg"
            gate.open_images.download(
                OPEN_IMAGES_TEST_IMAGE_URL.format(image_id=image_id), image_path
            )
            dhash64 = difference_hash(image_path)
            dhash = int(dhash64, 16)
            if any((dhash ^ other).bit_count() <= 4 for other in development_hashes):
                near_duplicates_excluded += 1
                continue
            if any((dhash ^ other).bit_count() <= 4 for other in selected_hashes):
                near_duplicates_excluded += 1
                continue
            selected.append({
                "source": "openimages_test",
                "source_class": class_name,
                "image_id": image_id,
                "image_path": str(image_path),
                "sha256": gate.file_sha256(image_path),
                "dhash64": dhash64,
                "license": gate.open_images.OPEN_IMAGES_LICENSE,
                "license_url": image_metadata["License"],
                "original_url": image_metadata["OriginalURL"],
                "original_landing_url": image_metadata["OriginalLandingURL"],
                "author": image_metadata["Author"],
                "author_profile_url": image_metadata["AuthorProfileURL"],
                "title": image_metadata["Title"],
            })
            selected_ids.add(image_id)
            selected_hashes.append(dhash)
            class_count += 1
            if class_count == OPEN_IMAGES_TEST_PER_CLASS:
                break
        if class_count != OPEN_IMAGES_TEST_PER_CLASS:
            raise RuntimeError(f"Недостаточно Open Images test для {class_name}")
        print(f"Open Images test: {class_name} {class_count}")

    return selected, {
        **source_hashes,
        "image_count": len(selected),
        "images_per_class": OPEN_IMAGES_TEST_PER_CLASS,
        "near_duplicates_excluded": near_duplicates_excluded,
    }


def evaluate_final_test(
    calibration: dict,
    plantdoc: list[dict[str, str]],
    open_images_test: list[dict[str, str]],
    source_config: dict[str, object],
) -> dict:
    gate.ensure_package("ultralytics", gate.ULTRALYTICS_VERSION)
    import torch
    from ultralytics import YOLO

    if not torch.cuda.is_available():
        raise RuntimeError("CUDA недоступна")
    model = YOLO(str(WEIGHTS))
    if model.names != {0: "reject", 1: "supported"}:
        raise RuntimeError(f"Неверный gate class order: {model.names}")

    threshold = float(calibration["selected_threshold"]["threshold"])
    records = plantdoc + open_images_test
    stream = model.predict(
        source=[row["image_path"] for row in records],
        imgsz=gate.IMAGE_SIZE,
        batch=gate.BATCH_SIZE,
        device=0,
        stream=True,
        verbose=False,
    )
    predictions = []
    for record, result in zip(records, stream, strict=True):
        support_probability = float(result.probs.data.detach().cpu().numpy()[1])
        predictions.append({
            "source": record["source"],
            "source_class": record["source_class"],
            "image_id": record["image_id"],
            "support_probability": support_probability,
            "accepted": support_probability >= threshold,
            "sha256": record["sha256"],
        })

    plantdoc_predictions = [
        row for row in predictions if row["source"] == "plantdoc_test"
    ]
    open_images_predictions = [
        row for row in predictions if row["source"] == "openimages_test"
    ]
    plantdoc_accepted = sum(row["accepted"] for row in plantdoc_predictions)
    open_images_accepted = sum(row["accepted"] for row in open_images_predictions)
    per_class = {}
    for class_name in gate.open_images.CHALLENGE_CLASSES.values():
        rows = [
            row for row in open_images_predictions if row["source_class"] == class_name
        ]
        accepted = sum(row["accepted"] for row in rows)
        per_class[class_name] = {
            "count": len(rows),
            "false_accepts": accepted,
            "false_accept_rate": accepted / len(rows),
        }

    plantdoc_recall = plantdoc_accepted / len(plantdoc_predictions)
    open_images_false_accept = open_images_accepted / len(open_images_predictions)
    maximum_class_false_accept = max(
        row["false_accept_rate"] for row in per_class.values()
    )
    passed_known_scope = (
        plantdoc_recall >= MIN_PLANTDOC_TEST_RECALL
        and open_images_false_accept <= MAX_OPEN_IMAGES_TEST_FALSE_ACCEPT
        and maximum_class_false_accept <= MAX_OPEN_IMAGES_TEST_CLASS_FALSE_ACCEPT
    )
    summary = {
        "purpose": "one-shot frozen input-gate v2 final test",
        "test_evaluated": True,
        "model_sha256": calibration["model_sha256"],
        "threshold": threshold,
        "calibration_summary_sha256": gate.file_sha256(
            CALIBRATION_ROOT / "summary.json"
        ),
        "test_sources": {
            "plantdoc": {
                "commit": PLANTDOC_COMMIT,
                "license": "CC BY 4.0",
                "image_count": len(plantdoc_predictions),
            },
            "openimages": {
                "split": "official test",
                "license": gate.open_images.OPEN_IMAGES_LICENSE,
                **source_config,
            },
        },
        "policy": {
            "minimum_plantdoc_recall": MIN_PLANTDOC_TEST_RECALL,
            "maximum_openimages_false_accept": MAX_OPEN_IMAGES_TEST_FALSE_ACCEPT,
            "maximum_openimages_class_false_accept": (
                MAX_OPEN_IMAGES_TEST_CLASS_FALSE_ACCEPT
            ),
        },
        "metrics": {
            "plantdoc": {
                "count": len(plantdoc_predictions),
                "accepted": plantdoc_accepted,
                "recall": plantdoc_recall,
            },
            "openimages": {
                "count": len(open_images_predictions),
                "false_accepts": open_images_accepted,
                "false_accept_rate": open_images_false_accept,
                "per_class": per_class,
            },
        },
        "passed_known_scope": passed_known_scope,
        "production_ready": False,
        "remaining_gap": "unsupported-tomato test set is unavailable",
    }

    FINAL_TEST_ROOT.mkdir()
    gate.write_csv(FINAL_TEST_ROOT / "predictions.csv", predictions)
    gate.write_csv(FINAL_TEST_ROOT / "openimages_attribution.csv", open_images_test)
    (FINAL_TEST_ROOT / "summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    return summary


def main() -> None:
    arguments = parse_args()
    calibration = calibrate()
    print(json.dumps(calibration, ensure_ascii=False, indent=2))
    if arguments.calibrate_only:
        print("Threshold зафиксирован; test не открывался.")
        return
    if FINAL_TEST_ROOT.exists():
        raise FileExistsError(
            f"Final test уже существует и не должен повторяться: {FINAL_TEST_ROOT}"
        )
    if not calibration.get("passed"):
        raise RuntimeError("Validation calibration не пройдена")

    plantdoc = collect_plantdoc_test()
    open_images_test, source_config = collect_open_images_test()
    summary = evaluate_final_test(
        calibration, plantdoc, open_images_test, source_config
    )
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    if summary["passed_known_scope"]:
        print("Final test в известном scope пройден.")
    else:
        print("Final test не пройден; модель и threshold больше не настраивать по test.")


if __name__ == "__main__":
    main()
