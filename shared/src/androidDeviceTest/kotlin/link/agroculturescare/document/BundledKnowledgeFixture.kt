package link.agroculturescare.document

import android.content.Context
import java.io.File

/**
 * Тот же Markdown из assets targetContext, который индексирует приложение.
 * Тесты строят собственные индексы, поэтому не используют общий маркер isIndexed/markIndexed.
 * Временный файл удаляется и при ошибке индексации; native-ресурсами владеет сам тест.
 */
internal inline fun <T> withBundledKnowledgeFile(context: Context, block: (File) -> T): T {
    val file = BundledKnowledge(context).extract()
    return try {
        block(file)
    } finally {
        file.delete()
    }
}
