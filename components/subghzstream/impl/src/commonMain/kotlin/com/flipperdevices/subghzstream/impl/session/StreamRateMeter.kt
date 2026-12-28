package com.flipperdevices.subghzstream.impl.session

import com.flipperdevices.subghzstream.impl.validator.StreamCounters
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val MS_IN_SECOND = 1000L
private val WINDOW = 2.seconds
private val NO_DATA_TIMEOUT = 5.seconds

/**
 * Speed is measured on a sliding window, because one refresh of the screen is too short for it
 */
internal class StreamRateMeter {
    private class Point(val time: Duration, val samples: Long, val bytes: Long)

    private val points = ArrayDeque<Point>()
    private var lastPackets = 0L
    private var lastPacketTime = Duration.ZERO

    /**
     * @param time since the start of the stream
     */
    fun update(counters: StreamCounters, time: Duration): StreamProgress {
        val packets = counters.packets + counters.damagedPackets + counters.repeatedPackets
        if (packets != lastPackets) {
            lastPackets = packets
            lastPacketTime = time
        }
        points.addLast(Point(time, counters.samples, counters.bytes))
        // The first point has to be outside of the window or exactly on its border
        while (points.size > 1 && time - points[1].time >= WINDOW) points.removeFirst()

        val first = points.first()
        val windowMs = (time - first.time).inWholeMilliseconds
        return StreamProgress(
            counters = counters,
            durationMs = time.inWholeMilliseconds,
            samplesPerSecond = perSecond(counters.samples - first.samples, windowMs),
            bytesPerSecond = perSecond(counters.bytes - first.bytes, windowMs),
            hasNoData = time - lastPacketTime >= NO_DATA_TIMEOUT
        )
    }

    private fun perSecond(value: Long, windowMs: Long): Long =
        if (windowMs > 0) value * MS_IN_SECOND / windowMs else 0
}
