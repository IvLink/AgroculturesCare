package link.agroculturescare.greenhouse.model

data class WeatherLocation(val latitude: Double, val longitude: Double, val name: String = "") {
    init {
        require(latitude.isFinite() && latitude in -90.0..90.0)
        require(longitude.isFinite() && longitude in -180.0..180.0)
    }
}
