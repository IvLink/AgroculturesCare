from __future__ import annotations

import argparse
import json
import platform
import shutil
from collections import Counter
from pathlib import Path
from zipfile import ZIP_STORED, ZipFile

import tomato9_input_gate_v3_colab as gate_v3


SEED = 42
IMAGE_SIZE = 160
BATCH_SIZE = 64
FULL_EPOCHS = 20
FULL_PATIENCE = 5

MIN_PLANTDOC_RECALL = 0.95
MIN_PLANTVILLAGE_RECALL = 0.95
MIN_SPIDER_TOMATO_LEAF_RECALL = 0.95
MAX_DEEPWEEDS_FALSE_ACCEPT = 0.02
MAX_OPEN_IMAGES_FALSE_ACCEPT = 0.02
MAX_OPEN_IMAGES_CLASS_FALSE_ACCEPT = 0.10

DRIVE_ROOT = Path("/content/drive/MyDrive/AgroAI")
RUNS_ROOT = DRIVE_ROOT / "runs"
DATASETS_ROOT = DRIVE_ROOT / "datasets"
BASE_DATASET_ROOT = Path("/content/tomato9_input_gate")
V3_DATASET_ROOT = Path("/content/tomato9_input_gate_v3")
DATASET_ROOT = Path("/content/tomato9_leaf_gate_v4")
STAGING_ROOT = Path("/content/tomato9_leaf_gate_v4_build")
RESTORE_ROOT = Path("/content/tomato9_leaf_gate_v4_restore")
DATASET_ARCHIVE = DATASETS_ROOT / "tomato9_leaf_gate_v4.zip"
DATASET_ARCHIVE_METADATA = DATASETS_ROOT / "tomato9_leaf_gate_v4_archive.json"
TEMPORARY_ARCHIVE = Path("/content/tomato9_leaf_gate_v4.zip")


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("--prepare-only", action="store_true")
    parser.add_argument("--smoke", action="store_true")
    return parser.parse_args()


def restore_dataset_archive() -> dict[str, object] | None:
    archive_exists = DATASET_ARCHIVE.is_file()
    metadata_exists = DATASET_ARCHIVE_METADATA.is_file()
    if archive_exists != metadata_exists:
        raise RuntimeError("V4 archive и metadata должны существовать вместе")
    if not archive_exists:
        return None

    metadata = json.loads(DATASET_ARCHIVE_METADATA.read_text(encoding="utf-8"))
    if gate_v3.gate_v2.file_sha256(DATASET_ARCHIVE) != metadata.get("archive_sha256"):
        raise RuntimeError("V4 archive SHA-256 не совпал")
    shutil.rmtree(RESTORE_ROOT, ignore_errors=True)
    RESTORE_ROOT.mkdir(parents=True)
    with ZipFile(DATASET_ARCHIVE) as archive:
        for member in archive.infolist():
            member_path = Path(member.filename)
            if member_path.is_absolute() or ".." in member_path.parts:
                raise RuntimeError(f"Некорректный путь в V4 archive: {member.filename}")
        archive.extractall(RESTORE_ROOT)

    restored = RESTORE_ROOT / DATASET_ROOT.name
    config_path = restored / "config.json"
    manifest_path = restored / "manifest.csv"
    if not config_path.is_file() or not manifest_path.is_file():
        raise RuntimeError("V4 archive не содержит config/manifest")
    if gate_v3.gate_v2.file_sha256(config_path) != metadata.get("config_sha256"):
        raise RuntimeError("V4 archived config SHA-256 не совпал")
    if gate_v3.gate_v2.file_sha256(manifest_path) != metadata.get("manifest_sha256"):
        raise RuntimeError("V4 archived manifest SHA-256 не совпал")
    file_count = sum(path.is_file() for path in restored.rglob("*"))
    if file_count != metadata.get("file_count"):
        raise RuntimeError(f"V4 archive file count не совпал: {file_count}")
    restored.replace(DATASET_ROOT)
    shutil.rmtree(RESTORE_ROOT, ignore_errors=True)
    print(f"V4 dataset восстановлен из Drive archive: {DATASET_ARCHIVE}")
    return json.loads((DATASET_ROOT / "config.json").read_text(encoding="utf-8"))


