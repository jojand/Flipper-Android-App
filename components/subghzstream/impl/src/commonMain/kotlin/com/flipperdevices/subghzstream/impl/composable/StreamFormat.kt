package com.flipperdevices.subghzstream.impl.composable

import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

private const val BYTES_IN_KILOBYTE = 1000.0

/**
 * Always the English format, because the application has no other language
 */
internal fun formatCount(count: Long): String = String.format(Locale.US, "%,d", count)

internal fun formatKiloBytes(bytes: Long): String = String.format(Locale.US, "%.1f", bytes / BYTES_IN_KILOBYTE)

internal fun formatDuration(durationMs: Long): String =
    durationMs.milliseconds.toComponents { hours, minutes, seconds, _ ->
        String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    }
