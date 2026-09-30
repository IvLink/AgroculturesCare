package link.agroculturescare.document

import link.agroculturescare.document.model.DocumentChunk

/**
 * Разбирает справочник в Markdown: глава `#`, запись `##`, раздел записи `###`.
 *
 * Зачем Markdown, а не PDF. В PDF структуры нет — есть буквы с координатами, и всё, что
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

private const val CHUNK_SIZE = 2500
private const val OVERLAP = 300

private fun chunkText(text: String): List<String> {
    if (text.length <= CHUNK_SIZE) {
        return listOf(text)
    }

    val paragraphs = text
        .split(Regex("""\n\s*\n+"""))
        .map { it.trim() }
        .filter { it.isNotBlank() }

    if (paragraphs.size <= 1) {
        return chunkLongText(text)
    }

    val chunks = mutableListOf<String>()
    var current = mutableListOf<String>()
    var currentLength = 0

    fun flush() {
        if (current.isEmpty()) {
            return
        }

        val chunk = current
            .joinToString("\n\n")
            .trim()

        if (chunk.isNotBlank()) {
            chunks += chunk
        }

        current = mutableListOf()
        currentLength = 0
    }

    for (paragraph in paragraphs) {

        if (paragraph.length > CHUNK_SIZE) {
            flush()
            chunks += chunkLongText(paragraph)
            continue
        }

        if (currentLength == 0 || currentLength + paragraph.length + 2 <= CHUNK_SIZE) {

            current += paragraph
            currentLength += if (currentLength == 0) {
                paragraph.length
            } else {
                paragraph.length + 2
            }
            continue
        }

        flush()

        current += paragraph
        currentLength = paragraph.length
    }

    flush()

    return addOverlap(chunks)
}

private fun chunkLongText(
    text: String
): List<String> {

    if (text.length <= CHUNK_SIZE) {
        return listOf(text.trim())
    }

    val lines = text
        .split('\n')
        .map { it.trim() }
        .filter { it.isNotBlank() }

    if (lines.size > 1) {
        val chunks = packParts(lines)
        return addOverlap(chunks)
    }

    val sentences = text
        .split(Regex("""(?<=[.!?。！？])\s+"""))
        .map { it.trim() }
        .filter { it.isNotBlank() }

    if (sentences.size > 1) {
        val chunks = packParts(sentences)
        return addOverlap(chunks)
    }

    return splitByCharacters(text)
}

private fun addOverlap(
    chunks: List<String>
): List<String> {
    if (chunks.size <= 1) {
        return chunks
    }
    val result = mutableListOf<String>()

    for (index in chunks.indices) {
        val current = chunks[index]

        if (index == 0) {
            result += current
            continue
        }

        val previous = chunks[index - 1]
        val overlapSize = minOf(OVERLAP, previous.length)

        val overlap = previous
            .takeLast(overlapSize)
            .trim()

        if (overlap.isBlank()) {
            result += current
            continue
        }

        val maxOverlap = maxOf(0, CHUNK_SIZE - current.length - 1)

        val actualOverlap = overlap
            .takeLast(minOf(overlap.length, maxOverlap))
            .trim()

        result += if (actualOverlap.isBlank()) {
            current
        } else {
            "$actualOverlap\n\n$current"
        }
    }

    return result
}

private fun packParts(
    parts: List<String>
): List<String> {

    val chunks = mutableListOf<String>()

    var current = mutableListOf<String>()
    var currentLength = 0

    fun flush() {

        if (current.isEmpty()) {
            return
        }

        chunks += current
            .joinToString("\n\n")
            .trim()

        current = mutableListOf()
        currentLength = 0
    }

    for (part in parts) {

        if (part.length > CHUNK_SIZE) {

            flush()

            chunks += splitByCharacters(part)

            continue
        }

        val separatorLength =
            if (current.isEmpty()) 0 else 2

        if (
            currentLength +
            separatorLength +
            part.length <= CHUNK_SIZE
        ) {

            current += part

            currentLength +=
                separatorLength + part.length

        } else {

            flush()

            current += part
            currentLength = part.length
        }
    }

    flush()

    return chunks
}

private fun splitByCharacters(
    text: String
): List<String> {
    val result = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        val end = minOf(start + CHUNK_SIZE, text.length)
        result += text
            .substring(start, end)
            .trim()

        if (end == text.length) {
            break
        }

        val step = maxOf(1, CHUNK_SIZE - OVERLAP)
        start += step
    }

    return result
}
