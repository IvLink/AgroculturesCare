package link.agroculturescare.vectorstore

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VectorStoreSmokeTest {

    private fun oneHotVector(index: Int): FloatArray =
        FloatArray(EMBEDDING_DIMENSIONS).also { it[index] = 1f }

    @Test
    fun findsNearestByCosineDistance() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = VectorStore(context, dbName = "vectorstore_smoke_test_${System.currentTimeMillis()}")

        store.put("healthy leaf", oneHotVector(0))
        store.put("rust disease", oneHotVector(1))

        val results = store.findNearest(oneHotVector(0), maxResults = 1)

        assertEquals(1, results.size)
        assertEquals("healthy leaf", results.first().text)

        store.close()
    }
}
