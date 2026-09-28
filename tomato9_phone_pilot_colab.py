"""Experimental tomato9 phone-photo fine-tune; run in Colab with the old Drive weights.

Input phone photos are owner-labeled and may contain other illnesses. Split by
capture session is only a proxy for plant ID. No phone holdout or PlantVillage
test image is copied into the training dataset. The output is NOT deployable
until it passes a separate real-phone check.

Example (after mounting Drive and unpacking the ZIP into MyDrive/AgroAI):
  python tomato9_phone_pilot_colab.py \
      --phone-root /content/drive/MyDrive/AgroAI/model/photo \
      --phone-manifest /content/drive/MyDrive/AgroAI/phone_pilot_split.csv --prepare-only
  python tomato9_phone_pilot_colab.py \
      --phone-root /content/drive/MyDrive/AgroAI/model/photo \
      --phone-manifest /content/drive/MyDrive/AgroAI/phone_pilot_split.csv
"""

import argparse
from collections import Counter, defaultdict
import csv
import hashlib
from importlib.metadata import PackageNotFoundError, version
import json
from pathlib import Path
import platform
import shutil


DRIVE = Path("/content/drive/MyDrive/AgroAI")
PV_ROOT = Path("/content/tomato9")
PV_MANIFEST = DRIVE / "datasets/tomato9_manifest.csv"
BASELINE = DRIVE / "runs/tomato9_baseline/weights/best.pt"
DATASET = Path("/content/tomato9_phone_pilot_v1")
RUNS = DRIVE / "runs"
PV_MANIFEST_SHA256 = "a181691bf0b2f61c08038ebeaa98f5fd6537c5875d922c935435e83e884f758f"
BASELINE_SHA256 = "980a2003c95e2e47ea2ff4b3c7282c5bc7a359e86502e86b5a91d9775453ca62"
CLASSES = (
    "Bacterial_spot", "Early_blight", "Late_blight", "Leaf_Mold",
    "Septoria_leaf_spot", "Target_Spot", "Tomato_Yellow_Leaf_Curl_Virus",
    "Tomato_mosaic_virus", "healthy",
)
REPLAY_TRAIN_PER_CLASS = 100
REPLAY_VAL_PER_CLASS = 20
HEALTHY_REPLICAS = 4  # Only train photos; still only ~14 distinct healthy images.
SEED = 42


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def read_csv(path: Path) -> list[dict[str, str]]:
    with path.open(encoding="utf-8", newline="") as source:
        return list(csv.DictReader(source))


def source_path(root: Path, relative: str) -> Path:
    path = (root / relative).resolve()
    if not path.is_relative_to(root.resolve()) or not path.is_file():
        raise ValueError(f"Unsafe or missing source image: {path}")
    return path


def validate_phone(manifest: Path, phone_root: Path) -> list[dict[str, str]]:
    rows = read_csv(manifest)
    if not rows:
        raise ValueError("Empty phone split")
    hashes = set()
    groups = defaultdict(set)
    counts = Counter()
    for row in rows:
        class_name = row["provisional_class"]
        split = row["split"]
        if class_name not in ("healthy", "Late_blight") or split not in ("train", "val", "holdout"):
            raise ValueError(f"Unexpected phone class/split: {row}")
        folder = "healthy_camera" if class_name == "healthy" else "late_bight_camera"
        if Path(row["source_relpath"]).parts[0] != folder:
            raise ValueError(f"Phone label does not match folder: {row}")
        path = source_path(phone_root, row["source_relpath"])
        if sha256(path) != row["sha256"] or row["sha256"] in hashes:
            raise ValueError(f"Phone SHA-256 changed or repeated: {path}")
        hashes.add(row["sha256"])
        group = row["session_group"]
        if not group:
            raise ValueError(f"Missing capture group: {path}")
        groups[group].add(split)
        counts[(split, class_name)] += 1
    if any(len(splits) != 1 for splits in groups.values()):
        raise ValueError("Phone capture session crosses splits")
    if any(not counts[(split, cls)] for split in ("train", "val", "holdout") for cls in ("healthy", "Late_blight")):
        raise ValueError("Phone split is missing healthy or Late_blight")
    return rows


