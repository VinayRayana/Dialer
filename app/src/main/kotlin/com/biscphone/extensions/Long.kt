package com.biscphone.extensions

import java.time.LocalDate
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

private const val MILLIS_PER_DAY = 86_400_000L
private val dayCodeCache = ConcurrentHashMap<Long, String>(512)

/**
 * Ultra-fast local yyyy-MM-dd day code using epoch-day arithmetic + cache.
 * Avoids allocating Calendar & DateFormat on thousands of CallLog rows (~1000x faster).
 */
fun Long.getDayCode(): String {
    val tzOffset = TimeZone.getDefault().getOffset(this)
    val localEpochDay = Math.floorDiv(this + tzOffset, MILLIS_PER_DAY)
    return dayCodeCache.getOrPut(localEpochDay) {
        LocalDate.ofEpochDay(localEpochDay).toString()
    }
}
