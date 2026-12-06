package com.mkexp;

import org.junit.jupiter.api.Test;

import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MkExpPluginTest {

    @Test
    void bottleCalculationsAreAccurate() {
        assertEquals(0, MkExpPlugin.possibleBottles(0, 11));
        assertEquals(0, MkExpPlugin.possibleBottles(10, 11));
        assertEquals(1, MkExpPlugin.possibleBottles(11, 11));
        assertEquals(126, MkExpPlugin.possibleBottles(1395, 11));
        assertEquals(199, MkExpPlugin.possibleBottles(1395, 7));

        assertEquals(11, MkExpPlugin.xpNeededForNextBottle(0, 11));
        assertEquals(1, MkExpPlugin.xpNeededForNextBottle(10, 11));
        assertEquals(11, MkExpPlugin.xpNeededForNextBottle(11, 11));
        assertEquals(2, MkExpPlugin.xpNeededForNextBottle(1395, 11));

        assertEquals((long) Integer.MAX_VALUE * 11L, MkExpPlugin.xpCost(Integer.MAX_VALUE, 11));
    }

    @Test
    void rollExtractionRespectsFixedAndRangeCosts() {
        Random rng = new Random(42L);

        MkExpPlugin.RollResult fixed = MkExpPlugin.rollExtraction(100, 10, 11, 11, rng);
        assertEquals(9, fixed.bottles());
        assertEquals(99, fixed.xpSpent());

        MkExpPlugin.RollResult ranged = MkExpPlugin.rollExtraction(100, 20, 7, 11, rng);
        assertTrue(ranged.bottles() >= 9 && ranged.bottles() <= 14);
        assertTrue(ranged.xpSpent() >= ranged.bottles() * 7 && ranged.xpSpent() <= ranged.bottles() * 11);
        assertTrue(ranged.xpSpent() <= 100);

        MkExpPlugin.RollResult none = MkExpPlugin.rollExtraction(6, 5, 7, 11, rng);
        assertEquals(0, none.bottles());
        assertEquals(0, none.xpSpent());
    }

    @Test
    void polishPluralHandlesAllForms() {
        assertEquals("butelek", MkExpPlugin.polishPlural(0, "butelkę", "butelki", "butelek"));
        assertEquals("butelkę", MkExpPlugin.polishPlural(1, "butelkę", "butelki", "butelek"));
        assertEquals("butelki", MkExpPlugin.polishPlural(2, "butelkę", "butelki", "butelek"));
        assertEquals("butelki", MkExpPlugin.polishPlural(4, "butelkę", "butelki", "butelek"));
        assertEquals("butelek", MkExpPlugin.polishPlural(5, "butelkę", "butelki", "butelek"));
        assertEquals("butelek", MkExpPlugin.polishPlural(12, "butelkę", "butelki", "butelek"));
        assertEquals("butelek", MkExpPlugin.polishPlural(14, "butelkę", "butelki", "butelek"));
        assertEquals("butelek", MkExpPlugin.polishPlural(21, "butelkę", "butelki", "butelek"));
        assertEquals("butelki", MkExpPlugin.polishPlural(22, "butelkę", "butelki", "butelek"));
        assertEquals("butelki", MkExpPlugin.polishPlural(64, "butelkę", "butelki", "butelek"));
        assertEquals("butelek", MkExpPlugin.polishPlural(112, "butelkę", "butelki", "butelek"));
        assertEquals("butelki", MkExpPlugin.polishPlural(124, "butelkę", "butelki", "butelek"));
    }

    @Test
    void extractorRampConfigCalculatesNonLinearRates() {
        XpExtractorBlock.RampConfig ramp = XpExtractorBlock.RampConfig.DEFAULT;
        assertEquals(4.0, ramp.rateAt(0.0), 1e-9);
        assertEquals(19.0, ramp.rateAt(2.5), 1e-9); // ease-in: slower than linear midpoint (34.0)
        assertEquals(64.0, ramp.rateAt(5.0), 1e-9);
        assertEquals(64.0, ramp.rateAt(10.0), 1e-9);

        XpExtractorBlock.RampConfig linear = new XpExtractorBlock.RampConfig(4.0, 64.0, 5.0, 1.0);
        assertEquals(34.0, linear.rateAt(2.5), 1e-9);

        XpExtractorBlock.RampConfig instant = new XpExtractorBlock.RampConfig(4.0, 64.0, 0.0, 2.0);
        assertEquals(64.0, instant.rateAt(0.0), 1e-9);
    }

    @Test
    void crouchSessionAccumulatesFractionalAndAcceleratingBottles() {
        XpExtractorBlock.RampConfig ramp = XpExtractorBlock.RampConfig.DEFAULT;
        XpExtractorBlock.CrouchSession session = new XpExtractorBlock.CrouchSession();

        int prev = 0;
        int atFiveSeconds = 0;
        for (int pulse = 1; pulse <= 21; pulse++) {
            int got = session.nextPulseBottles(ramp, XpExtractorBlock.PULSE_SECONDS);
            if (pulse == 1) {
                assertEquals(1, got); // 4.0/s * 0.25s = 1 bottle on first pulse
            }
            assertTrue(got >= prev, "Pulse " + pulse + " should not decrease: " + got + " < " + prev);
            prev = got;
            if (pulse == 21) {
                atFiveSeconds = got;
            }
        }
        assertEquals(16, atFiveSeconds); // 64.0/s * 0.25s = 16 bottles per pulse at full ramp

        XpExtractorBlock.RampConfig constant = new XpExtractorBlock.RampConfig(16.0, 16.0, 5.0, 2.0);
        XpExtractorBlock.CrouchSession constantSession = new XpExtractorBlock.CrouchSession();
        for (int i = 0; i < 8; i++) {
            assertEquals(4, constantSession.nextPulseBottles(constant, XpExtractorBlock.PULSE_SECONDS));
        }

        XpExtractorBlock.RampConfig slow = new XpExtractorBlock.RampConfig(1.0, 1.0, 5.0, 2.0);
        XpExtractorBlock.CrouchSession slowSession = new XpExtractorBlock.CrouchSession();
        assertEquals(0, slowSession.nextPulseBottles(slow, XpExtractorBlock.PULSE_SECONDS));
        assertEquals(0, slowSession.nextPulseBottles(slow, XpExtractorBlock.PULSE_SECONDS));
        assertEquals(0, slowSession.nextPulseBottles(slow, XpExtractorBlock.PULSE_SECONDS));
        assertEquals(1, slowSession.nextPulseBottles(slow, XpExtractorBlock.PULSE_SECONDS));
    }

    @Test
    void extractorPositionPacking() {
        long a = XpExtractorBlock.packLocalPos(-1, -64, -1);
        long b = XpExtractorBlock.packLocalPos(-1, -63, -1);
        long c = XpExtractorBlock.packLocalPos(0, -64, -1);
        long d = XpExtractorBlock.packLocalPos(-1, 319, -1);
        long e = XpExtractorBlock.packLocalPos(15, -64, 15);

        assertEquals(a, e);
        assertEquals(4, Set.of(a, b, c, d).size());
    }
}
