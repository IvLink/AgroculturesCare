"""Static INT8 QDQ-квантизация tomato9 FP32 ONNX в Google Colab.

Калибровка использует только train: по 64 детерминированных изображения каждого
из девяти классов. После квантизации FP32 и INT8 сравниваются на validation;
test повторно не используется. Решение о модели для Android принимается после
этой проверки и замера обеих моделей на реальном телефоне.
"""

from importlib.metadata import PackageNotFoundError, version
from pathlib import Path
import hashlib
import importlib.util
import json
import subprocess
import sys


DATASET_ROOT = Path("/content/tomato9")
EXPORT_ROOT = Path(
    "/content/drive/MyDrive/AgroAI/runs/tomato9_baseline/export"
)
FP32_MODEL = EXPORT_ROOT / "tomato9_yolo26n_cls_fp32.onnx"
FP32_CONTRACT = EXPORT_ROOT / "tomato9_model_contract.json"
REFERENCE_INPUTS = EXPORT_ROOT / "reference_inputs_nchw_float32.npz"
REFERENCE_IMAGES = EXPORT_ROOT / "reference_images"

INT8_MODEL = EXPORT_ROOT / "tomato9_yolo26n_cls_int8_qdq.onnx"
INT8_CONTRACT = EXPORT_ROOT / "tomato9_int8_contract.json"
CALIBRATION_MANIFEST = EXPORT_ROOT / "int8_calibration_manifest.csv"
VALIDATION_PREDICTIONS = EXPORT_ROOT / "int8_validation_predictions.csv"
VALIDATION_REPORT = EXPORT_ROOT / "int8_validation_report.csv"
THRESHOLD_REPORT = EXPORT_ROOT / "int8_validation_thresholds.csv"
FLIPS_REPORT = EXPORT_ROOT / "int8_validation_top1_flips.csv"

ONNX_RUNTIME_VERSION = "1.29.0"
EXPECTED_FP32_SHA256 = (
    "34d591d0e827e78d68bc5baa511f3a0bff8d3ccd4c9ea7a1cd12942dfa7befcf"
)
SEED = 42
IMAGE_SIZE = 224
CALIBRATION_IMAGES_PER_CLASS = 64
CONFIDENCE_THRESHOLD = 0.90
EXPECTED_VALIDATION_ACCURACY = 0.9981412639405205
MAX_FP32_VALIDATION_DRIFT = 0.001
MAX_ALLOWED_ACCURACY_DROP = 0.005
MAX_ALLOWED_MACRO_F1_DROP = 0.005
MIN_TOP1_AGREEMENT = 0.995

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


if INT8_CONTRACT.is_file():
    raise RuntimeError(
        "INT8 уже успешно создан. Существующий контракт:\n"
        + INT8_CONTRACT.read_text(encoding="utf-8")
    )

for required_path in (
    FP32_MODEL,
    FP32_CONTRACT,
    REFERENCE_INPUTS,
    REFERENCE_IMAGES,
):
    if not required_path.exists():
        raise FileNotFoundError(f"Не найден артефакт FP32-экспорта: {required_path}")

if file_sha256(FP32_MODEL) != EXPECTED_FP32_SHA256:
    raise RuntimeError("SHA-256 FP32 ONNX не совпал с проверенным экспортом")

train_root = DATASET_ROOT / "train"
val_root = DATASET_ROOT / "val"
for split_root in (train_root, val_root):
    if not split_root.is_dir():
        raise FileNotFoundError(
            f"Нет {split_root}. В новой сессии сначала восстанови /content/tomato9."
        )


requirements = []
if importlib.util.find_spec("onnx") is None:
    requirements.append("onnx")
try:
    installed_ort = version("onnxruntime")
except PackageNotFoundError:
    installed_ort = None
if installed_ort != ONNX_RUNTIME_VERSION:
    requirements.append(f"onnxruntime=={ONNX_RUNTIME_VERSION}")

if requirements:
    print("Устанавливаю зависимости:", requirements)
    subprocess.check_call([sys.executable, "-m", "pip", "install", *requirements])

