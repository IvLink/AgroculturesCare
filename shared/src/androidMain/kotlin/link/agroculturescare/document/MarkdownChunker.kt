package link.agroculturescare.document

import link.agroculturescare.document.model.DocumentChunk

/**
 * Разбирает справочник в Markdown: глава `#`, запись `##`, раздел записи `###`.
 *
 * Зачем он вместо [splitIntoChunks]. В PDF структуры нет — есть буквы с координатами, и всё, что
 * похоже на заголовок, приходится УГАДЫВАТЬ: словарь разделов выводить по частоте, название записи
 * ловить эвристикой «после законченного предложения и не продолжается следующей строкой», подписи
 * к фотографиям возвращать их записи задним числом. Шесть эвристик, и каждая ошибается. Только за
 * одну сессию: строка «Заражение и спороношение гриба происходят в периоды теплой» стала болезнью,
 * выходные данные издания стали болезнью, а «Бурая пятнистость пасленовых» осталась без раздела
 * «Возбудитель болезни» и получила чужие симптомы мокрой бактериальной гнили.
 *
 * В Markdown угадывать нечего: уровень заголовка сказан прямо. Поэтому здесь нет ни одной
 * эвристики — только чтение уровней.
 *
 * Что осознанно НЕ индексируется:
 *  - главы сами по себе («Грибные болезни») — это оглавление, а не знание;
 *  - текст между главой и первой записью — вводный абзац главы, он не относится ни к одной
 *    болезни, а под названием главы стал бы ложной записью ровно того сорта, от которого мы уходим;
 *  - глава «Источник» с выходными данными издания.
 *
 * [DocumentChunk.page] заполняется нулём: в Markdown страниц нет. Поле осталось от PDF и на
 * retrieval не влияет — отбор идёт по записи и разделу.
 */
fun splitMarkdownIntoChunks(markdown: String): List<DocumentChunk> {
    val chunks = mutableListOf<DocumentChunk>()
    var nextId = 0

    var title: String? = null
    var section: String? = null
    val body = StringBuilder()

    fun flush() {
        val text = body.toString().trim()
        body.setLength(0)
        if (text.isEmpty() || title == null) return
        chunkText(text).forEach { part ->
            chunks += DocumentChunk(id = nextId++, page = 0, text = part, section = section, title = title)
        }
    }

    for (rawLine in markdown.lineSequence()) {
        val line = rawLine.trimEnd()
        when {
            line.startsWith("### ") -> {
                flush()
                section = line.removePrefix("### ").trim()
            }

            line.startsWith("## ") -> {
                flush()
                title = line.removePrefix("## ").trim()
                section = null
            }

            /* Глава закрывает предыдущую запись: её вводный текст ничьей записью не является. */
            line.startsWith("# ") -> {
                flush()
                title = null
                section = null
            }

            else -> body.append(rawLine).append('\n')
        }
    }
    flush()

    return chunks
}
