package link.agroculturescare

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle

private val LINK_REGEX = Regex("""\[([^\[\]]+)]\((https?://[^)\s]+)\)""")
private val BOLD_REGEX = Regex("""\*\*(.+?)\*\*""")

/**
 * Курсив одной звёздочкой. Модель пишет им латинские названия: `*Phytophthora infestans*`, и без
 * разбора пользователь видел звёздочки как часть текста.
 *
 * Звёздочка не должна прилегать к другой звёздочке (иначе это половина жирного) и к пробелу —
 * умножение «2 * 3» разметкой не является.
 */
private val ITALIC_REGEX = Regex("""(?<![\*\w])\*([^\*\s][^\*]*?)\*(?![\*\w])""")

/** Маркер списка в начале строки: `*`, `-`, `•` или `1.` — модель пользуется всеми. */
private val BULLET_REGEX = Regex("""^\s*(?:[*\-•]|\d+\.)\s+""")

/**
 * Разбирает тот Markdown, который реально пишет модель, и ничего больше.
 *
 * Зачем вообще: ответ приходит с разметкой — `**Меры борьбы:**`, списки, ссылки на товары. Без
 * разбора пользователь видит звёздочки как часть текста, а ссылка на препарат остаётся строкой,
 * по которой нельзя нажать. Ссылка при этом не украшение: без неё предложение из webSearch
 * невозможно ни проверить, ни купить (в MiniRAG это записано прямым правилом в описании
 * инструмента, и оно перенесено сюда же).
 *
 * Не библиотека и не полный Markdown: поддерживаются жирный текст, ссылки и маркеры списка —
 * ровно то, что встречается в ответах Gemma. Таблиц, заголовков и вложенных списков она не пишет,
 * а тянуть ради трёх правил зависимость на мобильное приложение незачем.
 */
fun markdownToAnnotated(text: String): AnnotatedString = buildAnnotatedString {
    val lines = text.split("\n")
    lines.forEachIndexed { index, rawLine ->
        val bullet = BULLET_REGEX.find(rawLine)
        val line = if (bullet != null) {
            append("•  ")
            rawLine.removeRange(bullet.range)
        } else {
            rawLine
        }

        appendInline(line)
        if (index != lines.lastIndex) append("\n")
    }
}

/**
 * Жирный текст и ссылки внутри строки.
 *
 * Идём по ближайшему совпадению, а не двумя проходами: `**[Свитч](url)**` — реальная форма, и при
 * раздельной обработке разметка одного правила съедает разметку другого.
 */
private fun AnnotatedString.Builder.appendInline(line: String) {
    var position = 0
    while (position < line.length) {
        val link = LINK_REGEX.find(line, position)
        val bold = BOLD_REGEX.find(line, position)
        val italic = ITALIC_REGEX.find(line, position)
        val next = listOfNotNull(link, bold, italic).minByOrNull { it.range.first }

        if (next == null) {
            append(line.substring(position))
            return
        }

        append(line.substring(position, next.range.first))
        when (next) {
            link -> withLink(LinkAnnotation.Url(next.groupValues[2])) {
                withStyle(SpanStyle(fontWeight = FontWeight.Medium)) {
                    appendInline(next.groupValues[1])
                }
            }

            bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                appendInline(next.groupValues[1])
            }

            else -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                append(next.groupValues[1])
            }
        }
        position = next.range.last + 1
    }
}
