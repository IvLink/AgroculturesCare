"""Fine-tune tomato9 on real PlantDoc images with PlantVillage replay.

Run ``plantdoc_prepare_colab.py`` first. Use ``--smoke`` for a two-epoch
pipeline check; the full run always restarts from the verified PlantVillage
baseline rather than continuing smoke weights. PlantDoc test is never opened.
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
PLANTVILLAGE_REPLAY_PER_CLASS = 100
PLANTVILLAGE_VALIDATION_PER_CLASS = 20
FULL_EPOCHS = 20
FULL_PATIENCE = 5

PLANTDOC_COMMIT = "5467f6012d78d1c446145d5f582da6096f852ae8"
EXPECTED_PLANTDOC_SOURCE_FILES = 746
EXPECTED_PLANTDOC_ACCEPTED_FILES = 728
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
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".bmp", ".webp"}

DRIVE_ROOT = Path("/content/drive/MyDrive/AgroAI")
PLANTVILLAGE_ROOT = Path("/content/tomato9")
PLANTVILLAGE_MANIFEST = DRIVE_ROOT / "datasets/tomato9_manifest.csv"
PLANTDOC_ROOT = Path("/content/plantdoc_tomato")
COMBINED_ROOT = Path("/content/tomato9_plantdoc_finetune")
BASELINE_WEIGHTS = DRIVE_ROOT / "runs/tomato9_baseline/weights/best.pt"
RUNS_ROOT = DRIVE_ROOT / "runs"


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--smoke",
        action="store_true",
        help="Run two epochs under a separate name; weights are not a candidate.",
    )
    parser.add_argument(
        "--prepare-only",
        action="store_true",
        help="Build and verify the combined dataset without installing or training.",
    )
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


def stable_order(record: dict[str, str]) -> str:
    return hashlib.sha256(
        f"{SEED}:{record['sha256']}:{record.get('source_path', '')}".encode()
    ).hexdigest()


def copy_record(
    source: Path,
    split: str,
    class_name: str,
    prefix: str,
    sha256: str,
) -> str:
    if not source.is_file():
        raise FileNotFoundError(source)
    extension = source.suffix.lower()
    if extension not in IMAGE_EXTENSIONS:
        raise RuntimeError(f"Неожиданный формат изображения: {source}")
    destination = COMBINED_ROOT / split / class_name / f"{prefix}_{sha256[:24]}{extension}"
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source, destination)
    return destination.relative_to(COMBINED_ROOT).as_posix()


def prepare_combined_dataset() -> dict[str, object]:
    config_path = COMBINED_ROOT / "config.json"
    if config_path.is_file():
        config = json.loads(config_path.read_text(encoding="utf-8"))
        expected_config = {
            "seed": SEED,
            "classes": EXPECTED_CLASSES,
            "plantdoc_commit": PLANTDOC_COMMIT,
            "plantvillage_manifest_sha256": PLANTVILLAGE_MANIFEST_SHA256,
            "plantvillage_replay_per_class": PLANTVILLAGE_REPLAY_PER_CLASS,
            "plantvillage_validation_per_class": PLANTVILLAGE_VALIDATION_PER_CLASS,
            "plantdoc_test_used": False,
        }
        if any(config.get(key) != value for key, value in expected_config.items()):
            raise RuntimeError(f"Существующий combined dataset несовместим: {config_path}")
        return config
    if COMBINED_ROOT.exists():
        raise RuntimeError(
            f"Незавершённый combined dataset уже существует: {COMBINED_ROOT}"
        )

    plantdoc_summary_path = PLANTDOC_ROOT / "summary.json"
    plantdoc_manifest_path = PLANTDOC_ROOT / "plantdoc_tomato_manifest.csv"
    plantdoc_dataset_root = PLANTDOC_ROOT / "dataset"
    for required in (
        plantdoc_summary_path,
        plantdoc_manifest_path,
        plantdoc_dataset_root,
        PLANTVILLAGE_MANIFEST,
        PLANTVILLAGE_ROOT,
    ):
        if not required.exists():
            raise FileNotFoundError(required)

    plantdoc_summary = json.loads(plantdoc_summary_path.read_text(encoding="utf-8"))
    if plantdoc_summary.get("source_commit") != PLANTDOC_COMMIT:
        raise RuntimeError("PlantDoc summary относится к другому snapshot")
    if (
        plantdoc_summary.get("source_files") != EXPECTED_PLANTDOC_SOURCE_FILES
        or plantdoc_summary.get("accepted_files") != EXPECTED_PLANTDOC_ACCEPTED_FILES
    ):
        raise RuntimeError("PlantDoc audit counts не совпали с проверенным snapshot")
    if plantdoc_summary.get("target_spot_available") is not False:
        raise RuntimeError("Контракт PlantDoc неожиданно изменился")
    if file_sha256(PLANTVILLAGE_MANIFEST) != PLANTVILLAGE_MANIFEST_SHA256:
        raise RuntimeError("PlantVillage manifest SHA-256 не совпал")

    plantdoc_records = read_csv(plantdoc_manifest_path)
    plantvillage_records = read_csv(PLANTVILLAGE_MANIFEST)
    accepted_plantdoc = [
        record for record in plantdoc_records if record["accepted"].lower() == "true"
    ]

    # Any source crossing an evaluation boundary is protected from exact replay leakage.
    plantdoc_all_hashes = {
        record["sha256"] for record in accepted_plantdoc
    }
    plantvillage_eval_hashes = {
        record["sha256"]
        for record in plantvillage_records
        if record["split"] in {"val", "test"}
    }
    plantvillage_test_hashes = {
        record["sha256"]
        for record in plantvillage_records
        if record["split"] == "test"
    }

    combined_rows = []
    skipped_cross_source = []

    # PlantDoc contributes all cleaned train/val images. Its official test stays untouched.
    for record in accepted_plantdoc:
        output_split = record["output_split"]
        if output_split == "test":
            continue
        if output_split == "train" and record["sha256"] in plantvillage_eval_hashes:
            skipped_cross_source.append({
                "source": "PlantDoc",
                "reason": "exact_duplicate_of_plantvillage_eval",
                "source_path": record["source_path"],
                "sha256": record["sha256"],
            })
            continue
        if output_split == "val" and record["sha256"] in plantvillage_test_hashes:
            skipped_cross_source.append({
                "source": "PlantDoc",
                "reason": "exact_duplicate_of_plantvillage_test",
                "source_path": record["source_path"],
                "sha256": record["sha256"],
            })
            continue
        source = plantdoc_dataset_root / record["output_relpath"]
        output_relpath = copy_record(
            source,
            output_split,
            record["canonical_class"],
            "pd",
            record["sha256"],
        )
        combined_rows.append({
            "source": "PlantDoc",
            "source_split": record["source_split"],
            "source_path": record["source_path"],
            "sha256": record["sha256"],
            "class_name": record["canonical_class"],
            "output_split": output_split,
            "output_relpath": output_relpath,
        })

    plantvillage_train = defaultdict(list)
    for record in plantvillage_records:
        if record["split"] == "train":
            plantvillage_train[record["class_name"]].append(record)

    for class_name in EXPECTED_CLASSES:
        eligible_by_hash = {}
        for record in plantvillage_train[class_name]:
            if record["sha256"] in plantdoc_all_hashes:
                skipped_cross_source.append({
                    "source": "PlantVillage",
                    "reason": "exact_duplicate_of_plantdoc",
                    "source_path": record["source_relpath"],
                    "sha256": record["sha256"],
                })
                continue
            eligible_by_hash.setdefault(record["sha256"], record)
        eligible = list(eligible_by_hash.values())
        eligible.sort(key=stable_order)
        selected = eligible[:PLANTVILLAGE_REPLAY_PER_CLASS]
        if len(selected) != PLANTVILLAGE_REPLAY_PER_CLASS:
            raise RuntimeError(f"Недостаточно replay-изображений для {class_name}")
        for record in selected:
            source = PLANTVILLAGE_ROOT / record["output_relpath"]
            output_relpath = copy_record(
                source,
                "train",
                class_name,
                "pv",
                record["sha256"],
            )
            combined_rows.append({
                "source": "PlantVillage",
                "source_split": "train",
                "source_path": record["source_relpath"],
                "sha256": record["sha256"],
                "class_name": class_name,
                "output_split": "train",
                "output_relpath": output_relpath,
            })

    included_plantdoc_hashes = {
        record["sha256"]
        for record in combined_rows
        if record["source"] == "PlantDoc"
    }
    selected_validation_hashes = set()
    for class_name in EXPECTED_CLASSES:
        eligible_by_hash = {}
        for record in plantvillage_records:
            if record["split"] != "val" or record["class_name"] != class_name:
                continue
            if record["sha256"] in included_plantdoc_hashes:
                skipped_cross_source.append({
                    "source": "PlantVillage",
                    "reason": "exact_duplicate_of_included_plantdoc",
                    "source_path": record["source_relpath"],
                    "sha256": record["sha256"],
                })
                continue
            eligible_by_hash.setdefault(record["sha256"], record)
        eligible = [
            record
            for record in eligible_by_hash.values()
            if record["sha256"] not in selected_validation_hashes
        ]
        eligible.sort(key=stable_order)
        selected = eligible[:PLANTVILLAGE_VALIDATION_PER_CLASS]
        if len(selected) != PLANTVILLAGE_VALIDATION_PER_CLASS:
            raise RuntimeError(
                f"Недостаточно PlantVillage validation-изображений для {class_name}"
            )
        for record in selected:
            selected_validation_hashes.add(record["sha256"])
            source = PLANTVILLAGE_ROOT / record["output_relpath"]
            output_relpath = copy_record(
                source,
                "val",
                class_name,
                "pv",
                record["sha256"],
            )
            combined_rows.append({
                "source": "PlantVillage",
                "source_split": "val",
                "source_path": record["source_relpath"],
                "sha256": record["sha256"],
                "class_name": class_name,
                "output_split": "val",
                "output_relpath": output_relpath,
            })

    actual_classes = {
        split: sorted(path.name for path in (COMBINED_ROOT / split).iterdir())
        for split in ("train", "val")
    }
    if any(classes != EXPECTED_CLASSES for classes in actual_classes.values()):
        raise RuntimeError(f"Неверные classes combined dataset: {actual_classes}")

    counts = Counter(
        (record["output_split"], record["class_name"], record["source"])
        for record in combined_rows
    )
    with (COMBINED_ROOT / "manifest.csv").open(
        "w", encoding="utf-8", newline=""
    ) as output:
        fieldnames = list(combined_rows[0])
        writer = csv.DictWriter(output, fieldnames=fieldnames)
        writer.writeheader()
        writer.writerows(sorted(
            combined_rows,
            key=lambda row: (row["output_split"], row["class_name"], row["source_path"]),
        ))
    with (COMBINED_ROOT / "skipped_cross_source_duplicates.csv").open(
        "w", encoding="utf-8", newline=""
    ) as output:
        fieldnames = ["source", "reason", "source_path", "sha256"]
        writer = csv.DictWriter(output, fieldnames=fieldnames)
        writer.writeheader()
        writer.writerows(skipped_cross_source)

    config = {
        "seed": SEED,
        "classes": EXPECTED_CLASSES,
        "plantdoc_commit": PLANTDOC_COMMIT,
        "plantvillage_manifest_sha256": PLANTVILLAGE_MANIFEST_SHA256,
        "plantvillage_replay_per_class": PLANTVILLAGE_REPLAY_PER_CLASS,
        "plantvillage_validation_per_class": PLANTVILLAGE_VALIDATION_PER_CLASS,
        "plantdoc_test_used": False,
        "counts": {
            f"{split}/{class_name}/{source}": count
            for (split, class_name, source), count in sorted(counts.items())
        },
        "skipped_cross_source_exact_duplicates": len(skipped_cross_source),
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


def main() -> None:
    arguments = parse_args()
    dataset_config = prepare_combined_dataset()
    print(json.dumps(dataset_config, ensure_ascii=False, indent=2))
    if arguments.prepare_only:
        print("Combined dataset проверен; обучение не запускалось.")
        return

    if not BASELINE_WEIGHTS.is_file():
        raise FileNotFoundError(BASELINE_WEIGHTS)
    RUNS_ROOT.mkdir(parents=True, exist_ok=True)
    if file_sha256(BASELINE_WEIGHTS) != BASELINE_WEIGHTS_SHA256:
        raise RuntimeError("PlantVillage baseline best.pt SHA-256 не совпал")
    ensure_training_environment()

    import torch
    import ultralytics
    from ultralytics import YOLO

    if not torch.cuda.is_available():
        raise RuntimeError("CUDA недоступна; в Colab выбери T4 GPU")

    epochs = 2 if arguments.smoke else FULL_EPOCHS
    patience = 2 if arguments.smoke else FULL_PATIENCE
    run_name = "tomato9_plantdoc_smoke" if arguments.smoke else "tomato9_plantdoc_candidate"
    model = YOLO(str(BASELINE_WEIGHTS))
    model.train(
        data=str(COMBINED_ROOT),
        epochs=epochs,
        imgsz=IMAGE_SIZE,
        batch=BATCH_SIZE,
        patience=patience,
        seed=SEED,
        deterministic=True,
        device=0,
        optimizer="AdamW",
        lr0=0.001,
        project=str(RUNS_ROOT),
        name=run_name,
        exist_ok=False,
        save=True,
        plots=True,
        verbose=True,
    )

    save_dir = Path(model.trainer.save_dir)
    environment = {
        "purpose": "pipeline smoke" if arguments.smoke else "PlantDoc candidate",
        "python": platform.python_version(),
        "pytorch": torch.__version__,
        "ultralytics": ultralytics.__version__,
        "cuda_runtime": torch.version.cuda,
        "gpu": torch.cuda.get_device_name(0),
        "baseline_weights_sha256": BASELINE_WEIGHTS_SHA256,
        "epochs": epochs,
        "patience": patience,
        "optimizer": "AdamW",
        "lr0": 0.001,
        "imgsz": IMAGE_SIZE,
        "batch": BATCH_SIZE,
        "seed": SEED,
        "dataset_config": dataset_config,
        "plantdoc_test_evaluated": False,
        "model_names": model.names,
    }
    (save_dir / "environment.json").write_text(
        json.dumps(environment, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    print(f"Run завершён: {save_dir}")
    print("PlantDoc test не использовался.")


if __name__ == "__main__":
    main()
