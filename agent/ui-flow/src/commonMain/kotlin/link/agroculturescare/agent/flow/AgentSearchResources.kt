package link.agroculturescare.agent.flow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import link.agroculturescare.agent.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal class AgentSearchResources {
    val diseaseTitle = Res.string.disease_search_title
    val diseaseDescription = Res.string.disease_search_description
    val diseaseLabel = Res.string.disease_search_label
    val diseasePlaceholder = Res.string.disease_search_placeholder
    val diseaseAction = Res.string.disease_search_action
    val questionTitle = Res.string.question_search_title
    val questionDescription = Res.string.question_search_description
    val questionLabel = Res.string.question_search_label
    val questionPlaceholder = Res.string.question_search_placeholder
    val questionAction = Res.string.question_search_action
}

internal val LocalAgentSearchResources = staticCompositionLocalOf { AgentSearchResources() }

@Composable
internal fun StringResource.getString(): String = stringResource(this)
