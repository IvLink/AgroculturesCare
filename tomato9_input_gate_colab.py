"""Train a mobile gate for supported tomato9 inputs without opening test data."""

from collections import Counter
from importlib.metadata import PackageNotFoundError, version
from pathlib import Path
from zipfile import ZipFile
import argparse
import csv
import hashlib
import json
import platform
import shutil
import subprocess
import sys
import urllib.request


ULTRALYTICS_VERSION = "8.4.150"
GDOWN_VERSION = "5.2.0"
SEED = 42
IMAGE_SIZE = 160
BATCH_SIZE = 64
FULL_EPOCHS = 20
FULL_PATIENCE = 5

PV_TRAIN_MAX_PER_CLASS = 300
PV_VAL_MAX_PER_CLASS = 50
PV_TRAIN_MIN_PER_CLASS = 200
PV_VAL_MIN_PER_CLASS = 40
SPIDER_TRAIN_MAX = 300
SPIDER_VAL_MAX = 100

MIN_PLANTDOC_RECALL = 0.95
MIN_PLANTVILLAGE_RECALL = 0.95
MAX_DEEPWEEDS_FALSE_ACCEPT = 0.02
MAX_SPIDER_FALSE_ACCEPT = 0.05

DEEPWEEDS_COMMIT = "da084f62bcd1a2b0afeb8b81f1a27be3186391a1"
DEEPWEEDS_ARCHIVE_ID = "1xnK3B6K6KekDI55vwJ0vnc2IGoDga9cj"
DEEPWEEDS_LICENSE = "CC BY 4.0"
PLANTDOC_LICENSE = "CC BY 4.0"

DRIVE_ROOT = Path("/content/drive/MyDrive/AgroAI")
PLANTVILLAGE_ROOT = Path("/content/tomato9")
PLANTVILLAGE_MANIFEST = DRIVE_ROOT / "datasets/tomato9_manifest.csv"
PLANTDOC_ROOT = Path("/content/plantdoc_tomato")
PLANTDOC_MANIFEST = PLANTDOC_ROOT / "plantdoc_tomato_manifest.csv"
TOMATO_ARCHIVE = DRIVE_ROOT / "Tomatos.zip"
DATASET_ROOT = Path("/content/tomato9_input_gate")
DEEPWEEDS_ROOT = Path("/content/deepweeds_source")
DEEPWEEDS_ARCHIVE = Path("/content/deepweeds_images.zip")
RUNS_ROOT = DRIVE_ROOT / "runs"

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
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".bmp", ".webp"}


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


def bytes_sha256(content: bytes) -> str:
    return hashlib.sha256(content).hexdigest()


def read_csv(path: Path) -> list[dict[str, str]]:
    with path.open(encoding="utf-8", newline="") as source:
        return list(csv.DictReader(source))


def stable_key(namespace: str, value: str) -> str:
    return hashlib.sha256(f"{SEED}:{namespace}:{value}".encode()).hexdigest()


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


def download_text(url: str, destination: Path) -> None:
    with urllib.request.urlopen(url, timeout=120) as response:
        destination.write_bytes(response.read())


def prepare_deepweeds(required_names: set[str]) -> tuple[dict[str, Path], str]:
    ensure_package("gdown", GDOWN_VERSION)
    if not DEEPWEEDS_ARCHIVE.is_file():
        subprocess.check_call([
            sys.executable,
            "-m",
            "gdown",
            DEEPWEEDS_ARCHIVE_ID,
            "--output",
            str(DEEPWEEDS_ARCHIVE),
        ])
    archive_sha256 = file_sha256(DEEPWEEDS_ARCHIVE)
    if not DEEPWEEDS_ROOT.is_dir():
        DEEPWEEDS_ROOT.mkdir(parents=True)
        with ZipFile(DEEPWEEDS_ARCHIVE) as archive:
            archive.extractall(DEEPWEEDS_ROOT)

    paths = {}
    for path in DEEPWEEDS_ROOT.rglob("*"):
        if not path.is_file() or path.name not in required_names:
            continue
        if path.name in paths:
            raise RuntimeError(f"DeepWeeds filename повторяется: {path.name}")
        paths[path.name] = path
    missing = required_names - paths.keys()
    if missing:
        raise FileNotFoundError(f"В DeepWeeds archive отсутствуют {len(missing)} файлов")
    return paths, archive_sha256


