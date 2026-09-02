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
}
