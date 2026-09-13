"""Экспорт tomato9 best.pt в FP32 ONNX и проверка контракта.

Скрипт создаёт фиксированный batch-1 граф для ONNX Runtime Android 1.29.0,
проверяет входы/выходы и сравнивает PyTorch с ONNX Runtime на 27 эталонных
изображениях. Итоговые модель, contract и примеры сохраняются в Google Drive.
"""

from importlib.metadata import PackageNotFoundError, version
from pathlib import Path
import hashlib
import importlib.util
import json
import shutil
import subprocess
import sys


DATASET_ROOT = Path("/content/tomato9")
BASELINE_ROOT = Path("/content/drive/MyDrive/AgroAI/runs/tomato9_baseline")
BEST_WEIGHTS = BASELINE_ROOT / "weights/best.pt"
TEST_SUMMARY = BASELINE_ROOT / "test_analysis/test_summary.json"
MANIFEST_PATH = Path(
    "/content/drive/MyDrive/AgroAI/datasets/tomato9_manifest.csv"
)
OUTPUT_ROOT = BASELINE_ROOT / "export"
FINAL_ONNX = OUTPUT_ROOT / "tomato9_yolo26n_cls_fp32.onnx"
CONTRACT_PATH = OUTPUT_ROOT / "tomato9_model_contract.json"
REFERENCE_IMAGES_ROOT = OUTPUT_ROOT / "reference_images"

ONNX_RUNTIME_VERSION = "1.29.0"
OPSET = 17
IMAGE_SIZE = 224
REFERENCE_IMAGES_PER_CLASS = 3
MAX_ABSOLUTE_DIFFERENCE = 1e-4
CONFIDENCE_THRESHOLD = 0.90