def select_plantvillage(
    rows: list[dict[str, str]],
    split: str,
    maximum_per_class: int,
    minimum_per_class: int,
) -> tuple[list[dict[str, str]], int]:
    unique_by_class = {}
    for class_name in EXPECTED_CLASSES:
        candidates = [
            row for row in rows
            if row["split"] == split and row["class_name"] == class_name
        ]
        candidates.sort(key=lambda row: stable_key(
            f"plantvillage:{split}:{class_name}", row["sha256"]
        ))
        unique = {}
        for row in candidates:
            unique.setdefault(row["sha256"], row)
        unique_by_class[class_name] = list(unique.values())

    per_class = min(
        maximum_per_class,
        *(len(records) for records in unique_by_class.values()),
    )
    if per_class < minimum_per_class:
        counts = {
            class_name: len(records)
            for class_name, records in unique_by_class.items()
        }
        raise RuntimeError(
            f"Недостаточно PlantVillage {split}: minimum={per_class}, counts={counts}"
        )

    selected = []
    for class_name in EXPECTED_CLASSES:
        selected.extend(unique_by_class[class_name][:per_class])
    return selected, per_class


def spider_records() -> dict[str, list[dict[str, object]]]:
    if not TOMATO_ARCHIVE.is_file():
        raise FileNotFoundError(TOMATO_ARCHIVE)
    records_by_hash = {}
    with ZipFile(TOMATO_ARCHIVE) as archive:
        for member in archive.infolist():
            member_path = Path(member.filename)
            if member.is_dir() or member_path.suffix.lower() not in IMAGE_EXTENSIONS:
                continue
            if "spider_mite" not in member.filename.lower():
                continue
            content = archive.read(member)
            sha256 = bytes_sha256(content)
            records_by_hash.setdefault(sha256, {
                "member": member.filename,
                "sha256": sha256,
                "content": content,
                "suffix": member_path.suffix.lower(),
            })
    records = sorted(
        records_by_hash.values(),
        key=lambda record: stable_key("spider", str(record["sha256"])),
    )
    train_end = int(len(records) * 0.70)
    val_end = train_end + int(len(records) * 0.15)
    splits = {
        "train": records[:train_end],
        "val": records[train_end:val_end],
        "test": records[val_end:],
    }
    return splits


def copy_file_record(
    source: Path,
    split: str,
    label: str,
    source_name: str,
    source_path: str,
    sha256: str,
    index: int,
    original_label: str,
) -> dict[str, str]:
    suffix = source.suffix.lower()
    output_relpath = (
        Path(split) / label / f"{source_name}_{index:05d}_{sha256[:20]}{suffix}"
    ).as_posix()
    destination = DATASET_ROOT / output_relpath
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source, destination)
    return {
        "split": split,
        "label": label,
        "source": source_name,
        "source_path": source_path,
        "sha256": sha256,
        "output_relpath": output_relpath,
        "original_label": original_label,
    }


def write_bytes_record(
    content: bytes,
    suffix: str,
    split: str,
    index: int,
    member: str,
    sha256: str,
) -> dict[str, str]:
    output_relpath = (
        Path(split) / "reject" / f"spider_{index:05d}_{sha256[:20]}{suffix}"
    ).as_posix()
    destination = DATASET_ROOT / output_relpath
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_bytes(content)
    return {
        "split": split,
        "label": "reject",
        "source": "spider_mite",
        "source_path": member,
        "sha256": sha256,
        "output_relpath": output_relpath,
        "original_label": "unsupported_tomato_spider_mite",
    }


