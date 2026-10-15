package link.agroculturescare.greenhouse.model

data class LoadGreenhouseParams(
    val scenario: GreenhouseScenario,
    val historyPeriod: GreenhouseHistoryPeriod = GreenhouseHistoryPeriod.DAY,
)
