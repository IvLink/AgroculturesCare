"""Audit and prepare the official Cropped PlantDoc tomato subset.

The script reads Git objects without checking them out. This is intentional:
the official snapshot contains URL query characters in file names that cannot
be created on Windows. Output files are renamed by content hash.

Colab usage:
    !pip install pillow
    !python plantdoc_prepare_colab.py

Local usage can override paths with command-line arguments or environment variables.
"""

from collections import Counter, defaultdict
from contextlib import contextmanager
from io import BytesIO
from pathlib import Path
import argparse
import csv
import hashlib
import json
import os
import re
import subprocess

from PIL import Image


REPOSITORY_URL = "https://github.com/pratikkayal/PlantDoc-Dataset.git"
SOURCE_COMMIT = "5467f6012d78d1c446145d5f582da6096f852ae8"
SOURCE_LICENSE = "CC-BY-4.0"
SEED = 42
VALIDATION_RATIO = 0.15

REPOSITORY = Path(os.environ.get("PLANTDOC_REPOSITORY", "/content/PlantDoc-Dataset"))
OUTPUT_ROOT = Path(os.environ.get("PLANTDOC_OUTPUT", "/content/plantdoc_tomato"))

CLASS_MAPPING = {
    "Tomato Early blight leaf": "Early_blight",
    "Tomato Septoria leaf spot": "Septoria_leaf_spot",
    "Tomato leaf": "healthy",
    "Tomato leaf bacterial spot": "Bacterial_spot",
    "Tomato leaf late blight": "Late_blight",
    "Tomato leaf mosaic virus": "Tomato_mosaic_virus",
    "Tomato leaf yellow virus": "Tomato_Yellow_Leaf_Curl_Virus",
    "Tomato mold leaf": "Leaf_Mold",
}
UNSUPPORTED_TOMATO_CLASSES = {"Tomato two spotted spider mites leaf"}

# These source names explicitly contradict the tomato host or directory label. They are
# excluded rather than relabelled because no expert-verified replacement label is available.
CONSERVATIVE_METADATA_REJECTS = {
    "train/Tomato Early blight leaf/earlyblightpotato.jpg": "explicit_non_tomato_host_in_filename",
    "train/Tomato Septoria leaf spot/septoria+on+rudbeckia.jpg": "explicit_non_tomato_host_in_filename",
    "train/Tomato leaf bacterial spot/my-plant-has-brown-spots-leaf-spot-and-canker-on-dogwood.jpg": "explicit_non_tomato_host_in_filename",
    "train/Tomato leaf/Basil%2Binfected%2Bby%2BTomato%2BSpotted%2BWilt%2BVirus.jpg": "explicit_non_tomato_host_in_filename",
    "train/Tomato Septoria leaf spot/Tomato%20bacterial%20spot%20closeup-050S.JPG.jpg": "explicit_conflicting_disease_in_filename",
    "train/Tomato Septoria leaf spot/early+blight+on+leaf+yel+halo+IMG_2313.JPG.jpg": "explicit_conflicting_disease_in_filename",
    "train/Tomato Septoria leaf spot/tomato-early-blight-e1437503226856.jpg": "explicit_conflicting_disease_in_filename",
    "train/Tomato leaf late blight/tomato.early.blightH.jpg": "explicit_conflicting_disease_in_filename",
    "train/Tomato leaf/Bacterial-leaf-spot-transplants1.jpg": "explicit_conflicting_disease_in_filename",
    "train/Tomato leaf/late_blight_tomato_leaf4x1200.jpg": "explicit_conflicting_disease_in_filename",
}

