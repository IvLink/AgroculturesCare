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
TARGETS = {
    # (per_channel, reduce_range) -> файл
    #
    # per_channel: одна шкала на весь тензор против шкалы на каждый выходной канал.
    # reduce_range: квантовать в 7 бит вместо 8 (диапазон -64..63). Обход давней проблемы
    #   переполнения на некоторых Intel-процессорах; на ARM не нужен.
    #
    # Третий вариант подобран не наугад: сверка значений с авторской сборкой показала
    # максимальное расхождение ровно 63 — подпись 7-битного диапазона (см. diff_builds.py).
    (False, False): PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_dynamic_int8.onnx",
    (True, False): PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_dynamic_int8_perchannel.onnx",
    (True, True): PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_dynamic_int8_perchannel_reduced.onnx",
}


def model_size(path: Path) -> int:
    """
    Граф плюс его внешние данные.

    Считаем по ПОЛНОМУ имени файла как префиксу, а не по stem: рядом лежат `model.onnx`,
    `model.onnx_data` и квантованные `model_dynamic_int8.onnx*`, и glob по `model*` захватил бы
    их все скопом. Поймано на этом же скрипте после того, как в папке появился второй результат.
    """
    return sum(f.stat().st_size for f in path.parent.glob(f"{path.name}*") if f.is_file())


def main() -> None:
    if not SOURCE.exists():
        raise SystemExit(f"Нет исходной модели: {SOURCE}\nСкачать: см. docs/ml-concepts.md")

    before = model_size(SOURCE)
    print(f"вход:  {SOURCE.name} + внешние данные, {before / 1024**3:.2f} ГБ\n")

    for (per_channel, reduce_range), target in TARGETS.items():
        # Старый результат надо СНОСИТЬ, а не перезаписывать: при сохранении с внешними данными
        # ONNX ДОПИСЫВАЕТ в существующий файл. Поймано вживую — повторный прогон сделал
        # model_dynamic_int8.onnx.data ровно вдвое больше (1137 МиБ вместо 543), приклеив вторую
        # копию весов. Размер тогда врёт, а вслед за ним и все выводы о сжатии.
        for stale in target.parent.glob(f"{target.name}*"):
            stale.unlink()

        started = time.monotonic()
        quantize_dynamic(
            model_input=SOURCE,
            model_output=target,
            weight_type=QuantType.QInt8,
            per_channel=per_channel,
            reduce_range=reduce_range,
            # Веса вынесены в отдельный файл и не влезают в 2 ГБ лимита protobuf — без этого
            # флага квантизация упрётся в него при сохранении.
            use_external_data_format=True,
        )
        elapsed = time.monotonic() - started

        after = model_size(target)
        print(
            f"per_channel={str(per_channel):<5} reduce_range={str(reduce_range):<5} -> "
            f"{target.name}: "
            f"{after / 1024**2:.1f} МиБ, сжатие {before / after:.2f}x, {elapsed:.0f} с"
        )


if __name__ == "__main__":
    main()
