"""
Где именно расходятся две int8-сборки: сверка тензоров по именам.

inspect_builds.py показал, что графы идентичны по структуре, а по весам расходятся на 1.1 МиБ,
причём почти вся разница во float32-тензорах при одинаковом их количестве. Значит различаются не
файлы, а формы тензоров — и это уже про настройки квантизации, а не про упаковку.

Запуск:
    quantization\\.venv\\Scripts\\python.exe quantization\\diff_builds.py
"""

from __future__ import annotations

from pathlib import Path

import onnx
from onnx import numpy_helper

PROJECT_ROOT = Path(__file__).resolve().parent.parent
THEIRS = PROJECT_ROOT / "model" / "reranker" / "model_int8.onnx"
OURS = PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_dynamic_int8_perchannel_reduced.onnx"


def tensors(path: Path) -> dict[str, tuple[str, tuple[int, ...], int]]:
    model = onnx.load(str(path))
    result = {}
    for initializer in model.graph.initializer:
        array = numpy_helper.to_array(initializer)
        result[initializer.name] = (str(array.dtype), array.shape, array.nbytes)
    return result


def main() -> None:
    theirs = tensors(THEIRS)
    ours = tensors(OURS)

    only_theirs = sorted(set(theirs) - set(ours))
    only_ours = sorted(set(ours) - set(theirs))
    print(f"тензоров: у авторов {len(theirs)}, у нас {len(ours)}")
    print(f"только у авторов: {len(only_theirs)}, только у нас: {len(only_ours)}")
    for name in only_theirs[:5]:
        print(f"    авторы: {name} {theirs[name]}")
    for name in only_ours[:5]:
        print(f"    мы:     {name} {ours[name]}")

    differing = [
        (name, theirs[name], ours[name])
        for name in sorted(set(theirs) & set(ours))
        if theirs[name] != ours[name]
    ]
    print(f"\nсовпадают по имени, но различаются: {len(differing)}")

    delta = sum(t[2] - o[2] for _, t, o in differing)
    print(f"суммарная разница по этим тензорам: {delta / 1024**2:+.2f} МиБ (плюс = у авторов больше)")

    print("\nпервые десять расхождений:")
    for name, their, our in differing[:10]:
        print(f"  {name}")
        print(f"      авторы: {their[0]:<8} форма {their[1]}  {their[2]} Б")
        print(f"      мы:     {our[0]:<8} форма {our[1]}  {our[2]} Б")

    scales = [d for d in differing if "scale" in d[0].lower()]
    zero_points = [d for d in differing if "zero_point" in d[0].lower()]
    print(f"\nиз них по именам: scale — {len(scales)}, zero_point — {len(zero_points)}")
    if scales:
        name, their, our = scales[0]
        print(f"пример scale: {name}\n      авторы форма {their[1]}, мы форма {our[1]}")

    compare_values()


def compare_values() -> None:
    """
    Совпадение форм — это ещё не совпадение чисел. Проверяем сами значения: если рецепт тот же,
    но выходы моделей расходятся, значит различаются веса, а не структура графа.
    """
    import numpy as np

    theirs = {t.name: t for t in onnx.load(str(THEIRS)).graph.initializer}
    ours = {t.name: t for t in onnx.load(str(OURS)).graph.initializer}

    identical = 0
    differing: list[tuple[str, float]] = []
    for name in theirs.keys() & ours.keys():
        a = numpy_helper.to_array(theirs[name])
        b = numpy_helper.to_array(ours[name])
        if a.shape != b.shape or a.dtype != b.dtype:
            continue
        if np.array_equal(a, b):
            identical += 1
        else:
            gap = float(np.max(np.abs(a.astype("float64") - b.astype("float64"))))
            differing.append((name, gap))

    print(f"\nсравнение ЗНАЧЕНИЙ: совпало {identical} тензоров, различается {len(differing)}")
    for name, gap in sorted(differing, key=lambda item: -item[1])[:5]:
        print(f"    {name}: максимальное расхождение {gap:g}")


if __name__ == "__main__":
    main()