DISEASE_FILENAME_PATTERNS = {
    "Bacterial_spot": re.compile(r"bacter", re.IGNORECASE),
    "Early_blight": re.compile(r"early[^/]*blight", re.IGNORECASE),
    "Late_blight": re.compile(r"late[^/]*blight", re.IGNORECASE),
    "Leaf_Mold": re.compile(r"(?:leaf[^/]*mold|mould)", re.IGNORECASE),
    "Septoria_leaf_spot": re.compile(r"septoria", re.IGNORECASE),
    "Tomato_Yellow_Leaf_Curl_Virus": re.compile(
        r"(?:yellow[^/]*virus|tylcv)", re.IGNORECASE
    ),
    "Tomato_mosaic_virus": re.compile(r"mosaic", re.IGNORECASE),
}
SUSPICIOUS_HOST_PATTERN = re.compile(
    r"(?:potato|basil|dogwood|rudbeckia)", re.IGNORECASE
)


def run_git(*arguments: str, capture: bool = False) -> bytes:
    command = ["git", "-C", str(REPOSITORY), *arguments]
    if capture:
        return subprocess.check_output(command)
    subprocess.check_call(command)
    return b""


def ensure_repository() -> None:
    if not (REPOSITORY / ".git").is_dir():
        if REPOSITORY.exists():
            raise RuntimeError(
                f"{REPOSITORY} существует, но не является Git-репозиторием"
            )
        REPOSITORY.parent.mkdir(parents=True, exist_ok=True)
        subprocess.check_call([
            "git",
            "clone",
            "--no-checkout",
            "--depth",
            "1",
            REPOSITORY_URL,
            str(REPOSITORY),
        ])

    try:
        actual_commit = run_git(
            "rev-parse", f"{SOURCE_COMMIT}^{{commit}}", capture=True
        ).decode().strip()
    except subprocess.CalledProcessError:
        run_git("fetch", "--depth", "1", "origin", SOURCE_COMMIT)
        actual_commit = run_git(
            "rev-parse", f"{SOURCE_COMMIT}^{{commit}}", capture=True
        ).decode().strip()
    if actual_commit != SOURCE_COMMIT:
        raise RuntimeError(
            "PlantDoc snapshot изменился: "
            f"ожидался {SOURCE_COMMIT}, получен {actual_commit}"
        )


def list_tomato_blobs() -> list[dict[str, str]]:
    raw_tree = run_git(
        "ls-tree",
        "-r",
        "-z",
        "--full-tree",
        SOURCE_COMMIT,
        "--",
        "train",
        "test",
        capture=True,
    )
    records = []
    selected_classes = set(CLASS_MAPPING) | UNSUPPORTED_TOMATO_CLASSES

    for raw_entry in raw_tree.split(b"\0"):
        if not raw_entry:
            continue
        metadata, raw_path = raw_entry.split(b"\t", 1)
        _, object_type, git_sha = metadata.decode("ascii").split()
        source_path = raw_path.decode("utf-8")
        path_parts = source_path.split("/", 2)
        if object_type != "blob" or len(path_parts) != 3:
            continue
        source_split, source_class, _ = path_parts
        if source_class not in selected_classes:
            continue
        records.append({
            "source_split": source_split,
            "source_class": source_class,
            "source_path": source_path,
            "git_blob_sha": git_sha,
        })

    return sorted(records, key=lambda item: item["source_path"])


class GitBlobReader:
    def __init__(self) -> None:
        self.process = subprocess.Popen(
            ["git", "-C", str(REPOSITORY), "cat-file", "--batch"],
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
        )

    def read(self, git_sha: str) -> bytes:
        assert self.process.stdin is not None
        assert self.process.stdout is not None
        self.process.stdin.write(git_sha.encode("ascii") + b"\n")
        self.process.stdin.flush()
        header = self.process.stdout.readline().decode("ascii").strip().split()
        if len(header) != 3 or header[1] != "blob":
            raise RuntimeError(f"Не удалось прочитать Git blob {git_sha}: {header}")
        size = int(header[2])
        content = self.process.stdout.read(size)
        if self.process.stdout.read(1) != b"\n":
            raise RuntimeError(f"Повреждён batch-ответ Git для {git_sha}")
        return content

    def close(self) -> None:
        if self.process.stdin is not None:
            self.process.stdin.close()
        self.process.wait(timeout=30)


@contextmanager
def git_blobs():
    reader = GitBlobReader()
    try:
        yield reader
    finally:
        reader.close()


