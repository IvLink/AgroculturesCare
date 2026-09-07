package link.agroculturescare.agent

private val CITATION_REGEX = Regex("""\[(\d{1,2})]""")

/**
 * Ссылки на товары, найденные webSearch за текущий запуск агента.
 *
 * Существует потому, что 2B-модель физически не может переписать ссылку. Google Shopping отдаёт
 * такие URL:
 *
 *     https://www.google.com/search?ib=oshop&q=%D0%BF%D1%80%D0%B5%D0%BF%D0%B0%D1%80%D0%B0%D1%82...
 *
 * — триста символов процентного кодирования кириллицы. Дословная выдача с телефона при попытке это
 * скопировать: `%D0%BF%D1%8%D0B5%D0%B%D0%D1%8%D0%D0%D1%8...` — ссылка развалилась на третьем
 * символе и вести уже никуда не может. В MiniRAG та же схема работала: там модель крупнее и стоит
 * на десктопе.
 *
 * Поэтому модель ссылок не видит вовсе: она получает пронумерованные предложения и ссылается на
 * них как `[1]`, а настоящие адреса подставляем мы. Скопировать `[1]` она в состоянии, и это
 * заодно экономит контекст — URL занимал больше места, чем название, цена и магазин вместе.
 */
class WebSearchCitations {

    private val byIndex = mutableMapOf<Int, Citation>()

    data class Citation(
        val title: String,
        val url: String,
        /** Цена и магазин строкой — как их отдал каталог. Мы их не разбираем и не пересчитываем. */
        val details: String
    )

    /** Новый запуск агента: ссылки предыдущего вопроса к нему отношения не имеют. */
    fun runStarted() {
        byIndex.clear()
    }

    /**
     * Регистрирует результаты одного поиска и возвращает номера, под которыми они пойдут модели.
     *
     * Нумерация СКВОЗНАЯ по запуску, а не по вызову: модель за один вопрос может искать несколько
     * раз (разные препараты), и вторая выдача, начнись она снова с [1], перезаписала бы первую.
     */
    fun register(results: List<Citation>): List<Int> {
        val startAt = byIndex.size + 1
        results.forEachIndexed { offset, citation -> byIndex[startAt + offset] = citation }
        return results.indices.map { startAt + it }
    }

    /**
     * Дописывает к ответу список найденных предложений — со ссылками, ценами и магазинами.
     *
     * Список строит НЕ модель, и это главное. Она не переписывает данные без потерь: на живом
     * прогоне из четырёх предложений вышли «Магазин: ROZKA» вместо Rozetka, «Фунгид Свит 625 WG вг
     * 000» вместо названия товара и «5,000 грн» вместо цены. Ссылки она ломала ещё раньше, на
     * третьем символе. Прозу пусть пишет она — данные показываем мы, ровно как их отдал каталог.
     *
     * Номера в тексте ответа тоже подставляются: если модель сослалась на `[1]`, читатель увидит
     * название со ссылкой, а не голую цифру. Номер, которого в выдаче не было, остаётся как есть —
     * выдуманная ссылка хуже отсутствующей.
     */
    fun apply(answer: String): String {
        val resolved = CITATION_REGEX.replace(answer) { match ->
            val citation = byIndex[match.groupValues[1].toInt()] ?: return@replace match.value
            "[${citation.title}](${citation.url})"
        }
        if (byIndex.isEmpty()) return resolved

        val offers = byIndex.entries.sortedBy { it.key }.joinToString("\n") { (_, citation) ->
            "* [${citation.title}](${citation.url})" +
                if (citation.details.isBlank()) "" else " — ${citation.details}"
        }
        return "$resolved\n\n**Найденные предложения:**\n$offers"
    }
}
