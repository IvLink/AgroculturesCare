from __future__ import annotations

import csv
import hashlib
import json
import shutil
import subprocess
import sys
import urllib.request
from collections import defaultdict
from importlib.metadata import PackageNotFoundError, version
from pathlib import Path


ULTRALYTICS_VERSION = "8.4.150"
SEED = 42
IMAGE_SIZE = 160
BATCH_SIZE = 64
FROZEN_THRESHOLD = 0.50
IMAGES_PER_CLASS = 50
MAX_OVERALL_FALSE_ACCEPT = 0.02
MAX_CLASS_FALSE_ACCEPT = 0.10

DRIVE_ROOT = Path("/content/drive/MyDrive/AgroAI")
RUN_ROOT = DRIVE_ROOT / "runs/tomato9_input_gate"
WEIGHTS = RUN_ROOT / "weights/best.pt"
VALIDATION_SUMMARY = RUN_ROOT / "validation_gate/summary.json"
OUTPUT_ROOT = RUN_ROOT / "unrelated_validation"
CACHE_ROOT = Path("/content/open_images_gate_challenge")

OPEN_IMAGES_METADATA_URL = (
    "https://storage.googleapis.com/openimages/2018_04/validation/"
    "validation-images-with-rotation.csv"
)
OPEN_IMAGES_ANNOTATIONS_URL = (
    "https://storage.googleapis.com/openimages/v5/"
    "validation-annotations-human-imagelabels-boxable.csv"
)
OPEN_IMAGES_IMAGE_URL = (
    "https://open-images-dataset.s3.amazonaws.com/validation/{image_id}.jpg"
)
OPEN_IMAGES_LICENSE = "CC BY 2.0"

CHALLENGE_CLASSES = {
    "/m/0k65p": "Human hand",
    "/m/07k1x": "Tool",
    "/m/03fp41": "Houseplant",
    "/m/050k8": "Mobile phone",
    "/m/0bt_c3": "Book",
    "/m/0k4j": "Car",
    "/m/04bcr3": "Table",
    "/m/02wbm": "Food",
    "/m/0cgh4": "Building",
    "/m/01g317": "Person",
}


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


def stable_key(label_id: str, image_id: str) -> str:
    return hashlib.sha256(
        f"{SEED}:open-images-validation:{label_id}:{image_id}".encode()
    ).hexdigest()


def download(url: str, destination: Path) -> None:
    if destination.is_file():
        return
    temporary = destination.with_suffix(destination.suffix + ".part")
    request = urllib.request.Request(url, headers={"User-Agent": "AgroAI/1.0"})
    with urllib.request.urlopen(request, timeout=120) as response:
        with temporary.open("wb") as output:
            shutil.copyfileobj(response, output)
    temporary.replace(destination)


def read_csv(path: Path):
    with path.open(encoding="utf-8", newline="") as source:
        yield from csv.DictReader(source)


def select_image_ids(annotations_path: Path) -> list[dict[str, str]]:
    candidates: dict[str, set[str]] = defaultdict(set)
    for row in read_csv(annotations_path):
        label_id = row["LabelName"]
        if label_id in CHALLENGE_CLASSES and row["Confidence"] == "1":
            candidates[label_id].add(row["ImageID"])

    selected = []
    used_ids = set()
    for label_id, class_name in CHALLENGE_CLASSES.items():
        ordered = sorted(
            candidates[label_id],
            key=lambda image_id: stable_key(label_id, image_id),
        )
        class_ids = [image_id for image_id in ordered if image_id not in used_ids]
        if len(class_ids) < IMAGES_PER_CLASS:
            raise RuntimeError(
                f"Недостаточно Open Images для {class_name}: {len(class_ids)}"
            )
        for image_id in class_ids[:IMAGES_PER_CLASS]:
            selected.append({
                "image_id": image_id,
                "label_id": label_id,
                "challenge_class": class_name,
            })
            used_ids.add(image_id)
    return selected


def attach_metadata(
    selected: list[dict[str, str]], metadata_path: Path
) -> list[dict[str, str]]:
    by_id = {row["image_id"]: row for row in selected}
    for metadata in read_csv(metadata_path):
        record = by_id.get(metadata["ImageID"])
        if record is None:
            continue
        license_url = metadata["License"]
        if not license_url.rstrip("/").endswith("/licenses/by/2.0"):
            raise RuntimeError(
                f"Неожиданная лицензия Open Images {record['image_id']}: "
                f"{license_url}"
            )
        record.update({
            "license": OPEN_IMAGES_LICENSE,
            "license_url": license_url,
            "original_url": metadata["OriginalURL"],
            "original_landing_url": metadata["OriginalLandingURL"],
            "author": metadata["Author"],
            "author_profile_url": metadata["AuthorProfileURL"],
            "title": metadata["Title"],
        })

    missing = [row["image_id"] for row in selected if "license" not in row]
    if missing:
        raise RuntimeError(f"Нет metadata для {len(missing)} Open Images")
    return selected


