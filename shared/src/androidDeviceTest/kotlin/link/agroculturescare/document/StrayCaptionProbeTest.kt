package link.agroculturescare.document

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Разбор на настоящем документе: куда chunker кладёт текст, который потом всплывает как чужой
 * факт, и есть ли упомянутая в нём болезнь среди заголовков записей.
 *
 * От второго зависит способ лечения: если чужая болезнь — известный заголовок, её упоминание
 * внутри другой записи можно распознавать по списку заголовков; если нет — нужен другой признак.
 */
@RunWith(AndroidJUnit4::class)
class StrayCaptionProbeTest {

    @Test
    fun showsWhereForeignFactsLive() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        val pdfFile = File(context.cacheDir, "bolezni-tomat.pdf")
        instrumentation.context.assets.open("bolezni-tomat.pdf").use { input ->
            pdfFile.outputStream().use { output -> input.copyTo(output) }
        }
        val pages = PdfReader(context).readPages(pdfFile)
        val chunks = splitIntoChunks(pages)

        println("========== STRAY CAPTION PROBE ==========")
        println("всего чанков: ${chunks.size} (до отсева мусора было 433)")

        /*
         * Контроль отсева: страниц с текстом, от которых после фильтра не осталось ничего, быть
         * не должно — это означало бы, что выброшено содержание, а не колонтитул.
         */
        val pagesWithChunks = chunks.map { it.page }.toSet()
        val lostPages = pages.filter { it.text.isNotBlank() && it.number !in pagesWithChunks }
        println("страниц, полностью потерянных после отсева: ${lostPages.size}")
        lostPages.take(5).forEach { page ->
            println("  стр. ${page.number}: ${page.text.replace("\n", " / ").take(160)}")
        }

        val survivingFurniture = chunks.filter { isPageFurniture(it) }
        println("мусорных чанков осталось: ${survivingFurniture.size}")

        val titles = chunks.mapNotNull { it.title }.distinct()
        println("записей (title): ${titles.size}")
        titles.filter { it.contains("отрит", ignoreCase = true) || it.contains("ерая гниль", ignoreCase = true) }
            .forEach { println("  заголовок про ботритис/серую гниль: $it") }

        println()
        println("-- чанки, где встречается 'беловатые кольца' --")
        chunks.filter { it.text.contains("беловатые кольца", ignoreCase = true) }.forEach { chunk ->
            println("  title=${chunk.title} | section=${chunk.section} | page=${chunk.page}")
            println("    ${chunk.text.replace("\n", " / ").take(260)}")
        }

        println()
        println("-- чанки записи про выпревание (черная ножка) --")
        chunks.filter { it.title?.contains("ыпреван", ignoreCase = true) == true }.forEach { chunk ->
            println("  section=${chunk.section} | page=${chunk.page}")
            println("    ${chunk.text.replace("\n", " / ").take(200)}")
        }

        println()
        println("-- чанки записи про фитофтороз --")
        chunks.filter { it.title?.contains("итофтороз", ignoreCase = true) == true }.forEach { chunk ->
            println("  section=${chunk.section} | page=${chunk.page} | ${chunk.text.replace("\n", " / ").take(160)}")
        }
        println("=========================================")

        assertTrue(chunks.isNotEmpty())
    }
}
