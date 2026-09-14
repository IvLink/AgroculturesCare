package link.agroculturescare.scan.domain

class DetectionStabilizer(private val requiredMatches: Int = 3) {
    private var previousName: String? = null
    private var matches = 0

    init {
        require(requiredMatches > 0)
    }

    fun accept(detection: DetectedDisease?): DetectedDisease? {
        if (detection == null) {
            reset()
            return null
        }
        matches = if (detection.name == previousName) matches + 1 else 1
        previousName = detection.name
        return detection.takeIf { matches >= requiredMatches }
    }

    fun reset() {
        previousName = null
        matches = 0
    }
}
