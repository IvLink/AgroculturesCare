"""Restore /content/tomato9 from the Drive archive and saved manifest."""

from collections import Counter
import csv
import hashlib
from pathlib import Path, PurePosixPath
import shutil
from zipfile import ZipFile


ARCHIVE = Path("/content/drive/MyDrive/AgroAI/Tomatos.zip")
MANIFEST = Path("/content/drive/MyDrive/AgroAI/datasets/tomato9_manifest.csv")
EXTRACT_ROOT = Path("/content/tomato9_source")
OUTPUT_ROOT = Path("/content/tomato9")

EXPECTED_FOLDERS = {
    "Tomato_Bacterial_spot",
    "Tomato_Early_blight",
    "Tomato_Late_blight",
    "Tomato_Leaf_Mold",
    "Tomato_Septoria_leaf_spot",
    "Tomato__Target_Spot",
    "Tomato__Tomato_YellowLeaf__Curl_Virus",
    "Tomato__Tomato_mosaic_virus",
    "Tomato_healthy",
}


def main() -> None:
    shutil.rmtree(EXTRACT_ROOT, ignore_errors=True)
    shutil.rmtree(OUTPUT_ROOT, ignore_errors=True)
    EXTRACT_ROOT.mkdir(parents=True)

    print("Распаковка архива...")
    with ZipFile(ARCHIVE) as source:
        source.extractall(EXTRACT_ROOT)

    candidates = []
    for marker in EXTRACT_ROOT.rglob("Tomato_Bacterial_spot"):
        if marker.is_dir():
            candidate = marker.parent
            if all((candidate / folder).is_dir() for folder in EXPECTED_FOLDERS):
                candidates.append(candidate)

    candidates = list(dict.fromkeys(candidates))
    if len(candidates) != 1:
        raise RuntimeError(
            f"Не удалось однозначно найти корень датасета: {candidates}"
        )

    source_root = candidates[0]
    print(f"Исходный датасет: {source_root}")

    with MANIFEST.open(encoding="utf-8", newline="") as source:
        records = list(csv.DictReader(source))

    for index, record in enumerate(records, start=1):
        source_relpath = PurePosixPath(record["source_relpath"])
        output_relpath = PurePosixPath(record["output_relpath"])

        if source_relpath.is_absolute() or ".." in source_relpath.parts:
            raise RuntimeError(f"Некорректный source_relpath: {source_relpath}")
        if output_relpath.is_absolute() or ".." in output_relpath.parts:
            raise RuntimeError(f"Некорректный output_relpath: {output_relpath}")

        source_file = source_root / source_relpath
        output_file = OUTPUT_ROOT / output_relpath
        if not source_file.is_file():
            raise FileNotFoundError(source_file)

        digest = hashlib.sha256(source_file.read_bytes()).hexdigest()
        if digest != record["sha256"]:
            raise RuntimeError(f"SHA-256 не совпал: {source_file}")

        output_file.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source_file, output_file)

        if index % 1000 == 0:
            print(f"Восстановлено: {index}/{len(records)}")

    shutil.rmtree(EXTRACT_ROOT)

    counts = Counter(record["split"] for record in records)
    print(f"Готово: {OUTPUT_ROOT}")
    print(f"Файлов: {len(records)}")
    print(f"Split: {dict(counts)}")


if __name__ == "__main__":
    main()
