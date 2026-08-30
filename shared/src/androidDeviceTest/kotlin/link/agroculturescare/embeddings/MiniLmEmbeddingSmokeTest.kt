package link.agroculturescare.embeddings

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MiniLmEmbeddingSmokeTest {

    @Test
    fun embedsTextInto384Dimensions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val embedder = MiniLmEmbedder.fromAssets(context)

        val embedding = embedder.embed("Leaves showing yellow spots and wilting")

        assertEquals(384, embedding.size)
        val norm = sqrt(embedding.sumOf { (it * it).toDouble() })
        assertTrue(abs(norm - 1.0) < 0.01, "Ожидали L2-нормализованный вектор (норма ~1), получили $norm")
    }
}
