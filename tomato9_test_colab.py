"""Единственная итоговая test-оценка tomato9 baseline в Google Colab.

Confidence-порог 0.90 выбран заранее по validation и здесь не меняется.
После успешного завершения повторный запуск блокируется наличием test_summary.json,
чтобы test не превратился в ещё одну выборку для настройки модели.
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
MANIFEST_PATH = Path(
    "/content/drive/MyDrive/AgroAI/datasets/tomato9_manifest.csv"
)
OUTPUT_ROOT = BASELINE_ROOT / "test_analysis"
SUMMARY_PATH = OUTPUT_ROOT / "test_summary.json"

IMAGE_SIZE = 224
BATCH_SIZE = 64
CONFIDENCE_THRESHOLD = 0.90
EXPECTED_TEST_COUNT = 2_148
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


def save_examples(
    examples: pd.DataFrame,
    filename: str,
    heading: str,
    limit: int = 25,
) -> None:
    if examples.empty:
        return

    examples = examples.head(limit)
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

    figure.suptitle(heading)
    figure.tight_layout()
    figure.savefig(OUTPUT_ROOT / filename, dpi=180)
    plt.show()
    plt.close(figure)


if SUMMARY_PATH.is_file():
    previous_summary = SUMMARY_PATH.read_text(encoding="utf-8")
    raise RuntimeError(
        "Test уже был успешно оценён. Повторный запуск заблокирован.\n"
        f"Существующий результат:\n{previous_summary}"
    )

for required_path in (BEST_WEIGHTS, MANIFEST_PATH):
    if not required_path.is_file():
        raise FileNotFoundError(f"Не найден файл: {required_path}")

test_root = DATASET_ROOT / "test"
if not test_root.is_dir():
    raise FileNotFoundError(
        f"Нет {test_root}. В новой сессии сначала восстанови /content/tomato9."
    )

actual_manifest_sha256 = file_sha256(MANIFEST_PATH)
if actual_manifest_sha256 != EXPECTED_MANIFEST_SHA256:
    raise RuntimeError(
        "Manifest изменился. Ожидался SHA-256 "
        f"{EXPECTED_MANIFEST_SHA256}, получен {actual_manifest_sha256}."
    )

weights_sha256 = file_sha256(BEST_WEIGHTS)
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
    for path in test_root.rglob("*")
    if path.is_file() and path.suffix.lower() in IMAGE_EXTENSIONS
)
if len(image_paths) != EXPECTED_TEST_COUNT:
    raise RuntimeError(
        f"В test найдено {len(image_paths)} изображений, "
        f"ожидалось {EXPECTED_TEST_COUNT}."
    )


print(f"Модель: {BEST_WEIGHTS}")
print(f"Model SHA-256: {weights_sha256}")
print(f"Manifest SHA-256: {actual_manifest_sha256}")
print(f"Заранее выбранный confidence-порог: {CONFIDENCE_THRESHOLD}")
print(f"Test изображений: {len(image_paths)}")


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
accepted = confidence >= CONFIDENCE_THRESHOLD

accuracy = float(accuracy_score(y_true, y_pred))
macro_f1 = float(f1_score(y_true, y_pred, average="macro"))
weighted_f1 = float(f1_score(y_true, y_pred, average="weighted"))
error_count = int((~correct).sum())
accepted_count = int(accepted.sum())

report = classification_report(
    y_true,
    y_pred,
    labels=list(range(len(class_names))),
    target_names=class_names,
    output_dict=True,
    zero_division=0,
)
report_frame = pd.DataFrame(report).transpose()

class_rows = []
for class_id, class_name in enumerate(class_names):
    class_mask = y_true == class_id
    class_accepted = class_mask & accepted
    accepted_for_class = int(class_accepted.sum())

    class_rows.append({
        "class_name": class_name,
        "support": int(class_mask.sum()),
        "precision": float(report[class_name]["precision"]),
        "recall": float(report[class_name]["recall"]),
        "f1": float(report[class_name]["f1-score"]),
        "errors": int((class_mask & ~correct).sum()),
        "accepted": accepted_for_class,
        "rejected": int((class_mask & ~accepted).sum()),
        "coverage": float(accepted_for_class / class_mask.sum()),
        "accepted_accuracy": (
            float(correct[class_accepted].mean()) if accepted_for_class else None
        ),
        "accepted_errors": int((class_mask & accepted & ~correct).sum()),
        "rejected_errors": int((class_mask & ~accepted & ~correct).sum()),
    })

class_frame = pd.DataFrame(class_rows).set_index("class_name")
errors = predictions[~predictions["correct"]].sort_values(
    "confidence",
    ascending=False,
)
rejected = predictions[~accepted].sort_values("confidence", ascending=False)


OUTPUT_ROOT.mkdir(parents=True, exist_ok=True)
predictions.to_csv(OUTPUT_ROOT / "test_predictions.csv", index=False)
report_frame.to_csv(OUTPUT_ROOT / "test_classification_report.csv")
class_frame.to_csv(OUTPUT_ROOT / "test_per_class_threshold.csv")
errors.to_csv(OUTPUT_ROOT / "test_errors.csv", index=False)
rejected.to_csv(OUTPUT_ROOT / "test_rejected.csv", index=False)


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
axes[0].set_title("Test confusion matrix: count")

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
axes[1].set_title("Test confusion matrix: normalized by true class")
figure.tight_layout()
figure.savefig(OUTPUT_ROOT / "test_confusion_matrix.png", dpi=180)
plt.show()
plt.close(figure)

save_examples(
    errors,
    "test_error_examples.png",
    "Test errors, highest confidence first",
)
save_examples(
    rejected,
    "test_rejected_examples.png",
    f"Test rejected at confidence < {CONFIDENCE_THRESHOLD}",
)


summary = {
    "split": "test",
    "image_count": len(predictions),
    "accuracy": accuracy,
    "macro_f1": macro_f1,
    "weighted_f1": weighted_f1,
    "error_count": error_count,
    "confidence_threshold_selected_on_validation": CONFIDENCE_THRESHOLD,
    "accepted": accepted_count,
    "rejected": int((~accepted).sum()),
    "coverage": float(accepted.mean()),
    "accepted_accuracy": float(correct[accepted].mean()),
    "accepted_errors": int((accepted & ~correct).sum()),
    "rejected_errors": int((~accepted & ~correct).sum()),
    "rejected_correct": int((~accepted & correct).sum()),
    "minimum_correct_confidence": (
        float(confidence[correct].min()) if correct.any() else None
    ),
    "maximum_wrong_confidence": (
        float(confidence[~correct].max()) if error_count else None
    ),
    "model_sha256": weights_sha256,
    "manifest_sha256": actual_manifest_sha256,
    "class_names": dict(enumerate(class_names)),
    "test_evaluated": True,
}

# SUMMARY_PATH пишется последним: его наличие означает полностью завершённый test.
SUMMARY_PATH.write_text(
    json.dumps(summary, ensure_ascii=False, indent=2),
    encoding="utf-8",
)


print("\nTest summary:")
print(json.dumps(summary, ensure_ascii=False, indent=2))
print("\nМетрики и применение порога по классам:")
display(class_frame)
print("\nОшибки test:")
display(errors[[
    "image_relpath",
    "true_class",
    "predicted_class",
    "confidence",
]])
print(f"\nВсе артефакты сохранены: {OUTPUT_ROOT}")
print("Test завершён; порог по его результатам не перенастраивать.")
