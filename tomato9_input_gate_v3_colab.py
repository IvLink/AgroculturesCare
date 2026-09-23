from __future__ import annotations

import argparse
import hashlib
import json
import platform
import shutil
import subprocess
import sys
import urllib.parse
from collections import Counter, defaultdict
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

import tomato9_input_gate_v2_colab as gate_v2


SEED = 42
IMAGE_SIZE = 160
BATCH_SIZE = 64
FULL_EPOCHS = 20
FULL_PATIENCE = 5
OPEN_IMAGES_TRAIN_MAX_PER_CLASS = 100
OPEN_IMAGES_TRAIN_MIN_PER_CLASS = 30
OPEN_IMAGES_VAL_PER_CLASS = 50
SPIDER_VALIDATION_RATIO = 0.20

MIN_PLANTDOC_RECALL = 0.95
MIN_PLANTVILLAGE_RECALL = 0.95
MAX_DEEPWEEDS_FALSE_ACCEPT = 0.02
MAX_OPEN_IMAGES_FALSE_ACCEPT = 0.02
MAX_OPEN_IMAGES_CLASS_FALSE_ACCEPT = 0.10
MAX_SPIDER_FALSE_ACCEPT = 0.05

DRIVE_ROOT = Path("/content/drive/MyDrive/AgroAI")
BASE_DATASET_ROOT = Path("/content/tomato9_input_gate")
DATASET_ROOT = Path("/content/tomato9_input_gate_v3")
STAGING_ROOT = Path("/content/tomato9_input_gate_v3_build")
RUNS_ROOT = DRIVE_ROOT / "runs"
DATASETS_ROOT = DRIVE_ROOT / "datasets"
DATASET_ARCHIVE = DATASETS_ROOT / "tomato9_input_gate_v3.zip"
DATASET_ARCHIVE_METADATA = DATASETS_ROOT / "tomato9_input_gate_v3_archive.json"
TEMPORARY_ARCHIVE = Path("/content/tomato9_input_gate_v3.zip")
V1_CHALLENGE_ATTRIBUTION = (
    RUNS_ROOT / "tomato9_input_gate/unrelated_validation/attribution.csv"
)
CACHE_ROOT = Path("/content/tomato9_input_gate_v3_sources")
RESTORE_ROOT = Path("/content/tomato9_input_gate_v3_restore")

PLANTVILLAGE_GITHUB_COMMIT = "7f7ecc7e1eaca78107e3affe7cb5abd9427e139a1"
PLANTVILLAGE_HF_REVISION = "9e97599868962bd0079b8db4b7f1efa9185fa1e7"
PLANTVILLAGE_LICENSE = "CC BY-SA 3.0"
SPIDER_CLASS = "Tomato___Spider_mites Two-spotted_spider_mite"
PLANTVILLAGE_HF_ROOT = (
    "https://huggingface.co/datasets/mohanty/PlantVillage/resolve/"
    f"{PLANTVILLAGE_HF_REVISION}"
)
SPIDER_TRAIN_LIST_URL = f"{PLANTVILLAGE_HF_ROOT}/splits/color_train.txt"
SPIDER_LEAF_MAP_URL = f"{PLANTVILLAGE_HF_ROOT}/leaf_grouping/leaf-map.json"
PLANTVILLAGE_MODEL_CARD_URL = f"{PLANTVILLAGE_HF_ROOT}/README.md"
SPIDER_IMAGE_URL = (
    "https://raw.githubusercontent.com/spMohanty/PlantVillage-Dataset/"
    f"{PLANTVILLAGE_GITHUB_COMMIT}/{{source_path}}"
)

