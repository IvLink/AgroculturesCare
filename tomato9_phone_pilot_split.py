"""Make an exploratory, session-grouped split of the audited phone photos.

No images are copied or modified. This is NOT a plant-independent test: photos
from the same plant may occur in different sessions. The holdout is kept away
from training and threshold selection, but cannot establish field accuracy.
"""

import argparse
from collections import Counter, defaultdict
import csv
import hashlib
import json
from pathlib import Path


PHOTO_ROOT = Path(__file__).resolve().parent / "model" / "photo"
CLASSES = {"healthy_camera": "healthy", "late_bight_camera": "Late_blight"}


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def assign(relpath: str) -> tuple[str, str]:
    """Conservative date/hour buckets for THIS September pilot, not plant IDs."""
    path = Path(relpath)
    parts = path.stem.split("_")
    if len(parts) != 3 or parts[0] != "IMG" or len(parts[1]) != 8 or len(parts[2]) != 6:
        raise ValueError(f"Unexpected photo name; review before splitting: {relpath}")
    day, hour = parts[1], parts[2][:2]
    group = f"{path.parent.name}/{day}/{hour}"
    if day == "20260925" and hour == "13":
        return group, "holdout"
    if day == "20260927":
        if path.parent.name == "healthy_camera":
            if hour == "11":
                return group, "train"
            if hour == "13":
                return group, "val"
        if path.parent.name == "late_bight_camera":
            if hour in ("11", "13"):
                return group, "train"
            if hour == "17":
                return group, "val"
    raise ValueError(f"New capture session requires an explicit split decision: {relpath}")


def prepare(manifest: Path, photo_root: Path) -> tuple[list[dict[str, str]], dict[str, object]]:
    with manifest.open(encoding="utf-8", newline="") as source:
        rows = list(csv.DictReader(source))
    if not rows:
        raise ValueError("Empty photo manifest")
    expected = {
        path.relative_to(photo_root).as_posix()
        for folder in CLASSES
        for path in (photo_root / folder).iterdir()
        if path.is_file() and path.suffix.lower() in {".jpg", ".jpeg", ".png", ".webp", ".bmp"}
    }
    actual = {row["source_relpath"] for row in rows}
    if len(actual) != len(rows) or actual != expected:
        raise ValueError("Photo inventory has changed; regenerate the audited manifest")

    by_hash = defaultdict(list)
    by_group = defaultdict(set)
    output = []
    for row in rows:
        relpath = row["source_relpath"]
        path = photo_root / relpath
        if row["provisional_class"] != CLASSES.get(path.parent.name):
            raise ValueError(f"Unexpected class: {relpath}")
        if row["plant_group"] or row["split"] != "unassigned":
            raise ValueError("Input must be the unassigned audit manifest")
        if sha256(path) != row["sha256"]:
            raise ValueError(f"Photo changed since audit: {relpath}")
        group, split = assign(relpath)
        by_hash[row["sha256"]].append(relpath)
        by_group[group].add(split)
        output.append({**row, "session_group": group, "split": split})

    if any(len(paths) != 1 for paths in by_hash.values()):
        raise ValueError("Duplicate photo SHA-256: review before splitting")
    if any(len(splits) != 1 for splits in by_group.values()):
        raise ValueError("A capture group crosses train/val/holdout")
    counts = Counter((row["split"], row["provisional_class"]) for row in output)
    if any(counts[(split, name)] == 0 for split in ("train", "val", "holdout") for name in CLASSES.values()):
        raise ValueError("At least one split is missing a class")
    summary = {
        "counts": {f"{split}/{name}": count for (split, name), count in sorted(counts.items())},
        "session_groups": {group: next(iter(splits)) for group, splits in sorted(by_group.items())},
        "plant_independent_evaluation": False,
        "label_provenance": "owner-assigned; disease not independently verified",
        "warning": "Grouping by capture hour does not establish separate plants; holdout is exploratory only.",
    }
    return output, summary


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--photo-root", type=Path, default=PHOTO_ROOT)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    output = args.output.resolve()
    if output.is_relative_to(args.photo_root.resolve()):
        raise ValueError("Output must be outside the source photos")
    if not output.parent.is_dir():
        raise FileNotFoundError(output.parent)
    if output.exists():
        raise FileExistsError(output)
    rows, summary = prepare(args.manifest, args.photo_root)
    with output.open("x", encoding="utf-8", newline="") as destination:
        writer = csv.DictWriter(destination, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    print(f"Manifest: {output}")


if __name__ == "__main__":
    main()
