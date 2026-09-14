package link.agroculturescare.document

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

internal class BundledKnowledgeStampTest {
    @Test
    fun stampChangesWithContentAndPipelineVersion() {
        val initial = knowledgeStamp("knowledge.md", 5, "initial")

        assertEquals(initial, knowledgeStamp("knowledge.md", 5, "initial"))
        assertNotEquals(initial, knowledgeStamp("knowledge.md", 5, "changed"))
        assertNotEquals(initial, knowledgeStamp("knowledge.md", 6, "initial"))
    }
}