OPEN_IMAGES_CLASSES = {
    **gate_v2.open_images.CHALLENGE_CLASSES,
    "/m/05s2s": "Plant",
    "/m/0fm3zh": "Flowerpot",
    "/m/0c9ph5": "Flower",
    "/m/07j7r": "Tree",
    "/m/07j87": "Tomato fruit",
}
NEW_OPEN_IMAGES_CLASSES = {
    label_id: class_name
    for label_id, class_name in OPEN_IMAGES_CLASSES.items()
    if label_id not in gate_v2.open_images.CHALLENGE_CLASSES
}


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("--prepare-only", action="store_true")
    parser.add_argument("--smoke", action="store_true")
    parser.add_argument("--report", action="store_true")
    return parser.parse_args()


def stable_key(namespace: str, value: str) -> str:
    return hashlib.sha256(f"{SEED}:{namespace}:{value}".encode()).hexdigest()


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


def run_drive_script(name: str, *arguments: str) -> None:
    script = DRIVE_ROOT / name
    if not script.is_file():
        raise FileNotFoundError(script)
    subprocess.check_call([sys.executable, str(script), *arguments])


def ensure_base_dataset() -> None:
    base_manifest = BASE_DATASET_ROOT / "manifest.csv"
    base_config = BASE_DATASET_ROOT / "config.json"
    if base_manifest.is_file() and base_config.is_file():
        return
    if BASE_DATASET_ROOT.exists():
        shutil.rmtree(BASE_DATASET_ROOT)

    plantvillage_root = Path("/content/tomato9")
    plantdoc_root = Path("/content/plantdoc_tomato")
    if not plantvillage_root.is_dir():
        run_drive_script("tomato9_restore_colab.py")
    if not (plantdoc_root / "plantdoc_tomato_manifest.csv").is_file():
        if plantdoc_root.exists():
            shutil.rmtree(plantdoc_root)
        run_drive_script("plantdoc_prepare_colab.py")
    run_drive_script("tomato9_input_gate_colab.py", "--prepare-only")
    if not base_manifest.is_file() or not base_config.is_file():
        raise RuntimeError("Base input-gate dataset не восстановлен")


def restore_dataset_archive() -> dict[str, object] | None:
    archive_exists = DATASET_ARCHIVE.is_file()
    metadata_exists = DATASET_ARCHIVE_METADATA.is_file()
    if archive_exists != metadata_exists:
        raise RuntimeError("V3 archive и metadata должны существовать вместе")
    if not archive_exists:
        return None

    metadata = json.loads(DATASET_ARCHIVE_METADATA.read_text(encoding="utf-8"))
    archive_sha256 = gate_v2.file_sha256(DATASET_ARCHIVE)
    if archive_sha256 != metadata.get("archive_sha256"):
        raise RuntimeError("V3 archive SHA-256 не совпал")

    shutil.rmtree(RESTORE_ROOT, ignore_errors=True)
    RESTORE_ROOT.mkdir(parents=True)
    with ZipFile(DATASET_ARCHIVE) as archive:
        for member in archive.infolist():
            member_path = Path(member.filename)
            if member_path.is_absolute() or ".." in member_path.parts:
                raise RuntimeError(f"Некорректный путь в V3 archive: {member.filename}")
        archive.extractall(RESTORE_ROOT)

    restored = RESTORE_ROOT / DATASET_ROOT.name
    config_path = restored / "config.json"
    manifest_path = restored / "manifest.csv"
    if not config_path.is_file() or not manifest_path.is_file():
        raise RuntimeError("V3 archive не содержит config/manifest")
    if gate_v2.file_sha256(config_path) != metadata.get("config_sha256"):
        raise RuntimeError("V3 archived config SHA-256 не совпал")
    if gate_v2.file_sha256(manifest_path) != metadata.get("manifest_sha256"):
        raise RuntimeError("V3 archived manifest SHA-256 не совпал")
    file_count = sum(path.is_file() for path in restored.rglob("*"))
    if file_count != metadata.get("file_count"):
        raise RuntimeError(f"V3 archive file count не совпал: {file_count}")

    restored.replace(DATASET_ROOT)
    shutil.rmtree(RESTORE_ROOT, ignore_errors=True)
    print(f"V3 dataset восстановлен из Drive archive: {DATASET_ARCHIVE}")
    return json.loads((DATASET_ROOT / "config.json").read_text(encoding="utf-8"))


