"""
Сравнение двух int8-сборок по СОДЕРЖИМОМУ, а не по размеру файлов.

Зачем: авторская сборка лежит одним файлом, наша — графом плюс внешние данные. У внешних данных
нет protobuf-обвязки на каждый тензор, у одиночного файла есть, поэтому разница в размере файлов
может быть целиком артефактом упаковки и ничего не говорить о самой квантизации.

Считаем то, что от упаковки не зависит: сколько тензоров, сколько в них байт по типам, из каких
операторов состоит граф.

Запуск:
    quantization\\.venv\\Scripts\\python.exe quantization\\inspect_builds.py
"""

from __future__ import annotations

from collections import Counter
from pathlib import Path

import onnx
from onnx import numpy_helper

PROJECT_ROOT = Path(__file__).resolve().parent.parent

BUILDS = {
    "int8 авторов": PROJECT_ROOT / "model" / "reranker" / "model_int8.onnx",
    "int8 наша": PROJECT_ROOT / "model" / "reranker" / "fp32" / "model_dynamic_int8.onnx",
}

INTERESTING_OPS = ("MatMul", "MatMulInteger", "DynamicQuantizeLinear", "Gather", "Add", "Cast")


def describe(name: str, path: Path) -> None:
    model = onnx.load(str(path))
    graph = model.graph

    by_type: Counter[str] = Counter()
    bytes_by_type: Counter[str] = Counter()
    for initializer in graph.initializer:
        array = numpy_helper.to_array(initializer)
        by_type[str(array.dtype)] += 1
        bytes_by_type[str(array.dtype)] += array.nbytes

    ops = Counter(node.op_type for node in graph.node)
    total_bytes = sum(bytes_by_type.values())

    print(f"\n=== {name} ===")
    print(f"файлов на диске: {len(list(path.parent.glob(path.stem + '*')))}")
    print(f"узлов в графе: {len(graph.node)}, тензоров-весов: {len(graph.initializer)}")
    print(f"суммарно весов: {total_bytes / 1024**2:.1f} МиБ")
    for dtype, count in sorted(by_type.items(), key=lambda kv: -bytes_by_type[kv[0]]):
        print(f"    {dtype:<10} {count:>5} тензоров   {bytes_by_type[dtype] / 1024**2:>8.1f} МиБ")
    print("операторы: " + ", ".join(f"{op}={ops.get(op, 0)}" for op in INTERESTING_OPS))
    print(f"всего типов операторов: {len(ops)}")


def main() -> None:
    for name, path in BUILDS.items():
        if path.exists():
            describe(name, path)
        else:
            print(f"{name}: нет файла {path}")


if __name__ == "__main__":
    main()