import matplotlib.pyplot as plt  # noqa: E402
import numpy as np  # noqa: E402
import onnx  # noqa: E402
import onnxruntime as ort  # noqa: E402
import pandas as pd  # noqa: E402
from IPython.display import display  # noqa: E402
from PIL import Image  # noqa: E402
from sklearn.metrics import ConfusionMatrixDisplay  # noqa: E402
from sklearn.metrics import accuracy_score  # noqa: E402
from sklearn.metrics import classification_report  # noqa: E402
from sklearn.metrics import f1_score  # noqa: E402
from torchvision import transforms  # noqa: E402
from onnxruntime.quantization import CalibrationDataReader  # noqa: E402
from onnxruntime.quantization import CalibrationMethod  # noqa: E402
from onnxruntime.quantization import QuantFormat  # noqa: E402
from onnxruntime.quantization import QuantType  # noqa: E402
from onnxruntime.quantization import quantize_static  # noqa: E402

if ort.__version__ != ONNX_RUNTIME_VERSION:
    raise RuntimeError(
        f"Загружен ONNX Runtime {ort.__version__}, ожидался {ONNX_RUNTIME_VERSION}. "
        "Перезапусти runtime и повтори запуск."
    )


fp32_contract = json.loads(FP32_CONTRACT.read_text(encoding="utf-8"))
contract_classes = [item["class_name"] for item in fp32_contract["classes"]]
if contract_classes != EXPECTED_CLASSES:
    raise RuntimeError(f"Порядок классов FP32-контракта изменился: {contract_classes}")
if fp32_contract["output"].get("semantics") != "probabilities":
    raise RuntimeError("FP32-контракт больше не обещает probabilities")


# Тот же inference preprocessing, который зафиксирован FP32-контрактом.
preprocess = transforms.Compose([
    transforms.Resize(
        IMAGE_SIZE,
        interpolation=transforms.InterpolationMode.BILINEAR,
        antialias=True,
    ),
    transforms.CenterCrop((IMAGE_SIZE, IMAGE_SIZE)),
    transforms.ToTensor(),
])


def preprocess_image(path: Path) -> np.ndarray:
    with Image.open(path) as image:
        tensor = preprocess(image.convert("RGB"))
    return tensor.unsqueeze(0).numpy().astype(np.float32, copy=False)


# Не начинаем quantization, пока независимый preprocessing не совпал с FP32 reference.
reference_archive = np.load(REFERENCE_INPUTS)
sample_key = "sample_00"
sample_images = list(REFERENCE_IMAGES.glob(f"{sample_key}_*"))
if len(sample_images) != 1:
    raise RuntimeError(f"Не найден единственный reference image для {sample_key}")
preprocess_difference = float(np.max(np.abs(
    preprocess_image(sample_images[0]) - reference_archive[sample_key]
)))
if preprocess_difference > 1e-7:
    raise RuntimeError(
        f"Calibration preprocessing не совпал с FP32 reference: {preprocess_difference}"
    )


fp32_session = ort.InferenceSession(
    str(FP32_MODEL),
    providers=["CPUExecutionProvider"],
)
input_meta = fp32_session.get_inputs()[0]
output_meta = fp32_session.get_outputs()[0]


# Стратифицированная и воспроизводимая calibration-выборка только из train.
calibration_paths = []
calibration_rows = []
for class_name in EXPECTED_CLASSES:
    class_paths = [
        path
        for path in (train_root / class_name).iterdir()
        if path.is_file() and path.suffix.lower() in IMAGE_EXTENSIONS
    ]
    class_paths.sort(
        key=lambda path: hashlib.sha256(
            f"{SEED}:{path.relative_to(DATASET_ROOT).as_posix()}".encode()
        ).hexdigest()
    )
    selected = class_paths[:CALIBRATION_IMAGES_PER_CLASS]
    if len(selected) != CALIBRATION_IMAGES_PER_CLASS:
        raise RuntimeError(f"Недостаточно train-изображений для {class_name}")

    for path in selected:
        relative_path = path.relative_to(DATASET_ROOT).as_posix()
        calibration_paths.append(path)
        calibration_rows.append({
            "image_relpath": relative_path,
            "class_name": class_name,
            "sha256": file_sha256(path),
        })