def archive_dataset() -> None:
    DATASETS_ROOT.mkdir(parents=True, exist_ok=True)
    TEMPORARY_ARCHIVE.unlink(missing_ok=True)
    files = sorted(path for path in DATASET_ROOT.rglob("*") if path.is_file())
    with ZipFile(TEMPORARY_ARCHIVE, "w", compression=ZIP_DEFLATED) as archive:
        for index, path in enumerate(files, start=1):
            archive.write(path, (Path(DATASET_ROOT.name) / path.relative_to(DATASET_ROOT)))
            if index % 1000 == 0:
                print(f"V3 archive: {index}/{len(files)}")

    archive_part = DATASET_ARCHIVE.with_suffix(".zip.part")
    metadata_part = DATASET_ARCHIVE_METADATA.with_suffix(".json.part")
    shutil.copy2(TEMPORARY_ARCHIVE, archive_part)
    metadata = {
        "archive_sha256": gate_v2.file_sha256(archive_part),
        "config_sha256": gate_v2.file_sha256(DATASET_ROOT / "config.json"),
        "manifest_sha256": gate_v2.file_sha256(DATASET_ROOT / "manifest.csv"),
        "file_count": len(files),
    }
    metadata_part.write_text(
        json.dumps(metadata, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    archive_part.replace(DATASET_ARCHIVE)
    metadata_part.replace(DATASET_ARCHIVE_METADATA)
    TEMPORARY_ARCHIVE.unlink()
    print(f"V3 dataset сохранён в Drive archive: {DATASET_ARCHIVE}")


def read_open_images_candidates(annotations_path: Path) -> dict[str, set[str]]:
    candidates: dict[str, set[str]] = defaultdict(set)
    for row in gate_v2.open_images.read_csv(annotations_path):
        label_id = row["LabelName"]
        if label_id in OPEN_IMAGES_CLASSES and row["Confidence"] == "1":
            candidates[label_id].add(row["ImageID"])
    return candidates


def prepare_open_images_records(
    annotations_path: Path, metadata_path: Path
) -> tuple[list[dict[str, str]], list[dict[str, str]]]:
    existing_holdout = gate_v2.read_csv(V1_CHALLENGE_ATTRIBUTION)
    existing_counts = Counter(row["challenge_class"] for row in existing_holdout)
    expected_counts = Counter({
        class_name: OPEN_IMAGES_VAL_PER_CLASS
        for class_name in gate_v2.open_images.CHALLENGE_CLASSES.values()
    })
    if existing_counts != expected_counts:
        raise RuntimeError(f"Неожиданный v1 Open Images holdout: {dict(existing_counts)}")

    candidates = read_open_images_candidates(annotations_path)
    validation = [dict(row) for row in existing_holdout]
    used_ids = {row["image_id"] for row in validation}
    for label_id, class_name in NEW_OPEN_IMAGES_CLASSES.items():
        ordered = sorted(
            candidates[label_id],
            key=lambda image_id: stable_key(
                f"open-images-v3-val:{label_id}", image_id
            ),
        )
        selected = [image_id for image_id in ordered if image_id not in used_ids]
        selected = selected[:OPEN_IMAGES_VAL_PER_CLASS]
        if len(selected) != OPEN_IMAGES_VAL_PER_CLASS:
            raise RuntimeError(f"Недостаточно Open Images val для {class_name}")
        for image_id in selected:
            validation.append({
                "image_id": image_id,
                "label_id": label_id,
                "challenge_class": class_name,
            })
            used_ids.add(image_id)

    train = []
    for label_id, class_name in OPEN_IMAGES_CLASSES.items():
        ordered = sorted(
            candidates[label_id],
            key=lambda image_id: stable_key(
                f"open-images-v3-train:{label_id}", image_id
            ),
        )
        selected = [image_id for image_id in ordered if image_id not in used_ids]
        selected = selected[:OPEN_IMAGES_TRAIN_MAX_PER_CLASS]
        if len(selected) < OPEN_IMAGES_TRAIN_MIN_PER_CLASS:
            raise RuntimeError(
                f"Недостаточно Open Images train для {class_name}: {len(selected)}"
            )
        for image_id in selected:
            train.append({
                "image_id": image_id,
                "label_id": label_id,
                "challenge_class": class_name,
            })
            used_ids.add(image_id)

    train = gate_v2.open_images.attach_metadata(train, metadata_path)
    validation = gate_v2.open_images.attach_metadata(validation, metadata_path)
    return train, validation


def download_open_images(
    records: list[dict[str, str]], expected_hashes: dict[str, str]
) -> None:
    images_root = gate_v2.open_images.CACHE_ROOT / "images"
    images_root.mkdir(parents=True, exist_ok=True)
    for index, row in enumerate(records, start=1):
        image_path = images_root / f"{row['image_id']}.jpg"
        gate_v2.open_images.download(
            gate_v2.open_images.OPEN_IMAGES_IMAGE_URL.format(
                image_id=row["image_id"]
            ),
            image_path,
        )
        sha256 = gate_v2.file_sha256(image_path)
        expected = expected_hashes.get(row["image_id"])
        if expected is not None and sha256 != expected:
            raise RuntimeError(f"Open Images SHA-256 изменился: {row['image_id']}")
        row["image_path"] = str(image_path)
        row["sha256"] = sha256
        row["dhash64"] = difference_hash(image_path)
        if index % 100 == 0 or index == len(records):
            print(f"Open Images v3: {index}/{len(records)}")


def remove_open_images_leaks(
    train: list[dict[str, str]], validation: list[dict[str, str]]
) -> tuple[list[dict[str, str]], int]:
    validation_hashes = [int(row["dhash64"], 16) for row in validation]
    filtered = [
        row for row in train
        if all(
            (int(row["dhash64"], 16) ^ validation_hash).bit_count() > 4
            for validation_hash in validation_hashes
        )
    ]
    counts = Counter(row["challenge_class"] for row in filtered)
    for class_name in OPEN_IMAGES_CLASSES.values():
        if counts[class_name] < OPEN_IMAGES_TRAIN_MIN_PER_CLASS:
            raise RuntimeError(
                f"После near-duplicate audit недостаточно {class_name}: "
                f"{counts[class_name]}"
            )
    return filtered, len(train) - len(filtered)


def spider_leaf_id(source_path: str, leaf_map: dict[str, list[str]]) -> str:
    metadata_name = Path(source_path).stem.split("___", 1)[1].lower()
    candidates = leaf_map.get(metadata_name)
    if not candidates:
        raise RuntimeError(f"Нет leaf_id для {source_path}")
    prefix = f"{SPIDER_CLASS}:::"
    matches = [value.removeprefix(prefix) for value in candidates if value.startswith(prefix)]
    if len(matches) != 1:
        raise RuntimeError(f"Неоднозначный leaf_id для {source_path}: {candidates}")
    return matches[0]


def prepare_spider_records() -> tuple[list[dict[str, str]], list[dict[str, str]], dict]:
    source_root = CACHE_ROOT / "plantvillage"
    source_root.mkdir(parents=True, exist_ok=True)
    train_list_path = source_root / "color_train.txt"
    leaf_map_path = source_root / "leaf-map.json"
    model_card_path = source_root / "README.md"
    gate_v2.open_images.download(SPIDER_TRAIN_LIST_URL, train_list_path)
    gate_v2.open_images.download(SPIDER_LEAF_MAP_URL, leaf_map_path)
    gate_v2.open_images.download(PLANTVILLAGE_MODEL_CARD_URL, model_card_path)

    source_paths = [
        line.strip()
        for line in train_list_path.read_text(encoding="utf-8").splitlines()
        if f"/{SPIDER_CLASS}/" in line
    ]
    if len(source_paths) != 1_356:
        raise RuntimeError(f"Неожиданный spider train count: {len(source_paths)}")
    leaf_map = json.loads(leaf_map_path.read_text(encoding="utf-8"))
    by_leaf: dict[str, list[str]] = defaultdict(list)
    for source_path in source_paths:
        by_leaf[spider_leaf_id(source_path, leaf_map)].append(source_path)
    if len(by_leaf) != 339:
        raise RuntimeError(f"Неожиданный spider leaf count: {len(by_leaf)}")

    groups = sorted(
        by_leaf.items(),
        key=lambda item: stable_key("spider-validation-leaf", item[0]),
    )
    validation_target = round(len(source_paths) * SPIDER_VALIDATION_RATIO)
    validation_paths = []
    train_paths = []
    for _, group_paths in groups:
        target = validation_paths if len(validation_paths) < validation_target else train_paths
        target.extend(sorted(group_paths))
    if set(train_paths) & set(validation_paths):
        raise RuntimeError("Spider train/val path leakage")

    images_root = source_root / "images"
    images_root.mkdir(exist_ok=True)

    def build_records(paths: list[str], split: str) -> list[dict[str, str]]:
        records = []
        for index, source_path in enumerate(paths, start=1):
            suffix = Path(source_path).suffix.lower()
            image_path = images_root / (
                hashlib.sha256(source_path.encode()).hexdigest()[:24] + suffix
            )
            encoded_path = urllib.parse.quote(source_path, safe="/")
            gate_v2.open_images.download(
                SPIDER_IMAGE_URL.format(source_path=encoded_path), image_path
            )
            records.append({
                "source_path": source_path,
                "image_path": str(image_path),
                "sha256": gate_v2.file_sha256(image_path),
                "dhash64": difference_hash(image_path),
                "leaf_id": spider_leaf_id(source_path, leaf_map),
                "split": split,
            })
            if index % 100 == 0 or index == len(paths):
                print(f"Spider {split}: {index}/{len(paths)}")
        return records

    train = build_records(train_paths, "train")
    validation = build_records(validation_paths, "val")
    provenance = {
        "github_commit": PLANTVILLAGE_GITHUB_COMMIT,
        "huggingface_revision": PLANTVILLAGE_HF_REVISION,
        "license": PLANTVILLAGE_LICENSE,
        "train_list_sha256": gate_v2.file_sha256(train_list_path),
        "leaf_map_sha256": gate_v2.file_sha256(leaf_map_path),
        "model_card_sha256": gate_v2.file_sha256(model_card_path),
        "official_test_images_evaluated": False,
    }
    return train, validation, provenance


def copy_base_record(row: dict[str, str]) -> dict[str, str]:
    source = BASE_DATASET_ROOT / row["output_relpath"]
    if not source.is_file():
        raise FileNotFoundError(source)
    destination = STAGING_ROOT / row["output_relpath"]
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source, destination)
    return dict(row)


def copy_reject_record(
    source_path: Path,
    split: str,
    source_name: str,
    source_id: str,
    sha256: str,
    original_label: str,
    index: int,
) -> dict[str, str]:
    suffix = source_path.suffix.lower()
    output_relpath = (
        Path(split)
        / "reject"
        / f"{source_name}_{index:05d}_{sha256[:20]}{suffix}"
    ).as_posix()
    destination = STAGING_ROOT / output_relpath
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source_path, destination)
    return {
        "split": split,
        "label": "reject",
        "source": source_name,
        "source_path": source_id,
        "sha256": sha256,
        "output_relpath": output_relpath,
        "original_label": original_label,
    }


