"""
Сравнение трёх сборок bge-reranker-v2-m3: fp32, int8 от авторов и наша динамическая int8.

Сравнивать надо на ОДИНАКОВЫХ входах, иначе разница между сборками смешается с разницей в
токенизации. Поэтому берём готовые id токенов из reranker_tokenizer_reference.json — того самого
файла, которым host-тест проверяет наш Kotlin-токенизатор. Токенизатор в Python не нужен вовсе, и
это же гарантирует, что мы меряем именно квантизацию.

fp32 здесь — эталон истины: отклонение от него и есть цена квантизации.

Запуск:
    quantization\\.venv\\Scripts\\python.exe quantization\\compare_reranker.py
"""

from __future__ import annotations

import json
import math
import time
from pathlib import Path

import numpy as np
import onnxruntime as ort

PROJECT_ROOT = Path(__file__).resolve().parent.parent
PAIRS_FILE = (
    PROJECT_ROOT / "shared" / "src" / "androidHostTest" / "resources" / "reranker_tokenizer_reference.json"
)

BUILDS = {
    "fp32 (эталон)": PROJECT_ROOT / "model" / "reranker" / "fp32" / "model.onnx",
    "int8 авторов": PROJECT_ROOT / "model" / "reranker" / "model_int8.onnx",
    "наша per-tensor": PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_dynamic_int8.onnx",
    "наша per-channel": PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_dynamic_int8_perchannel.onnx",
    # per_channel=True + reduce_range=True — рецепт авторов, воспроизведён побайтово.
    "static int8": PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_static_int8.onnx",
    "наша = авторская": PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_dynamic_int8_perchannel_reduced.onnx",
}

# Сколько раз прогнать каждую пару для замера времени. Один прогон меряет в основном шум.
REPEATS = 5


def sigmoid(x: float) -> float:
    return 1.0 / (1.0 + math.exp(-x))


def build_size(path: Path) -> int:
    """
    Граф плюс внешние данные, если веса вынесены в отдельный файл.

    По ПОЛНОМУ имени как префиксу, а не по stem: в одной папке лежат `model.onnx`,
    `model.onnx_data` и несколько квантованных сборок, и glob по `model*` посчитал бы их все.
    """
    return sum(f.stat().st_size for f in path.parent.glob(f"{path.name}*") if f.is_file())


def score_all(session: ort.InferenceSession, pairs: list[dict]) -> tuple[list[float], float]:
    logits: list[float] = []
    elapsed = 0.0

    for pair in pairs:
        ids = np.array([pair["ids"]], dtype=np.int64)
        mask = np.ones_like(ids)
        inputs = {"input_ids": ids, "attention_mask": mask}

        session.run(None, inputs)  # прогрев, результат выбрасываем
        started = time.perf_counter()
        for _ in range(REPEATS):
            output = session.run(None, inputs)
        elapsed += (time.perf_counter() - started) / REPEATS

        logits.append(float(output[0][0][0]))

    return logits, elapsed


def main() -> None:
    pairs = json.loads(PAIRS_FILE.read_text(encoding="utf-8"))
    print(f"пар: {len(pairs)}, токенов в паре: {[len(p['ids']) for p in pairs]}\n")

    results: dict[str, list[float]] = {}
    for name, path in BUILDS.items():
        if not path.exists():
            print(f"{name}: пропущено, нет файла {path}")
            continue

        session = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
        logits, elapsed = score_all(session, pairs)
        results[name] = logits
        print(f"{name:<20} {build_size(path) / 1024**2:8.1f} МиБ   {elapsed * 1000:7.1f} мс на все пары")

    reference = results.get("fp32 (эталон)")
    print()
    header = f"{'#':<3} {'вопрос':<28}" + "".join(f"{name:>22}" for name in results)
    print(header)
    print("-" * len(header))

    for index, pair in enumerate(pairs):
        row = f"{index:<3} {pair['query'][:26]:<28}"
        for name, logits in results.items():
            value = logits[index]
            row += f"{value:>10.4f} / {sigmoid(value):.3f}".rjust(22)
        print(row)

    if reference is None:
        return

    print("\nотклонение от fp32 (логит):")
    for name, logits in results.items():
        if name == "fp32 (эталон)":
            continue
        deltas = [abs(a - b) for a, b in zip(logits, reference)]
        flips = sum(
            1 for a, b in zip(logits, reference) if (sigmoid(a) >= 0.3026) != (sigmoid(b) >= 0.3026)
        )
        print(
            f"  {name:<20} максимум {max(deltas):.4f}, среднее {sum(deltas) / len(deltas):.4f}, "
            f"смен решения по порогу 0.3026: {flips} из {len(deltas)}"
        )


if __name__ == "__main__":
    main()
