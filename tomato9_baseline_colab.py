"""Baseline-обучение YOLO26n-cls на девяти классах томата в Google Colab.

Запускать после успешного tomato9_smoke_colab.py в той же сессии. Модель
обучается заново из исходных pretrained-весов, а не из smoke checkpoint.
Test-выборка здесь не используется: она остаётся для итоговой оценки.
"""

from importlib.metadata import PackageNotFoundError, version
from pathlib import Path
import hashlib
import json
import platform
import subprocess
import sys


DATASET_ROOT = Path("/content/tomato9")
DRIVE_ROOT = Path("/content/drive/MyDrive/AgroAI")
RUNS_ROOT = DRIVE_ROOT / "runs"
MANIFEST_PATH = DRIVE_ROOT / "datasets/tomato9_manifest.csv"

ULTRALYTICS_VERSION = "8.4.150"
MODEL_WEIGHTS = "yolo26n-cls.pt"
RUN_NAME = "tomato9_baseline"
EPOCHS = 30
IMAGE_SIZE = 224
BATCH_SIZE = 32
PATIENCE = 8
SEED = 42

EXPECTED_MANIFEST_SHA256 = (
    "a181691bf0b2f61c08038ebeaa98f5fd6537c5875d922c935435e83e884f758f"
)
EXPECTED_SPLIT_COUNTS = {
    "train": 10_035,
    "val": 2_152,
    "test": 2_148,
}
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


# Фиксируем проверенную в smoke-run версию Ultralytics.
try:
    installed_ultralytics = version("ultralytics")
except PackageNotFoundError:
    installed_ultralytics = None

if installed_ultralytics != ULTRALYTICS_VERSION:
    print(
        f"Устанавливаю Ultralytics {ULTRALYTICS_VERSION}; "
        f"сейчас установлено: {installed_ultralytics}"
    )
    subprocess.check_call([
        sys.executable,
        "-m",
        "pip",
        "install",
        f"ultralytics=={ULTRALYTICS_VERSION}",
    ])

import torch  # noqa: E402
import ultralytics  # noqa: E402
from ultralytics import YOLO  # noqa: E402


if not torch.cuda.is_available():
    raise RuntimeError(
        "CUDA недоступна. В Colab выбери Runtime -> Change runtime type -> T4 GPU."
    )

if not DATASET_ROOT.is_dir():
    raise FileNotFoundError(
        f"Нет {DATASET_ROOT}. В новой сессии сначала распакуй Tomatos.zip "
        "и запусти tomato9_split_colab.py."
    )

if not MANIFEST_PATH.is_file():
    raise FileNotFoundError(f"Не найден manifest: {MANIFEST_PATH}")

actual_manifest_sha256 = file_sha256(MANIFEST_PATH)
if actual_manifest_sha256 != EXPECTED_MANIFEST_SHA256:
    raise RuntimeError(
        "Manifest изменился. Ожидался SHA-256 "
        f"{EXPECTED_MANIFEST_SHA256}, получен {actual_manifest_sha256}."
    )


actual_split_counts = {}
for split, expected_count in EXPECTED_SPLIT_COUNTS.items():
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

    actual_count = image_count(split_root)
    if actual_count != expected_count:
        raise RuntimeError(
            f"В {split} найдено {actual_count} изображений, ожидалось {expected_count}."
        )
    actual_split_counts[split] = actual_count


print(f"Python: {platform.python_version()}")
print(f"PyTorch: {torch.__version__}")
print(f"Ultralytics: {ultralytics.__version__}")
print(f"CUDA runtime: {torch.version.cuda}")
print(f"GPU: {torch.cuda.get_device_name(0)}")
print(f"Manifest SHA-256: {actual_manifest_sha256}")
print(f"Split: {actual_split_counts}")
print("Стартуем заново из pretrained yolo26n-cls.pt, smoke-веса не используются.")


RUNS_ROOT.mkdir(parents=True, exist_ok=True)

model = YOLO(MODEL_WEIGHTS)
model.train(
    data=str(DATASET_ROOT),
    epochs=EPOCHS,
    imgsz=IMAGE_SIZE,
    batch=BATCH_SIZE,
    patience=PATIENCE,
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
    "purpose": "30-epoch baseline; validation only",
    "python": platform.python_version(),
    "pytorch": torch.__version__,
    "ultralytics": ultralytics.__version__,
    "cuda_runtime": torch.version.cuda,
    "gpu": torch.cuda.get_device_name(0),
    "model_weights": MODEL_WEIGHTS,
    "epochs_requested": EPOCHS,
    "patience": PATIENCE,
    "imgsz": IMAGE_SIZE,
    "batch": BATCH_SIZE,
    "seed": SEED,
    "split_counts": actual_split_counts,
    "manifest_sha256": actual_manifest_sha256,
    "model_names": model.names,
    "test_evaluated": False,
}

(save_dir / "environment.json").write_text(
    json.dumps(environment, ensure_ascii=False, indent=2),
    encoding="utf-8",
)

print("\nBaseline завершён.")
print(f"Папка запуска: {save_dir}")
print(f"Лучший checkpoint: {best_path}")
print(f"Последний checkpoint: {last_path}")
print(f"Метрики обучения/validation: {results_path}")
print(f"Окружение: {save_dir / 'environment.json'}")
print("Test-выборка ещё не оценивалась.")