def prepare_dataset() -> dict[str, object]:
    config_path = DATASET_ROOT / "config.json"
    if config_path.is_file():
        if DATASET_ARCHIVE.exists() != DATASET_ARCHIVE_METADATA.exists():
            raise RuntimeError("V3 archive и metadata должны существовать вместе")
        if not DATASET_ARCHIVE.exists():
            archive_dataset()
        return json.loads(config_path.read_text(encoding="utf-8"))
    if DATASET_ROOT.exists():
        raise RuntimeError(f"Незавершённый v3 dataset уже существует: {DATASET_ROOT}")
    restored_config = restore_dataset_archive()
    if restored_config is not None:
        return restored_config
    ensure_base_dataset()
    for required in (
        BASE_DATASET_ROOT / "manifest.csv",
        BASE_DATASET_ROOT / "config.json",
        V1_CHALLENGE_ATTRIBUTION,
    ):
        if not required.is_file():
            raise FileNotFoundError(required)

    gate_v2.open_images.CACHE_ROOT.mkdir(parents=True, exist_ok=True)
    metadata_path = gate_v2.open_images.CACHE_ROOT / "validation-images-with-rotation.csv"
    annotations_path = gate_v2.open_images.CACHE_ROOT / "validation-image-labels.csv"
    gate_v2.open_images.download(gate_v2.open_images.OPEN_IMAGES_METADATA_URL, metadata_path)
    gate_v2.open_images.download(
        gate_v2.open_images.OPEN_IMAGES_ANNOTATIONS_URL, annotations_path
    )
    open_images_train, open_images_val = prepare_open_images_records(
        annotations_path, metadata_path
    )
    known_hashes = {
        row["image_id"]: row["sha256"]
        for row in gate_v2.read_csv(V1_CHALLENGE_ATTRIBUTION)
    }
    download_open_images(open_images_train, {})
    download_open_images(open_images_val, known_hashes)
    open_images_train, open_images_near_duplicates_excluded = (
        remove_open_images_leaks(open_images_train, open_images_val)
    )

    spider_train, spider_val, spider_provenance = prepare_spider_records()
    base_rows = gate_v2.read_csv(BASE_DATASET_ROOT / "manifest.csv")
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
            key=lambda row: stable_key(f"deepweeds-v3:{split}", row["source_path"]),
        )
        for split in ("train", "val")
    }
    deepweeds_train_count = (
        len(supported["train"]) - len(open_images_train) - len(spider_train)
    )
    if deepweeds_train_count <= 0 or len(deepweeds["train"]) < deepweeds_train_count:
        raise RuntimeError("Недостаточно DeepWeeds для сбалансированного v3 train")

    shutil.rmtree(STAGING_ROOT, ignore_errors=True)
    STAGING_ROOT.mkdir(parents=True)
    output_rows = []
    for split in ("train", "val"):
        output_rows.extend(copy_base_record(row) for row in supported[split])
    output_rows.extend(
        copy_base_record(row) for row in deepweeds["train"][:deepweeds_train_count]
    )
    output_rows.extend(copy_base_record(row) for row in deepweeds["val"])
    for split, rows in (("train", open_images_train), ("val", open_images_val)):
        output_rows.extend(
            copy_reject_record(
                source_path=Path(row["image_path"]),
                split=split,
                source_name="openimages",
                source_id=row["image_id"],
                sha256=row["sha256"],
                original_label=row["challenge_class"],
                index=index,
            )
            for index, row in enumerate(rows)
        )
    for split, rows in (("train", spider_train), ("val", spider_val)):
        output_rows.extend(
            copy_reject_record(
                source_path=Path(row["image_path"]),
                split=split,
                source_name="spider_mite",
                source_id=row["source_path"],
                sha256=row["sha256"],
                original_label=SPIDER_CLASS,
                index=index,
            )
            for index, row in enumerate(rows)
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
        raise RuntimeError(f"V3 train несбалансирован: {train_supported} != {train_rejected}")

    gate_v2.write_csv(
        STAGING_ROOT / "manifest.csv",
        sorted(output_rows, key=lambda row: row["output_relpath"]),
    )
    open_images_attribution = []
    for split, rows in (("train", open_images_train), ("val", open_images_val)):
        open_images_attribution.extend({"v3_split": split, **row} for row in rows)
    gate_v2.write_csv(
        STAGING_ROOT / "openimages_attribution.csv", open_images_attribution
    )
    spider_attribution = [
        row for rows in (spider_train, spider_val) for row in rows
    ]
    gate_v2.write_csv(STAGING_ROOT / "spider_attribution.csv", spider_attribution)

    config = {
        "seed": SEED,
        "classes": ["reject", "supported"],
        "test_used": False,
        "base_dataset_config_sha256": gate_v2.file_sha256(
            BASE_DATASET_ROOT / "config.json"
        ),
        "openimages": {
            "metadata_sha256": gate_v2.file_sha256(metadata_path),
            "annotations_sha256": gate_v2.file_sha256(annotations_path),
            "train_per_class": dict(sorted(Counter(
                row["challenge_class"] for row in open_images_train
            ).items())),
            "validation_per_class": dict(sorted(Counter(
                row["challenge_class"] for row in open_images_val
            ).items())),
            "train_near_duplicates_excluded": open_images_near_duplicates_excluded,
        },
        "spider_mite": {
            **spider_provenance,
            "train_images": len(spider_train),
            "validation_images": len(spider_val),
            "train_leaf_count": len({row["leaf_id"] for row in spider_train}),
            "validation_leaf_count": len({row["leaf_id"] for row in spider_val}),
        },
        "counts": {
            f"{split}/{label}/{source}": count
            for (split, label, source), count in sorted(counts.items())
        },
        "licenses": {
            "Open Images": gate_v2.open_images.OPEN_IMAGES_LICENSE,
            "DeepWeeds": "CC BY 4.0",
            "PlantDoc": "CC BY 4.0",
            "PlantVillage": "existing project source; attribution retained",
            "PlantVillage Spider Mites": PLANTVILLAGE_LICENSE,
        },
    }
    (STAGING_ROOT / "config.json").write_text(
        json.dumps(config, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    STAGING_ROOT.replace(DATASET_ROOT)
    archive_dataset()
    return config


def evaluate_validation(model, save_dir: Path) -> dict[str, object]:
    rows = [
        row for row in gate_v2.read_csv(DATASET_ROOT / "manifest.csv")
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
            "plantdoc", "plantvillage", "deepweeds", "openimages", "spider_mite"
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

    eligible = [
        row for row in threshold_rows
        if row["plantdoc_acceptance"] >= MIN_PLANTDOC_RECALL
        and row["plantvillage_acceptance"] >= MIN_PLANTVILLAGE_RECALL
        and row["deepweeds_acceptance"] <= MAX_DEEPWEEDS_FALSE_ACCEPT
        and row["openimages_acceptance"] <= MAX_OPEN_IMAGES_FALSE_ACCEPT
        and row["openimages_max_class_acceptance"]
        <= MAX_OPEN_IMAGES_CLASS_FALSE_ACCEPT
        and row["spider_mite_acceptance"] <= MAX_SPIDER_FALSE_ACCEPT
    ]
    selected = max(eligible, key=lambda row: row["threshold"], default=None)
    lowest = min(eligible, key=lambda row: row["threshold"], default=None)

    output_root = save_dir / "validation_gate"
    output_root.mkdir()
    gate_v2.write_csv(output_root / "predictions.csv", predictions)
    gate_v2.write_csv(
        output_root / "thresholds.csv",
        [
            {**row, "openimages_per_class": json.dumps(
                row["openimages_per_class"], ensure_ascii=False, sort_keys=True
            )}
            for row in threshold_rows
        ],
    )
    summary = {
        "test_evaluated": False,
        "selection_rule": "strictest eligible threshold",
        "policy": {
            "minimum_plantdoc_recall": MIN_PLANTDOC_RECALL,
            "minimum_plantvillage_recall": MIN_PLANTVILLAGE_RECALL,
            "maximum_deepweeds_false_accept": MAX_DEEPWEEDS_FALSE_ACCEPT,
            "maximum_openimages_false_accept": MAX_OPEN_IMAGES_FALSE_ACCEPT,
            "maximum_openimages_class_false_accept": (
                MAX_OPEN_IMAGES_CLASS_FALSE_ACCEPT
            ),
            "maximum_spider_false_accept": MAX_SPIDER_FALSE_ACCEPT,
        },
        "eligible_threshold_range": (
            {"minimum": lowest["threshold"], "maximum": selected["threshold"]}
            if selected is not None and lowest is not None
            else None
        ),
        "selected_threshold": selected,
        "passed": selected is not None,
        "remaining_test": (
            "PlantVillage official spider-mite test and a new disjoint Open Images "
            "holdout must be frozen before final evaluation"
        ),
    }
    (output_root / "summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    return summary


def report_validation() -> None:
    validation_root = RUNS_ROOT / "tomato9_input_gate_v3/validation_gate"
    summary_path = validation_root / "summary.json"
    thresholds_path = validation_root / "thresholds.csv"
    if not summary_path.is_file():
        raise FileNotFoundError(summary_path)
    if not thresholds_path.is_file():
        raise FileNotFoundError(thresholds_path)

    rows = gate_v2.read_csv(thresholds_path)
    numeric_fields = (
        "threshold",
        "plantdoc_acceptance",
        "plantvillage_acceptance",
        "deepweeds_acceptance",
        "openimages_acceptance",
        "openimages_max_class_acceptance",
        "spider_mite_acceptance",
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
            "spider_mite_false_accept": row["spider_mite_acceptance"],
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
        and row["spider_mite_acceptance"] <= MAX_SPIDER_FALSE_ACCEPT
    ]
    support_preserving = max(
        support_feasible, key=lambda row: row["threshold"], default=None
    )
    rejection_passing = min(
        rejection_feasible, key=lambda row: row["threshold"], default=None
    )
    at_half = next(row for row in rows if row["threshold"] == 0.5)
    report = {
        "test_evaluated": False,
        "at_threshold_0_50": compact(at_half),
        "strictest_threshold_preserving_support_recall": compact(
            support_preserving
        ),
        "lowest_threshold_passing_all_rejection_policy": compact(
            rejection_passing
        ),
        "threshold_overlap_exists": (
            support_preserving is not None
            and rejection_passing is not None
            and rejection_passing["threshold"] <= support_preserving["threshold"]
        ),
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
        print("Input-gate v3 dataset проверен; обучение не запускалось.")
        return

    gate_v2.ensure_package("ultralytics", gate_v2.ULTRALYTICS_VERSION)
    import torch
    import ultralytics
    from ultralytics import YOLO

    if not torch.cuda.is_available():
        raise RuntimeError("CUDA недоступна")
    epochs = 2 if arguments.smoke else FULL_EPOCHS
    patience = 2 if arguments.smoke else FULL_PATIENCE
    run_name = "tomato9_input_gate_v3_smoke" if arguments.smoke else "tomato9_input_gate_v3"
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
        "purpose": "input gate v3 smoke" if arguments.smoke else "input gate v3 candidate",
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
        print(f"Input-gate v3 smoke завершён: {save_dir}")
        return

    best_model = YOLO(str(save_dir / "weights/best.pt"))
    if best_model.names != {0: "reject", 1: "supported"}:
        raise RuntimeError(f"Неверный gate class order: {best_model.names}")
    summary = evaluate_validation(best_model, save_dir)
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    if summary["passed"]:
        print("Input-gate v3 validation пройден. Test не открывался.")
    else:
        print("Input-gate v3 validation не пройден. Test запускать нельзя.")


if __name__ == "__main__":
    main()
