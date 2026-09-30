"""
Статическая int8-квантизация bge-reranker-v2-m3 — вторая половина учебной задачи.

Чем отличается от динамической. Динамическая переводит в int8 только ВЕСА, а диапазон активаций
вычисляется в рантайме на каждом прогоне. Статическая квантует и активации тоже — но для этого надо
заранее знать, в каких пределах они гуляют. Узнать это можно только одним способом: прогнать через
модель представительные входы и собрать статистику. Отсюда всё, чего нет у динамической:

  - калибровочный набор,
  - forward-pass по нему (то есть настоящий инференс, а не преобразование графа),
  - и предварительная обработка модели (shape inference), без которой квантизатор ругается.

Калибровочные данные тут не абстрактные: реальные вопросы eval-набора против реальных чанков
`bolezni-tomat.pdf`, порезанных так же, как их режет приложение (2500 символов, перекрытие 300 —
см. TextChunker.kt). Токенизация той же tokenizer.json, что стоит в assets; совпадение с эталоном
репозитория проверено отдельно (5 из 5 пар в reranker_tokenizer_reference.json).

Запуск:
    quantization\\.venv\\Scripts\\python.exe quantization\\quantize_reranker_static.py
"""

from __future__ import annotations

import time
from contextlib import chdir
from pathlib import Path

import numpy as np
import onnx
from onnxruntime.quantization import CalibrationDataReader, QuantFormat, QuantType, quantize_static
import onnx.shape_inference
from pypdf import PdfReader
from tokenizers import Tokenizer

PROJECT_ROOT = Path(__file__).resolve().parent.parent
SOURCE = PROJECT_ROOT / "model" / "reranker" / "fp32" / "model.onnx"
PREPROCESSED = PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_preprocessed.onnx"
TARGET = PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_static_int8.onnx"

TOKENIZER = PROJECT_ROOT / "rag" / "domain" / "src" / "androidMain" / "assets" / "tokenizer.json"
DOCUMENT = PROJECT_ROOT / "shared" / "src" / "androidDeviceTest" / "assets" / "bolezni-tomat.pdf"

# Те же параметры нарезки, что у приложения (TextChunker.kt) — калибровка должна видеть ровно то,
# что модель увидит в проде.
CHUNK_SIZE = 2500
OVERLAP = 300
# Предел пары «запрос + документ» у реранкера (RERANK_MAX_TOKENS в BgeReranker.kt).
MAX_TOKENS = 512

# Вопросы eval-набора (см. AgentEvalTest и docs/eval-questions.md).
QUESTIONS = [
    "Какие основные симптомы и меры борьбы с фитофторозом томата?",
    "Что такое склероциальное увядание и как с ним бороться?",
    "Что такое антракноз и как с ним бороться?",
    "Как избавиться от фитофтороза и сколько это будет стоить?",
    "У томата крапчатость листьев, чем лечить, что по стоимости?",
    "Почему у томата черная ножка, как и чем устранить, какие затраты?",
    "Какие препараты для борьбы с фитофторозом сейчас доступны?",
    "норма расхода препарата на 1 га",
]

# Сколько чанков документа взять. Калибровке нужна представительность, а не объём: каждый чанк —
# это forward-pass через fp32-модель на 2.27 ГБ.
CHUNKS_TO_USE = 16


def chunks_of(text: str) -> list[str]:
    result = []
    start = 0
    while start < len(text):
        result.append(text[start : start + CHUNK_SIZE])
        start += CHUNK_SIZE - OVERLAP
    return result


