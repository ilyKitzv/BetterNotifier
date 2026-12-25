package com.handheldnotify.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargePhaseTest {

    private fun run(threshold: Int, vararg readings: BatteryReading, from: ChargePhase = ChargePhase.IDLE) =
        readings.fold(from) { phase, reading -> phase.next(reading, threshold) }

    private fun on(percent: Int, full: Boolean = false) = BatteryReading(percent, true, full)
    private fun off(percent: Int) = BatteryReading(percent, false, false)

    @Test
    fun `reaching the threshold is news once`() {
        assertEquals(ChargePhase.CHARGING, run(80, off(50), on(50), on(79)))
        assertEquals(ChargePhase.REACHED, run(80, on(50), on(80)))
        assertEquals(ChargePhase.REACHED, run(80, on(50), on(83)))
        // Playing while plugged in: the level wobbles around the threshold.
        assertEquals(ChargePhase.DONE, run(80, on(79), on(80), on(79), from = ChargePhase.DONE))
    }

    @Test
    fun `plugging in an already charged console is not news`() {
        assertEquals(ChargePhase.DONE, run(80, off(90), on(90), on(91)))
    }

    @Test
    fun `unplugging starts over`() {
        assertEquals(ChargePhase.IDLE, run(80, off(85), from = ChargePhase.REACHED))
        assertEquals(ChargePhase.REACHED, run(80, off(70), on(70), on(80), from = ChargePhase.DONE))
    }

    @Test
    fun `full counts even when the system limits charging below 100`() {
        assertEquals(ChargePhase.REACHED, run(100, on(60), on(80, full = true)))
    }

    @Test
    fun `a restart in the middle of a charge changes nothing`() {
        assertEquals(ChargePhase.REACHED, run(100, on(100), from = ChargePhase.CHARGING))
    }

    @Test
    fun `retries slow down but never stop`() {
        val delays = (0..100).map(::retryDelaySeconds)
        assertEquals(listOf(0L, 15L, 30L, 60L, 120L, 240L, 480L, 600L), delays.take(8))
        assertTrue(delays.drop(7).all { it == 600L })
    }
}
