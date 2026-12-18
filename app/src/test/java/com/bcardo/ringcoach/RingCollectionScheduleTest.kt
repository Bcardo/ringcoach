package com.bcardo.ringcoach

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class RingCollectionScheduleTest {
    private val zone = ZoneId.of("America/New_York")
    private val schedule = RingCollectionSchedule()
    @Test fun overnightWindowHasInclusiveStartAndExclusiveEnd() {
        assertFalse(schedule.allows(Instant.parse("2026-12-18T03:59:59Z"), zone))
        assertTrue(schedule.allows(Instant.parse("2026-12-18T04:00:00Z"), zone))
        assertTrue(schedule.allows(Instant.parse("2026-12-18T13:59:59Z"), zone))
        assertFalse(schedule.allows(Instant.parse("2026-12-18T14:00:00Z"), zone))
        assertTrue(schedule.copy(nightOnly = false).allows(Instant.parse("2026-12-18T18:00:00Z"), zone))
    }
    @Test fun timezoneAndDaylightSavingsUseLocalHours() {
        assertEquals(Instant.parse("2026-03-08T13:00:00Z"), schedule.nextBoundary(Instant.parse("2026-03-08T05:00:00Z"), zone))
        assertEquals(Instant.parse("2026-11-01T14:00:00Z"), schedule.nextBoundary(Instant.parse("2026-11-01T04:00:00Z"), zone))
        assertFalse(schedule.allows(Instant.parse("2026-12-18T04:00:00Z"), ZoneId.of("Asia/Shanghai")))
    }
    @Test fun daytimeWindowAndNextStart() {
        val daytime = RingCollectionSchedule(true, 9 * 60, 17 * 60)
        assertTrue(daytime.allows(Instant.parse("2026-12-18T14:00:00Z"), zone))
        assertFalse(daytime.allows(Instant.parse("2026-12-18T22:00:00Z"), zone))
        assertEquals(Instant.parse("2026-12-19T04:00:00Z"), schedule.nextBoundary(Instant.parse("2026-12-18T14:00:00Z"), zone))
    }
}