def prepare_dataset() -> dict[str, object]:
    config_path = DATASET_ROOT / "config.json"
    if config_path.is_file():
        return json.loads(config_path.read_text(encoding="utf-8"))
    if DATASET_ROOT.exists():
        raise RuntimeError(f"Незавершённый gate dataset уже существует: {DATASET_ROOT}")

    for required in (
        PLANTVILLAGE_MANIFEST,
        PLANTVILLAGE_ROOT,
        PLANTDOC_MANIFEST,
        PLANTDOC_ROOT / "dataset",
        TOMATO_ARCHIVE,
    ):
        if not required.exists():
            raise FileNotFoundError(required)

    pv_rows = read_csv(PLANTVILLAGE_MANIFEST)
    pd_rows = [
        row for row in read_csv(PLANTDOC_MANIFEST)
        if row["accepted"].lower() == "true" and row["output_split"] != "test"
    ]
    pv_train, pv_train_per_class = select_plantvillage(
        pv_rows,
        "train",
        PV_TRAIN_MAX_PER_CLASS,
        PV_TRAIN_MIN_PER_CLASS,
    )
    pv_val, pv_val_per_class = select_plantvillage(
        pv_rows,
        "val",
        PV_VAL_MAX_PER_CLASS,
        PV_VAL_MIN_PER_CLASS,
    )
    pv_selected = {"train": pv_train, "val": pv_val}
    pd_selected = {
        split: [row for row in pd_rows if row["output_split"] == split]
        for split in ("train", "val")
    }
    if len(pd_selected["train"]) != 564 or len(pd_selected["val"]) != 100:
        raise RuntimeError("PlantDoc train/val counts не совпали с audit snapshot")

    positive_counts = {
        split: len(pv_selected[split]) + len(pd_selected[split])
        for split in ("train", "val")
    }
    spiders = spider_records()
    spider_limits = {
        "train": min(SPIDER_TRAIN_MAX, len(spiders["train"])),
        "val": min(SPIDER_VAL_MAX, len(spiders["val"])),
    }
    deepweeds_needed = {
        split: positive_counts[split] - spider_limits[split]
        for split in ("train", "val")
    }
    label_dir = Path("/content/deepweeds_labels")
    label_dir.mkdir(parents=True, exist_ok=True)
    deepweeds_rows = {}
    for split in ("train", "val"):
        path = label_dir / f"{split}_subset0.csv"
        url = (
            "https://raw.githubusercontent.com/AlexOlsen/DeepWeeds/"
            f"{DEEPWEEDS_COMMIT}/labels/{split}_subset0.csv"
        )
        download_text(url, path)
        rows = read_csv(path)
        rows.sort(key=lambda row: stable_key(f"deepweeds:{split}", row["Filename"]))
        deepweeds_rows[split] = rows[:deepweeds_needed[split]]
        if len(deepweeds_rows[split]) != deepweeds_needed[split]:
            raise RuntimeError(f"Недостаточно DeepWeeds {split}")

    required_deepweeds = {
        row["Filename"]
        for rows in deepweeds_rows.values()
        for row in rows
    }
    deepweeds_paths, deepweeds_archive_sha256 = prepare_deepweeds(required_deepweeds)

    output_rows = []
    for split in ("train", "val"):
        for index, row in enumerate(pv_selected[split]):
            source = PLANTVILLAGE_ROOT / row["output_relpath"]
            output_rows.append(copy_file_record(
                source=source,
                split=split,
                label="supported",
                source_name="plantvillage",
                source_path=row["source_relpath"],
                sha256=row["sha256"],
                index=index,
                original_label=row["class_name"],
            ))
        for index, row in enumerate(pd_selected[split]):
            source = PLANTDOC_ROOT / "dataset" / row["output_relpath"]
            output_rows.append(copy_file_record(
                source=source,
                split=split,
                label="supported",
                source_name="plantdoc",
                source_path=row["source_path"],
                sha256=row["sha256"],
                index=index,
                original_label=row["canonical_class"],
            ))
        for index, row in enumerate(deepweeds_rows[split]):
            source = deepweeds_paths[row["Filename"]]
            output_rows.append(copy_file_record(
                source=source,
                split=split,
                label="reject",
                source_name="deepweeds",
                source_path=row["Filename"],
                sha256=file_sha256(source),
                index=index,
                original_label=row["Label"],
            ))
        spider_limit = spider_limits[split]
        for index, record in enumerate(spiders[split][:spider_limit]):
            output_rows.append(write_bytes_record(
                content=record["content"],
                suffix=str(record["suffix"]),
                split=split,
                index=index,
                member=str(record["member"]),
                sha256=str(record["sha256"]),
            ))

    hash_splits = {}
    for row in output_rows:
        previous = hash_splits.setdefault(row["sha256"], row["split"])
        if previous != row["split"]:
            raise RuntimeError(f"Exact duplicate пересекает split: {row['sha256']}")

    counts = Counter((row["split"], row["label"], row["source"]) for row in output_rows)
    for split in ("train", "val"):
        accepted = sum(
            count for (row_split, label, _), count in counts.items()
            if row_split == split and label == "supported"
        )
        rejected = sum(
            count for (row_split, label, _), count in counts.items()
            if row_split == split and label == "reject"
        )
        if accepted != rejected:
            raise RuntimeError(f"Gate {split} несбалансирован: {accepted} != {rejected}")

    manifest_path = DATASET_ROOT / "manifest.csv"
    with manifest_path.open("w", encoding="utf-8", newline="") as output:
        writer = csv.DictWriter(output, fieldnames=list(output_rows[0]))
        writer.writeheader()
        writer.writerows(sorted(output_rows, key=lambda row: row["output_relpath"]))

    config = {
        "seed": SEED,
        "classes": ["reject", "supported"],
        "test_used": False,
        "deepweeds_commit": DEEPWEEDS_COMMIT,
        "deepweeds_archive_sha256": deepweeds_archive_sha256,
        "plantvillage_per_class": {
            "train": pv_train_per_class,
            "val": pv_val_per_class,
        },
        "unsupported_tomato_examples_available": any(spider_limits.values()),
        "licenses": {
            "DeepWeeds": DEEPWEEDS_LICENSE,
            "PlantDoc": PLANTDOC_LICENSE,
            "PlantVillage": "existing project source; attribution retained",
        },
        "counts": {
            f"{split}/{label}/{source}": count
            for (split, label, source), count in sorted(counts.items())
        },
    }
    config_path.write_text(
        json.dumps(config, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    shutil.rmtree(DEEPWEEDS_ROOT, ignore_errors=True)
    DEEPWEEDS_ARCHIVE.unlink(missing_ok=True)
    return config


def evaluate_validation(model, save_dir: Path) -> dict[str, object]:
    import numpy as np

    rows = [
        row for row in read_csv(DATASET_ROOT / "manifest.csv")
        if row["split"] == "val"
    ]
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
        probabilities = result.probs.data.detach().cpu().numpy()
        predictions.append({
            "source": row["source"],
            "expected": row["label"],
            "support_probability": float(probabilities[1]),
            "correct_at_0_50": (
                (probabilities[1] >= 0.5) == (row["label"] == "supported")
            ),
            "image_relpath": row["output_relpath"],
        })

    by_source = {
        source: [row for row in predictions if row["source"] == source]
        for source in ("plantdoc", "plantvillage", "deepweeds", "spider_mite")
    }
    threshold_rows = []
    for raw_threshold in np.arange(0.50, 1.00, 0.01):
        threshold = round(float(raw_threshold), 2)
        metrics = {"threshold": threshold}
        for source, source_rows in by_source.items():
            accepted = sum(
                float(row["support_probability"]) >= threshold
                for row in source_rows
            )
            metrics[f"{source}_count"] = len(source_rows)
            metrics[f"{source}_acceptance"] = (
                accepted / len(source_rows) if source_rows else None
            )
        threshold_rows.append(metrics)

    eligible = [
        row for row in threshold_rows
        if row["plantdoc_acceptance"] >= MIN_PLANTDOC_RECALL
        and row["plantvillage_acceptance"] >= MIN_PLANTVILLAGE_RECALL
        and row["deepweeds_acceptance"] <= MAX_DEEPWEEDS_FALSE_ACCEPT
        and (
            row["spider_mite_acceptance"] is None
            or row["spider_mite_acceptance"] <= MAX_SPIDER_FALSE_ACCEPT
        )
    ]
    selected = min(eligible, key=lambda row: row["threshold"], default=None)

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
        "scope": (
            "known validation strata only; unrelated-object and unsupported-tomato "
            "challenge sets still required"
        ),
        "policy": {
            "minimum_plantdoc_recall": MIN_PLANTDOC_RECALL,
            "minimum_plantvillage_recall": MIN_PLANTVILLAGE_RECALL,
            "maximum_deepweeds_false_accept": MAX_DEEPWEEDS_FALSE_ACCEPT,
            "maximum_spider_false_accept": (
                MAX_SPIDER_FALSE_ACCEPT if by_source["spider_mite"] else None
            ),
        },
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
    dataset_config = prepare_dataset()
    print(json.dumps(dataset_config, ensure_ascii=False, indent=2))
    if arguments.prepare_only:
        print("Input-gate dataset проверен; обучение не запускалось.")
        return

    ensure_package("ultralytics", ULTRALYTICS_VERSION)
    import torch
    import ultralytics
    from ultralytics import YOLO

    if not torch.cuda.is_available():
        raise RuntimeError("CUDA недоступна")
    epochs = 2 if arguments.smoke else FULL_EPOCHS
    patience = 2 if arguments.smoke else FULL_PATIENCE
    run_name = "tomato9_input_gate_smoke" if arguments.smoke else "tomato9_input_gate"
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
        "purpose": "input gate smoke" if arguments.smoke else "input gate candidate",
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
        print(f"Input-gate smoke завершён: {save_dir}")
        return

    best_model = YOLO(str(save_dir / "weights/best.pt"))
    if best_model.names != {0: "reject", 1: "supported"}:
        raise RuntimeError(f"Неверный gate class order: {best_model.names}")
    summary = evaluate_validation(best_model, save_dir)
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    if summary["passed"]:
        print("Input-gate validation пройден. Test не открывался.")
    else:
        print("Input-gate validation не пройден. Test запускать нельзя.")


if __name__ == "__main__":
    main()