def difference_hash(image: Image.Image) -> int:
    grayscale = image.convert("L").resize((9, 8), Image.Resampling.LANCZOS)
    if hasattr(grayscale, "get_flattened_data"):
        pixels = list(grayscale.get_flattened_data())
    else:
        pixels = list(grayscale.getdata())
    result = 0
    for row in range(8):
        offset = row * 9
        for column in range(8):
            result = (result << 1) | int(
                pixels[offset + column] > pixels[offset + column + 1]
            )
    return result


def inspect_images(records: list[dict[str, object]]) -> None:
    with git_blobs() as reader:
        for index, record in enumerate(records, start=1):
            content = reader.read(str(record["git_blob_sha"]))
            record["sha256"] = hashlib.sha256(content).hexdigest()
            record["canonical_class"] = CLASS_MAPPING.get(
                str(record["source_class"]), ""
            )
            record["accepted"] = bool(record["canonical_class"])
            record["exclusion_reason"] = (
                "" if record["accepted"] else "unsupported_tomato_class"
            )
            record["output_split"] = ""
            record["output_relpath"] = ""

            try:
                with Image.open(BytesIO(content)) as image:
                    image.load()
                    record["width"] = image.width
                    record["height"] = image.height
                    record["image_format"] = image.format or "UNKNOWN"
                    record["dhash64"] = f"{difference_hash(image):016x}"
            except Exception as exception:
                record["accepted"] = False
                record["exclusion_reason"] = f"invalid_image:{type(exception).__name__}"
                record["width"] = ""
                record["height"] = ""
                record["image_format"] = ""
                record["dhash64"] = ""

            record["filename_flags"] = filename_flags(record)
            if index % 100 == 0:
                print(f"Проверено изображений: {index}/{len(records)}")


def filename_flags(record: dict[str, object]) -> str:
    source_path = str(record["source_path"])
    canonical_class = str(record["canonical_class"])
    flags = []
    if "?" in source_path or "&" in source_path:
        flags.append("url_query_in_filename")
    if SUSPICIOUS_HOST_PATTERN.search(source_path):
        flags.append("possible_host_mismatch")

    matched_diseases = {
        class_name
        for class_name, pattern in DISEASE_FILENAME_PATTERNS.items()
        if pattern.search(source_path)
    }
    if canonical_class and any(
        class_name != canonical_class for class_name in matched_diseases
    ):
        flags.append("possible_disease_name_mismatch")
    return ";".join(flags)


def reject_conservative_metadata_conflicts(
    records: list[dict[str, object]],
) -> None:
    for record in records:
        if not record["accepted"]:
            continue
        reason = CONSERVATIVE_METADATA_REJECTS.get(str(record["source_path"]))
        if reason:
            record["accepted"] = False
            record["exclusion_reason"] = reason


def reject_exact_duplicates(records: list[dict[str, object]]) -> None:
    by_sha256 = defaultdict(list)
    for record in records:
        if record["accepted"]:
            by_sha256[str(record["sha256"])].append(record)

    for duplicates in by_sha256.values():
        if len(duplicates) == 1:
            continue
        classes = {str(record["canonical_class"]) for record in duplicates}
        if len(classes) > 1:
            for record in duplicates:
                record["accepted"] = False
                record["exclusion_reason"] = "exact_duplicate_label_conflict"
            continue

        train_records = [
            record for record in duplicates if record["source_split"] == "train"
        ]
        test_records = [
            record for record in duplicates if record["source_split"] == "test"
        ]
        if train_records and test_records:
            for record in test_records:
                record["accepted"] = False
                record["exclusion_reason"] = "exact_train_test_leak"
            duplicates = train_records

        for record in sorted(duplicates, key=lambda item: str(item["source_path"]))[1:]:
            record["accepted"] = False
            record["exclusion_reason"] = "duplicate_within_split"


