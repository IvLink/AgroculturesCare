from __future__ import annotations

import csv
import hashlib
import json
import re
import shutil
import subprocess
import sys
from collections import Counter, defaultdict
from pathlib import Path
from zipfile import ZipFile

import tomato9_input_gate_colab as base_gate
import tomato9_leaf_gate_v4_colab as gate


FROZEN_THRESHOLD = 0.46
EXPECTED_MODEL_SHA256 = (
    "68d8bda3fea434aa6bf677fbaf8b2a57d90b084384e1c7ed0c63ad622929b2ec"
)
EXPECTED_MENDELEY_ARCHIVE_SHA256 = (
    "677e32fad7fd3eb3e532e03c137bf570127b2448750d591a382650b9b8f426b1"
)
EXPECTED_DEEPWEEDS_ARCHIVE_SHA256 = (
    "0961f63c01b997bfab1559ad09e99c0e8130617fd96a8b92fdc09940e01b0ce8"
)
EXPECTED_DEEPWEEDS_TEST_CSV_SHA256 = (
    "fb212793b988bc0455aae2e48cb9eb3168014c2f47fbdb93f5f1e284e0974f75"
)
EXPECTED_V4_CONFIG_SHA256 = (
    "60061805c4cb7b62f3635400ccc7d44d4c925cf3cf6a2c973c302a67c3bfcb01"
)

MIN_FIELD_TOMATO_RECALL = 0.95
MAX_DEEPWEEDS_FALSE_ACCEPT = 0.02
MAX_DEEPWEEDS_CLASS_FALSE_ACCEPT = 0.10
DEEPWEEDS_PER_CLASS = 100

RUN_ROOT = gate.RUNS_ROOT / "tomato9_leaf_gate_v4-2"
WEIGHTS = RUN_ROOT / "weights/best.pt"
VALIDATION_SUMMARY = RUN_ROOT / "validation_gate/summary.json"
FINAL_TEST_ROOT = RUN_ROOT / "final_test"

MENDELEY_DOI = "10.17632/bpfd9cns5g.2"
MENDELEY_LICENSE = "CC BY 4.0"
MENDELEY_ARCHIVE_URL = (
    "https://data.mendeley.com/public-api/zip/bpfd9cns5g/download/2"
)
MENDELEY_ARCHIVE = Path("/content/tomato_leaf_mendeley_v2.zip")
MENDELEY_ROOT = Path("/content/tomato_leaf_mendeley_v2")
MENDELEY_RAW_MARKER = "/TomatoLeafMulticlass (Raw Data)/images/"
EXPECTED_MENDELEY_RAW_IMAGES = 731
EXPECTED_MENDELEY_CAPTURE_GROUPS = 302
MIN_MENDELEY_AUDITED_IMAGES = 150

DEEPWEEDS_TEST_CSV_URL = (
    "https://raw.githubusercontent.com/AlexOlsen/DeepWeeds/"
    f"{base_gate.DEEPWEEDS_COMMIT}/labels/test_subset0.csv"
)
DEEPWEEDS_TEST_CSV = Path("/content/deepweeds_labels/test_subset0.csv")
DEEPWEEDS_FINAL_ROOT = Path("/content/deepweeds_leaf_gate_v4_final")
DEEPWEEDS_CLASS_NAMES = {
    "0": "Chinee apple",
    "1": "Lantana",
    "2": "Parkinsonia",
    "3": "Parthenium",
    "4": "Prickly acacia",
    "5": "Rubber vine",
    "6": "Siam weed",
    "7": "Snake weed",
    "8": "Negative",
}


def file_sha256(path: Path) -> str:
    return gate.gate_v3.gate_v2.file_sha256(path)


def bytes_sha256(content: bytes) -> str:
    return hashlib.sha256(content).hexdigest()


def stable_key(namespace: str, value: str) -> str:
    return hashlib.sha256(f"42:{namespace}:{value}".encode()).hexdigest()


def read_csv(path: Path) -> list[dict[str, str]]:
    return gate.gate_v3.gate_v2.read_csv(path)


