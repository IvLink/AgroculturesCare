package link.agroculturescare.document

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Прогоняет реальный PDF (bolezni-tomat.pdf, из MiniRag — Фаза 1/2) через
 * PdfReader + splitIntoChunks на устройстве, чтобы проверить порт chunker'а
 * на реальной, а не синтетической структуре документа.
 */
@RunWith(AndroidJUnit4::class)
class DocumentIngestionTest {

    @Test
    fun splitsRealPdfIntoStructuredChunks() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext

        val pdfFile = File(targetContext.cacheDir, "bolezni-tomat.pdf")
        instrumentation.context.assets.open("bolezni-tomat.pdf").use { input ->
            pdfFile.outputStream().use { output -> input.copyTo(output) }
        }

        val pages = PdfReader(targetContext).readPages(pdfFile)
        assertTrue(pages.isNotEmpty(), "Ожидали хотя бы одну страницу PDF")

        val chunks = splitIntoChunks(pages)
        assertTrue(chunks.isNotEmpty(), "Ожидали хотя бы один chunk")

        assertTrue(
            chunks.any { chunk ->
                chunk.text.contains("итофтороз", ignoreCase = true) ||
                    chunk.title?.contains("итофтороз", ignoreCase = true) == true
            },
            "Ожидали найти раздел про фитофтороз среди чанков документа"
        )
    }

    /*
     * Инвариант структуры записи: разделы идут подряд и назад не возвращаются. Внутри одной записи
     * «Симптомы» встречаются один раз, поэтому после «Мер борьбы» снова «Распространение» быть не
     * может — если может, значит под одним названием слиплись ДВЕ записи.
     *
     * Проверяется именно возврат, а не повтор соседних: длинный раздел chunkText режет на несколько
     * чанков с одним и тем же section, и это нормально.
     *
     * Живой случай, ради которого написано: у «Бурой пятнистости пасленовых» шёл полный набор
     * разделов, а за ним второй — с симптомами мокрой бактериальной гнили (Erwinia carotovora) под
     * тем же названием. На этот класс детектора шаг 1 отвечал бы про другую болезнь.
     */
    @Test
    fun neverGluesTwoEntriesUnderOneTitle() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext

        val pdfFile = File(targetContext.cacheDir, "bolezni-tomat.pdf")
        instrumentation.context.assets.open("bolezni-tomat.pdf").use { input ->
            pdfFile.outputStream().use { output -> input.copyTo(output) }
        }

        val chunks = splitIntoChunks(PdfReader(targetContext).readPages(pdfFile))

        val glued = chunks.filter { it.title != null }
            .groupBy { it.title }
            .filter { (_, entry) ->
                val runs = entry.mapNotNull { it.section }
                    .fold(mutableListOf<String>()) { acc, section ->
                        if (acc.lastOrNull() != section) acc += section
                        acc
                    }
                runs.size != runs.distinct().size
            }

        assertTrue(
            glued.isEmpty(),
            "Разделы возвращаются назад — под одним названием слиплись две записи: " +
                glued.keys.joinToString()
        )
    }
}
