package link.agroculturescare.rag.retrieval

import link.agroculturescare.rag.model.RetrievedDocument

const val NO_RELEVANT_CONTEXT_MESSAGE = "Поиск не нашёл релевантной информации в базе знаний."

private const val SEPARATOR = "\n\n---\n\n"

private const val CUT_MARK = "…"

/**
 * Меньше этого куска фрагмент не показываем.
 *
 * Было 90, и это оказалось слишком мало: на бюджете в 1000 символов каждый раздел получал огрызок,
 * и «Меры борьбы: Использование устойчивых сортов томата, а также уничтожение сорных растений…»
 * обрывалось ровно там, где начиналась суть. Модель на такой контекст отвечала, что мер борьбы в
 * справочнике нет. Раздел либо получает столько, чтобы его можно было прочитать, либо честно
 * перечисляется в приписке как невлезший.
 */
private const val MIN_FRAGMENT_TEXT = 250

/** Резерв под приписку о выброшенных фрагментах — она обязана уместиться в тот же бюджет. */
private const val OMISSION_NOTE_RESERVE = 200

/**
 * Портировано из MiniRag (minirag.retrieval.ContextBuilder) — там это уже стабильно работает.
 *
 * Смысл маркеров и разделителя: справочник описывает десятки болезней одинаковыми по названию
 * разделами ("Возбудитель болезни", "Симптомы", "Меры борьбы"). Если склеить найденные чанки
 * просто через пустую строку, LLM видит один сплошной текст и приписывает факты одной болезни
 * другой — ровно это и наблюдалось до порта этого файла (модель называла возбудителями
 * фитофтороза вирус крапчатости и Pseudomonas, см. docs/rag-cross-contamination.md).
 * Явный `---` между фрагментами и `[title=...]` в шапке дают модели границы записей.
 *
 * [budgetChars] — сколько символов доступно результату целиком. По умолчанию не ограничено: предел
 * есть только там, где результат уходит в окно модели (см. SearchKnowledgeTool).
 *
 * Бюджет делится между фрагментами, а не тратится по порядку, и вот почему. Живой вопрос «у томата
 * крапчатость листьев, чем лечить» находил ВСЕ нужные разделы записи — 2775 символов, включая
 * «Симптомы» и «Меры борьбы». В окно модели помещалось 1000, и обрезка по хвосту оставляла
 * «Возбудитель» с «Условиями развития»: ответ выходил про переносчика, а не про лечение. Порядок
 * фрагментов задаёт ранжирование, и на вопросе «чем лечить» оно ставит «Меры борьбы» последними —
 * то есть ровно то, что спрашивали, отсекалось первым.
 *
 * Порядок фрагментов при этом сохраняется: он несёт ранжирование, и самое релевантное должно
 * остаться в начале контекста.
 *
 * Замечание про приписку: сначала фрагменты просто клались целиком, пока влезали, а о выброшенных
 * модель уведомлялась текстом «запроси отдельным поиском». Модель уведомление читала и в ответе
 * писала, что «нужно обратиться к полному разделу», — но повторный поиск не делала (замерено,
 * eval-вопрос [5]). Просить 2B-модель сходить ещё раз оказалось дороже, чем поделить бюджет.
 */
fun buildContext(documents: List<RetrievedDocument>, budgetChars: Int = Int.MAX_VALUE): String {
    if (documents.isEmpty()) return NO_RELEVANT_CONTEXT_MESSAGE

    /*
     * Общая шапка. Когда все фрагменты — из одной записи справочника (обычный случай: спросили про
     * одну болезнь), повторять [page=58] [title=Крапчатость листьев томата] шесть раз незачем: на
     * нашем бюджете это 40% всего места. Путать записи тут нечего — она одна; ради РАЗНЫХ записей
     * повторение и заводилось (см. docs/rag-cross-contamination.md), и для них оно остаётся.
     */
    val sharedTitle = documents.mapNotNull { it.title }.distinct().singleOrNull()
        ?.takeIf { documents.size > 1 && documents.all { document -> document.title != null } }
    val sharedPage = documents.map { it.page }.distinct().singleOrNull()
        ?.takeIf { documents.size > 1 }
    val lead = buildString {
        sharedPage?.let { append("[page=$it]") }
        sharedTitle?.let {
            if (isNotEmpty()) append(" ")
            append("[title=$it]")
        }
        if (isNotEmpty()) append("\n")
    }

    val fragments = documents.map { document ->
        Fragment(header(document, sharedTitle != null, sharedPage != null), body(document))
    }

    if (budgetChars == Int.MAX_VALUE) {
        return lead + fragments.joinToString(SEPARATOR) { it.header + it.text }
    }

    /*
     * Сколько фрагментов вообще имеет смысл показывать: шапки и разделители занимают место
     * независимо от текста, и при слишком дробной выдаче на сам текст не остаётся ничего.
     */
    var count = documents.size
    while (count > 1 && textRoom(budgetChars, lead, fragments, count) < MIN_FRAGMENT_TEXT * count) {
        count--
    }

    val shown = fragments.take(count)
    val dropped = documents.drop(count)
    val texts = fairShare(shown.map { it.text }, textRoom(budgetChars, lead, fragments, count))
    val context = lead + shown.mapIndexed { index, fragment -> fragment.header + texts[index] }
        .joinToString(SEPARATOR)

    return if (dropped.isEmpty()) context else context + SEPARATOR + omissionNote(dropped)
}

