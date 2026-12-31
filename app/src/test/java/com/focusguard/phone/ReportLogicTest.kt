package com.focusguard.phone

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReportLogicTest {
    @Test
    fun tenMinutesDoesNotEarnStrikeWhenDailyGoalIsNinetyMinutes() {
        val today = LocalDate.of(2027, 1, 1)
        val focus = mapOf(today to 10)

        assertEquals(0, SessionClock.consecutiveGoalDays(focus, today, 90))
    }

    @Test
    fun strikeRequiresFullDailyGoalAndCountsConsecutiveDays() {
        val today = LocalDate.of(2027, 1, 1)
        val focus = mapOf(
            today to 90,
            today.minusDays(1) to 120,
            today.minusDays(2) to 89,
            today.minusDays(3) to 180,
        )

        assertEquals(2, SessionClock.consecutiveGoalDays(focus, today, 90))
    }

    @Test
    fun incompleteTodayKeepsYesterdayGoalStreakUntilDayEnds() {
        val today = LocalDate.of(2027, 1, 1)
        val focus = mapOf(today to 10, today.minusDays(1) to 90)

        assertEquals(1, SessionClock.consecutiveGoalDays(focus, today, 90))
    }

    @Test
    fun backgroundDnsDomainsAreNotReportableAttempts() {
        assertFalse(SessionClock.isReportableAttemptKey("website:whatsapp.net"))
        assertFalse(SessionClock.isReportableAttemptKey("website:facebook.com"))
        assertTrue(SessionClock.isReportableAttemptKey("com.whatsapp"))
        assertTrue(SessionClock.isReportableAttemptKey("com.android.settings"))
    }
}
