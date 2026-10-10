package link.agroculturescare.history.flow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import link.agroculturescare.history.model.ObservationPeriod
import link.agroculturescare.history.model.ObservationResult
import link.agroculturescare.history.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

class HistoryResources {
    val title = Res.string.history_title
    val refresh = Res.string.history_refresh
    val periodTitle = Res.string.history_period_title
    val resultTitle = Res.string.history_result_title
    val allResults = Res.string.history_all_results
    val empty = Res.string.history_empty
    val emptyHint = Res.string.history_empty_hint
    val filteredEmpty = Res.string.history_filtered_empty
    val candidateHint = Res.string.history_candidate_hint
    val rejectedTitle = Res.string.history_rejected_title
    val rejectedHint = Res.string.history_rejected_hint
    val confidence = Res.string.history_confidence
    val recommendations = Res.string.history_recommendations
    val delete = Res.string.history_delete
    val deleteTitle = Res.string.history_delete_title
    val deleteHint = Res.string.history_delete_hint
    val cancel = Res.string.history_cancel
    val thumbnailMissing = Res.string.history_thumbnail_missing
    val listLimit = Res.string.history_list_limit
    fun period(period: ObservationPeriod) = when (period) {
        ObservationPeriod.ALL -> Res.string.history_period_all
        ObservationPeriod.TODAY -> Res.string.history_period_today
        ObservationPeriod.LAST_SEVEN_DAYS -> Res.string.history_period_week
    }
    fun result(result: ObservationResult) = when (result) {
        ObservationResult.DISEASE_CANDIDATE -> Res.string.history_result_candidate
        ObservationResult.HEALTHY -> Res.string.history_result_healthy
        ObservationResult.UNCERTAIN -> Res.string.history_result_uncertain
        ObservationResult.INPUT_REJECTED -> Res.string.history_result_rejected
    }
    fun error(error: HistoryUIError) = when (error) {
        HistoryUIError.LOAD_FAILED -> Res.string.history_load_error
        HistoryUIError.DELETE_FAILED -> Res.string.history_delete_error
    }
}

internal val LocalHistoryResources = staticCompositionLocalOf { HistoryResources() }

@Composable
internal fun ProvideHistoryResources(resources: HistoryResources, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalHistoryResources provides resources, content = content)
}

@Composable
internal fun StringResource.getString(vararg args: Any): String = stringResource(this, *args)