def write_csv(path: Path, rows: list[dict[str, object]]) -> None:
    if not rows:
        raise RuntimeError(f"Пустой CSV запрещён: {path}")
    preferred = [
        "source",
        "source_class",
        "image_id",
        "image_path",
        "support_probability",
        "accepted",
        "sha256",
        "dhash64",
    ]
    keys = {key for row in rows for key in row}
    fieldnames = [key for key in preferred if key in keys]
    fieldnames.extend(sorted(keys - set(fieldnames)))
    with path.open("w", encoding="utf-8", newline="") as output:
        writer = csv.DictWriter(output, fieldnames=fieldnames)
        writer.writeheader()
        writer.writerows(rows)


def download(url: str, destination: Path) -> None:
    destination.parent.mkdir(parents=True, exist_ok=True)
    gate.gate_v3.gate_v2.open_images.download(url, destination)


def verify_image(path: Path) -> None:
    from PIL import Image

    try:
        with Image.open(path) as image:
            image.verify()
    except Exception:
        path.unlink(missing_ok=True)
        raise


def difference_hash(path: Path) -> str:
    return gate.gate_v3.difference_hash(path)


def is_near_duplicate(value: int, references: list[int]) -> bool:
    return any((value ^ reference).bit_count() <= 4 for reference in references)


def validate_frozen_candidate() -> dict[str, object]:
    for required in (WEIGHTS, VALIDATION_SUMMARY):
        if not required.is_file():
            raise FileNotFoundError(required)
    model_sha256 = file_sha256(WEIGHTS)
    if model_sha256 != EXPECTED_MODEL_SHA256:
        raise RuntimeError(
            f"V4 model SHA-256 изменился: {model_sha256}"
        )
    summary = json.loads(VALIDATION_SUMMARY.read_text(encoding="utf-8"))
    selected = summary.get("selected_threshold")
    if not summary.get("passed") or not isinstance(selected, dict):
        raise RuntimeError("V4 validation не пройдена")
    if selected.get("threshold") != FROZEN_THRESHOLD:
        raise RuntimeError(
            f"V4 threshold изменился: {selected.get('threshold')}"
        )
    if summary.get("test_evaluated") is not False:
        raise RuntimeError("V4 validation summary уже содержит test evaluation")
    return {
        "model_sha256": model_sha256,
        "threshold": FROZEN_THRESHOLD,
        "validation_summary_sha256": file_sha256(VALIDATION_SUMMARY),
    }


def load_development_rows() -> list[dict[str, str]]:
    shutil.rmtree(gate.DATASET_ROOT, ignore_errors=True)
    if gate.restore_dataset_archive() is None:
        raise FileNotFoundError(gate.DATASET_ARCHIVE)
    manifest = gate.DATASET_ROOT / "manifest.csv"
    config = gate.DATASET_ROOT / "config.json"
    archive_metadata = gate.DATASET_ARCHIVE_METADATA
    for required in (manifest, config, archive_metadata):
        if not required.is_file():
            raise FileNotFoundError(required)
    metadata = json.loads(archive_metadata.read_text(encoding="utf-8"))
    if file_sha256(manifest) != metadata.get("manifest_sha256"):
        raise RuntimeError("V4 manifest не совпал с Drive archive metadata")
    if file_sha256(config) != metadata.get("config_sha256"):
        raise RuntimeError("V4 config не совпал с Drive archive metadata")
    if file_sha256(config) != EXPECTED_V4_CONFIG_SHA256:
        raise RuntimeError("V4 config не совпал с frozen candidate")
    rows = read_csv(manifest)
    if len(rows) != 10_116:
        raise RuntimeError(f"Неожиданный V4 manifest count: {len(rows)}")
    return rows