def reject_perceptual_test_leaks(records: list[dict[str, object]]) -> None:
    accepted = [record for record in records if record["accepted"]]
    train_by_class = defaultdict(list)
    for record in accepted:
        if record["source_split"] == "train":
            train_by_class[str(record["canonical_class"])].append(record)

    for record in accepted:
        if record["source_split"] != "test":
            continue
        train_records = train_by_class[str(record["canonical_class"])]
        if any(
            hamming_distance(str(record["dhash64"]), str(train["dhash64"])) <= 4
            for train in train_records
        ):
            record["accepted"] = False
            record["exclusion_reason"] = "perceptual_train_test_leak_dhash_le_4"


def assign_output_splits(records: list[dict[str, object]]) -> None:
    train_by_class = defaultdict(list)
    for record in records:
        if not record["accepted"]:
            continue
        if record["source_split"] == "test":
            record["output_split"] = "test"
        else:
            train_by_class[str(record["canonical_class"])].append(record)

    for class_records in train_by_class.values():
        parents = list(range(len(class_records)))

        def find(index: int) -> int:
            while parents[index] != index:
                parents[index] = parents[parents[index]]
                index = parents[index]
            return index

        def union(left: int, right: int) -> None:
            left_root = find(left)
            right_root = find(right)
            if left_root != right_root:
                parents[right_root] = left_root

        for left_index, left in enumerate(class_records):
            for right_index in range(left_index + 1, len(class_records)):
                right = class_records[right_index]
                if hamming_distance(
                    str(left["dhash64"]), str(right["dhash64"])
                ) <= 4:
                    union(left_index, right_index)

        groups = defaultdict(list)
        for index, record in enumerate(class_records):
            groups[find(index)].append(record)
        ordered_groups = sorted(
            groups.values(),
            key=lambda group: hashlib.sha256(
                f"{SEED}:".encode()
                + "|".join(
                    sorted(str(record["source_path"]) for record in group)
                ).encode()
            ).hexdigest(),
        )

        validation_target = max(1, round(len(class_records) * VALIDATION_RATIO))
        validation_count = 0
        for group in ordered_groups:
            output_split = "val" if validation_count < validation_target else "train"
            for record in group:
                record["output_split"] = output_split
            if output_split == "val":
                validation_count += len(group)


def hamming_distance(left: str, right: str) -> int:
    return (int(left, 16) ^ int(right, 16)).bit_count()


def find_near_duplicate_candidates(
    records: list[dict[str, object]],
) -> list[dict[str, object]]:
    candidates = []
    accepted = [record for record in records if record["accepted"]]
    for left_index, left in enumerate(accepted):
        for right in accepted[left_index + 1:]:
            if left["canonical_class"] != right["canonical_class"]:
                continue
            distance = hamming_distance(str(left["dhash64"]), str(right["dhash64"]))
            if distance <= 4:
                candidates.append({
                    "distance": distance,
                    "left_split": left["output_split"],
                    "left_path": left["source_path"],
                    "right_split": right["output_split"],
                    "right_path": right["source_path"],
                    "canonical_class": left["canonical_class"],
                })
    return sorted(
        candidates,
        key=lambda item: (int(item["distance"]), str(item["left_path"])),
    )


def safe_extension(image_format: str) -> str:
    return {
        "JPEG": ".jpg",
        "PNG": ".png",
        "WEBP": ".webp",
        "BMP": ".bmp",
    }.get(image_format.upper(), ".img")


def write_dataset(records: list[dict[str, object]]) -> None:
    dataset_root = OUTPUT_ROOT / "dataset"
    with git_blobs() as reader:
        for record in records:
            if not record["accepted"]:
                continue
            extension = safe_extension(str(record["image_format"]))
            relative_path = Path(str(record["output_split"])) / str(
                record["canonical_class"]
            ) / f"{record['sha256'][:24]}{extension}"
            destination = dataset_root / relative_path
            destination.parent.mkdir(parents=True, exist_ok=True)
            destination.write_bytes(reader.read(str(record["git_blob_sha"])))
            record["output_relpath"] = relative_path.as_posix()