EXPECTED_WEIGHTS_SHA256 = (
    "980a2003c95e2e47ea2ff4b3c7282c5bc7a359e86502e86b5a91d9775453ca62"
)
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
CLASS_CONTRACT = [
    {
        "id": 0,
        "class_name": "Bacterial_spot",
        "display_name_ru": "Бактериальная пятнистость",
        "knowledge_entry": "Бактериальная пятнистость",
        "action": "diagnose",
    },
    {
        "id": 1,
        "class_name": "Early_blight",
        "display_name_ru": "Бурая пятнистость пасленовых",
        "knowledge_entry": "Бурая пятнистость пасленовых",
        "action": "diagnose",
    },
    {
        "id": 2,
        "class_name": "Late_blight",
        "display_name_ru": "Фитофтороз",
        "knowledge_entry": "Фитофтороз (фитофторозная гниль) пасленовых",
        "action": "diagnose",
    },
    {
        "id": 3,
        "class_name": "Leaf_Mold",
        "display_name_ru": "Кладоспориоз",
        "knowledge_entry": "Бурая пятнистость листьев томата (синоним: кладоспориоз)",
        "action": "diagnose",
    },
    {
        "id": 4,
        "class_name": "Septoria_leaf_spot",
        "display_name_ru": "Септориозная пятнистость листьев",
        "knowledge_entry": "Септориозная пятнистость листьев",
        "action": "diagnose",
    },
    {
        "id": 5,
        "class_name": "Target_Spot",
        "display_name_ru": "Мишенеобразная пятнистость",
        "knowledge_entry": "Мишенеобразная пятнистость",
        "action": "diagnose",
    },
    {
        "id": 6,
        "class_name": "Tomato_Yellow_Leaf_Curl_Virus",
        "display_name_ru": "Жёлтая курчавость листьев томата",
        "knowledge_entry": "Желтая курчавость листьев томата",
        "action": "diagnose",
    },
    {
        "id": 7,
        "class_name": "Tomato_mosaic_virus",
        "display_name_ru": "Мозаика томата",
        "knowledge_entry": "Мозаика томата (синоним: табачная мозаика)",
        "action": "diagnose",
    },
    {
        "id": 8,
        "class_name": "healthy",
        "display_name_ru": "Здоровый лист",
        "knowledge_entry": None,
        "action": "healthy",
    },
]
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".bmp", ".webp"}


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as file:
        for block in iter(lambda: file.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def first_tensor(value):
    while isinstance(value, (list, tuple)):
        value = value[0]
    return value


if CONTRACT_PATH.is_file():
    raise RuntimeError(
        "ONNX уже успешно экспортирован. Существующий контракт:\n"
        + CONTRACT_PATH.read_text(encoding="utf-8")
    )

for required_path in (BEST_WEIGHTS, TEST_SUMMARY, MANIFEST_PATH):
    if not required_path.is_file():
        raise FileNotFoundError(f"Не найден файл: {required_path}")

test_summary = json.loads(TEST_SUMMARY.read_text(encoding="utf-8"))
if not test_summary.get("test_evaluated"):
    raise RuntimeError("Итоговый test не завершён")
if test_summary.get("confidence_threshold_selected_on_validation") != CONFIDENCE_THRESHOLD:
    raise RuntimeError("Порог в test summary не совпадает с 0.90")

weights_sha256 = file_sha256(BEST_WEIGHTS)
manifest_sha256 = file_sha256(MANIFEST_PATH)
if weights_sha256 != EXPECTED_WEIGHTS_SHA256:
    raise RuntimeError(
        f"Изменился best.pt: ожидался {EXPECTED_WEIGHTS_SHA256}, получен {weights_sha256}"
    )
if manifest_sha256 != EXPECTED_MANIFEST_SHA256:
    raise RuntimeError(
        f"Изменился manifest: ожидался {EXPECTED_MANIFEST_SHA256}, получен {manifest_sha256}"
    )

val_root = DATASET_ROOT / "val"
if not val_root.is_dir():
    raise FileNotFoundError(
        f"Нет {val_root}. В новой сессии сначала восстанови /content/tomato9."
    )


# Python ORT фиксируем той же версией, что используется Android-приложением.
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

import cv2  # noqa: E402
import numpy as np  # noqa: E402
import onnx  # noqa: E402
import onnxruntime as ort  # noqa: E402
import torch  # noqa: E402
import ultralytics  # noqa: E402
from ultralytics import YOLO  # noqa: E402

if ort.__version__ != ONNX_RUNTIME_VERSION:
    raise RuntimeError(
        f"Загружен ONNX Runtime {ort.__version__}, ожидался {ONNX_RUNTIME_VERSION}. "
        "Перезапусти runtime и повтори запуск скрипта."
    )


OUTPUT_ROOT.mkdir(parents=True, exist_ok=True)
export_model = YOLO(str(BEST_WEIGHTS))
exported_path = Path(export_model.export(
    format="onnx",
    imgsz=IMAGE_SIZE,
    batch=1,
    dynamic=False,
    half=False,
    simplify=False,
    opset=OPSET,
    device="cpu",
))

shutil.copy2(exported_path, FINAL_ONNX)
if exported_path.resolve() != FINAL_ONNX.resolve():
    exported_path.unlink()


onnx_model = onnx.load(str(FINAL_ONNX))
onnx.checker.check_model(onnx_model)
actual_opsets = {
    item.domain or "ai.onnx": item.version
    for item in onnx_model.opset_import
}
if actual_opsets.get("ai.onnx") != OPSET:
    raise RuntimeError(f"Получен неожиданный opset: {actual_opsets}")

softmax_nodes = [
    node.name or f"Softmax_{index}"
    for index, node in enumerate(onnx_model.graph.node)
    if node.op_type == "Softmax"
]
if not softmax_nodes:
    raise RuntimeError("В экспортированном графе не найден Softmax")


session = ort.InferenceSession(
    str(FINAL_ONNX),
    providers=["CPUExecutionProvider"],
)
if len(session.get_inputs()) != 1 or len(session.get_outputs()) != 1:
    raise RuntimeError(
        f"Ожидался один вход и один выход, получено "
        f"{len(session.get_inputs())}/{len(session.get_outputs())}"
    )

input_meta = session.get_inputs()[0]
output_meta = session.get_outputs()[0]
if input_meta.shape != [1, 3, IMAGE_SIZE, IMAGE_SIZE]:
    raise RuntimeError(f"Неожиданная форма входа: {input_meta.shape}")
if input_meta.type != "tensor(float)":
    raise RuntimeError(f"Неожиданный тип входа: {input_meta.type}")
if output_meta.shape != [1, len(EXPECTED_CLASSES)]:
    raise RuntimeError(f"Неожиданная форма выхода: {output_meta.shape}")
if output_meta.type != "tensor(float)":
    raise RuntimeError(f"Неожиданный тип выхода: {output_meta.type}")


# Берём три стабильных validation-примера каждого класса для cross-runtime проверки.
reference_paths = []
for class_name in EXPECTED_CLASSES:
    class_paths = sorted(
        path
        for path in (val_root / class_name).iterdir()
        if path.is_file() and path.suffix.lower() in IMAGE_EXTENSIONS
    )
    if len(class_paths) < REFERENCE_IMAGES_PER_CLASS:
        raise RuntimeError(f"Недостаточно reference-изображений для {class_name}")
    selected_indexes = (0, len(class_paths) // 2, len(class_paths) - 1)
    reference_paths.extend(class_paths[index] for index in selected_indexes)


pt_model = YOLO(str(BEST_WEIGHTS))
pt_model.predict(
    source=str(reference_paths[0]),
    imgsz=IMAGE_SIZE,
    device="cpu",
    verbose=False,
)
predictor = pt_model.predictor
transform_repr = repr(predictor.transforms)
host_transform_repr = repr(predictor.host_transforms)
device_transform_repr = repr(predictor.device_transform)

if isinstance(pt_model.names, dict):
    class_names = [pt_model.names[index] for index in sorted(pt_model.names)]
else:
    class_names = list(pt_model.names)
if class_names != EXPECTED_CLASSES:
    raise RuntimeError(f"Порядок классов изменился: {class_names}")


shutil.rmtree(REFERENCE_IMAGES_ROOT, ignore_errors=True)
REFERENCE_IMAGES_ROOT.mkdir(parents=True)
reference_inputs = {}
reference_outputs = []
maximum_absolute_difference = 0.0
all_onnx_probabilities = []

for sample_index, image_path in enumerate(reference_paths):
    bgr_image = cv2.imread(str(image_path), cv2.IMREAD_COLOR)
    if bgr_image is None:
        raise RuntimeError(f"OpenCV не прочитал {image_path}")

    if predictor.host_transforms is not None:
        host_prepared = predictor.pre_transform([bgr_image])
        input_tensor = predictor.preprocess(host_prepared)
    else:
        input_tensor = predictor.preprocess([bgr_image])

    input_array = input_tensor.detach().cpu().numpy().astype(np.float32, copy=False)
    if input_array.shape != (1, 3, IMAGE_SIZE, IMAGE_SIZE):
        raise RuntimeError(f"Неожиданный reference-вход: {input_array.shape}")

    with torch.inference_mode():
        pytorch_output = first_tensor(predictor.model(input_tensor))
    pytorch_probabilities = (
        pytorch_output.detach().cpu().numpy().astype(np.float32, copy=False)[0]
    )
    onnx_probabilities = session.run(
        [output_meta.name],
        {input_meta.name: input_array},
    )[0][0]

    absolute_difference = np.abs(pytorch_probabilities - onnx_probabilities)
    sample_maximum_difference = float(absolute_difference.max())
    maximum_absolute_difference = max(
        maximum_absolute_difference,
        sample_maximum_difference,
    )

    pytorch_top1 = int(np.argmax(pytorch_probabilities))
    onnx_top1 = int(np.argmax(onnx_probabilities))
    if pytorch_top1 != onnx_top1:
        raise RuntimeError(
            f"Разный top-1 для {image_path}: PyTorch={pytorch_top1}, ONNX={onnx_top1}"
        )

    sample_id = f"sample_{sample_index:02d}"
    reference_inputs[sample_id] = input_array
    copied_image_name = (
        f"{sample_id}_{image_path.parent.name}_{image_path.name}"
    )
    shutil.copy2(image_path, REFERENCE_IMAGES_ROOT / copied_image_name)

    reference_outputs.append({
        "sample_id": sample_id,
        "image_file": copied_image_name,
        "true_class": image_path.parent.name,
        "pytorch_top1": pytorch_top1,
        "onnx_top1": onnx_top1,
        "predicted_class": class_names[onnx_top1],
        "pytorch_confidence": float(pytorch_probabilities[pytorch_top1]),
        "onnx_confidence": float(onnx_probabilities[onnx_top1]),
        "maximum_absolute_difference": sample_maximum_difference,
        "onnx_probabilities": [float(value) for value in onnx_probabilities],
    })
    all_onnx_probabilities.append(onnx_probabilities)


if maximum_absolute_difference > MAX_ABSOLUTE_DIFFERENCE:
    raise RuntimeError(
        f"PyTorch/ONNX расходятся: max abs diff={maximum_absolute_difference}, "
        f"допуск={MAX_ABSOLUTE_DIFFERENCE}"
    )

probability_matrix = np.stack(all_onnx_probabilities)
if probability_matrix.min() < -1e-6 or probability_matrix.max() > 1.0 + 1e-6:
    raise RuntimeError("ONNX-выход не лежит в диапазоне вероятностей [0, 1]")
if not np.allclose(probability_matrix.sum(axis=1), 1.0, atol=1e-5):
    raise RuntimeError("ONNX-выходы не суммируются в 1")


np.savez_compressed(
    OUTPUT_ROOT / "reference_inputs_nchw_float32.npz",
    **reference_inputs,
)
(OUTPUT_ROOT / "reference_outputs.json").write_text(
    json.dumps(reference_outputs, ensure_ascii=False, indent=2),
    encoding="utf-8",
)

onnx_sha256 = file_sha256(FINAL_ONNX)
onnx_metadata = {
    property_item.key: property_item.value
    for property_item in onnx_model.metadata_props
}

contract = {
    "model": {
        "file": FINAL_ONNX.name,
        "format": "ONNX FP32",
        "sha256": onnx_sha256,
        "source_best_pt_sha256": weights_sha256,
        "manifest_sha256": manifest_sha256,
        "opsets": actual_opsets,
        "onnx_version": onnx.__version__,
        "onnxruntime_python_version": ort.__version__,
        "onnxruntime_android_version": ONNX_RUNTIME_VERSION,
        "ultralytics_version": ultralytics.__version__,
    },
    "input": {
        "name": input_meta.name,
        "shape": input_meta.shape,
        "dtype": input_meta.type,
        "layout": "NCHW",
        "color": "RGB",
        "resize": "bilinear, preserve aspect ratio, shortest edge = 224",
        "crop": "center crop 224x224",
        "value_range": "float32 [0, 1]",
        "mean": [0.0, 0.0, 0.0],
        "std": [1.0, 1.0, 1.0],
        "ultralytics_transforms": transform_repr,
        "ultralytics_host_transforms": host_transform_repr,
        "ultralytics_device_transform": device_transform_repr,
    },
    "output": {
        "name": output_meta.name,
        "shape": output_meta.shape,
        "dtype": output_meta.type,
        "semantics": "probabilities",
        "softmax_in_graph": True,
        "softmax_nodes": softmax_nodes,
        "apply_softmax_on_android": False,
    },
    "decision": {
        "confidence_threshold": CONFIDENCE_THRESHOLD,
        "below_threshold": "return uncertain; do not start disease RAG",
        "healthy": "return healthy; do not start disease RAG",
    },
    "classes": CLASS_CONTRACT,
    "verification": {
        "reference_count": len(reference_outputs),
        "maximum_absolute_difference": maximum_absolute_difference,
        "allowed_maximum_absolute_difference": MAX_ABSOLUTE_DIFFERENCE,
        "all_top1_equal": True,
        "probabilities_sum_to_one": True,
        "reference_images_directory": REFERENCE_IMAGES_ROOT.name,
        "reference_inputs": "reference_inputs_nchw_float32.npz",
        "reference_outputs": "reference_outputs.json",
    },
    "onnx_metadata": onnx_metadata,
}
CONTRACT_PATH.write_text(
    json.dumps(contract, ensure_ascii=False, indent=2),
    encoding="utf-8",
)


print("\nONNX export завершён.")
print(f"Модель: {FINAL_ONNX}")
print(f"ONNX SHA-256: {onnx_sha256}")
print(f"Контракт: {CONTRACT_PATH}")
print(f"Вход: {input_meta.name} {input_meta.shape} {input_meta.type}")
print(f"Выход: {output_meta.name} {output_meta.shape} {output_meta.type}")
print("Выход уже содержит probabilities; повторный Softmax не нужен.")
print(f"Reference-примеров: {len(reference_outputs)}")
print(f"PyTorch/ONNX max abs diff: {maximum_absolute_difference}")