def development_fingerprints(
    rows: list[dict[str, str]], source: str | None = None
) -> tuple[set[str], list[int]]:
    selected = [row for row in rows if source is None or row["source"] == source]
    exact_hashes = {row["sha256"] for row in selected}
    perceptual_hashes = []
    for index, row in enumerate(selected, start=1):
        path = gate.DATASET_ROOT / row["output_relpath"]
        if not path.is_file():
            raise FileNotFoundError(path)
        if file_sha256(path) != row["sha256"]:
            raise RuntimeError(f"Development file не совпал с manifest: {path}")
        perceptual_hashes.append(int(difference_hash(path), 16))
        if index % 1000 == 0 or index == len(selected):
            print(f"Development audit {source or 'all'}: {index}/{len(selected)}")
    return exact_hashes, perceptual_hashes


def collect_mendeley_test(
    development_hashes: set[str], development_dhashes: list[int]
) -> tuple[list[dict[str, str]], dict[str, object]]:
    download(MENDELEY_ARCHIVE_URL, MENDELEY_ARCHIVE)
    archive_sha256 = file_sha256(MENDELEY_ARCHIVE)
    if archive_sha256 != EXPECTED_MENDELEY_ARCHIVE_SHA256:
        raise RuntimeError(f"Mendeley archive SHA-256 изменился: {archive_sha256}")

    with ZipFile(MENDELEY_ARCHIVE) as archive:
        members = [
            member
            for member in archive.infolist()
            if MENDELEY_RAW_MARKER in member.filename
            and Path(member.filename).suffix.lower() == ".jpg"
            and not member.is_dir()
        ]
        if len(members) != EXPECTED_MENDELEY_RAW_IMAGES:
            raise RuntimeError(f"Неожиданный Mendeley raw count: {len(members)}")
        by_capture = defaultdict(list)
        for member in members:
            name = Path(member.filename).name
            capture_id = name.split("_JPG.rf.", 1)[0]
            if not re.fullmatch(r"IMG_\d+", capture_id):
                raise RuntimeError(f"Неожиданный Mendeley filename: {name}")
            by_capture[capture_id].append(member)
        if len(by_capture) != EXPECTED_MENDELEY_CAPTURE_GROUPS:
            raise RuntimeError(
                f"Неожиданный Mendeley capture count: {len(by_capture)}"
            )

        MENDELEY_ROOT.mkdir(parents=True, exist_ok=True)
        records = []
        selected_dhashes: list[int] = []
        development_duplicates = 0
        internal_duplicates = 0
        for capture_id, group in sorted(by_capture.items()):
            member = min(
                group,
                key=lambda value: stable_key("mendeley-representative", value.filename),
            )
            content = archive.read(member)
            sha256 = bytes_sha256(content)
            if sha256 in development_hashes:
                development_duplicates += 1
                continue
            path = MENDELEY_ROOT / f"{capture_id}_{sha256[:16]}.jpg"
            if not path.is_file():
                path.write_bytes(content)
            if file_sha256(path) != sha256:
                raise RuntimeError(f"Mendeley extracted file изменился: {path}")
            verify_image(path)
            dhash64 = difference_hash(path)
            dhash = int(dhash64, 16)
            if is_near_duplicate(dhash, development_dhashes):
                development_duplicates += 1
                continue
            if is_near_duplicate(dhash, selected_dhashes):
                internal_duplicates += 1
                continue
            selected_dhashes.append(dhash)
            records.append({
                "source": "mendeley_field_tomato",
                "source_class": "tomato_leaf",
                "image_id": capture_id,
                "image_path": str(path),
                "sha256": sha256,
                "dhash64": dhash64,
                "archive_member": member.filename,
            })

    if len(records) < MIN_MENDELEY_AUDITED_IMAGES:
        raise RuntimeError(f"Недостаточно Mendeley images после audit: {len(records)}")
    print(f"Mendeley field tomato: {len(records)}")
    return records, {
        "doi": MENDELEY_DOI,
        "version": 2,
        "license": MENDELEY_LICENSE,
        "archive_sha256": archive_sha256,
        "raw_images": len(members),
        "capture_groups": len(by_capture),
        "evaluated_representatives": len(records),
        "development_duplicates_excluded": development_duplicates,
        "internal_duplicates_excluded": internal_duplicates,
        "selection": (
            "at most one deterministic representative per filename capture group, "
            "followed by exact/perceptual duplicate exclusions"
        ),
        "metric_scope": "pooled recall across the seven published categories",
    }


