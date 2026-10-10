package link.agroculturescare.domain

import kotlin.time.Instant

fun interface GreenhouseClockProvider {
    fun now(): Instant
}
