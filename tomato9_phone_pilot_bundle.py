"""Bundle only audited phone images and the frozen pilot split for Colab.

The ZIP is written outside the source tree. Images remain untouched; no
sources.txt or per-file manual metadata is needed.
"""

import argparse
import csv
import hashlib
from pathlib import Path
from zipfile import ZipFile, ZIP_STORED


ROOT = Path(__file__).resolve().parent / "model" / "photo"


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", required=True, type=Path)
    parser.add_argument("--photo-root", default=ROOT, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    output = args.output.resolve()
    if output.is_relative_to(args.photo_root.resolve()):
        raise ValueError("Bundle must be outside the photo source tree")
    if not output.parent.is_dir() or output.exists():
        raise ValueError("Output parent must exist and bundle must not already exist")

    with args.manifest.open(encoding="utf-8", newline="") as source:
        rows = list(csv.DictReader(source))
    seen = set()
    images = []
    for row in rows:
        relpath = row["source_relpath"]
        path = (args.photo_root / relpath).resolve()
        if not path.is_relative_to(args.photo_root.resolve()) or not path.is_file():
            raise ValueError(f"Unsafe/missing photo: {relpath}")
        if relpath in seen or sha256(path) != row["sha256"]:
            raise ValueError(f"Duplicate or modified photo: {relpath}")
        seen.add(relpath)
        images.append((path, "model/photo/" + relpath))
    if not images or any(row["split"] not in ("train", "val", "holdout") for row in rows):
        raise ValueError("Manifest is not a split pilot dataset")

    with ZipFile(output, "x", compression=ZIP_STORED, allowZip64=True) as archive:
        archive.write(args.manifest, "phone_pilot_split.csv")
        for path, arcname in images:
            archive.write(path, arcname)
    print(f"Bundle: {output} ({len(images)} photos, {output.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