def collect_deepweeds_test(
    development_rows: list[dict[str, str]],
    development_hashes: set[str],
    development_dhashes: list[int],
) -> tuple[list[dict[str, str]], dict[str, object]]:
    download(DEEPWEEDS_TEST_CSV_URL, DEEPWEEDS_TEST_CSV)
    csv_sha256 = file_sha256(DEEPWEEDS_TEST_CSV)
    if csv_sha256 != EXPECTED_DEEPWEEDS_TEST_CSV_SHA256:
        raise RuntimeError(f"DeepWeeds test CSV SHA-256 изменился: {csv_sha256}")
    test_rows = read_csv(DEEPWEEDS_TEST_CSV)
    if len(test_rows) != 3_507:
        raise RuntimeError(f"Неожиданный DeepWeeds test count: {len(test_rows)}")
    label_counts = Counter(row["Label"] for row in test_rows)
    if set(label_counts) != set(DEEPWEEDS_CLASS_NAMES):
        raise RuntimeError(f"Неожиданные DeepWeeds labels: {label_counts}")

    development_deepweeds = [
        row for row in development_rows if row["source"] == "deepweeds"
    ]
    development_names = {row["source_path"] for row in development_deepweeds}
    test_names = {row["Filename"] for row in test_rows}
    if development_names & test_names:
        raise RuntimeError("DeepWeeds official test пересекается с development")
    base_gate.ensure_package("gdown", base_gate.GDOWN_VERSION)
    if not base_gate.DEEPWEEDS_ARCHIVE.is_file():
        subprocess.check_call([
            sys.executable,
            "-m",
            "gdown",
            base_gate.DEEPWEEDS_ARCHIVE_ID,
            "--output",
            str(base_gate.DEEPWEEDS_ARCHIVE),
        ])
    archive_sha256 = file_sha256(base_gate.DEEPWEEDS_ARCHIVE)
    if archive_sha256 != EXPECTED_DEEPWEEDS_ARCHIVE_SHA256:
        raise RuntimeError(f"DeepWeeds archive SHA-256 изменился: {archive_sha256}")
    shutil.rmtree(DEEPWEEDS_FINAL_ROOT, ignore_errors=True)
    DEEPWEEDS_FINAL_ROOT.mkdir(parents=True)
    with ZipFile(base_gate.DEEPWEEDS_ARCHIVE) as archive:
        members = {}
        for member in archive.infolist():
            if member.is_dir() or Path(member.filename).name not in test_names:
                continue
            name = Path(member.filename).name
            if name in members:
                raise RuntimeError(f"DeepWeeds filename повторяется в archive: {name}")
            members[name] = member
        missing = test_names - members.keys()
        if missing:
            raise FileNotFoundError(
                f"В DeepWeeds archive нет {len(missing)} test images"
            )

        by_label = defaultdict(list)
        for row in test_rows:
            by_label[row["Label"]].append(row)
        records = []
        selected_dhashes: list[int] = []
        development_duplicates = 0
        internal_duplicates = 0
        for label, class_name in DEEPWEEDS_CLASS_NAMES.items():
            candidates = sorted(
                by_label[label],
                key=lambda row: stable_key(
                    f"deepweeds-final:{label}", row["Filename"]
                ),
            )
            selected_for_class = 0
            for row in candidates:
                content = archive.read(members[row["Filename"]])
                sha256 = bytes_sha256(content)
                if sha256 in development_hashes:
                    development_duplicates += 1
                    continue
                path = DEEPWEEDS_FINAL_ROOT / row["Filename"]
                path.write_bytes(content)
                if file_sha256(path) != sha256:
                    raise RuntimeError(f"DeepWeeds extracted file изменился: {path}")
                verify_image(path)
                dhash64 = difference_hash(path)
                dhash = int(dhash64, 16)
                if is_near_duplicate(dhash, development_dhashes):
                    development_duplicates += 1
                    path.unlink()
                    continue
                if is_near_duplicate(dhash, selected_dhashes):
                    internal_duplicates += 1
                    path.unlink()
                    continue
                selected_dhashes.append(dhash)
                records.append({
                    "source": "deepweeds_official_test",
                    "source_class": class_name,
                    "image_id": row["Filename"],
                    "image_path": str(path),
                    "sha256": sha256,
                    "dhash64": dhash64,
                    "label_id": label,
                })
                selected_for_class += 1
                if selected_for_class == DEEPWEEDS_PER_CLASS:
                    break
            if selected_for_class != DEEPWEEDS_PER_CLASS:
                raise RuntimeError(
                    f"Недостаточно DeepWeeds {class_name} после audit: "
                    f"{selected_for_class}"
                )
            print(f"DeepWeeds test {class_name}: {selected_for_class}")

    return records, {
        "commit": base_gate.DEEPWEEDS_COMMIT,
        "license": base_gate.DEEPWEEDS_LICENSE,
        "official_test_csv_sha256": csv_sha256,
        "archive_sha256": archive_sha256,
        "official_test_images": len(test_rows),
        "images_per_class": DEEPWEEDS_PER_CLASS,
        "evaluated_images": len(records),
        "development_duplicates_excluded": development_duplicates,
        "internal_duplicates_excluded": internal_duplicates,
        "independence_scope": (
            "unused official image-level test fold from the same DeepWeeds source"
        ),
    }