calibration_frame = pd.DataFrame(calibration_rows)
calibration_frame.to_csv(CALIBRATION_MANIFEST, index=False)
calibration_manifest_sha256 = file_sha256(CALIBRATION_MANIFEST)


class ImageCalibrationReader(CalibrationDataReader):
    def __init__(self, paths):
        self.paths = list(paths)
        self.rewind()

    def get_next(self):
        try:
            path = next(self.iterator)
        except StopIteration:
            return None
        return {input_meta.name: preprocess_image(path)}

    def rewind(self):
        self.iterator = iter(self.paths)


fp32_graph = onnx.load(str(FP32_MODEL))
softmax_node_names = [
    node.name
    for node in fp32_graph.graph.node
    if node.op_type == "Softmax" and node.name
]

print(f"Calibration изображений: {len(calibration_paths)}")
print(f"Calibration manifest SHA-256: {calibration_manifest_sha256}")
print(f"Calibration preprocessing max abs diff: {preprocess_difference}")
print("Квантизация: static INT8, QDQ, S8/S8, per-channel, MinMax")

if INT8_MODEL.exists():
    INT8_MODEL.unlink()

quantize_static(
    model_input=str(FP32_MODEL),
    model_output=str(INT8_MODEL),
    calibration_data_reader=ImageCalibrationReader(calibration_paths),
    quant_format=QuantFormat.QDQ,
    activation_type=QuantType.QInt8,
    weight_type=QuantType.QInt8,
    per_channel=True,
    reduce_range=False,
    op_types_to_quantize=["Conv", "MatMul", "Gemm"],
    nodes_to_exclude=softmax_node_names,
    calibrate_method=CalibrationMethod.MinMax,
)


int8_graph = onnx.load(str(INT8_MODEL))
onnx.checker.check_model(int8_graph)
qdq_counts = {
    "QuantizeLinear": sum(
        node.op_type == "QuantizeLinear" for node in int8_graph.graph.node
    ),
    "DequantizeLinear": sum(
        node.op_type == "DequantizeLinear" for node in int8_graph.graph.node
    ),
}
if not qdq_counts["QuantizeLinear"] or not qdq_counts["DequantizeLinear"]:
    raise RuntimeError(f"В INT8-графе нет ожидаемых Q/DQ-узлов: {qdq_counts}")
if not any(node.op_type == "Softmax" for node in int8_graph.graph.node):
    raise RuntimeError("После quantization пропал Softmax")

int8_session = ort.InferenceSession(
    str(INT8_MODEL),
    providers=["CPUExecutionProvider"],
)
int8_input = int8_session.get_inputs()[0]
int8_output = int8_session.get_outputs()[0]
if (
    int8_input.name != input_meta.name
    or int8_input.shape != input_meta.shape
    or int8_input.type != input_meta.type
    or int8_output.name != output_meta.name
    or int8_output.shape != output_meta.shape
    or int8_output.type != output_meta.type
):
    raise RuntimeError("INT8 изменил внешний input/output-контракт")


# Сравниваем качество только на validation. Test второй раз не открываем.
class_to_id = {
    class_name: class_id
    for class_id, class_name in enumerate(EXPECTED_CLASSES)
}
validation_paths = sorted(
    path
    for path in val_root.rglob("*")
    if path.is_file() and path.suffix.lower() in IMAGE_EXTENSIONS
)

prediction_rows = []
fp32_probability_rows = []
int8_probability_rows = []

for image_path in validation_paths:
    input_array = preprocess_image(image_path)
    fp32_probabilities = fp32_session.run(
        [output_meta.name],
        {input_meta.name: input_array},
    )[0][0]
    int8_probabilities = int8_session.run(
        [int8_output.name],
        {int8_input.name: input_array},
    )[0][0]

    true_id = class_to_id[image_path.parent.name]
    fp32_id = int(np.argmax(fp32_probabilities))
    int8_id = int(np.argmax(int8_probabilities))
    fp32_probability_rows.append(fp32_probabilities)
    int8_probability_rows.append(int8_probabilities)

    prediction_rows.append({
        "image_relpath": image_path.relative_to(DATASET_ROOT).as_posix(),
        "true_id": true_id,
        "true_class": EXPECTED_CLASSES[true_id],
        "fp32_id": fp32_id,
        "fp32_class": EXPECTED_CLASSES[fp32_id],
        "fp32_confidence": float(fp32_probabilities[fp32_id]),
        "int8_id": int8_id,
        "int8_class": EXPECTED_CLASSES[int8_id],
        "int8_confidence": float(int8_probabilities[int8_id]),
        "same_top1": fp32_id == int8_id,
        "int8_correct": int8_id == true_id,
    })

