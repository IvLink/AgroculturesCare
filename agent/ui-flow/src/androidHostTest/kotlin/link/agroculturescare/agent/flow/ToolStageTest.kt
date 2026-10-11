package link.agroculturescare.flow

import link.agroculturescare.AgentStage
import link.agroculturescare.agent.flow.toolStage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import link.agroculturescare.tools.CALCULATE_DOSE_TOOL
import link.agroculturescare.tools.SEARCH_KNOWLEDGE_TOOL
import link.agroculturescare.tools.WEB_SEARCH_TOOL

/**
 * Единственное место, где имена инструментов превращаются в то, что видит пользователь. Если
 * инструмент переименуют, а сюда не заглянут, экран не сломается — он просто перестанет говорить,
 * чем агент занят, и уберёт источник из-под ответа. Молча.
 */
class ToolStageTest {

    @Test
    fun mapsEveryToolOfTheAgent() {
        assertEquals(AgentStage.Knowledge, toolStage(SEARCH_KNOWLEDGE_TOOL))
        assertEquals(AgentStage.Web, toolStage(WEB_SEARCH_TOOL))
        assertEquals(AgentStage.Dose, toolStage(CALCULATE_DOSE_TOOL))
    }

    @Test
    fun leavesUnknownToolWithoutStage() {
        assertNull(toolStage("somethingElse"))
    }
}
