"""Подробная validation-оценка tomato9 baseline в Google Colab.

Скрипт намеренно не обращается к test-выборке. Он считает метрики каждого
класса, сохраняет confusion matrix, ошибки и таблицу confidence-порогов.
После просмотра этих результатов выбирается предварительный порог, и только
затем выполняется один итоговый test-прогон.
"""

from pathlib import Path
import hashlib
import json

import matplotlib.pyplot as plt
import numpy as np
import pandas as pd
from IPython.display import display
from PIL import Image
from sklearn.metrics import ConfusionMatrixDisplay
from sklearn.metrics import accuracy_score
from sklearn.metrics import classification_report
from sklearn.metrics import f1_score
from ultralytics import YOLO


DATASET_ROOT = Path("/content/tomato9")
BASELINE_ROOT = Path("/content/drive/MyDrive/AgroAI/runs/tomato9_baseline")
BEST_WEIGHTS = BASELINE_ROOT / "weights/best.pt"
TRAINING_RESULTS = BASELINE_ROOT / "results.csv"
MANIFEST_PATH = Path(
    "/content/drive/MyDrive/AgroAI/datasets/tomato9_manifest.csv"
)
OUTPUT_ROOT = BASELINE_ROOT / "validation_analysis"

IMAGE_SIZE = 224
BATCH_SIZE = 64
EXPECTED_VAL_COUNT = 2_152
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
THRESHOLDS = [
    0.00,
    0.50,
    0.60,
    0.70,
    0.80,
    0.85,
    0.90,
    0.92,
    0.94,
    0.95,
    0.96,
    0.97,
    0.98,
    0.99,
]


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as file:
        for block in iter(lambda: file.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


for required_path in (BEST_WEIGHTS, TRAINING_RESULTS, MANIFEST_PATH):
    if not required_path.is_file():
        raise FileNotFoundError(f"Не найден файл: {required_path}")

val_root = DATASET_ROOT / "val"
if not val_root.is_dir():
    raise FileNotFoundError(
        f"Нет {val_root}. В новой сессии сначала восстанови /content/tomato9."
    )

actual_manifest_sha256 = file_sha256(MANIFEST_PATH)
if actual_manifest_sha256 != EXPECTED_MANIFEST_SHA256:
    raise RuntimeError(
        "Manifest изменился. Ожидался SHA-256 "
        f"{EXPECTED_MANIFEST_SHA256}, получен {actual_manifest_sha256}."
    )


model = YOLO(str(BEST_WEIGHTS))
if isinstance(model.names, dict):
    class_names = [model.names[index] for index in sorted(model.names)]
else:
    class_names = list(model.names)

if class_names != EXPECTED_CLASSES:
    raise RuntimeError(
        f"Порядок классов модели не совпал. Получено: {class_names}; "
        f"ожидалось: {EXPECTED_CLASSES}"
    )

class_to_id = {
    class_name: class_id
    for class_id, class_name in enumerate(class_names)
}

image_paths = sorted(
    path
    for path in val_root.rglob("*")
    if path.is_file() and path.suffix.lower() in IMAGE_EXTENSIONS
)
if len(image_paths) != EXPECTED_VAL_COUNT:
    raise RuntimeError(
        f"В validation найдено {len(image_paths)} изображений, "
        f"ожидалось {EXPECTED_VAL_COUNT}."
    )


print(f"Модель: {BEST_WEIGHTS}")
print(f"Manifest SHA-256: {actual_manifest_sha256}")
print(f"Порядок классов: {dict(enumerate(class_names))}")
print(f"Validation изображений: {len(image_paths)}")


records = []
prediction_stream = model.predict(
    source=[str(path) for path in image_paths],
    imgsz=IMAGE_SIZE,
    batch=BATCH_SIZE,
    device=0,
    stream=True,
    verbose=False,
)

for image_path, result in zip(image_paths, prediction_stream, strict=True):
    probabilities = result.probs.data.detach().cpu().numpy()
    predicted_id = int(np.argmax(probabilities))
    true_id = class_to_id[image_path.parent.name]

    record = {
        "image_relpath": image_path.relative_to(DATASET_ROOT).as_posix(),
        "true_id": true_id,
        "true_class": class_names[true_id],
        "predicted_id": predicted_id,
        "predicted_class": class_names[predicted_id],
        "confidence": float(probabilities[predicted_id]),
        "correct": predicted_id == true_id,
    }
    for class_id, class_name in enumerate(class_names):
        record[f"prob_{class_name}"] = float(probabilities[class_id])
    records.append(record)

predictions = pd.DataFrame(records)
y_true = predictions["true_id"].to_numpy()
y_pred = predictions["predicted_id"].to_numpy()
confidence = predictions["confidence"].to_numpy()
correct = predictions["correct"].to_numpy(dtype=bool)

accuracy = float(accuracy_score(y_true, y_pred))
macro_f1 = float(f1_score(y_true, y_pred, average="macro"))
weighted_f1 = float(f1_score(y_true, y_pred, average="weighted"))
error_count = int((~correct).sum())

report = classification_report(
    y_true,
    y_pred,
    labels=list(range(len(class_names))),
    target_names=class_names,
    output_dict=True,
    zero_division=0,
)
report_frame = pd.DataFrame(report).transpose()


threshold_rows = []
for threshold in THRESHOLDS:
    accepted = confidence >= threshold
    accepted_count = int(accepted.sum())
    accepted_correct = correct[accepted]

    threshold_rows.append({
        "threshold": threshold,
        "accepted": accepted_count,
        "rejected": int((~accepted).sum()),
        "coverage": float(accepted.mean()),
        "accepted_accuracy": (
            float(accepted_correct.mean()) if accepted_count else None
        ),
        "accepted_errors": int((accepted & ~correct).sum()),
        "rejected_errors": int((~accepted & ~correct).sum()),
    })

threshold_frame = pd.DataFrame(threshold_rows)
errors = predictions[~predictions["correct"]].sort_values(
    "confidence",
    ascending=False,
)


OUTPUT_ROOT.mkdir(parents=True, exist_ok=True)
predictions.to_csv(OUTPUT_ROOT / "val_predictions.csv", index=False)
report_frame.to_csv(OUTPUT_ROOT / "val_classification_report.csv")
threshold_frame.to_csv(OUTPUT_ROOT / "val_thresholds.csv", index=False)
errors.to_csv(OUTPUT_ROOT / "val_errors.csv", index=False)


# Абсолютная и нормализованная confusion matrix.
figure, axes = plt.subplots(1, 2, figsize=(24, 10))
ConfusionMatrixDisplay.from_predictions(
    y_true,
    y_pred,
    labels=list(range(len(class_names))),
    display_labels=class_names,
    xticks_rotation=45,
    values_format="d",
    colorbar=False,
    ax=axes[0],
)
axes[0].set_title("Validation confusion matrix: count")

ConfusionMatrixDisplay.from_predictions(
    y_true,
    y_pred,
    labels=list(range(len(class_names))),
    display_labels=class_names,
    normalize="true",
    xticks_rotation=45,
    values_format=".3f",
    colorbar=False,
    ax=axes[1],
)
axes[1].set_title("Validation confusion matrix: normalized by true class")
figure.tight_layout()
figure.savefig(OUTPUT_ROOT / "val_confusion_matrix.png", dpi=180)
plt.show()
plt.close(figure)


# Распределение confidence у правильных и ошибочных предсказаний.
figure, axis = plt.subplots(figsize=(10, 6))
axis.hist(
    confidence[correct],
    bins=30,
    alpha=0.7,
    label=f"correct ({int(correct.sum())})",
)
if error_count:
    axis.hist(
        confidence[~correct],
        bins=30,
        alpha=0.8,
        label=f"wrong ({error_count})",
    )
axis.set_xlabel("Top-1 confidence")
axis.set_ylabel("Images")
axis.set_title("Validation confidence")
axis.legend()
figure.tight_layout()
figure.savefig(OUTPUT_ROOT / "val_confidence_histogram.png", dpi=180)
plt.show()
plt.close(figure)


# Контактный лист самых уверенных ошибок: именно они хуже всего лечатся порогом.
if error_count:
    examples = errors.head(25)
    columns = 5
    rows = int(np.ceil(len(examples) / columns))
    figure, axes = plt.subplots(rows, columns, figsize=(18, rows * 3.6))
    axes = np.atleast_1d(axes).ravel()

    for axis, (_, example) in zip(axes, examples.iterrows()):
        with Image.open(DATASET_ROOT / example["image_relpath"]) as source_image:
            image = source_image.convert("RGB")
        axis.imshow(image)
        axis.set_title(
            f"true: {example['true_class']}\n"
            f"pred: {example['predicted_class']}\n"
            f"confidence: {example['confidence']:.4f}",
            fontsize=8,
        )
        axis.axis("off")

    for axis in axes[len(examples):]:
        axis.axis("off")

    figure.tight_layout()
    figure.savefig(OUTPUT_ROOT / "val_error_examples.png", dpi=180)
    plt.show()
    plt.close(figure)


# Находим лучшую эпоху по сохранённой истории, не переоценивая test.
training_history = pd.read_csv(TRAINING_RESULTS)
training_history.columns = [column.strip() for column in training_history.columns]
top1_column = next(
    column
    for column in training_history.columns
    if "accuracy_top1" in column
)
best_history_row = training_history.loc[training_history[top1_column].idxmax()]
best_epoch = int(best_history_row["epoch"])
best_recorded_top1 = float(best_history_row[top1_column])

summary = {
    "split": "validation",
    "image_count": len(predictions),
    "accuracy": accuracy,
    "macro_f1": macro_f1,
    "weighted_f1": weighted_f1,
    "error_count": error_count,
    "best_epoch_in_results_csv": best_epoch,
    "best_recorded_top1": best_recorded_top1,
    "minimum_correct_confidence": (
        float(confidence[correct].min()) if correct.any() else None
    ),
    "maximum_wrong_confidence": (
        float(confidence[~correct].max()) if error_count else None
    ),
    "manifest_sha256": actual_manifest_sha256,
    "class_names": dict(enumerate(class_names)),
    "test_evaluated": False,
}
(OUTPUT_ROOT / "val_summary.json").write_text(
    json.dumps(summary, ensure_ascii=False, indent=2),
    encoding="utf-8",
)


print("\nValidation summary:")
print(json.dumps(summary, ensure_ascii=False, indent=2))
print("\nМетрики классов:")
display(report_frame.loc[class_names + ["macro avg", "weighted avg"]])
print("\nConfidence-пороги:")
display(threshold_frame)
print("\nСамые уверенные ошибки:")
display(errors[[
    "image_relpath",
    "true_class",
    "predicted_class",
    "confidence",
]])
print(f"\nВсе артефакты сохранены: {OUTPUT_ROOT}")
print("Test-выборка не использовалась.")