def prepare(phone_root: Path, phone_manifest: Path) -> dict[str, object]:
    if DATASET.exists():
        raise FileExistsError(f"Dataset already exists; never overwrite it: {DATASET}")
    if sha256(BASELINE) != BASELINE_SHA256:
        raise ValueError("Baseline best.pt SHA-256 mismatch")
    if sha256(PV_MANIFEST) != PV_MANIFEST_SHA256:
        raise ValueError("PlantVillage split manifest SHA-256 mismatch")
    phone = validate_phone(phone_manifest, phone_root)
    plantvillage = read_csv(PV_MANIFEST)
    protected_phone = {row["sha256"] for row in phone}
    protected_pv_eval = {row["sha256"] for row in plantvillage if row["split"] in ("val", "test")}
    for row in phone:
        if row["split"] == "train" and row["sha256"] in protected_pv_eval:
            raise ValueError("Phone train duplicates PlantVillage val/test")

    pv_selected = []
    selected_hashes = set(protected_phone)
    for split, limit in (("train", REPLAY_TRAIN_PER_CLASS), ("val", REPLAY_VAL_PER_CLASS)):
        for cls in CLASSES:
            eligible = [row for row in plantvillage if row["split"] == split and row["class_name"] == cls]
            eligible.sort(key=lambda row: hashlib.sha256(f"{SEED}:{row['sha256']}".encode()).hexdigest())
            chosen = []
            for row in eligible:
                if row["sha256"] in selected_hashes:
                    continue
                chosen.append(row)
                selected_hashes.add(row["sha256"])
                if len(chosen) == limit:
                    break
            if len(chosen) != limit:
                raise ValueError(f"Insufficient PlantVillage {split}/{cls}")
            pv_selected.extend((split, row) for row in chosen)

    # Verify every selected source before creating the destination directory.
    for _, row in pv_selected:
        path = source_path(PV_ROOT, row["output_relpath"])
        if sha256(path) != row["sha256"]:
            raise ValueError(f"PlantVillage image differs from manifest: {path}")

    DATASET.mkdir(parents=True)
    counts = Counter()
    for split, row in pv_selected:
        source = source_path(PV_ROOT, row["output_relpath"])
        dest = DATASET / split / row["class_name"] / f"pv_{row['sha256'][:24]}{source.suffix.lower()}"
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, dest)
        counts[(split, row["class_name"], "PlantVillage")] += 1

    for row in phone:
        if row["split"] == "holdout":
            continue
        source = source_path(phone_root, row["source_relpath"])
        cls, split = row["provisional_class"], row["split"]
        replicas = HEALTHY_REPLICAS if split == "train" and cls == "healthy" else 1
        for replica in range(replicas):
            dest = DATASET / split / cls / f"phone_{row['sha256'][:24]}_{replica:02d}{source.suffix.lower()}"
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source, dest)
            counts[(split, cls, "phone")] += 1

    config = {
        "plantvillage_manifest_sha256": PV_MANIFEST_SHA256,
        "baseline_weights_sha256": BASELINE_SHA256,
        "phone_manifest_sha256": sha256(phone_manifest),
        "phone_label_provenance": "owner-assigned, not expert-confirmed",
        "phone_holdout_count": sum(row["split"] == "holdout" for row in phone),
        "phone_holdout_used": False,
        "phone_plant_independent_evaluation": False,
        "healthy_train_replicas": HEALTHY_REPLICAS,
        "counts": {f"{split}/{cls}/{source}": count for (split, cls, source), count in sorted(counts.items())},
    }
    (DATASET / "pilot_config.json").write_text(json.dumps(config, indent=2), encoding="utf-8")
    return config


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--phone-root", type=Path, required=True)
    parser.add_argument("--phone-manifest", type=Path, required=True)
    parser.add_argument("--prepare-only", action="store_true")
    parser.add_argument("--smoke", action="store_true")
    args = parser.parse_args()
    config_path = DATASET / "pilot_config.json"
    if config_path.exists():
        config = json.loads(config_path.read_text(encoding="utf-8"))
        if config["phone_manifest_sha256"] != sha256(args.phone_manifest):
            raise ValueError("Existing dataset uses a different phone split")
    else:
        config = prepare(args.phone_root, args.phone_manifest)
    print(json.dumps(config, ensure_ascii=False, indent=2))
    if args.prepare_only:
        return

    if sha256(BASELINE) != BASELINE_SHA256:
        raise ValueError("Baseline best.pt SHA-256 mismatch")
    try:
        installed = version("ultralytics")
    except PackageNotFoundError:
        installed = None
    if installed != "8.4.150":
        raise RuntimeError("In Colab: pip install ultralytics==8.4.150")
    import torch
    from ultralytics import YOLO

    if not torch.cuda.is_available():
        raise RuntimeError("Select a CUDA GPU in Colab")
    model = YOLO(str(BASELINE))
    names = [model.names[index] for index in sorted(model.names)] if isinstance(model.names, dict) else list(model.names)
    if names != list(CLASSES):
        raise ValueError(f"Baseline class order mismatch: {names}")
    model.train(
        data=str(DATASET), epochs=2 if args.smoke else 15,
        imgsz=224, batch=32, patience=2 if args.smoke else 5,
        seed=SEED, deterministic=True, device=0, optimizer="AdamW",
        lr0=0.0002, weight_decay=0.0005, dropout=0.2,
        project=str(RUNS), name="tomato9_phone_pilot_smoke" if args.smoke else "tomato9_phone_pilot_v1",
        exist_ok=False, save=True, plots=True, verbose=True,
    )
    run = Path(model.trainer.save_dir)
    (run / "pilot_provenance.json").write_text(json.dumps({
        **config, "python": platform.python_version(), "torch": torch.__version__,
        "ultralytics": installed, "smoke": args.smoke,
        "test_evaluated": False, "ready_for_android": False,
    }, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Trained candidate: {run / 'weights/best.pt'}; phone holdout NOT evaluated")


if __name__ == "__main__":
    main()