predictions = pd.DataFrame(prediction_rows)
fp32_probabilities = np.stack(fp32_probability_rows)
int8_probabilities = np.stack(int8_probability_rows)
y_true = predictions["true_id"].to_numpy()
fp32_pred = predictions["fp32_id"].to_numpy()
int8_pred = predictions["int8_id"].to_numpy()
int8_confidence = predictions["int8_confidence"].to_numpy()
int8_correct = predictions["int8_correct"].to_numpy(dtype=bool)

if not np.allclose(int8_probabilities.sum(axis=1), 1.0, atol=1e-5):
    raise RuntimeError("INT8-выходы не суммируются в 1")

fp32_accuracy = float(accuracy_score(y_true, fp32_pred))
int8_accuracy = float(accuracy_score(y_true, int8_pred))
fp32_macro_f1 = float(f1_score(y_true, fp32_pred, average="macro"))
int8_macro_f1 = float(f1_score(y_true, int8_pred, average="macro"))
top1_agreement = float((fp32_pred == int8_pred).mean())

if abs(fp32_accuracy - EXPECTED_VALIDATION_ACCURACY) > MAX_FP32_VALIDATION_DRIFT:
    raise RuntimeError(
        f"FP32 validation accuracy изменилась: {fp32_accuracy}, "
        f"ожидалось {EXPECTED_VALIDATION_ACCURACY}"
    )

int8_report = classification_report(
    y_true,
    int8_pred,
    labels=list(range(len(EXPECTED_CLASSES))),
    target_names=EXPECTED_CLASSES,
    output_dict=True,
    zero_division=0,
)
int8_report_frame = pd.DataFrame(int8_report).transpose()

threshold_rows = []
for threshold in THRESHOLDS:
    accepted = int8_confidence >= threshold
    accepted_count = int(accepted.sum())
    threshold_rows.append({
        "threshold": threshold,
        "accepted": accepted_count,
        "rejected": int((~accepted).sum()),
        "coverage": float(accepted.mean()),
        "accepted_accuracy": (
            float(int8_correct[accepted].mean()) if accepted_count else None
        ),
        "accepted_errors": int((accepted & ~int8_correct).sum()),
        "rejected_errors": int((~accepted & ~int8_correct).sum()),
    })
threshold_frame = pd.DataFrame(threshold_rows)

probability_difference = np.abs(fp32_probabilities - int8_probabilities)
flips = predictions[~predictions["same_top1"]].copy()
quality_gate_passed = (
    fp32_accuracy - int8_accuracy <= MAX_ALLOWED_ACCURACY_DROP
    and fp32_macro_f1 - int8_macro_f1 <= MAX_ALLOWED_MACRO_F1_DROP
    and top1_agreement >= MIN_TOP1_AGREEMENT
)

predictions.to_csv(VALIDATION_PREDICTIONS, index=False)
int8_report_frame.to_csv(VALIDATION_REPORT)
threshold_frame.to_csv(THRESHOLD_REPORT, index=False)
flips.to_csv(FLIPS_REPORT, index=False)

figure, axis = plt.subplots(figsize=(12, 10))
ConfusionMatrixDisplay.from_predictions(
    y_true,
    int8_pred,
    labels=list(range(len(EXPECTED_CLASSES))),
    display_labels=EXPECTED_CLASSES,
    normalize="true",
    xticks_rotation=45,
    values_format=".3f",
    colorbar=False,
    ax=axis,
)
axis.set_title("Static INT8 validation confusion matrix")
figure.tight_layout()
figure.savefig(EXPORT_ROOT / "int8_validation_confusion_matrix.png", dpi=180)
plt.show()
plt.close(figure)