private class Fragment(val header: String, val text: String)

/** Сколько символов останется на сами тексты, если показать [count] фрагментов. */
private fun textRoom(budgetChars: Int, lead: String, fragments: List<Fragment>, count: Int): Int =
    budgetChars -
        lead.length -
        fragments.take(count).sumOf { it.header.length } -
        SEPARATOR.length * (count - 1) -
        if (count < fragments.size) SEPARATOR.length + OMISSION_NOTE_RESERVE else 0

/**
 * Делит [available] символов между текстами так, чтобы короткие вошли целиком, а длинные получили
 * поровну от остатка (max-min fair).
 *
 * Смысл именно такого дележа: каждый найденный раздел обязан быть представлен. Один длинный
 * «Условия развития» не должен съесть место «Мер борьбы» только потому, что стоит выше по рангу.
 */
private fun fairShare(texts: List<String>, available: Int): List<String> {
    if (available <= 0) return texts.map { "" }

    val order = texts.indices.sortedBy { texts[it].length }
    val granted = IntArray(texts.size)
    var left = available
    var remaining = texts.size

    order.forEach { index ->
        val share = left / remaining
        val take = minOf(texts[index].length, share)
        granted[index] = take
        left -= take
        remaining--
    }

    // Метка обрезки тоже занимает место в доле, иначе итог вылезает за бюджет ровно на её длину.
    return texts.mapIndexed { index, text ->
        when {
            granted[index] >= text.length -> text
            granted[index] <= CUT_MARK.length -> ""
            else -> text.take(granted[index] - CUT_MARK.length).trimEnd() + CUT_MARK
        }
    }
}

private fun header(document: RetrievedDocument, titleHoisted: Boolean, pageHoisted: Boolean): String =
    buildString {
        if (!pageHoisted) append("[page=${document.page}]")
        document.section?.let { section ->
            if (isNotEmpty()) append(" ")
            append("[section=$section]")
        }
        if (!titleHoisted) {
            document.title?.let { title ->
                if (isNotEmpty()) append(" ")
                append("[title=$title]")
            }
        }
        if (isNotEmpty()) append("\n")
    }

/**
 * Текст фрагмента без якоря-заголовка, который [link.agroculturescare.document.model.DocumentChunk]
 * приписывает спереди ради эмбеддинга. В контексте название записи уже есть в шапке, и второй раз
 * оно только съедает бюджет — по 27 символов на фрагмент там, где всего тысяча.
 */
private fun body(document: RetrievedDocument): String {
    val anchor = document.title?.let { "$it\n\n" } ?: return document.text
    return document.text.removePrefix(anchor)
}

/**
 * Что вообще не поместилось — разделами и записями, а не числом символов: «не поместилось 1700
 * символов» модели ничего не даёт, а «не поместились Меры борьбы» — это готовый следующий запрос.
 */
private fun omissionNote(dropped: List<RetrievedDocument>): String {
    val listing = dropped.groupBy { it.title ?: "без названия" }.entries
        .joinToString("; ") { (title, documents) ->
            val sections = documents.mapNotNull { it.section }.distinct()
            if (sections.isEmpty()) title else "$title: ${sections.joinToString(", ")}"
        }
    val note = "[не поместилось в контекст — $listing. Запроси отдельным поиском, если нужно.]"
    return if (note.length <= OMISSION_NOTE_RESERVE) note else note.take(OMISSION_NOTE_RESERVE - 1) + "]"
}
