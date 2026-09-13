"""Создание воспроизводимого split PlantVillage tomato для Google Colab.

Перед запуском:
1. Подключить Google Drive в notebook.
2. Распаковать Tomatos.zip на локальный диск Colab.
3. При необходимости изменить SOURCE_ROOT ниже.

Скрипт создаёт локальный датасет /content/tomato9 и сохраняет manifest
с настройками split в Google Drive.
"""

from collections import defaultdict
from pathlib import Path
import hashlib
import json
import shutil

import pandas as pd
from IPython.display import display


SEED = 42
RATIOS = {
    "train": 0.70,
    "val": 0.15,
    "test": 0.15,
}
SPLITS = ("train", "val", "test")

# Изменить путь, если распакованный архив находится в другом каталоге.
SOURCE_ROOT = Path("/content/Tomatos")

# Обучение должно читать локальный диск Colab, а не Google Drive.
OUTPUT_ROOT = Path("/content/tomato9")

# Manifest и настройки сохраняются постоянно в Google Drive.
DRIVE_META_DIR = Path("/content/drive/MyDrive/AgroAI/datasets")

IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".bmp", ".webp"}

# Исходная папка PlantVillage -> каноническое имя класса модели.
CLASS_FOLDERS = {
    "Tomato_Bacterial_spot": "Bacterial_spot",
    "Tomato_Early_blight": "Early_blight",
    "Tomato_Late_blight": "Late_blight",
    "Tomato_Leaf_Mold": "Leaf_Mold",
    "Tomato_Septoria_leaf_spot": "Septoria_leaf_spot",
    "Tomato__Target_Spot": "Target_Spot",
    "Tomato__Tomato_YellowLeaf__Curl_Virus": "Tomato_Yellow_Leaf_Curl_Virus",
    "Tomato__Tomato_mosaic_virus": "Tomato_mosaic_virus",
    "Tomato_healthy": "healthy",
}


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as file:
        for block in iter(lambda: file.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


missing_folders = [
    name for name in CLASS_FOLDERS
    if not (SOURCE_ROOT / name).is_dir()
]

if missing_folders:
    raise FileNotFoundError(
        f"Не найдены папки: {missing_folders}. "
        f"Проверь SOURCE_ROOT={SOURCE_ROOT}"
    )


# Собираем список файлов и вычисляем SHA-256 для группировки точных дубликатов.
records = []

for source_folder, class_name in CLASS_FOLDERS.items():
    class_root = SOURCE_ROOT / source_folder
    image_paths = sorted(
        path
        for path in class_root.rglob("*")
        if path.is_file() and path.suffix.lower() in IMAGE_EXTENSIONS
    )

    if not image_paths:
        raise RuntimeError(f"В {class_root} не найдено изображений")

    for path in image_paths:
        file_hash = sha256_file(path)
        records.append({
            "source_relpath": path.relative_to(SOURCE_ROOT).as_posix(),
            "source_folder": source_folder,
            "class_name": class_name,
            "sha256": file_hash,
            "group_id": f"sha256:{file_hash}",
        })

df = pd.DataFrame(records)

print(f"Всего файлов: {len(df)}")
print(f"Уникальных изображений по SHA-256: {df['sha256'].nunique()}")
print(f"Точных дубликатов: {len(df) - df['sha256'].nunique()}")


# Одинаковое изображение не должно иметь разные метки класса.
conflicting_hashes = df.groupby("sha256")["class_name"].nunique()
conflicting_hashes = conflicting_hashes[conflicting_hashes > 1]

if not conflicting_hashes.empty:
    conflicts = (
        df[df["sha256"].isin(conflicting_hashes.index)]
        .sort_values(["sha256", "class_name"])
    )
    display(conflicts)
    raise RuntimeError(
        "Найдены одинаковые изображения с разными метками. "
        "Сначала нужно разобраться с этими файлами."
    )

print("Конфликтов между классами нет")


# Распределяем группы отдельно внутри каждого класса. Порядок стабилен для seed=42.
assignments = {}

for class_name in sorted(df["class_name"].unique()):
    class_df = df[df["class_name"] == class_name]
    groups = []

    for group_id, group_df in class_df.groupby("group_id"):
        groups.append({
            "group_id": group_id,
            "indexes": group_df.index.tolist(),
            "size": len(group_df),
        })

    groups.sort(
        key=lambda group: (
            -group["size"],
            hashlib.sha256(
                f"{SEED}:{class_name}:{group['group_id']}".encode()
            ).hexdigest(),
        )
    )

    total_images = len(class_df)
    targets = {
        split: total_images * RATIOS[split]
        for split in SPLITS
    }
    current = {split: 0 for split in SPLITS}

    for group in groups:
        selected_split = max(
            SPLITS,
            key=lambda split: (
                targets[split] - current[split],
                RATIOS[split],
            )
        )

        for index in group["indexes"]:
            assignments[index] = selected_split

        current[selected_split] += group["size"]

df["split"] = df.index.map(assignments)

assert not df["split"].isna().any()
assert set(df["split"]) == set(SPLITS)

print("Split назначен")


# Создаём локальную структуру папок, которую ожидает Ultralytics Classification.
if OUTPUT_ROOT.exists():
    if OUTPUT_ROOT.resolve() != Path("/content/tomato9"):
        raise RuntimeError(f"Небезопасный OUTPUT_ROOT: {OUTPUT_ROOT}")
    shutil.rmtree(OUTPUT_ROOT)

name_counters = defaultdict(int)
output_paths = {}

for index, row in df.iterrows():
    source = SOURCE_ROOT / row["source_relpath"]
    destination_dir = OUTPUT_ROOT / row["split"] / row["class_name"]
    destination_dir.mkdir(parents=True, exist_ok=True)

    counter_key = (row["split"], row["class_name"], row["sha256"])
    name_counters[counter_key] += 1

    destination_name = (
        f"{row['sha256'][:16]}_"
        f"{name_counters[counter_key]:02d}"
        f"{source.suffix.lower()}"
    )
    destination = destination_dir / destination_name

    shutil.copy2(source, destination)
    output_paths[index] = destination.relative_to(OUTPUT_ROOT).as_posix()

df["output_relpath"] = df.index.map(output_paths)

print(f"Датасет создан: {OUTPUT_ROOT}")


# Проверяем отсутствие утечки дубликатов между train, val и test.
group_leaks = df.groupby("group_id")["split"].nunique()
assert group_leaks.max() == 1, "Обнаружена утечка дубликатов между split"

counts = (
    pd.crosstab(df["class_name"], df["split"])
    .reindex(columns=SPLITS, fill_value=0)
)

summary = counts.copy()
summary["total"] = counts.sum(axis=1)

for split in SPLITS:
    summary[f"{split}_pct"] = (
        100 * counts[split] / summary["total"]
    ).round(2)

display(summary)


# Сохраняем решение о split и его настройки в постоянное хранилище.
DRIVE_META_DIR.mkdir(parents=True, exist_ok=True)

manifest_path = DRIVE_META_DIR / "tomato9_manifest.csv"
config_path = DRIVE_META_DIR / "tomato9_split_config.json"

df = df.sort_values(
    ["class_name", "split", "source_relpath"]
).reset_index(drop=True)

df.to_csv(manifest_path, index=False)

config = {
    "seed": SEED,
    "ratios": RATIOS,
    "source_folders_to_classes": CLASS_FOLDERS,
    "grouping": "exact duplicates by SHA-256",
    "image_count": len(df),
    "unique_hash_count": int(df["sha256"].nunique()),
}

config_path.write_text(
    json.dumps(config, ensure_ascii=False, indent=2),
    encoding="utf-8",
)

manifest_hash = hashlib.sha256(manifest_path.read_bytes()).hexdigest()

print(f"Manifest: {manifest_path}")
print(f"Настройки: {config_path}")
print(f"SHA-256 manifest: {manifest_hash}")
print("Утечек дубликатов между train/val/test нет")
