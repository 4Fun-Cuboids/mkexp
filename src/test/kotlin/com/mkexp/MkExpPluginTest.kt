package com.mkexp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Random

class MkExpPluginTest {

    @Test
    fun bottleCalculationsAreAccurate() {
        assertEquals(0, possibleBottles(0, 11))
        assertEquals(0, possibleBottles(10, 11))
        assertEquals(1, possibleBottles(11, 11))
        assertEquals(126, possibleBottles(1395, 11))
        assertEquals(199, possibleBottles(1395, 7))

        assertEquals(11, xpNeededForNextBottle(0, 11))
        assertEquals(1, xpNeededForNextBottle(10, 11))
        assertEquals(11, xpNeededForNextBottle(11, 11))
        assertEquals(2, xpNeededForNextBottle(1395, 11))

        assertEquals(Int.MAX_VALUE.toLong() * 11L, xpCost(Int.MAX_VALUE, 11))
    }

    @Test
    fun rollExtractionRespectsFixedAndRangeCosts() {
        val rng = Random(42L)

        val fixed = rollExtraction(100, 10, 11, 11, rng)
        assertEquals(9, fixed.bottles)
        assertEquals(99, fixed.xpSpent)

        val ranged = rollExtraction(100, 20, 7, 11, rng)
        assertTrue(ranged.bottles in 9..14)
        assertTrue(ranged.xpSpent in (ranged.bottles * 7)..(ranged.bottles * 11))
        assertTrue(ranged.xpSpent <= 100)

        val none = rollExtraction(6, 5, 7, 11, rng)
        assertEquals(0, none.bottles)
        assertEquals(0, none.xpSpent)
    }

    @Test
    fun polishPluralHandlesAllForms() {
        assertEquals("butelek", polishPlural(0, "butelkę", "butelki", "butelek"))
        assertEquals("butelkę", polishPlural(1, "butelkę", "butelki", "butelek"))
        assertEquals("butelki", polishPlural(2, "butelkę", "butelki", "butelek"))
        assertEquals("butelki", polishPlural(4, "butelkę", "butelki", "butelek"))
        assertEquals("butelek", polishPlural(5, "butelkę", "butelki", "butelek"))
        assertEquals("butelek", polishPlural(12, "butelkę", "butelki", "butelek"))
        assertEquals("butelek", polishPlural(14, "butelkę", "butelki", "butelek"))
        assertEquals("butelek", polishPlural(21, "butelkę", "butelki", "butelek"))
        assertEquals("butelki", polishPlural(22, "butelkę", "butelki", "butelek"))
        assertEquals("butelki", polishPlural(64, "butelkę", "butelki", "butelek"))
        assertEquals("butelek", polishPlural(112, "butelkę", "butelki", "butelek"))
        assertEquals("butelki", polishPlural(124, "butelkę", "butelki", "butelek"))
    }

    @Test
    fun extractorRampConfigCalculatesNonLinearRates() {
        val ramp = RampConfig.DEFAULT
        assertEquals(4.0, ramp.rateAt(0.0), 1e-9)
        assertEquals(8.0, ramp.rateAt(1.0), 1e-9)
        assertEquals(20.0, ramp.rateAt(2.0), 1e-9)
        assertEquals(104.0, ramp.rateAt(5.0), 1e-9)
        assertEquals(404.0, ramp.rateAt(10.0), 1e-9)

        val linear = RampConfig(4.0, 4.0, 1.0)
        assertEquals(14.0, linear.rateAt(2.5), 1e-9)

        val constant = RampConfig(16.0, 0.0, 2.0)
        assertEquals(16.0, constant.rateAt(0.0), 1e-9)
        assertEquals(16.0, constant.rateAt(10.0), 1e-9)
    }

    @Test
    fun crouchSessionAccumulatesFractionalAndAcceleratingBottles() {
        val ramp = RampConfig.DEFAULT
        val session = CrouchSession()

        var prev = 0
        var atFiveSeconds = 0
        var atEightSeconds = 0
        for (pulse in 1..33) {
            val got = session.nextPulseBottles(ramp, XpExtractorBlock.PULSE_SECONDS)
            if (pulse == 1) {
                assertEquals(1, got)
            }
            assertTrue(got >= prev, "Pulse $pulse should not decrease: $got < $prev")
            prev = got
            if (pulse == 21) atFiveSeconds = got
            if (pulse == 33) atEightSeconds = got
        }
        assertEquals(26, atFiveSeconds)
        assertEquals(65, atEightSeconds)

        val constant = RampConfig(16.0, 0.0, 2.0)
        val constantSession = CrouchSession()
        repeat(8) {
            assertEquals(4, constantSession.nextPulseBottles(constant, XpExtractorBlock.PULSE_SECONDS))
        }

        val slow = RampConfig(1.0, 0.0, 2.0)
        val slowSession = CrouchSession()
        assertEquals(0, slowSession.nextPulseBottles(slow, XpExtractorBlock.PULSE_SECONDS))
        assertEquals(0, slowSession.nextPulseBottles(slow, XpExtractorBlock.PULSE_SECONDS))
        assertEquals(0, slowSession.nextPulseBottles(slow, XpExtractorBlock.PULSE_SECONDS))
        assertEquals(1, slowSession.nextPulseBottles(slow, XpExtractorBlock.PULSE_SECONDS))

        val extremeSession = CrouchSession().apply { elapsedSeconds = 1e200 }
        val capped = extremeSession.nextPulseBottles(ramp, XpExtractorBlock.PULSE_SECONDS)
        assertEquals(Int.MAX_VALUE, capped)
        assertEquals(0.0, extremeSession.bottleCarry)
    }

    @Test
    fun extractorPositionPacking() {
        val a = packLocalPos(-1, -64, -1)
        val b = packLocalPos(-1, -63, -1)
        val c = packLocalPos(0, -64, -1)
        val d = packLocalPos(-1, 319, -1)
        val e = packLocalPos(15, -64, 15)

        assertEquals(a, e)
        assertEquals(4, setOf(a, b, c, d).size)
    }
}
