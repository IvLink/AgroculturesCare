"""
Общий источник пар «запрос + документ» для калибровки и для оценки.

Вынесено отдельно ради одного правила, которое статическая квантизация не прощает: калибровать и
оценивать надо на данных ОДНОГО распределения, но на РАЗНЫХ примерах. Первое нарушение делает
замер бессмысленным, второе превращает его в самообман.

История: сначала static калибровалась на парах по 512 токенов (реальные вопросы против реальных
чанков справочника), а оценивалась на reranker_tokenizer_reference.json — пяти парах длиной 8-54
токена, собранных вообще для сверки токенизатора. Для динамической квантизации это было неважно,
она калибровку не использует. Для статической — решающе: диапазоны активаций сняты с одних входов,
а применяются к совсем другим.
"""

from __future__ import annotations

from pathlib import Path

import numpy as np
from pypdf import PdfReader
from tokenizers import Tokenizer

PROJECT_ROOT = Path(__file__).resolve().parent.parent
TOKENIZER = PROJECT_ROOT / "rag" / "domain" / "src" / "androidMain" / "assets" / "tokenizer.json"
DOCUMENT = PROJECT_ROOT / "shared" / "src" / "androidDeviceTest" / "assets" / "bolezni-tomat.pdf"

# Те же параметры нарезки, что у приложения (TextChunker.kt).
CHUNK_SIZE = 2500
OVERLAP = 300
# Предел пары у реранкера (RERANK_MAX_TOKENS в BgeReranker.kt).
MAX_TOKENS = 512

# Вопросы для КАЛИБРОВКИ — из eval-набора (docs/eval-questions.md).
CALIBRATION_QUESTIONS = [
    "Какие основные симптомы и меры борьбы с фитофторозом томата?",
    "Что такое склероциальное увядание и как с ним бороться?",
    "Что такое антракноз и как с ним бороться?",
    "Как избавиться от фитофтороза и сколько это будет стоить?",
    "У томата крапчатость листьев, чем лечить, что по стоимости?",
    "Почему у томата черная ножка, как и чем устранить, какие затраты?",
]

# Вопросы для ОЦЕНКИ — того же рода, но НЕ участвовавшие в калибровке. Иначе замер покажет, как
# хорошо модель подогналась под собственную калибровку, а не как она работает.
EVALUATION_QUESTIONS = [
    "Какие препараты для борьбы с фитофторозом сейчас доступны?",
    "норма расхода препарата на 1 га",
    "чем обработать томат от бактериальной пятнистости",
    "как выглядит вершинная гниль плодов",
]


def _chunks(text: str) -> list[str]:
    result = []
    start = 0
    while start < len(text):
        result.append(text[start : start + CHUNK_SIZE])
        start += CHUNK_SIZE - OVERLAP
    return result


def document_chunks() -> list[str]:
    reader = PdfReader(str(DOCUMENT))
    text = "\n".join((page.extract_text() or "") for page in reader.pages)
    # Первые чанки — титул и оглавление, на них модель в проде не работает.
    return _chunks(text)[2:]


def tokenizer() -> Tokenizer:
    result = Tokenizer.from_file(str(TOKENIZER))
    result.enable_truncation(max_length=MAX_TOKENS)
    return result


def encode(pairs: list[tuple[str, str]]) -> list[dict[str, np.ndarray]]:
    encoder = tokenizer()
    encoded = []
    for query, document in pairs:
        ids = encoder.encode(query, document).ids
        encoded.append(
            {
                "input_ids": np.array([ids], dtype=np.int64),
                "attention_mask": np.ones((1, len(ids)), dtype=np.int64),
            }
        )
    return encoded


def build_pairs(questions: list[str], chunks: list[str], chunks_per_question: int) -> list[tuple[str, str]]:
    """
    Берём чанки равномерно по всему документу: так в набор попадают и релевантные фрагменты, и
    посторонние. Реранкер в бою видит именно такую смесь — кандидатов от поиска, среди которых
    правильных единицы.
    """
    step = max(1, len(chunks) // chunks_per_question)
    selected = chunks[::step][:chunks_per_question]
    return [(question, chunk) for question in questions for chunk in selected]


def calibration_pairs(chunks_per_question: int = 16) -> list[tuple[str, str]]:
    return build_pairs(CALIBRATION_QUESTIONS, document_chunks(), chunks_per_question)


def evaluation_pairs(chunks_per_question: int = 6) -> list[tuple[str, str]]:
    """
    Другие вопросы И другие чанки: сдвигаем выборку на половину шага, чтобы не пересекаться с
    калибровочной.
    """
    chunks = document_chunks()
    step = max(1, len(chunks) // 16)
    return build_pairs(EVALUATION_QUESTIONS, chunks[step // 2 :], chunks_per_question)
