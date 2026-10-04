package link.agroculturescare.agent.flow

import link.agroculturescare.AppStrings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Cross-flow action; the agent UI does not depend on the diagnosis implementation. */
@Composable
internal fun AgentDiseaseInput(onDiagnose: (String) -> Unit) {
    var disease by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        OutlinedTextField(value = disease, onValueChange = { disease = it },
            label = { Text(AppStrings.diagnosisInputLabel) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = { onDiagnose(disease) }, enabled = disease.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text(AppStrings.diagnosisConfirm)
        }
    }
}
