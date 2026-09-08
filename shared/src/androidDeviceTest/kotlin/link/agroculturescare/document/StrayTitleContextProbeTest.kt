package link.agroculturescare.document

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import link.agroculturescare.Probe
import org.junit.Test
import org.junit.runner.RunWith

/*
 * Строки, которые chunker принял за названия записей, хотя это не названия. Найдены
 * DetectorLabelProbeTest'ом: в списке «записей справочника» их 53, и три из них — не болезни.
 */
private val SUSPECTS = listOf(
    "Заражение и спороношение гриба происходят в периоды теплой",
    "Последняя редакция в 1997",
    "Гипокотиль см. Подсемядольное колено",
    "Бурая пятнистость пасленовых"
)

private const val CONTEXT_LINES = 3

/**
 * Показывает, ЧТО именно стоит вокруг ложного заголовка в исходном тексте PDF.
 *
 * `looksLikeStrayTitleLine` — эвристика из четырёх условий (после законченного предложения,
 * 4..70 символов, с заглавной, следующая строка не со строчной). Чинить её, не видя реального
 * окружения, значит подгонять правило под догадку. Проба печатает по три строки до и после каждой
 * ложной строки — этого хватает, чтобы увидеть, какое из условий не сработало и почему.
 *
 * Утверждений нет намеренно: это разведка перед правкой, её результат читают глазами.
 *
 * adb shell "am instrument -w -e class link.agroculturescare.document.StrayTitleContextProbeTest \
 *   link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner"
 */
@Probe
@RunWith(AndroidJUnit4::class)
class StrayTitleContextProbeTest {

    @Test
    fun printsWhatSurroundsEveryFalseTitle() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pdfFile = File(context.cacheDir, "bolezni-tomat.pdf")
        context.assets.open("bolezni-tomat.pdf").use { input ->
            pdfFile.outputStream().use { output -> input.copyTo(output) }
        }
        val pages = PdfReader(context).readPages(pdfFile)

        println("========== ОКРУЖЕНИЕ ЛОЖНЫХ ЗАГОЛОВКОВ ==========")
        for (suspect in SUSPECTS) {
            println("--- «$suspect»")
            var found = 0
            for (page in pages) {
                val lines = page.text.split('\n')
                lines.forEachIndexed { index, line ->
                    if (line.trim() == suspect) {
                        found++
                        println("  страница ${page.number}, строка $index:")
                        val from = (index - CONTEXT_LINES).coerceAtLeast(0)
                        val to = (index + CONTEXT_LINES).coerceAtMost(lines.lastIndex)
                        for (i in from..to) {
                            val mark = if (i == index) ">>" else "  "
                            println("    $mark [${lines[i].trim()}]")
                        }
                    }
                }
            }
            if (found == 0) println("  дословно в тексте страниц не встречается (собрана из кусков?)")
        }
        println("=================================================")
    }
}
