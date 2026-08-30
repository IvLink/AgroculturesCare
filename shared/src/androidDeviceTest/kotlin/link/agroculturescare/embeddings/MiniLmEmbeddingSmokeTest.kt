package link.agroculturescare.embeddings

import ai.onnxruntime.OrtEnvironment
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
        val modelBytes = context.assets.open("model_qint8_arm64.onnx").use { it.readBytes() }
        val tokenizerJson = context.assets.open("tokenizer.json").use { it.reader().readText() }

        val environment = OrtEnvironment.getEnvironment()
        val session = environment.createSession(modelBytes)
        val tokenizer = BertWordPieceTokenizer.fromTokenizerJson(tokenizerJson)
        val embedder = MiniLmEmbedder(session, tokenizer, environment)

        val embedding = embedder.embed("Leaves showing yellow spots and wilting")

        assertEquals(384, embedding.size)
        val norm = sqrt(embedding.sumOf { (it * it).toDouble() })
        assertTrue(abs(norm - 1.0) < 0.01, "Ожидали L2-нормализованный вектор (норма ~1), получили $norm")

        session.close()
    }
}
