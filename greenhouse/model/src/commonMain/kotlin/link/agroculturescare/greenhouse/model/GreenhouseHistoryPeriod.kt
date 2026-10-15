package link.agroculturescare.greenhouse.model

enum class GreenhouseHistoryPeriod(val hours: Int, val bucketSeconds: Int) {
    DAY(24, 300),
    WEEK(168, 1800),
}
