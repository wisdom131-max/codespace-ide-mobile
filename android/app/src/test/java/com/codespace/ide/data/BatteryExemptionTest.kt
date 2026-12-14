package com.codespace.ide.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-14 (owner): ask for the exemption once, never nag, never ask when already exempt. */
class BatteryExemptionTest {

    @Test
    fun itAsksWhenExemptIsMissingAndNobodyHasAsked() {
        assertTrue(BatteryExemption.shouldAsk(exempt = false, alreadyAsked = false))
    }

    @Test
    fun anExemptAppIsNeverAsked() {
        assertFalse(BatteryExemption.shouldAsk(exempt = true, alreadyAsked = false))
        assertFalse(BatteryExemption.shouldAsk(exempt = true, alreadyAsked = true))
    }

    @Test
    fun aRefusalIsFinal() {
        assertFalse(
            "asking again after a refusal is the nagging this avoids",
            BatteryExemption.shouldAsk(exempt = false, alreadyAsked = true),
        )
    }
}