def write_csv(path: Path, rows: list[dict[str, object]], fieldnames: list[str]) -> None:
    with path.open("w", encoding="utf-8", newline="") as output:
        writer = csv.DictWriter(output, fieldnames=fieldnames, extrasaction="ignore")
        writer.writeheader()
        writer.writerows(rows)


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("--repository", type=Path, default=REPOSITORY)
    parser.add_argument("--output", type=Path, default=OUTPUT_ROOT)
    return parser.parse_args()


def main() -> None:
    global REPOSITORY, OUTPUT_ROOT
    arguments = parse_args()
    REPOSITORY = arguments.repository
    OUTPUT_ROOT = arguments.output

    if OUTPUT_ROOT.exists():
        raise FileExistsError(
            f"Output уже существует: {OUTPUT_ROOT}. Удали его перед повторным запуском."
        )

    ensure_repository()
    records: list[dict[str, object]] = list_tomato_blobs()
    print(f"Найдено tomato-файлов в официальном snapshot: {len(records)}")
    inspect_images(records)
    reject_exact_duplicates(records)
    reject_conservative_metadata_conflicts(records)
    reject_perceptual_test_leaks(records)
    assign_output_splits(records)
    near_duplicates = find_near_duplicate_candidates(records)

    OUTPUT_ROOT.mkdir(parents=True)
    write_dataset(records)

    manifest_fields = [
        "source_split",
        "source_class",
        "canonical_class",
        "source_path",
        "git_blob_sha",
        "sha256",
        "dhash64",
        "width",
        "height",
        "image_format",
        "filename_flags",
        "accepted",
        "exclusion_reason",
        "output_split",
        "output_relpath",
    ]
    write_csv(OUTPUT_ROOT / "plantdoc_tomato_manifest.csv", records, manifest_fields)
    write_csv(
        OUTPUT_ROOT / "near_duplicate_candidates.csv",
        near_duplicates,
        [
            "distance",
            "canonical_class",
            "left_split",
            "left_path",
            "right_split",
            "right_path",
        ],
    )

    accepted_counts = Counter(
        (str(record["output_split"]), str(record["canonical_class"]))
        for record in records
        if record["accepted"]
    )
    exclusion_counts = Counter(
        str(record["exclusion_reason"])
        for record in records
        if not record["accepted"]
    )
    summary = {
        "source": REPOSITORY_URL,
        "source_commit": SOURCE_COMMIT,
        "license": SOURCE_LICENSE,
        "seed": SEED,
        "validation_ratio_from_official_train": VALIDATION_RATIO,
        "class_mapping": CLASS_MAPPING,
        "source_files": len(records),
        "accepted_files": sum(bool(record["accepted"]) for record in records),
        "split_class_counts": {
            f"{split}/{class_name}": count
            for (split, class_name), count in sorted(accepted_counts.items())
        },
        "exclusions": dict(sorted(exclusion_counts.items())),
        "near_duplicate_candidates_dhash_distance_le_4": len(near_duplicates),
        "filename_review_flags": sum(
            bool(record["filename_flags"]) for record in records
        ),
        "target_spot_available": False,
    }
    (OUTPUT_ROOT / "summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    (OUTPUT_ROOT / "ATTRIBUTION.md").write_text(
        "# PlantDoc attribution\n\n"
        "Prepared from [PlantDoc-Dataset]"
        "(https://github.com/pratikkayal/PlantDoc-Dataset) at commit "
        f"`{SOURCE_COMMIT}`. The source dataset is licensed under "
        "[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).\n\n"
        "Davinder Singh, Naman Jain, Pranjali Jain, Pratik Kayal, "
        "Sudhakar Kumawat, and Nipun Batra. *PlantDoc: A Dataset for "
        "Visual Plant Disease Detection*. CoDS-COMAD 2020.\n\n"
        "Files were renamed by SHA-256, the official train split was divided "
        "into train/validation, and exact/perceptual leaks, conflicting labels, "
        "and explicit metadata contradictions were excluded.\n",
        encoding="utf-8",
    )

    print(json.dumps(summary, ensure_ascii=False, indent=2))
    print(f"Подготовленный датасет: {OUTPUT_ROOT / 'dataset'}")


if __name__ == "__main__":
    main()
