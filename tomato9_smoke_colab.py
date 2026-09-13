"""Smoke-обучение YOLO26n-cls на девяти классах томата в Google Colab.

Перед запуском:
1. Включить GPU runtime в Colab.
2. Подключить Google Drive.
3. Создать /content/tomato9 скриптом tomato9_split_colab.py.

Smoke-run проверяет окружение и pipeline за две эпохи. Его веса не являются
финальным baseline.
"""

from pathlib import Path
import hashlib
import importlib.util
import json
import platform
import subprocess
import sys


DATASET_ROOT = Path("/content/tomato9")
DRIVE_ROOT = Path("/content/drive/MyDrive/AgroAI")
RUNS_ROOT = DRIVE_ROOT / "runs"
MANIFEST_PATH = DRIVE_ROOT / "datasets/tomato9_manifest.csv"

MODEL_WEIGHTS = "yolo26n-cls.pt"
RUN_NAME = "tomato9_smoke"
EPOCHS = 2
IMAGE_SIZE = 224
BATCH_SIZE = 32
SEED = 42

EXPECTED_IMAGE_COUNT = 14_335
EXPECTED_MANIFEST_SHA256 = (
    "a181691bf0b2f61c08038ebeaa98f5fd6537c5875d922c935435e83e884f758f"
)
EXPECTED_CLASSES = [
    "Bacterial_spot",
    "Early_blight",
    "Late_blight",
    "Leaf_Mold",
    "Septoria_leaf_spot",
    "Target_Spot",
    "Tomato_Yellow_Leaf_Curl_Virus",
    "Tomato_mosaic_virus",
    "healthy",
]
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".bmp", ".webp"}


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as file:
        for block in iter(lambda: file.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def image_count(path: Path) -> int:
    return sum(
        1
        for file in path.rglob("*")
        if file.is_file() and file.suffix.lower() in IMAGE_EXTENSIONS
    )


# Colab обычно уже содержит PyTorch, но Ultralytics может отсутствовать.
if importlib.util.find_spec("ultralytics") is None:
    print("Ultralytics не найден, устанавливаю пакет...")
    subprocess.check_call([
        sys.executable,
        "-m",
        "pip",
        "install",
        "ultralytics",
    ])

import torch  # noqa: E402
import ultralytics  # noqa: E402
from ultralytics import YOLO  # noqa: E402


if not torch.cuda.is_available():
    raise RuntimeError(
        "CUDA недоступна. В Colab выбери Runtime -> Change runtime type -> T4 GPU, "
        "затем перезапусти скрипт."
    )

if not DATASET_ROOT.is_dir():
    raise FileNotFoundError(
        f"Нет {DATASET_ROOT}. Сначала запусти tomato9_split_colab.py в текущей сессии."
    )

if not DRIVE_ROOT.is_dir():
    raise FileNotFoundError(
        f"Нет {DRIVE_ROOT}. Сначала подключи Google Drive."
    )

if not MANIFEST_PATH.is_file():
    raise FileNotFoundError(f"Не найден manifest: {MANIFEST_PATH}")

actual_manifest_sha256 = file_sha256(MANIFEST_PATH)
if actual_manifest_sha256 != EXPECTED_MANIFEST_SHA256:
    raise RuntimeError(
        "Manifest изменился. Ожидался SHA-256 "
        f"{EXPECTED_MANIFEST_SHA256}, получен {actual_manifest_sha256}."
    )


# Проверяем структуру Ultralytics и считаем изображения до запуска GPU.
counts = {}
for split in ("train", "val", "test"):
    split_root = DATASET_ROOT / split
    if not split_root.is_dir():
        raise FileNotFoundError(f"Не найдена выборка: {split_root}")

    actual_classes = sorted(
        path.name for path in split_root.iterdir() if path.is_dir()
    )
    if actual_classes != EXPECTED_CLASSES:
        raise RuntimeError(
            f"Неверные классы в {split}: {actual_classes}. "
            f"Ожидались: {EXPECTED_CLASSES}"
        )

    counts[split] = {
        class_name: image_count(split_root / class_name)
        for class_name in EXPECTED_CLASSES
    }

actual_image_count = sum(
    count
    for split_counts in counts.values()
    for count in split_counts.values()
)
if actual_image_count != EXPECTED_IMAGE_COUNT:
    raise RuntimeError(
        f"В /content/tomato9 найдено {actual_image_count} изображений, "
        f"ожидалось {EXPECTED_IMAGE_COUNT}."
    )

print(f"Python: {platform.python_version()}")
print(f"PyTorch: {torch.__version__}")
print(f"Ultralytics: {ultralytics.__version__}")
print(f"CUDA runtime: {torch.version.cuda}")
print(f"GPU: {torch.cuda.get_device_name(0)}")
print(f"Manifest SHA-256: {actual_manifest_sha256}")
print(f"Изображений: {actual_image_count}")

print("\nКоличество изображений по split:")
for class_name in EXPECTED_CLASSES:
    print(
        f"{class_name}: "
        f"train={counts['train'][class_name]}, "
        f"val={counts['val'][class_name]}, "
        f"test={counts['test'][class_name]}"
    )


RUNS_ROOT.mkdir(parents=True, exist_ok=True)

model = YOLO(MODEL_WEIGHTS)
model.train(
    data=str(DATASET_ROOT),
    epochs=EPOCHS,
    imgsz=IMAGE_SIZE,
    batch=BATCH_SIZE,
    patience=2,
    seed=SEED,
    deterministic=True,
    device=0,
    project=str(RUNS_ROOT),
    name=RUN_NAME,
    exist_ok=False,
    save=True,
    plots=True,
    verbose=True,
)

save_dir = Path(model.trainer.save_dir)
best_path = save_dir / "weights/best.pt"
last_path = save_dir / "weights/last.pt"
results_path = save_dir / "results.csv"

for required_file in (best_path, last_path, results_path):
    if not required_file.is_file():
        raise RuntimeError(f"После обучения не найден файл: {required_file}")

environment = {
    "purpose": "smoke test only; not baseline",
    "python": platform.python_version(),
    "pytorch": torch.__version__,
    "ultralytics": ultralytics.__version__,
    "cuda_runtime": torch.version.cuda,
    "gpu": torch.cuda.get_device_name(0),
    "model_weights": MODEL_WEIGHTS,
    "epochs": EPOCHS,
    "imgsz": IMAGE_SIZE,
    "batch": BATCH_SIZE,
    "seed": SEED,
    "dataset_image_count": actual_image_count,
    "manifest_sha256": actual_manifest_sha256,
    "model_names": model.names,
}

(save_dir / "environment.json").write_text(
    json.dumps(environment, ensure_ascii=False, indent=2),
    encoding="utf-8",
)

print("\nSmoke-run завершён.")
print(f"Папка запуска: {save_dir}")
print(f"Лучший checkpoint: {best_path}")
print(f"Последний checkpoint: {last_path}")
print(f"Метрики: {results_path}")
print(f"Окружение: {save_dir / 'environment.json'}")
print("Эти веса проверяют pipeline, но не являются baseline.")
