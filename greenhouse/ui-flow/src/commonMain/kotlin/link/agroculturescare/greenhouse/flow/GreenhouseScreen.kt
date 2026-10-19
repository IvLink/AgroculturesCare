package link.agroculturescare.greenhouse.flow

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import link.agroculturescare.greenhouse.model.GreenhouseMetric
import link.agroculturescare.greenhouse.model.GreenhouseScenario
import link.agroculturescare.greenhouse.model.GreenhouseHistoryPeriod
import link.agroculturescare.greenhouse.model.SensorStatus
import link.agroculturescare.greenhouse.model.MeasurementOrigin
import link.agroculturescare.greenhouse.model.WeatherDataSource
import kotlin.math.round

@Composable
internal fun GreenhouseScreen(viewState: GreenhouseViewState, onAction: (GreenhouseUIEvent) -> Unit) {
    Scaffold(topBar = { GreenhouseHeader(viewState.isLoading, onAction) }) { padding ->
        AnimatedContent(
            targetState = viewState.isLoading && viewState.data == null,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "greenhouse-loading-content",
        ) { loading ->
            if (loading) {
                GreenhouseSkeleton(Modifier.padding(padding))
            } else {
                GreenhouseContent(viewState, onAction, Modifier.padding(padding))
            }
        }
    }
}

@Composable
private fun GreenhouseHeader(loading: Boolean, onAction: (GreenhouseUIEvent) -> Unit) {
    val resources = LocalGreenhouseResources.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(resources.title.getString(), style = MaterialTheme.typography.headlineSmall)
        TextButton(enabled = !loading, onClick = { onAction(GreenhouseUIEvent.OnRefresh) }) {
            Text(resources.refresh.getString())
        }
    }
}

@Composable
private fun GreenhouseContent(state: GreenhouseViewState, onAction: (GreenhouseUIEvent) -> Unit, modifier: Modifier) {
    val resources = LocalGreenhouseResources.current
    val origin = state.data?.measurementOrigin ?: state.measurementOrigin
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(16.dp)) {
                    Text(resources.sourceTitle(origin).getString(), style = MaterialTheme.typography.titleMedium)
                    Text(resources.sourceHint(origin).getString(), style = MaterialTheme.typography.bodyMedium)
                    state.data?.zoneName?.let { Text(resources.zone.getString(it)) }
                    state.data?.deviceName?.let { Text(resources.device.getString(it)) }
                }
            }
        }
        if (origin == MeasurementOrigin.DEMO) item { ScenarioControls(state.scenario, state.isLoading, onAction) }
        if (state.hasAccessEnrollment) item { SiteAccessCard(state, onAction) }
        if (state.pushStatus != null && (origin == MeasurementOrigin.DEMO || origin == MeasurementOrigin.SIMULATOR || origin == MeasurementOrigin.DEVICE && state.data?.eventsConfigured == true)) item { PushCard(state, onAction) }
        // Scenario controls remain reachable so a failed demo source can be replaced/retried.
        state.blockingError?.let {
            item {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(resources.error(it, origin).getString(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { onAction(GreenhouseUIEvent.OnRefresh) }) { Text(resources.refresh.getString()) }
                }
            }
        }
        state.uiError?.let {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(16.dp)) {
                        Text(resources.error(it, origin).getString())
                        if (state.data?.isPreviousMeasurement == true) {
                            Text(resources.previous.getString(), style = MaterialTheme.typography.titleMedium)
                            Text(resources.previousHint.getString())
                        }
                        TextButton(onClick = { onAction(GreenhouseUIEvent.OnRefresh) }) {
                            Text(resources.refresh.getString())
                        }
                    }
                }
            }
        }
        state.data?.let { data ->
            data.connectionStatus?.let { status -> item { PicoConnectionCard(status, data.isPreviousMeasurement) } }
            item { SensorGrid(data.readings, state.selectedMetric, onAction, data.isPreviousMeasurement) }
            item { HistorySection(data, state.selectedMetric, state.historyPeriod, state.isLoading, onAction) }
            if (state.locationStatus != GreenhouseLocationStatus.READY) {
                item { LocationCard(state.locationStatus, onAction) }
            }
            item { CurrentWeatherSection(data) }
            if (data.forecast.isNotEmpty()) {
                item { Text(resources.forecastLive.getString(), style = MaterialTheme.typography.titleMedium) }
                items(data.forecast) { forecast -> ForecastCard(forecast) }
            }
            item { EventsSection(data) }
        }
    }
}

