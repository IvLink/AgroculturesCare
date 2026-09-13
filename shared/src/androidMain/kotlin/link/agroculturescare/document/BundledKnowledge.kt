package link.agroculturescare.document

import android.content.Context
import java.io.File

/**
 * Справочник, лежащий в assets приложения (shared/src/androidMain/assets).
 *
 * Markdown, а не PDF: в PDF структуры нет, и разбор её угадывал шестью эвристиками, каждая из
 * которых ошибалась (см. MarkdownChunker). Замер обоих индексов на одних вопросах
 * (KnowledgeSourceCompareProbeTest): 293 чанка против 378, индексация 11 с против 21, и в контекст
 * перестали попадать безымянные обрывки — каждый отобранный фрагмент теперь принадлежит разделу.
 */
private const val KNOWLEDGE_ASSET = "bolezni-tomat.md"

/**
 * Версия конвейера индексации. Поднимать при КАЖДОМ изменении того, как документ превращается в
 * записи базы: нарезка (MarkdownChunker), метаданные чанка, модель эмбеддера.
 *
 * Без неё отметка о проиндексированности говорит только «этот файл уже разбирали», и правка
 * chunker'а оставляет в базе записи, нарезанные по старым правилам. Проверено на себе: правило про
 * словарь разделов заработало в коде, а поиск продолжал возвращать «Тли» под чужим заголовком —
 * потому что читал старый индекс.
 *
 * 2: разделы документа определяются по частоте, имена записей больше не считаются разделами.
 * 5: справочник читается из Markdown, а не из PDF — уровень заголовка вместо шести эвристик.
 */
private const val KNOWLEDGE_INDEX_VERSION = 5

/**
 * Встроенный в APK агросправочник плюс отметка о том, что он уже проиндексирован.
 *
 * Индексация справочника — это сотни forward-pass'ов эмбеддера (на POCO F3 это минуты), а её
 * результат живёт в ObjectBox и переживает перезапуск. Значит, нужен способ отличить первый запуск
 * от всех остальных, и он должен быть надёжнее, чем «в базе что-то есть»: если процесс убили на
 * середине индексации, записи в базе ЕСТЬ, но справочник в ней неполный — и приложение будет
 * уверенно отвечать по половине книги.
 *
 * Поэтому отметка ставится ПОСЛЕ успешной индексации и отдельно от самих записей. В ней лежит имя
 * проиндексированного файла: если справочник в assets заменят, отметка перестанет совпадать и база
 * перестроится сама, без ручного «очистить данные приложения».
 */
class BundledKnowledge(
    private val context: Context,
    private val assetName: String = KNOWLEDGE_ASSET
) {

    private val marker = File(context.filesDir, "knowledge-indexed.txt")

    /** Что именно считается «уже проиндексированным»: файл И правила, по которым его разбирали. */
    private val stamp = "$assetName@v$KNOWLEDGE_INDEX_VERSION"

    fun isIndexed(): Boolean = marker.exists() && marker.readText() == stamp

    /**
     * Достаёт Markdown-справочник из assets в [File] для indexDocument, принимающего путь к файлу.
     *
     * Кладём в cacheDir — файл нужен только на время индексации, и его не жалко, если система
     * вычистит кэш. Удаляет его вызывающий, см. [link.agroculturescare.rag.domain.usecase.PrepareKnowledgeUseCase].
     */
    fun extract(): File {
        val file = File(context.cacheDir, assetName)
        context.assets.open(assetName).use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        return file
    }

    fun markIndexed() {
        marker.writeText(stamp)
    }

    fun forgetIndexed() {
        marker.delete()
    }
}
