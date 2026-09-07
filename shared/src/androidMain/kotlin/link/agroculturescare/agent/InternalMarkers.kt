package link.agroculturescare.agent

/** Служебные маркеры контекста: `[page=67]`, `[section=Меры борьбы]`, `[title=Крапчатость]`. */
private val MARKER_REGEX = Regex("""\[(?:page|section|title|chunkId)=[^\]]*]\s*""")

/**
 * Убирает из готового ответа наши собственные маркеры контекста.
 *
 * Они существуют, чтобы модель различала записи справочника (см. ContextBuilder и
 * docs/rag-cross-contamination.md), и адресованы ей, а не пользователю. 2B-модель, впрочем,
 * регулярно пересказывает результат поиска дословно — вместе с шапками, — и тогда человек видит
 * `[title=Крапчатость листьев томата]` посреди ответа. Замерено на eval-вопросе [5].
 *
 * Чистим только сами маркеры: текст вокруг них — это содержание, и трогать его нельзя.
 */
fun stripInternalMarkers(answer: String): String =
    MARKER_REGEX.replace(answer, "").replace(Regex("""\n{3,}"""), "\n\n").trim()
