"""Audit user phone photos and probe the frozen Android ONNX models.

Run with Pillow, NumPy and onnxruntime installed (no training dependencies).
This script never changes the source images and does not create train/test splits.
Folder names are provisional labels, NOT verified plant diagnoses.
"""

import argparse
from collections import Counter, defaultdict
import csv
import hashlib
import json
from pathlib import Path

import numpy as np
import onnxruntime as ort
from PIL import Image, ImageOps


ROOT = Path(__file__).resolve().parent
DEFAULT_PHOTOS = ROOT / "model" / "photo"
GATE = ROOT / "model" / "tomato9" / "leaf_gate_v4" / "export" / "tomato_leaf_gate_v4_yolo26n_cls_fp32.onnx"
CLASSIFIER = ROOT / "model" / "tomato9" / "tomato9_yolo26n_cls_int8_qdq.onnx"
EXPECTED_HASHES = {
    GATE: "67657bba6ef918578b19c7d41221740e30f70639704ba81d43391aca381921e9",
    CLASSIFIER: "7d9e0335e658524b8f74c3e556d18c0e3adbcdfd005f0756113e81c572c160ba",
}
CLASSES = (
    "Bacterial_spot", "Early_blight", "Late_blight", "Leaf_Mold",
    "Septoria_leaf_spot", "Target_Spot", "Tomato_Yellow_Leaf_Curl_Virus",
    "Tomato_mosaic_virus", "healthy",
)
EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp", ".bmp"}


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def image_hash(image):
    """64-bit difference hash: suggestions for review, never automatic relabeling."""
    pixels = np.asarray(image.convert("L").resize((9, 8), Image.Resampling.LANCZOS))
    bits = pixels[:, 1:] > pixels[:, :-1]
    return int("".join("1" if bit else "0" for bit in bits.flat), 2)


def model_input(image, size):
    width, height = image.size
    scale = size / min(width, height)
    target = (max(size, int(width * scale)), max(size, int(height * scale)))
    resized = image.resize(target, Image.Resampling.BILINEAR)
    left = round((target[0] - size) / 2)
    top = round((target[1] - size) / 2)
    crop = resized.crop((left, top, left + size, top + size))
    return np.transpose(np.asarray(crop, dtype=np.float32) / 255.0, (2, 0, 1))[None].copy()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--photo-root", type=Path, default=DEFAULT_PHOTOS)
    parser.add_argument("--probe", action="store_true", help="Run the frozen gate and classifier")
    parser.add_argument("--per-image", action="store_true", help="Print one JSON record per photo")
    parser.add_argument(
        "--manifest-out", type=Path,
        help="Write a review manifest outside the source photos; all splits remain unassigned",
    )
    args = parser.parse_args()

    folders = {"late_bight_camera": "Late_blight (provisional)", "healthy_camera": "healthy (provisional)"}
    paths = []
    for folder in folders:
        source = args.photo_root / folder
        if not source.is_dir():
            raise FileNotFoundError(source)
        paths.extend(sorted(path for path in source.iterdir() if path.is_file() and path.suffix.lower() in EXTENSIONS))

    digest_groups = defaultdict(list)
    digests = {}
    hashes = {}
    invalid = []
    for path in paths:
        digests[path] = sha256(path)
        digest_groups[digests[path]].append(path)
        try:
            with Image.open(path) as raw:
                image = ImageOps.exif_transpose(raw).convert("RGB")
                image.load()
                hashes[path] = image_hash(image)
        except Exception as error:
            invalid.append({"path": str(path), "error": str(error)})

    conflicts = [group for group in digest_groups.values() if len({p.parent.name for p in group}) > 1]
    near_cross_label = []
    for late in sorted(p for p in hashes if p.parent.name == "late_bight_camera"):
        for healthy in sorted(p for p in hashes if p.parent.name == "healthy_camera"):
            distance = (hashes[late] ^ hashes[healthy]).bit_count()
            if distance <= 4 and digests[late] != digests[healthy]:
                near_cross_label.append({"late": late.name, "healthy": healthy.name, "dhash_distance": distance})

    summary = {
        "files_by_folder": {folder: sum(p.parent.name == folder for p in paths) for folder in folders},
        "unique_sha256": len(digest_groups),
        "invalid_images": invalid,
        "exact_cross_label_conflicts": [[str(p.relative_to(args.photo_root)) for p in group] for group in conflicts],
        "near_cross_label_review_count": len(near_cross_label),
        "near_cross_label_review_examples": near_cross_label[:20],
        "caution": "Folder labels are provisional. Same plants/bursts must stay in one split; no independent test was measured. Still-image preprocessing approximates Android, not CameraX ROI.",
    }

    if args.manifest_out:
        output = args.manifest_out.resolve()
        if output.is_relative_to(args.photo_root.resolve()):
            raise ValueError("Manifest must be outside the source photo directory")
        if output.exists():
            raise FileExistsError(output)
        if not output.parent.is_dir():
            raise FileNotFoundError(output.parent)
        if conflicts or invalid:
            raise ValueError("Resolve cross-label SHA-256 conflicts and invalid images first")
        with output.open("x", encoding="utf-8", newline="") as destination:
            writer = csv.DictWriter(destination, fieldnames=(
                "source_relpath", "sha256", "provisional_class", "capture_day",
                "plant_group", "split",
            ))
            writer.writeheader()
            for path in paths:
                # Date is only a conservative grouping hint; it is NOT a plant ID.
                stamp = path.stem.split("_")
                capture_day = stamp[1] if len(stamp) == 3 and stamp[1].isdigit() and len(stamp[1]) == 8 else "unknown"
                writer.writerow({
                    "source_relpath": path.relative_to(args.photo_root).as_posix(),
                    "sha256": digests[path],
                    "provisional_class": "healthy" if path.parent.name == "healthy_camera" else "Late_blight",
                    "capture_day": capture_day,
                    "plant_group": "",  # Must be filled from known plants before leakage-safe splitting.
                    "split": "unassigned",  # No training or holdout is implied by this manifest.
                })
        summary["review_manifest"] = str(output)

    if args.probe:
        for model_path, expected in EXPECTED_HASHES.items():
            actual = sha256(model_path)
            if actual != expected:
                raise ValueError(f"Wrong model SHA-256: {model_path}: {actual}")
        gate = ort.InferenceSession(str(GATE), providers=["CPUExecutionProvider"])
        classifier = ort.InferenceSession(str(CLASSIFIER), providers=["CPUExecutionProvider"])
        outcomes = defaultdict(Counter)
        for path in paths:
            if path not in hashes:
                continue
            with Image.open(path) as raw:
                image = ImageOps.exif_transpose(raw).convert("RGB")
                supported = float(gate.run(["output0"], {"images": model_input(image, 160)})[0][0, 1])
                if supported >= 0.46:
                    probabilities = classifier.run(["output0"], {"images": model_input(image, 224)})[0][0]
                    predicted = CLASSES[int(np.argmax(probabilities))]
                    confidence = float(np.max(probabilities))
                    decision = "uncertain" if confidence < 0.9 else predicted
                else:
                    predicted = None
                    confidence = None
                    decision = "rejected"
            outcomes[path.parent.name][decision] += 1
            if args.per_image:
                print(json.dumps({"file": str(path.relative_to(args.photo_root)), "sha256": digests[path], "supported": supported, "predicted": predicted, "confidence": confidence, "decision": decision}, ensure_ascii=False))
        summary["frozen_model_decisions_by_provisional_folder"] = {name: dict(counts) for name, counts in outcomes.items()}

    print(json.dumps(summary, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
