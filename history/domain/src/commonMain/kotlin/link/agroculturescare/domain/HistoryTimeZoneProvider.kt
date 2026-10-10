package link.agroculturescare.domain

import kotlinx.datetime.TimeZone

fun interface HistoryTimeZoneProvider { fun current(): TimeZone }
