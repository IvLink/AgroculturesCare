package link.agroculturescare.embeddings

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MultilingualE5EmbeddingSmokeTest {

    @Test
    fun embedsTextInto384NormalizedDimensions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val embedder = MultilingualE5Embedder.fromAssets(context)

        val embedding = embedder.embedPassage("Leaves showing yellow spots and wilting")

        assertTrue(embedding.size == 384, "Ожидали 384-мерный вектор, получили ${embedding.size}")
        val norm = sqrt(embedding.sumOf { (it * it).toDouble() })
        assertTrue(abs(norm - 1.0) < 0.01, "Ожидали L2-нормализованный вектор (норма ~1), получили $norm")
    }

    /**
     * Ровно та проверка, ради которой заменили all-MiniLM-L6-v2 (см. UnigramTokenizer /
     * MultilingualE5Embedder): у старого эмбеддера в словаре токенизатора не было ни одного
     * кириллического токена, поэтому русские тексты были почти неразличимы по эмбеддингу.
     * Здесь запрос на русском должен быть семантически ближе к релевантному русскому пассажу,
     * чем к нерелевантному.
     */
    @Test
    fun embedsRussianTextWithMeaningfulSemanticSimilarity() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val embedder = MultilingualE5Embedder.fromAssets(context)

        val query = embedder.embedQuery("Какой возбудитель фитофтороза томата?")
        val relevant = embedder.embedPassage(
            "Фитофтороз — опасное грибковое заболевание томата, поражающее листья, стебли и плоды"
        )
        val irrelevant = embedder.embedPassage(
            "Рецепт борща с говядиной, свёклой и капустой на семейный обед"
        )

        val relevantSimilarity = dot(query, relevant)
        val irrelevantSimilarity = dot(query, irrelevant)

        assertTrue(
            relevantSimilarity > irrelevantSimilarity,
            "Ожидали, что релевантный пассаж будет ближе к запросу: " +
                "relevant=$relevantSimilarity, irrelevant=$irrelevantSimilarity"
        )
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in a.indices) sum += a[i] * b[i]
        return sum
    }
}
