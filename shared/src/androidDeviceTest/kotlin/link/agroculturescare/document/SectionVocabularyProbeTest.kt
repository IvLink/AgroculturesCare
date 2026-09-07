package link.agroculturescare.document

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.test.assertTrue
import link.agroculturescare.Probe
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Показывает структуру справочника глазами chunker'а: какие «Заголовок:» он вообще видит и сколько
 * раз каждый встречается.
 *
 * Повод: в контекст про жёлтую курчавость попал фрагмент `[section=Тли]` под ЧУЖИМ заголовком
 * «Желтая курчавость листьев томата». «Тли:» — это имя другой записи справочника, но структурно
 * оно неотличимо от «Симптомы:», поэтому chunker считает его разделом и продолжает предыдущую
 * запись.
 *
 * Отличить их можно частотой: настоящий раздел документа повторяется в каждой записи, а имя записи
 * встречается один раз. Проба печатает гистограмму, чтобы порог отсечения брался из документа, а не
 * из головы.
 */
@Probe
@RunWith(AndroidJUnit4::class)
class SectionVocabularyProbeTest {

    @Test
    fun printsHeadingFrequencies() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        val pdfFile = File(context.cacheDir, "bolezni-tomat.pdf")
        context.assets.open("bolezni-tomat.pdf").use { input ->
            pdfFile.outputStream().use { output -> input.copyTo(output) }
        }

        val pages = PdfReader(context).readPages(pdfFile)
        val chunks = splitIntoChunks(pages)
        val frequencies = chunks.mapNotNull { it.section }
            .groupingBy { it }
            .eachCount()
            .toList()
            .sortedByDescending { it.second }

        println("========== SECTION VOCABULARY ==========")
        println("чанков: ${chunks.size}, различных разделов: ${frequencies.size}")
        frequencies.forEach { (section, count) -> println("$count\t$section") }
        println("========== END SECTION VOCABULARY ==========")

        assertTrue(chunks.isNotEmpty(), "Справочник обязан разбираться на чанки")
    }
}
