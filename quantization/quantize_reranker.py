"""
Динамическая int8-квантизация bge-reranker-v2-m3 средствами ONNX Runtime.

Учебная задача, а не оптимизация продукта: авторы модели уже публикуют готовые int8-сборки
(`model_int8.onnx`, `model_quantized.onnx`), и в приложение реранкер сейчас вообще не идёт
(RERANK_MODE=OFF). Смысл — пройти путь руками и получить, с чем сравнивать эталон авторов.

Динамическая квантизация: веса переводятся в int8 заранее, активации квантуются на лету во время
инференса. Калибровочные данные не нужны, forward-pass не выполняется — это чистое преобразование
графа. Отсюда и требования: ни GPU, ни калибровочного набора, только RAM под модель.

Вход  — fp32-сборка в двух файлах: model.onnx (граф, 657 КБ) и model.onnx_data (веса, 2.27 ГБ).
        Имя файла данных записано ВНУТРЬ model.onnx, переименовывать нельзя.
Выход — model_dynamic_int8.onnx (+ внешние данные, если понадобятся).

Запуск:
    quantization\\.venv\\Scripts\\python.exe quantization\\quantize_reranker.py
"""

from __future__ import annotations

import time
from pathlib import Path

from onnxruntime.quantization import QuantType, quantize_dynamic

PROJECT_ROOT = Path(__file__).resolve().parent.parent
SOURCE = PROJECT_ROOT / "model" / "reranker" / "fp32" / "model.onnx"
TARGET = PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_dynamic_int8.onnx"


def directory_size(path: Path, stem: str) -> int:
    """Модель может лежать в нескольких файлах — считаем сам граф плюс его внешние данные."""
    return sum(f.stat().st_size for f in path.parent.glob(f"{stem}*") if f.is_file())


def main() -> None:
    if not SOURCE.exists():
        raise SystemExit(f"Нет исходной модели: {SOURCE}\nСкачать: см. docs/ml-concepts.md")

    before = directory_size(SOURCE, SOURCE.stem)
    print(f"вход:  {SOURCE.name} + внешние данные, {before / 1024**3:.2f} ГБ")

    started = time.monotonic()
    quantize_dynamic(
        model_input=SOURCE,
        model_output=TARGET,
        weight_type=QuantType.QInt8,
        # Веса вынесены в отдельный файл и не влезают в 2 ГБ лимита protobuf — без этого флага
        # квантизация упрётся в него при сохранении.
        use_external_data_format=True,
    )
    elapsed = time.monotonic() - started

    after = directory_size(TARGET, TARGET.stem)
    print(f"выход: {TARGET.name} + внешние данные, {after / 1024**3:.2f} ГБ")
    print(f"сжатие: {before / after:.2f}x, время: {elapsed:.0f} с")


if __name__ == "__main__":
    main()