def calibration_pairs() -> list[tuple[str, str]]:
    reader = PdfReader(str(DOCUMENT))
    text = "\n".join((page.extract_text() or "") for page in reader.pages)
    all_chunks = chunks_of(text)

    # Берём чанки равномерно по всему документу, а не первые подряд: начало PDF — это титул и
    # оглавление, на них модель в проде не работает.
    step = max(1, len(all_chunks) // CHUNKS_TO_USE)
    chunks = all_chunks[::step][:CHUNKS_TO_USE]

    return [(question, chunk) for question in QUESTIONS for chunk in chunks]


class PairsCalibrationReader(CalibrationDataReader):
    """
    Отдаёт квантизатору входы по одному. Именно на них он и соберёт диапазоны активаций.

    Никакой разметки «правильно/неправильно» тут не нужно: калибровке важно не качество ответа, а
    то, какие значения реально протекают через слои.
    """

    def __init__(self, pairs: list[tuple[str, str]]) -> None:
        tokenizer = Tokenizer.from_file(str(TOKENIZER))
        tokenizer.enable_truncation(max_length=MAX_TOKENS)

        self._inputs = []
        for query, document in pairs:
            ids = tokenizer.encode(query, document).ids
            self._inputs.append(
                {
                    "input_ids": np.array([ids], dtype=np.int64),
                    "attention_mask": np.ones((1, len(ids)), dtype=np.int64),
                }
            )
        self._iterator = iter(self._inputs)

    def __len__(self) -> int:
        return len(self._inputs)

    def get_next(self):
        return next(self._iterator, None)


def model_size(path: Path) -> int:
    return sum(f.stat().st_size for f in path.parent.glob(f"{path.name}*") if f.is_file())


def main() -> None:
    pairs = calibration_pairs()
    reader = PairsCalibrationReader(pairs)
    lengths = [item["input_ids"].shape[1] for item in reader._inputs]
    print(f"калибровочных пар: {len(pairs)}, токенов: от {min(lengths)} до {max(lengths)}")

    # Предобработка: вывод форм тензоров и упрощение графа. Для динамической квантизации это лишь
    # рекомендация (то самое WARNING про pre-processing), для статической — необходимость:
    # калибратору нужно знать формы, чтобы понимать, что он вообще собирает.
    if not PREPROCESSED.exists():
        started = time.monotonic()
        # Штатный quant_pre_process на этой модели не проходит ДВАЖДЫ, и обе причины поучительны.
        #
        # 1. Символьный вывод форм (нужен sympy) падает на
        #    «unsupported broadcast between Min(8194, sequence_length) sequence_length» ->
        #    «Incomplete symbolic shape inference». Так ведут себя XLM-R-подобные модели, где
        #    длина позиционных эмбеддингов ограничивается через Min.
        # 2. С skip_symbolic_shape=True он доходит до сохранения и падает на
        #    «Failed to serialize proto»: внутри вызывается onnx.save БЕЗ внешних данных, а модель
        #    на 2.27 ГБ в 2 ГБ лимита protobuf не влезает.
        #
        # Поэтому выводим формы файловым API: infer_shapes_path работает с путями, а не с объектом
        # в памяти, и большие модели с внешними данными ему по зубам.
        #
        # chdir — не украшательство. Сохраняя модель с внешними данными, ONNX кладёт их файл
        # относительно ТЕКУЩЕЙ РАБОЧЕЙ ДИРЕКТОРИИ и под сгенерированным именем вида
        # `de3417da-aa33-11f1-8695-7085c2c065af.data`. Запуск из корня репозитория оставил там
        # 2.27 ГБ мусора, который потом уехал в коммит и был отвергнут GitHub'ом (лимит 100 МБ).
        # Работаем из папки с моделями, чтобы всё побочное падало туда же, где и остальное.
        with chdir(SOURCE.parent):
            onnx.shape_inference.infer_shapes_path(SOURCE.name, PREPROCESSED.name)
        print(f"вывод форм: {time.monotonic() - started:.0f} с, {model_size(PREPROCESSED) / 1024**3:.2f} ГБ")
    else:
        print("вывод форм: пропущен, файл уже есть")

    for stale in TARGET.parent.glob(f"{TARGET.name}*"):
        stale.unlink()

    started = time.monotonic()
    quantize_static(
        model_input=PREPROCESSED,
        model_output=TARGET,
        calibration_data_reader=reader,
        quant_format=QuantFormat.QDQ,
        per_channel=True,
        # reduce_range — обход проблемы переполнения на СТАРЫХ Intel, и он про веса. В статической
        # схеме он только отнимает бит точности, поэтому здесь выключен.
        reduce_range=False,
        # QUInt8 для активаций, QInt8 для весов — единственная пара, которую CPU-провайдер ONNX
        # Runtime сворачивает в целочисленные операции.
        #
        # Первая попытка была с QInt8 на активациях, и вышла показательно плохо: модель стала в 13
        # раз МЕДЛЕННЕЕ (2897 мс против 220), то есть операции не сворачивались вовсе и гоняли
        # quantize/dequantize вокруг float. Заодно и качество развалилось: отклонение от fp32 4.26
        # в среднем против 0.24 у динамической, и одно решение из пяти перевернулось —
        # «меры борьбы с фитофторозом» упало с 0.997 до 0.236, то есть самый релевантный документ
        # набора отбраковался. Замедление тут было первой уликой: правильная квантизация не может
        # быть медленнее исходной.
        activation_type=QuantType.QUInt8,
        weight_type=QuantType.QInt8,
        use_external_data_format=True,
    )
    elapsed = time.monotonic() - started

    print(f"static int8: {model_size(TARGET) / 1024**2:.1f} МиБ, {elapsed:.0f} с")


if __name__ == "__main__":
    main()
