package link.agroculturescare.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import link.agroculturescare.data.remote.model.OpenWeatherCurrentResponse
import link.agroculturescare.data.remote.model.OpenWeatherForecastResponse
import link.agroculturescare.domain.exception.WeatherServiceException
import link.agroculturescare.greenhouse.model.WeatherFailure
import link.agroculturescare.mapper.toDomain

class OpenWeatherNetworkSourceImpl(
    private val client: HttpClient,
    private val configProvider: OpenWeatherConfigProvider,
) : OpenWeatherNetworkSource {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun current() = parse {
        json.decodeFromString<OpenWeatherCurrentResponse>(request("weather")).toDomain()
    }

    override suspend fun forecast() = parse {
        json.decodeFromString<OpenWeatherForecastResponse>(request("forecast")).toDomain()
    }

    private suspend fun request(endpoint: String): String {
        val config = configProvider.get()
        val location = config.location
        if (config.apiKey.isBlank() || location == null) throw WeatherServiceException(WeatherFailure.NOT_CONFIGURED)
        val response = try {
            client.get("https://api.openweathermap.org/data/2.5/$endpoint") {
                parameter("lat", location.latitude)
                parameter("lon", location.longitude)
                parameter("units", "metric")
                parameter("lang", "ru")
                parameter("appid", config.apiKey)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw WeatherServiceException(WeatherFailure.NETWORK)
        }
        when (response.status) {
            HttpStatusCode.OK -> return response.bodyAsText()
            HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden -> throw WeatherServiceException(WeatherFailure.AUTHORIZATION)
            HttpStatusCode.TooManyRequests -> throw WeatherServiceException(WeatherFailure.RATE_LIMIT)
            else -> throw WeatherServiceException(WeatherFailure.SERVICE)
        }
    }

    private suspend fun <T> parse(block: suspend () -> T): T = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (known: WeatherServiceException) {
        throw known
    } catch (_: Exception) {
        throw WeatherServiceException(WeatherFailure.INVALID_RESPONSE)
    }
}
