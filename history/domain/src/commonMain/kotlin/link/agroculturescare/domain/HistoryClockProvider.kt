package link.agroculturescare.domain

import kotlin.time.Instant

fun interface HistoryClockProvider { fun now(): Instant }