def archive_dataset() -> None:
    DATASETS_ROOT.mkdir(parents=True, exist_ok=True)
    TEMPORARY_ARCHIVE.unlink(missing_ok=True)
    files = sorted(path for path in DATASET_ROOT.rglob("*") if path.is_file())
    with ZipFile(TEMPORARY_ARCHIVE, "w", compression=ZIP_STORED) as archive:
        for index, path in enumerate(files, start=1):
            archive.write(path, Path(DATASET_ROOT.name) / path.relative_to(DATASET_ROOT))
            if index % 1000 == 0:
                print(f"V4 archive: {index}/{len(files)}")

    archive_part = DATASET_ARCHIVE.with_suffix(".zip.part")
    metadata_part = DATASET_ARCHIVE_METADATA.with_suffix(".json.part")
    shutil.copy2(TEMPORARY_ARCHIVE, archive_part)
    metadata = {
        "archive_sha256": gate_v3.gate_v2.file_sha256(archive_part),
        "config_sha256": gate_v3.gate_v2.file_sha256(DATASET_ROOT / "config.json"),
        "manifest_sha256": gate_v3.gate_v2.file_sha256(DATASET_ROOT / "manifest.csv"),
        "file_count": len(files),
    }
    metadata_part.write_text(
        json.dumps(metadata, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    archive_part.replace(DATASET_ARCHIVE)
    metadata_part.replace(DATASET_ARCHIVE_METADATA)
    TEMPORARY_ARCHIVE.unlink()
    print(f"V4 dataset сохранён в Drive archive: {DATASET_ARCHIVE}")


def copy_record(
    source_root: Path,
    row: dict[str, str],
    label: str | None = None,
) -> dict[str, str]:
    source = source_root / row["output_relpath"]
    if not source.is_file():
        raise FileNotFoundError(source)
    output_row = dict(row)
    if label is not None and label != row["label"]:
        output_row["label"] = label
        output_row["output_relpath"] = (
            Path(row["split"]) / label / Path(row["output_relpath"]).name
        ).as_posix()
    destination = STAGING_ROOT / output_row["output_relpath"]
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source, destination)
    return output_row


def prepare_dataset() -> dict[str, object]:
    config_path = DATASET_ROOT / "config.json"
    if config_path.is_file():
        if DATASET_ARCHIVE.exists() != DATASET_ARCHIVE_METADATA.exists():
            raise RuntimeError("V4 archive и metadata должны существовать вместе")
        if not DATASET_ARCHIVE.exists():
            archive_dataset()
        return json.loads(config_path.read_text(encoding="utf-8"))
    if DATASET_ROOT.exists():
        raise RuntimeError(f"Незавершённый V4 dataset уже существует: {DATASET_ROOT}")
    restored = restore_dataset_archive()
    if restored is not None:
        return restored

    gate_v3.prepare_dataset()
    gate_v3.ensure_base_dataset()
    base_manifest = BASE_DATASET_ROOT / "manifest.csv"
    v3_manifest = V3_DATASET_ROOT / "manifest.csv"
    for required in (base_manifest, v3_manifest):
        if not required.is_file():
            raise FileNotFoundError(required)

    base_rows = gate_v3.gate_v2.read_csv(base_manifest)
    v3_rows = gate_v3.gate_v2.read_csv(v3_manifest)
    supported = {
        split: [
            row for row in base_rows
            if row["split"] == split and row["label"] == "supported"
        ]
        for split in ("train", "val")
    }
    spider = {
        split: [
            row for row in v3_rows
            if row["split"] == split and row["source"] == "spider_mite"
        ]
        for split in ("train", "val")
    }
    open_images = {
        split: [
            row for row in v3_rows
            if row["split"] == split and row["source"] == "openimages"
        ]
        for split in ("train", "val")
    }
    deepweeds = {
        split: sorted(
            [
                row for row in base_rows
                if row["split"] == split and row["source"] == "deepweeds"
            ],
            key=lambda row: gate_v3.stable_key(
                f"deepweeds-leaf-gate-v4:{split}", row["source_path"]
            ),
        )
        for split in ("train", "val")
    }
    source_counts = {
        "supported_train": len(supported["train"]),
        "supported_val": len(supported["val"]),
        "spider_train": len(spider["train"]),
        "spider_val": len(spider["val"]),
        "openimages_train": len(open_images["train"]),
        "openimages_val": len(open_images["val"]),
        "deepweeds_train": len(deepweeds["train"]),
        "deepweeds_val": len(deepweeds["val"]),
    }
    expected_source_counts = {
        "supported_train": 2_913,
        "supported_val": 550,
        "spider_train": 1_084,
        "spider_val": 272,
        "openimages_train": 1_265,
        "openimages_val": 750,
        "deepweeds_train": 2_913,
        "deepweeds_val": 550,
    }
    if source_counts != expected_source_counts:
        raise RuntimeError(f"Неожиданные V4 source counts: {source_counts}")
    positive_train_count = len(supported["train"]) + len(spider["train"])
    deepweeds_train_count = positive_train_count - len(open_images["train"])
    if deepweeds_train_count <= 0 or len(deepweeds["train"]) < deepweeds_train_count:
        raise RuntimeError("Недостаточно DeepWeeds для сбалансированного V4 train")

    shutil.rmtree(STAGING_ROOT, ignore_errors=True)
    STAGING_ROOT.mkdir(parents=True)
    output_rows = []
    for split in ("train", "val"):
        output_rows.extend(
            copy_record(BASE_DATASET_ROOT, row) for row in supported[split]
        )
        output_rows.extend(
            copy_record(V3_DATASET_ROOT, row, label="supported")
            for row in spider[split]
        )
        output_rows.extend(
            copy_record(V3_DATASET_ROOT, row) for row in open_images[split]
        )
    output_rows.extend(
        copy_record(BASE_DATASET_ROOT, row)
        for row in deepweeds["train"][:deepweeds_train_count]
    )
    output_rows.extend(
        copy_record(BASE_DATASET_ROOT, row) for row in deepweeds["val"]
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
        raise RuntimeError(f"V4 train несбалансирован: {train_supported} != {train_rejected}")

    gate_v3.gate_v2.write_csv(
        STAGING_ROOT / "manifest.csv",
        sorted(output_rows, key=lambda row: row["output_relpath"]),
    )
    shutil.copy2(
        V3_DATASET_ROOT / "openimages_attribution.csv",
        STAGING_ROOT / "openimages_attribution.csv",
    )
    shutil.copy2(
        V3_DATASET_ROOT / "spider_attribution.csv",
        STAGING_ROOT / "spider_attribution.csv",
    )
    config = {
        "purpose": "tomato-leaf suitability gate; not disease support detection",
        "seed": SEED,
        "classes": ["reject", "supported"],
        "test_used": False,
        "spider_mite_semantics": "supported tomato leaf; downstream disease stage decides support",
        "base_dataset_config_sha256": gate_v3.gate_v2.file_sha256(
            BASE_DATASET_ROOT / "config.json"
        ),
        "v3_dataset_config_sha256": gate_v3.gate_v2.file_sha256(
            V3_DATASET_ROOT / "config.json"
        ),
        "counts": {
            f"{split}/{label}/{source}": count
            for (split, label, source), count in sorted(counts.items())
        },
        "licenses": {
            "Open Images": gate_v3.gate_v2.open_images.OPEN_IMAGES_LICENSE,
            "DeepWeeds": "CC BY 4.0",
            "PlantDoc": "CC BY 4.0",
            "PlantVillage": "existing project source; attribution retained",
            "PlantVillage Spider Mites": gate_v3.PLANTVILLAGE_LICENSE,
        },
    }
    (STAGING_ROOT / "config.json").write_text(
        json.dumps(config, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    STAGING_ROOT.replace(DATASET_ROOT)
    archive_dataset()
    return config


def compact_metrics(row: dict | None) -> dict | None:
    if row is None:
        return None
    worst_class, worst_rate = max(
        row["openimages_per_class"].items(), key=lambda item: item[1]
    )
    return {
        "threshold": row["threshold"],
        "plantdoc_recall": row["plantdoc_acceptance"],
        "plantvillage_recall": row["plantvillage_acceptance"],
        "spider_tomato_leaf_recall": row["spider_mite_acceptance"],
        "deepweeds_false_accept": row["deepweeds_acceptance"],
        "openimages_false_accept": row["openimages_acceptance"],
        "worst_openimages_class": worst_class,
        "worst_openimages_class_false_accept": worst_rate,
    }


def evaluate_validation(model, save_dir: Path) -> dict[str, object]:
    rows = [
        row for row in gate_v3.gate_v2.read_csv(DATASET_ROOT / "manifest.csv")
        if row["split"] == "val"
    ]
    stream = model.predict(
        source=[str(DATASET_ROOT / row["output_relpath"]) for row in rows],
        imgsz=IMAGE_SIZE,
        batch=BATCH_SIZE,
        device=0,
        stream=True,
        verbose=False,
    )
    predictions = []
    for row, result in zip(rows, stream, strict=True):
        predictions.append({
            "source": row["source"],
            "source_class": row["original_label"],
            "expected": row["label"],
            "support_probability": float(
                result.probs.data.detach().cpu().numpy()[1]
            ),
            "image_relpath": row["output_relpath"],
        })

    by_source = {
        source: [row for row in predictions if row["source"] == source]
        for source in (
            "plantdoc", "plantvillage", "spider_mite", "deepweeds", "openimages"
        )
    }
    open_images_classes = sorted({
        row["source_class"] for row in by_source["openimages"]
    })
    threshold_rows = []
    for threshold_step in range(5, 100):
        threshold = threshold_step / 100
        metrics = {"threshold": threshold}
        for source, source_rows in by_source.items():
            accepted = sum(
                row["support_probability"] >= threshold for row in source_rows
            )
            metrics[f"{source}_count"] = len(source_rows)
            metrics[f"{source}_acceptance"] = accepted / len(source_rows)
        per_class = {}
        for class_name in open_images_classes:
            class_rows = [
                row for row in by_source["openimages"]
                if row["source_class"] == class_name
            ]
            per_class[class_name] = sum(
                row["support_probability"] >= threshold for row in class_rows
            ) / len(class_rows)
        metrics["openimages_per_class"] = per_class
        metrics["openimages_max_class_acceptance"] = max(per_class.values())
        threshold_rows.append(metrics)

    support_feasible = [
        row for row in threshold_rows
        if row["plantdoc_acceptance"] >= MIN_PLANTDOC_RECALL
        and row["plantvillage_acceptance"] >= MIN_PLANTVILLAGE_RECALL
        and row["spider_mite_acceptance"] >= MIN_SPIDER_TOMATO_LEAF_RECALL
    ]
    rejection_feasible = [
        row for row in threshold_rows
        if row["deepweeds_acceptance"] <= MAX_DEEPWEEDS_FALSE_ACCEPT
        and row["openimages_acceptance"] <= MAX_OPEN_IMAGES_FALSE_ACCEPT
        and row["openimages_max_class_acceptance"]
        <= MAX_OPEN_IMAGES_CLASS_FALSE_ACCEPT
    ]
    eligible = [row for row in support_feasible if row in rejection_feasible]
    selected = max(eligible, key=lambda row: row["threshold"], default=None)
    lowest = min(eligible, key=lambda row: row["threshold"], default=None)
    strictest_support = max(
        support_feasible, key=lambda row: row["threshold"], default=None
    )
    lowest_rejection = min(
        rejection_feasible, key=lambda row: row["threshold"], default=None
    )
    at_half = next(row for row in threshold_rows if row["threshold"] == 0.5)

    output_root = save_dir / "validation_gate"
    output_root.mkdir()
    gate_v3.gate_v2.write_csv(output_root / "predictions.csv", predictions)
    gate_v3.gate_v2.write_csv(
        output_root / "thresholds.csv",
        [
            {**row, "openimages_per_class": json.dumps(
                row["openimages_per_class"], ensure_ascii=False, sort_keys=True
            )}
            for row in threshold_rows
        ],
    )
    summary = {
        "purpose": "tomato-leaf suitability validation",
        "test_evaluated": False,
        "selection_rule": "strictest eligible threshold",
        "policy": {
            "minimum_plantdoc_recall": MIN_PLANTDOC_RECALL,
            "minimum_plantvillage_recall": MIN_PLANTVILLAGE_RECALL,
            "minimum_spider_tomato_leaf_recall": MIN_SPIDER_TOMATO_LEAF_RECALL,
            "maximum_deepweeds_false_accept": MAX_DEEPWEEDS_FALSE_ACCEPT,
            "maximum_openimages_false_accept": MAX_OPEN_IMAGES_FALSE_ACCEPT,
            "maximum_openimages_class_false_accept": (
                MAX_OPEN_IMAGES_CLASS_FALSE_ACCEPT
            ),
        },
        "eligible_threshold_range": (
            {"minimum": lowest["threshold"], "maximum": selected["threshold"]}
            if selected is not None and lowest is not None
            else None
        ),
        "selected_threshold": selected,
        "diagnostics": {
            "at_threshold_0_50": compact_metrics(at_half),
            "strictest_threshold_preserving_support_recall": compact_metrics(
                strictest_support
            ),
            "lowest_threshold_passing_rejection_policy": compact_metrics(
                lowest_rejection
            ),
        },
        "passed": selected is not None,
        "downstream_requirement": (
            "unsupported diseases require a separate disease/open-set rejection stage"
        ),
    }
    (output_root / "summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    return summary


def main() -> None:
    arguments = parse_args()
    dataset_config = prepare_dataset()
    print(json.dumps(dataset_config, ensure_ascii=False, indent=2))
    if arguments.prepare_only:
        print("Leaf-gate V4 dataset проверен; обучение не запускалось.")
        return

    gate_v3.gate_v2.ensure_package("ultralytics", gate_v3.gate_v2.ULTRALYTICS_VERSION)
    import torch
    import ultralytics
    from ultralytics import YOLO

    if not torch.cuda.is_available():
        raise RuntimeError("CUDA недоступна")
    epochs = 2 if arguments.smoke else FULL_EPOCHS
    patience = 2 if arguments.smoke else FULL_PATIENCE
    run_name = "tomato9_leaf_gate_v4_smoke" if arguments.smoke else "tomato9_leaf_gate_v4"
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
        "purpose": "leaf gate v4 smoke" if arguments.smoke else "leaf gate v4 candidate",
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
        json.dumps(environment, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    if arguments.smoke:
        print(f"Leaf-gate V4 smoke завершён: {save_dir}")
        return

    best_model = YOLO(str(save_dir / "weights/best.pt"))
    if best_model.names != {0: "reject", 1: "supported"}:
        raise RuntimeError(f"Неверный gate class order: {best_model.names}")
    summary = evaluate_validation(best_model, save_dir)
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    if summary["passed"]:
        print("Leaf-gate V4 validation пройден. Test не открывался.")
    else:
        print("Leaf-gate V4 validation не пройден. Test запускать нельзя.")


if __name__ == "__main__":
    main()