@Composable
private fun PicoConnectionCard(status: link.agroculturescare.greenhouse.model.SiteConnectionStatus, previous: Boolean) {
    val resources = LocalGreenhouseResources.current
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(resources.connection(status).getString())
            if (previous) {
                Text(resources.previous.getString(), style = MaterialTheme.typography.titleMedium)
                Text(resources.previousHint.getString())
            }
        }
    }
}

@Composable
private fun LocationCard(status: GreenhouseLocationStatus, onAction: (GreenhouseUIEvent) -> Unit) {
    val resources = LocalGreenhouseResources.current
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(resources.locationTitle.getString(), style = MaterialTheme.typography.titleMedium)
            Text(resources.location(status).getString())
            if (status == GreenhouseLocationStatus.LOCATING) LinearProgressIndicator(Modifier.fillMaxWidth())
            else TextButton(onClick = { onAction(GreenhouseUIEvent.OnRequestLocation) }) {
                Text(resources.locationAction.getString())
            }
        }
    }
}

@Composable
private fun ScenarioControls(selected: GreenhouseScenario, loading: Boolean, onAction: (GreenhouseUIEvent) -> Unit) {
    val resources = LocalGreenhouseResources.current
    Column {
        Text(resources.scenarios.getString(), style = MaterialTheme.typography.titleSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GreenhouseScenario.entries.forEach { scenario ->
                FilterChip(
                    selected = scenario == selected,
                    enabled = !loading,
                    onClick = { onAction(GreenhouseUIEvent.OnScenarioSelected(scenario)) },
                    label = { Text(resources.scenario(scenario).getString()) },
                )
            }
        }
    }
}

@Composable
private fun SensorGrid(
    readings: List<GreenhouseReadingUiModel>,
    selected: GreenhouseMetric,
    onAction: (GreenhouseUIEvent) -> Unit,
    previous: Boolean,
) {
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            readings.forEach { reading ->
                SensorCard(reading, selected == reading.metric, onAction, Modifier, previous)
            }
        },
    ) { measurables, constraints ->
        val gap = 12.dp.roundToPx()
        val cardWidth = ((constraints.maxWidth - gap) / 2).coerceAtLeast(0)
        // Use the tallest card's content, including wrapping/large fonts, for all four cells.
        val cardHeight = measurables.maxOfOrNull { it.maxIntrinsicHeight(cardWidth) } ?: 0
        val cards = measurables.map { it.measure(Constraints.fixed(cardWidth, cardHeight)) }
        val rows = (cards.size + 1) / 2
        layout(constraints.maxWidth, rows * cardHeight + (rows - 1).coerceAtLeast(0) * gap) {
            cards.forEachIndexed { index, card ->
                card.placeRelative((index % 2) * (cardWidth + gap), (index / 2) * (cardHeight + gap))
            }
        }
    }
}

