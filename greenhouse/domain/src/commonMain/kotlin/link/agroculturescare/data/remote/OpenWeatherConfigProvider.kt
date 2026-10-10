package link.agroculturescare.data.remote

fun interface OpenWeatherConfigProvider {
    fun get(): OpenWeatherConfig
}
