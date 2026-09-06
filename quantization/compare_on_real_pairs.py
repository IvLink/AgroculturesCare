"""
Сравнение сборок на ПРОДАКШЕН-ПОДОБНЫХ парах, отложенных от калибровки.

compare_reranker.py меряет на пяти парах из reranker_tokenizer_reference.json — они короткие
(8-54 токена) и собирались для сверки токенизатора. Для динамической квантизации это годится: она
калибровку не использует, и распределение входов ей безразлично. Для статической — нет: диапазоны
активаций снимаются с одних входов, а применяются к другим, и замер на чужом распределении
показывает не качество квантизации, а величину этого несовпадения.

Здесь пары строятся так же, как калибровочные (реальные вопросы против реальных чанков
справочника), но из ДРУГИХ вопросов и ДРУГИХ чанков — см. pairs.py.

Мера — не абсолютное отклонение логита, а согласие с fp32 в решениях: реранкер нужен, чтобы
упорядочивать кандидатов и отсекать по порогу, и важно именно это.

Запуск:
    quantization\\.venv\\Scripts\\python.exe quantization\\compare_on_real_pairs.py
"""

from __future__ import annotations

import math
import time
from pathlib import Path

import onnxruntime as ort

import pairs as pairs_module

PROJECT_ROOT = Path(__file__).resolve().parent.parent
THRESHOLD = 0.3026  # RELEVANCE_THRESHOLD из RerankModels.kt

BUILDS = {
    "fp32 (эталон)": PROJECT_ROOT / "model" / "reranker" / "fp32" / "model.onnx",
    "int8 авторов": PROJECT_ROOT / "model" / "reranker" / "model_int8.onnx",
    "dynamic per-tensor": PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_dynamic_int8.onnx",
    "dynamic per-channel": PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_dynamic_int8_perchannel.onnx",
    "static int8": PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_static_int8.onnx",
}


def sigmoid(x: float) -> float:
    return 1.0 / (1.0 + math.exp(-x))


def score(path: Path, inputs: list) -> tuple[list[float], float]:
    session = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
    session.run(None, inputs[0])  # прогрев

    started = time.perf_counter()
    logits = [float(session.run(None, item)[0][0][0]) for item in inputs]
    return logits, time.perf_counter() - started


def main() -> None:
    evaluation = pairs_module.evaluation_pairs()
    inputs = pairs_module.encode(evaluation)
    lengths = [item["input_ids"].shape[1] for item in inputs]
    print(f"пар для оценки: {len(inputs)}, токенов: от {min(lengths)} до {max(lengths)}")
    print("(другие вопросы и другие чанки, чем в калибровке)\n")

    results: dict[str, list[float]] = {}
    for name, path in BUILDS.items():
        if not path.exists():
            print(f"{name}: нет файла, пропущено")
            continue
        logits, elapsed = score(path, inputs)
        results[name] = logits
        print(f"{name:<20} {elapsed * 1000:7.0f} мс на {len(inputs)} пар")

    reference = results["fp32 (эталон)"]
    reference_decisions = [sigmoid(v) >= THRESHOLD for v in reference]
    relevant = sum(reference_decisions)
    print(f"\nfp32 считает релевантными {relevant} из {len(reference)} пар\n")

    print(f"{'сборка':<20} {'ср. |Δ логита|':>16} {'совпало решений':>18} {'корреляция рангов':>20}")
    print("-" * 78)
    for name, logits in results.items():
        deltas = [abs(a - b) for a, b in zip(logits, reference)]
        agree = sum(
            1 for a, b in zip(logits, reference_decisions) if (sigmoid(a) >= THRESHOLD) == b
        )
        print(
            f"{name:<20} {sum(deltas) / len(deltas):>16.4f} "
            f"{f'{agree}/{len(logits)}':>18} {spearman(logits, reference):>20.4f}"
        )


def spearman(a: list[float], b: list[float]) -> float:
    """
    Корреляция Спирмена — согласие по ПОРЯДКУ, а не по значениям. Для реранкера это и есть
    содержательная мера: он не выдаёт оценку пользователю, он расставляет кандидатов по местам.
    """
    def ranks(values: list[float]) -> list[float]:
        order = sorted(range(len(values)), key=lambda i: values[i])
        result = [0.0] * len(values)
        for rank, index in enumerate(order):
            result[index] = float(rank)
        return result

    ra, rb = ranks(a), ranks(b)
    n = len(a)
    mean_a, mean_b = sum(ra) / n, sum(rb) / n
    cov = sum((x - mean_a) * (y - mean_b) for x, y in zip(ra, rb))
    var_a = sum((x - mean_a) ** 2 for x in ra) ** 0.5
    var_b = sum((y - mean_b) ** 2 for y in rb) ** 0.5
    return cov / (var_a * var_b) if var_a and var_b else 0.0


if __name__ == "__main__":
    main()
