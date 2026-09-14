package link.agroculturescare.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

internal class AgentProgressTest {
    @Test
    fun toolsAreRecordedOnceInFirstUseOrder() {
        val progress = AgentProgress()

        progress.toolStarted("searchKnowledge")
        progress.toolFinished()
        progress.toolStarted("webSearch")
        progress.toolStarted("searchKnowledge")

        assertEquals("searchKnowledge", progress.state.value.runningTool)
        assertEquals(listOf("searchKnowledge", "webSearch"), progress.state.value.usedTools)
    }

    @Test
    fun newRunClearsCurrentAndUsedTools() {
        val progress = AgentProgress()
        progress.toolStarted("searchKnowledge")

        progress.runStarted()

        assertNull(progress.state.value.runningTool)
        assertEquals(emptyList(), progress.state.value.usedTools)
    }
}
