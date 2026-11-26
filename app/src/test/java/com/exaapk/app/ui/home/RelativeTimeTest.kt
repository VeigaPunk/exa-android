package com.exaapk.app.ui.home

import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RelativeTimeTest {

    private val zone = ZoneId.of("Europe/Lisbon")
    private val now = ZonedDateTime.of(2025, 11, 21, 15, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0) =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun label(epochMillis: Long) = relativeTime(epochMillis, now, zone, Locale.US)

    @Test
    fun recentTimesCountUp() {
        assertEquals("Just now", label(now - 20_000))
        assertEquals("Just now", label(now + 5_000))
        assertEquals("12m ago", label(at(2025, 11, 21, 14, 48)))
        assertEquals("3h ago", label(at(2025, 11, 21, 12, 0)))
        assertEquals("22h ago", label(at(2025, 11, 20, 17, 0)))
    }

    @Test
    fun olderTimesUseDays() {
        assertEquals("Yesterday", label(at(2025, 11, 20, 9, 0)))
        assertEquals("4d ago", label(at(2025, 11, 17, 9, 0)))
        assertEquals("Nov 3", label(at(2025, 11, 3, 9, 0)))
        assertEquals("Dec 30, 2024", label(at(2024, 12, 30, 9, 0)))
    }

    @Test
    fun publishedDatesAtMidnightUtcGetDayLabels() {
        fun published(raw: String?) = publishedLabel(raw, now, zone, Locale.US)
        assertEquals("2h ago", published("2025-11-21T13:00:00.000Z"))
        assertEquals("Today", published("2025-11-21T00:00:00.000Z"))
        assertEquals("Yesterday", published("2025-11-20"))
        assertEquals("Nov 2", published("2025-11-02T00:00:00Z"))
        assertNull(published(null))
        assertNull(published("sometime last week"))
    }
}