fp32_size = FP32_MODEL.stat().st_size
int8_size = INT8_MODEL.stat().st_size
int8_sha256 = file_sha256(INT8_MODEL)
fixed_threshold_row = threshold_frame[
    threshold_frame["threshold"] == CONFIDENCE_THRESHOLD
].iloc[0]

contract = {
    "model": {
        "file": INT8_MODEL.name,
        "sha256": int8_sha256,
        "source_fp32_sha256": EXPECTED_FP32_SHA256,
        "format": "ONNX static INT8 QDQ",
        "onnxruntime_version": ort.__version__,
        "quant_format": "QDQ",
        "activation_type": "QInt8",
        "weight_type": "QInt8",
        "per_channel": True,
        "reduce_range": False,
        "calibration_method": "MinMax",
        "quantized_op_types": ["Conv", "MatMul", "Gemm"],
        "softmax_excluded": True,
        "qdq_nodes": qdq_counts,
    },
    "calibration": {
        "split": "train",
        "seed": SEED,
        "images_per_class": CALIBRATION_IMAGES_PER_CLASS,
        "image_count": len(calibration_paths),
        "manifest": CALIBRATION_MANIFEST.name,
        "manifest_sha256": calibration_manifest_sha256,
        "preprocessing_reference_max_abs_diff": preprocess_difference,
    },
    "external_contract": {
        "input": fp32_contract["input"],
        "output": fp32_contract["output"],
    },
    "size": {
        "fp32_bytes": fp32_size,
        "int8_bytes": int8_size,
        "int8_over_fp32": int8_size / fp32_size,
    },
    "validation_comparison": {
        "image_count": len(validation_paths),
        "fp32_accuracy": fp32_accuracy,
        "int8_accuracy": int8_accuracy,
        "accuracy_drop": fp32_accuracy - int8_accuracy,
        "fp32_macro_f1": fp32_macro_f1,
        "int8_macro_f1": int8_macro_f1,
        "macro_f1_drop": fp32_macro_f1 - int8_macro_f1,
        "top1_agreement": top1_agreement,
        "top1_flips": len(flips),
        "probability_mean_abs_diff": float(probability_difference.mean()),
        "probability_max_abs_diff": float(probability_difference.max()),
        "quality_gate_passed": quality_gate_passed,
    },
    "decision_at_original_threshold": {
        "confidence_threshold": CONFIDENCE_THRESHOLD,
        "coverage": float(fixed_threshold_row["coverage"]),
        "accepted_accuracy": float(fixed_threshold_row["accepted_accuracy"]),
        "accepted_errors": int(fixed_threshold_row["accepted_errors"]),
        "rejected_errors": int(fixed_threshold_row["rejected_errors"]),
        "threshold_is_final_for_int8": False,
    },
    "test_evaluated_for_int8": False,
}
INT8_CONTRACT.write_text(
    json.dumps(contract, ensure_ascii=False, indent=2),
    encoding="utf-8",
)


print("\nStatic INT8 quantization завершена.")
print(f"INT8 модель: {INT8_MODEL}")
print(f"INT8 SHA-256: {int8_sha256}")
print(f"Размер FP32: {fp32_size / 1024 / 1024:.2f} MiB")
print(f"Размер INT8: {int8_size / 1024 / 1024:.2f} MiB")
print(f"Q/DQ узлы: {qdq_counts}")
print(f"FP32 validation accuracy: {fp32_accuracy:.9f}")
print(f"INT8 validation accuracy: {int8_accuracy:.9f}")
print(f"FP32 macro-F1: {fp32_macro_f1:.9f}")
print(f"INT8 macro-F1: {int8_macro_f1:.9f}")
print(f"Top-1 agreement: {top1_agreement:.9f}; flips: {len(flips)}")
print(f"Probability mean/max abs diff: {probability_difference.mean():.9g} / "
      f"{probability_difference.max():.9g}")
print(f"Quality gate passed: {quality_gate_passed}")
print("\nINT8 метрики классов:")
display(int8_report_frame.loc[EXPECTED_CLASSES + ["macro avg", "weighted avg"]])
print("\nINT8 confidence-пороги:")
display(threshold_frame)
print("\nИзменения top-1 FP32 -> INT8:")
display(flips)
print(f"\nКонтракт: {INT8_CONTRACT}")
print("Test для INT8 не использовался.")
