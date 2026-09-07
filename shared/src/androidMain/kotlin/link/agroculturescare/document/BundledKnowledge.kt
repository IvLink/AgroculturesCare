package link.agroculturescare.document

import android.content.Context
import java.io.File

/** Справочник, лежащий в assets приложения (shared/src/androidMain/assets). */
private const val KNOWLEDGE_ASSET = "bolezni-tomat.pdf"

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

    fun isIndexed(): Boolean = marker.exists() && marker.readText() == assetName

    /**
     * Достаёт справочник из assets в файл: PDFBox читает [File], а не поток из APK.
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
        marker.writeText(assetName)
    }

    fun forgetIndexed() {
        marker.delete()
    }
}
