package com.jing.sakura.auth

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class TrialEndTest {
    @Test fun endOfMonthUsesOneCalendarMonthIncludingLeapYears() {
        fun date(ymd: String) = Instant.parse(ymd + "T12:54:30Z").toEpochMilli()
        assertEquals(date("2024-02-29"), trialEnd(date("2024-01-31")))
        assertEquals(date("2025-02-28"), trialEnd(date("2025-01-31")))
        assertEquals(date("2027-01-14"), trialEnd(date("2026-12-14")))
    }
}
