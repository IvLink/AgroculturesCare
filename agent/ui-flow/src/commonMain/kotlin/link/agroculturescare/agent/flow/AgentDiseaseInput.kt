package link.agroculturescare.agent.flow

import androidx.compose.runtime.Composable
import link.agroculturescare.SearchInputCard

/** Cross-flow action; the agent UI does not depend on the diagnosis implementation. */
@Composable
fun AgentDiseaseInput(onDiagnose: (String) -> Unit) {
    val resources = LocalAgentSearchResources.current
    SearchInputCard(
        title = resources.diseaseTitle.getString(),
        description = resources.diseaseDescription.getString(),
        label = resources.diseaseLabel.getString(),
        placeholder = resources.diseasePlaceholder.getString(),
        actionTitle = resources.diseaseAction.getString(),
        onSubmit = onDiagnose,
    )
}
