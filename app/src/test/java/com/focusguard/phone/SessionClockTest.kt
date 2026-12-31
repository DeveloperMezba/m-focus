package com.focusguard.phone

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SessionClockTest {
    @Test fun sameBootCountdownUsesMonotonicDeadline() {
        val duration=5L*60L*60L*1000L
        assertEquals(duration,SessionClock.remainingOnSameBoot(9L*60L*60L*1000L,4L*60L*60L*1000L,duration))
    }
    @Test fun rebootRecoveryCapsImpossibleFutureDeadline() {
        val duration=8L*60L*60L*1000L; val now=2_000_000_000L
        assertEquals(duration,SessionClock.remainingAfterReboot(now+170L*60L*60L*1000L,now,duration))
    }
    @Test fun expiredSessionDoesNotBecomeActiveAfterReboot() {
        assertEquals(0L,SessionClock.remainingAfterReboot(1_000L,2_000L,8L*60L*60L*1000L))
    }
    @Test fun rebootRestoresElapsedPhaseWithoutLosingProgress() {
        val duration=5L*60L*60L*1000L; val remaining=2L*60L*60L*1000L; val now=15L*60L*1000L
        val start=SessionClock.restoredStartElapsed(now,duration,remaining)
        assertTrue(start<0L); assertEquals(3L*60L*60L*1000L,now-start)
    }
    @Test fun corruptElapsedDeadlineCannotExceedDuration() {
        val duration=60L*60L*1000L
        assertEquals(duration,SessionClock.remainingOnSameBoot(Long.MAX_VALUE,1L,duration))
    }
}