@Composable
private fun SensorCard(
    reading: GreenhouseReadingUiModel,
    selected: Boolean,
    onAction: (GreenhouseUIEvent) -> Unit,
    modifier: Modifier,
    previous: Boolean,
) {
    val resources = LocalGreenhouseResources.current
    Card(
        onClick = { onAction(GreenhouseUIEvent.OnMetricSelected(reading.metric)) },
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(12.dp).semantics(mergeDescendants = true) {}) {
            Text(resources.metric(reading.metric).getString(), style = MaterialTheme.typography.titleSmall)
            Text(reading.value?.let { reading.metric.valueText(it) } ?: resources.noValue.getString(),
                style = MaterialTheme.typography.headlineSmall)
            reading.raw?.let { Text(resources.raw.getString(it), style = MaterialTheme.typography.bodyMedium) }
            if (previous && reading.value == null && reading.raw != null) Text(resources.previousReading.getString(), style = MaterialTheme.typography.labelMedium)
            Text((if (previous && reading.value != null) resources.previousReading else resources.status(reading.status)).getString(), style = MaterialTheme.typography.labelMedium,
                color = if (reading.status == SensorStatus.CURRENT) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error)
            reading.measuredAt?.let { Text(resources.measured.getString(it), style = MaterialTheme.typography.bodySmall) }
            if (reading.metric == GreenhouseMetric.SOIL_MOISTURE) {
                Text((if (reading.raw != null && reading.value != null) resources.calibratedIndexHint else resources.soilIndex).getString(), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun HistorySection(data: GreenhouseDashboardUiModel, selected: GreenhouseMetric,
    selectedPeriod: GreenhouseHistoryPeriod, loading: Boolean, onAction: (GreenhouseUIEvent) -> Unit) {
    val resources = LocalGreenhouseResources.current
    val points = data.history.filter { it.metric == selected }
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(resources.history(data.measurementOrigin, selectedPeriod).getString(), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GreenhouseHistoryPeriod.entries.forEach { period ->
                    FilterChip(selected = period == selectedPeriod, enabled = !loading,
                        onClick = { onAction(GreenhouseUIEvent.OnHistoryPeriodSelected(period)) },
                        label = { Text(resources.historyPeriod(period).getString()) })
                }
            }
            Text((if (data.isPreviousMeasurement) resources.previousHistory else resources.historyHint(data.measurementOrigin)).getString(), style = MaterialTheme.typography.bodySmall)
            Text(resources.historyResolution(selectedPeriod).getString(), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GreenhouseMetric.entries.forEach { metric ->
                    FilterChip(selected = metric == selected,
                        onClick = { onAction(GreenhouseUIEvent.OnMetricSelected(metric)) },
                        label = { Text(resources.metric(metric).getString()) })
                }
            }
            val values = points.mapNotNull { it.value }
            if (loading && selectedPeriod != data.historyPeriod) {
                SectionSkeleton(Modifier.fillMaxWidth().height(160.dp))
            } else if (values.isEmpty()) {
                Text(resources.noHistory.getString())
            } else {
                HistoryChart(points, data.historyWindowEndMillis, data.historyPeriod,
                    resources.chartDescription.getString(resources.metric(selected).getString()))
                Text(resources.range.getString(selected.valueText(values.min().number()), selected.valueText(values.max().number())))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(data.historyStartTime ?: points.first().time, style = MaterialTheme.typography.bodySmall)
                    Text(data.historyEndTime ?: points.last().time, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun HistoryChart(points: List<GreenhouseChartPointUiModel>, end: Long?, period: GreenhouseHistoryPeriod, description: String) {
    val color = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(160.dp).semantics { contentDescription = description }) {
        val values = points.mapNotNull { it.value }
        if (values.isEmpty()) return@Canvas
        val minimum = values.min()
        val range = (values.max() - minimum).coerceAtLeast(1f)
        val inset = 8.dp.toPx()
        for (line in 0..3) {
            val y = inset + (size.height - 2 * inset) * line / 3
            drawLine(grid, Offset(inset, y), Offset(size.width - inset, y), 1.dp.toPx())
        }
        fun point(index: Int, value: Float) = Offset(
            inset + (size.width - 2 * inset) * HistoryChartGeometry.fraction(points[index].measuredAtMillis, index, points.size, end, period.hours),
            size.height - inset - (size.height - 2 * inset) * (value - minimum) / range,
        )
        points.forEachIndexed { index, sample ->
            sample.value?.let { value ->
                val position = point(index, value)
                if (index > 0) points[index - 1].value?.let { previous ->
                    if (HistoryChartGeometry.adjacent(points[index - 1].measuredAtMillis, sample.measuredAtMillis, period.bucketSeconds))
                        drawLine(color, point(index - 1, previous), position, 2.dp.toPx())
                }
                drawCircle(color, 2.dp.toPx(), position)
            }
        }
    }
}

@Composable
private fun CurrentWeatherSection(data: GreenhouseDashboardUiModel) {
    val resources = LocalGreenhouseResources.current
    val demo = data.weatherSource == WeatherDataSource.DEMO
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text((if (demo) resources.weather else resources.weatherLive).getString(), style = MaterialTheme.typography.titleMedium)
            data.weatherLocation?.let { Text(resources.weatherLocation.getString(it)) }
            data.weatherLatitude?.let { Text(resources.weatherLatitude.getString(it), style = MaterialTheme.typography.bodySmall) }
            data.weatherLongitude?.let { Text(resources.weatherLongitude.getString(it), style = MaterialTheme.typography.bodySmall) }
            data.weatherFailure?.let { Text(resources.weatherFailure(it).getString(), color = MaterialTheme.colorScheme.error) }
            val temperature = data.weatherTemperature
            val humidity = data.weatherHumidity
            if (temperature != null && humidity != null) {
                Text(resources.weatherNow.getString(temperature, humidity))
            } else Text(resources.weatherUnavailable.getString())
            data.weatherTime?.let { Text(resources.measured.getString(it), style = MaterialTheme.typography.bodySmall) }
            Text((if (demo) resources.weatherHint else resources.weatherLiveHint).getString(), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ForecastCard(forecast: GreenhouseForecastUiModel) {
    val resources = LocalGreenhouseResources.current
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(forecast.time, style = MaterialTheme.typography.titleSmall)
                Text(forecast.rainProbability?.let { resources.rain.getString(it.toString()) }
                    ?: resources.rainUnknown.getString(), style = MaterialTheme.typography.bodySmall)
            }
            Text(resources.celsius.getString(forecast.temperature), style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
private fun EventsSection(data: GreenhouseDashboardUiModel) {
    val resources = LocalGreenhouseResources.current
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(resources.events(data.measurementOrigin).getString(), style = MaterialTheme.typography.titleMedium)
            if (!data.eventsConfigured) Text(resources.eventsUnconfigured.getString())
            else if (data.isPreviousMeasurement && data.connectionStatus == null) Text(resources.previousEvents.getString())
            else if (data.measurementOrigin != MeasurementOrigin.DEMO) {
                if (data.serverEvents.isEmpty()) Text(resources.noServerEvents.getString())
                data.serverEvents.forEach { ServerEventCard(it) }
            } else if (data.events.isEmpty()) Text(resources.noEvents.getString())
            data.events.forEach { Text(resources.event(it).getString(), color = MaterialTheme.colorScheme.error) }
            if (data.eventsConfigured) Text((when (data.measurementOrigin) {
                MeasurementOrigin.DEMO -> resources.eventsHint
                MeasurementOrigin.SIMULATOR -> resources.serverEventsHint
                else -> resources.deviceEventsHint
            }).getString(), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun GreenhouseSkeleton(modifier: Modifier) {
    val resources = LocalGreenhouseResources.current
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(resources.loading.getString())
        repeat(2) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(2) { SectionSkeleton(Modifier.weight(1f).height(100.dp)) }
            }
        }
        SectionSkeleton(Modifier.fillMaxWidth().height(160.dp))
        SectionSkeleton(Modifier.fillMaxWidth().height(140.dp))
        SectionSkeleton(Modifier.fillMaxWidth().height(80.dp))
    }
}

@Composable
private fun SectionSkeleton(modifier: Modifier) {
    Card(modifier) { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest)) }
}

@Composable
private fun GreenhouseMetric.valueText(value: String): String {
    val resources = LocalGreenhouseResources.current
    return when (this) {
        GreenhouseMetric.AIR_TEMPERATURE, GreenhouseMetric.SOIL_TEMPERATURE -> resources.celsius.getString(value)
        GreenhouseMetric.AIR_HUMIDITY, GreenhouseMetric.SOIL_MOISTURE -> resources.percent.getString(value)
    }
}

private fun Float.number() = (round(this * 10) / 10).toString()