def load_model_and_warm_up(development_rows: list[dict[str, str]]):
    gate.gate_v3.gate_v2.ensure_package(
        "ultralytics", gate.gate_v3.gate_v2.ULTRALYTICS_VERSION
    )
    import torch
    from ultralytics import YOLO

    if not torch.cuda.is_available():
        raise RuntimeError("CUDA недоступна")
    model = YOLO(str(WEIGHTS))
    if model.names != {0: "reject", 1: "supported"}:
        raise RuntimeError(f"Неверный gate class order: {model.names}")
    warmup_path = gate.DATASET_ROOT / development_rows[0]["output_relpath"]
    list(model.predict(
        source=[str(warmup_path)],
        imgsz=gate.IMAGE_SIZE,
        batch=1,
        device=0,
        stream=True,
        verbose=False,
    ))
    return model


def metrics_by_source(
    predictions: list[dict[str, object]], source: str
) -> dict[str, object]:
    rows = [row for row in predictions if row["source"] == source]
    accepted = sum(bool(row["accepted"]) for row in rows)
    return {
        "count": len(rows),
        "accepted": accepted,
        "acceptance": accepted / len(rows),
    }


def evaluate(
    model,
    frozen: dict[str, object],
    records: list[dict[str, str]],
    source_config: dict[str, object],
) -> dict[str, object]:
    state_path = FINAL_TEST_ROOT / "state.json"
    FINAL_TEST_ROOT.mkdir(parents=True)
    write_csv(FINAL_TEST_ROOT / "test_manifest.csv", records)
    state = {
        "status": "started",
        "test_consumed": True,
        "test_evaluated": False,
        **frozen,
        "test_manifest_sha256": file_sha256(
            FINAL_TEST_ROOT / "test_manifest.csv"
        ),
    }
    state_path.write_text(
        json.dumps(state, ensure_ascii=False, indent=2), encoding="utf-8"
    )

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
        probability = float(result.probs.data.detach().cpu().numpy()[1])
        predictions.append({
            "source": record["source"],
            "source_class": record["source_class"],
            "image_id": record["image_id"],
            "support_probability": probability,
            "accepted": probability >= FROZEN_THRESHOLD,
            "sha256": record["sha256"],
        })

    field_tomato = metrics_by_source(predictions, "mendeley_field_tomato")
    deepweeds = metrics_by_source(predictions, "deepweeds_official_test")
    deepweeds_predictions = [
        row for row in predictions if row["source"] == "deepweeds_official_test"
    ]
    per_class = {}
    for class_name in DEEPWEEDS_CLASS_NAMES.values():
        rows = [
            row for row in deepweeds_predictions
            if row["source_class"] == class_name
        ]
        false_accepts = sum(bool(row["accepted"]) for row in rows)
        per_class[class_name] = {
            "count": len(rows),
            "false_accepts": false_accepts,
            "false_accept_rate": false_accepts / len(rows),
        }
    maximum_class_false_accept = max(
        row["false_accept_rate"] for row in per_class.values()
    )
    passed = (
        field_tomato["acceptance"] >= MIN_FIELD_TOMATO_RECALL
        and deepweeds["acceptance"] <= MAX_DEEPWEEDS_FALSE_ACCEPT
        and maximum_class_false_accept <= MAX_DEEPWEEDS_CLASS_FALSE_ACCEPT
    )

    summary = {
        "purpose": "one-shot frozen leaf-gate V4 field final test",
        "test_evaluated": True,
        "threshold_frozen": True,
        **frozen,
        "test_manifest_sha256": state["test_manifest_sha256"],
        "sources": source_config,
        "policy": {
            "minimum_field_tomato_recall": MIN_FIELD_TOMATO_RECALL,
            "maximum_deepweeds_false_accept": MAX_DEEPWEEDS_FALSE_ACCEPT,
            "maximum_deepweeds_class_false_accept": (
                MAX_DEEPWEEDS_CLASS_FALSE_ACCEPT
            ),
        },
        "metrics": {
            "field_tomato": field_tomato,
            "deepweeds": {
                **deepweeds,
                "false_accepts": deepweeds["accepted"],
                "false_accept_rate": deepweeds["acceptance"],
                "maximum_class_false_accept": maximum_class_false_accept,
                "per_class": per_class,
            },
        },
        "passed": passed,
        "gate_candidate_accepted": passed,
        "overall_pipeline_production_ready": False,
        "remaining_pipeline_work": [
            "downstream disease classifier validation",
            "unsupported-disease open-set rejection",
            "end-to-end Android camera validation",
        ],
    }
    write_csv(FINAL_TEST_ROOT / "predictions.csv", predictions)
    predictions_sha256 = file_sha256(FINAL_TEST_ROOT / "predictions.csv")
    summary["predictions_sha256"] = predictions_sha256
    (FINAL_TEST_ROOT / "summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    state["status"] = "completed"
    state["test_evaluated"] = True
    state["predictions_sha256"] = predictions_sha256
    state["summary_sha256"] = file_sha256(FINAL_TEST_ROOT / "summary.json")
    state_path.write_text(
        json.dumps(state, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    return summary


def main() -> None:
    if FINAL_TEST_ROOT.exists():
        raise FileExistsError(
            f"V4 final test уже начат или завершён: {FINAL_TEST_ROOT}"
        )
    frozen = validate_frozen_candidate()
    development_rows = load_development_rows()
    model = load_model_and_warm_up(development_rows)

    development_hashes, development_dhashes = development_fingerprints(
        development_rows
    )
    frozen["development_manifest_sha256"] = file_sha256(
        gate.DATASET_ROOT / "manifest.csv"
    )
    field_tomato, field_config = collect_mendeley_test(
        development_hashes, development_dhashes
    )
    deepweeds, deepweeds_config = collect_deepweeds_test(
        development_rows, development_hashes, development_dhashes
    )
    records = field_tomato + deepweeds
    summary = evaluate(
        model,
        frozen,
        records,
        {
            "field_tomato": field_config,
            "deepweeds": deepweeds_config,
        },
    )
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    if summary["passed"]:
        print("Leaf-gate V4 field final test пройден. V4 больше не обучать.")
    else:
        print("Leaf-gate V4 field final test не пройден. V4 отклонён без V5.")
        raise SystemExit(2)


if __name__ == "__main__":
    main()
