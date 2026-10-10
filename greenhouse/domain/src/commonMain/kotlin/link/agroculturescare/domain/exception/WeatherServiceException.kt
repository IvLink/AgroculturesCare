package link.agroculturescare.domain.exception

import link.agroculturescare.core.error.BusinessException
import link.agroculturescare.greenhouse.model.WeatherFailure

/** No raw request URL/provider message: appid is part of the query string. */
class WeatherServiceException(val failure: WeatherFailure) : BusinessException.WarningException(
    cause = null,
    key = "weather.${failure.name.lowercase()}",
)
