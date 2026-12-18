package com.bcardo.ringcoach

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** Local wall-clock hours, including overnight windows and timezone/DST changes. */
internal data class RingCollectionSchedule(
    val nightOnly: Boolean = true,
    val startMinute: Int = 23 * 60,
    val endMinute: Int = 9 * 60,
) {
    init {
        require(startMinute in 0..1439 && endMinute in 0..1439 && startMinute != endMinute)
    }

    fun allows(at: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (!nightOnly) return true
        val local = at.atZone(zone)
        val minute = local.hour * 60 + local.minute
        return if (startMinute < endMinute) minute >= startMinute && minute < endMinute
        else minute >= startMinute || minute < endMinute
    }

    fun label(): String = "%02d:%02d–%02d:%02d".format(startMinute / 60, startMinute % 60, endMinute / 60, endMinute % 60)

    fun nextBoundary(at: Instant, zone: ZoneId = ZoneId.systemDefault()): Instant {
        val date = at.atZone(zone).toLocalDate()
        return (0L..2L).flatMap { day ->
            listOf(startMinute, endMinute).map { minute ->
                date.plusDays(day).atTime(LocalTime.of(minute / 60, minute % 60)).atZone(zone).toInstant()
            }
        }.filter { it > at }.min()
    }
}
