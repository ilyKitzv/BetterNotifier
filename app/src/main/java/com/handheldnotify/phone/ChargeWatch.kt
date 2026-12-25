package com.handheldnotify.phone

/** One battery report from the system. */
internal data class BatteryReading(val percent: Int, val plugged: Boolean, val full: Boolean)

/**
 * Decides when "the console is charged" is news: once per charge, when the level is seen
 * rising to the threshold.
 */
internal enum class ChargePhase {
    /** On battery. */
    IDLE,

    /** Plugged in, below the threshold. */
    CHARGING,

    /** The threshold was reached and the phone has not been told yet. */
    REACHED,

    /** Nothing more to say until the charger is unplugged. */
    DONE;

    fun next(reading: BatteryReading, threshold: Int): ChargePhase {
        // The system can call the battery full below 100% when charging is limited.
        val reached = reading.full || reading.percent >= threshold
        return when {
            !reading.plugged -> IDLE
            this == REACHED || this == DONE -> this
            // Already charged when it was plugged in: that is not news.
            this == IDLE -> if (reached) DONE else CHARGING
            else -> if (reached) REACHED else CHARGING
        }
    }
}

/** Seconds to wait before trying again after [failures] failed attempts in a row. */
internal fun retryDelaySeconds(failures: Int): Long =
    if (failures <= 0) 0 else minOf(600L, 15L shl minOf(failures - 1, 6))
