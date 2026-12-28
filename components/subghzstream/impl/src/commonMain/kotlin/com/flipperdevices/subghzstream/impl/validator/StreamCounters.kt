package com.flipperdevices.subghzstream.impl.validator

/**
 * @param bytes size of all valid packets, headers included
 * @param lostOnFlipper samples which Flipper received, but didn't send
 * @param lostOverBluetooth samples from packets which are missing or damaged. It may be less than
 * the real number until the next valid packet or the end of the stream.
 * @param missingPackets packets which never arrived undamaged
 * @param repeatedPackets packets which arrived twice or too late to be used
 * @param overruns how many times the radio of Flipper was too fast, known only at the end
 */
data class StreamCounters(
    val samples: Long = 0,
    val bytes: Long = 0,
    val packets: Long = 0,
    val lostOnFlipper: Long = 0,
    val lostOverBluetooth: Long = 0,
    val missingPackets: Long = 0,
    val damagedPackets: Long = 0,
    val repeatedPackets: Long = 0,
    val overruns: Long = 0
) {
    val hasLoss: Boolean
        get() = lostOnFlipper > 0 || lostOverBluetooth > 0 || missingPackets > 0 ||
            damagedPackets > 0 || repeatedPackets > 0 || overruns > 0
}

sealed interface StreamVerdict {
    /**
     * Every sample received by the radio of Flipper is here
     */
    data object Complete : StreamVerdict

    /**
     * @param isMismatched nothing is known to be lost, but count or CRC32 of samples is wrong
     */
    data class Incomplete(val isMismatched: Boolean) : StreamVerdict

    /**
     * Flipper never reported the end, so it isn't known what it has sent
     */
    data object Unknown : StreamVerdict

    /**
     * Flipper stopped the stream because of an error
     */
    data class Failed(val status: Int) : StreamVerdict
}