def prepare_challenge() -> tuple[list[dict[str, str]], dict[str, str]]:
    CACHE_ROOT.mkdir(parents=True, exist_ok=True)
    metadata_path = CACHE_ROOT / "validation-images-with-rotation.csv"
    annotations_path = CACHE_ROOT / "validation-image-labels.csv"
    download(OPEN_IMAGES_METADATA_URL, metadata_path)
    download(OPEN_IMAGES_ANNOTATIONS_URL, annotations_path)

    selected = attach_metadata(select_image_ids(annotations_path), metadata_path)
    images_root = CACHE_ROOT / "images"
    images_root.mkdir(exist_ok=True)

    from PIL import Image

    for index, record in enumerate(selected, start=1):
        image_path = images_root / f"{record['image_id']}.jpg"
        download(
            OPEN_IMAGES_IMAGE_URL.format(image_id=record["image_id"]),
            image_path,
        )
        try:
            with Image.open(image_path) as image:
                image.verify()
        except Exception:
            image_path.unlink(missing_ok=True)
            raise
        record["image_path"] = str(image_path)
        record["sha256"] = file_sha256(image_path)
        if index % 50 == 0:
            print(f"Open Images: {index}/{len(selected)}")

    return selected, {
        "metadata_sha256": file_sha256(metadata_path),
        "annotations_sha256": file_sha256(annotations_path),
    }


def validate_frozen_gate() -> None:
    if not WEIGHTS.is_file():
        raise FileNotFoundError(WEIGHTS)
    if not VALIDATION_SUMMARY.is_file():
        raise FileNotFoundError(VALIDATION_SUMMARY)
    summary = json.loads(VALIDATION_SUMMARY.read_text(encoding="utf-8"))
    selected = summary.get("selected_threshold")
    if not summary.get("passed") or not isinstance(selected, dict):
        raise RuntimeError("Input-gate validation не был пройден")
    if selected.get("threshold") != FROZEN_THRESHOLD:
        raise RuntimeError(
            f"Ожидался замороженный threshold {FROZEN_THRESHOLD}, получен {selected}"
        )


def evaluate(model, records: list[dict[str, str]]) -> tuple[list[dict], dict]:
    stream = model.predict(
        source=[row["image_path"] for row in records],
        imgsz=IMAGE_SIZE,
        batch=BATCH_SIZE,
        device=0,
        stream=True,
        verbose=False,
    )
    predictions = []
    for record, result in zip(records, stream, strict=True):
        support_probability = float(result.probs.data.detach().cpu().numpy()[1])
        predictions.append({
            "image_id": record["image_id"],
            "challenge_class": record["challenge_class"],
            "support_probability": support_probability,
            "false_accept": support_probability >= FROZEN_THRESHOLD,
            "sha256": record["sha256"],
        })

    by_class = {}
    for class_name in CHALLENGE_CLASSES.values():
        rows = [row for row in predictions if row["challenge_class"] == class_name]
        false_accepts = sum(row["false_accept"] for row in rows)
        by_class[class_name] = {
            "count": len(rows),
            "false_accepts": false_accepts,
            "false_accept_rate": false_accepts / len(rows),
        }
    false_accepts = sum(row["false_accept"] for row in predictions)
    metrics = {
        "count": len(predictions),
        "false_accepts": false_accepts,
        "false_accept_rate": false_accepts / len(predictions),
        "per_class": by_class,
    }
    return predictions, metrics


def write_csv(path: Path, rows: list[dict]) -> None:
    with path.open("w", encoding="utf-8", newline="") as output:
        writer = csv.DictWriter(output, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)


def main() -> None:
    if OUTPUT_ROOT.exists():
        raise FileExistsError(
            f"Challenge evaluation уже существует и не должна повторяться: {OUTPUT_ROOT}"
        )
    validate_frozen_gate()
    ensure_package("ultralytics", ULTRALYTICS_VERSION)

    import torch
    import ultralytics
    from ultralytics import YOLO

    if not torch.cuda.is_available():
        raise RuntimeError("CUDA недоступна")

    records, source_hashes = prepare_challenge()
    model = YOLO(str(WEIGHTS))
    if model.names != {0: "reject", 1: "supported"}:
        raise RuntimeError(f"Неверный gate class order: {model.names}")
    predictions, metrics = evaluate(model, records)

    maximum_class_rate = max(
        row["false_accept_rate"] for row in metrics["per_class"].values()
    )
    passed = (
        metrics["false_accept_rate"] <= MAX_OVERALL_FALSE_ACCEPT
        and maximum_class_rate <= MAX_CLASS_FALSE_ACCEPT
    )
    summary = {
        "purpose": "frozen input-gate unrelated-object validation",
        "test_evaluated": False,
        "threshold_frozen": True,
        "threshold": FROZEN_THRESHOLD,
        "model_sha256": file_sha256(WEIGHTS),
        "ultralytics": ultralytics.__version__,
        "seed": SEED,
        "dataset": {
            "name": "Open Images V5 validation",
            "license": OPEN_IMAGES_LICENSE,
            "images_per_class": IMAGES_PER_CLASS,
            **source_hashes,
        },
        "policy": {
            "maximum_overall_false_accept": MAX_OVERALL_FALSE_ACCEPT,
            "maximum_class_false_accept": MAX_CLASS_FALSE_ACCEPT,
        },
        "metrics": metrics,
        "passed": passed,
        "remaining_gap": "unsupported-tomato challenge set is still required",
    }

    OUTPUT_ROOT.mkdir()
    write_csv(OUTPUT_ROOT / "attribution.csv", records)
    write_csv(OUTPUT_ROOT / "predictions.csv", predictions)
    (OUTPUT_ROOT / "summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    if passed:
        print("Unrelated-object validation пройден. Test не открывался.")
    else:
        print("Unrelated-object validation не пройден. Test запускать нельзя.")


if __name__ == "__main__":
    main()
