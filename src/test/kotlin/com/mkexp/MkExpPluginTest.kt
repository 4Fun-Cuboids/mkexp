package com.mkexp

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.configuration.file.YamlConfiguration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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

    @Test
    fun helpMessagesRenderMiniMessageAndInteractiveEvents() {
        val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("messages.yml"))
        val yaml = stream.bufferedReader(Charsets.UTF_8).use { YamlConfiguration.loadConfiguration(it) }
        val mm = MiniMessage.miniMessage()
        val plain = PlainTextComponentSerializer.plainText()
        val prefix = yaml.getString("prefix", "")!!

        fun render(key: String, vararg pairs: Pair<String, String>): Component {
            val resolvers = TagResolver.builder().resolver(Placeholder.parsed("prefix", prefix))
            for ((k, v) in pairs) resolvers.resolver(Placeholder.unparsed(k, v))
            return mm.deserialize(yaml.getString(key)!!, resolvers.build())
        }

        fun hasClickEvent(c: Component): Boolean =
            c.clickEvent() != null || c.children().any(::hasClickEvent)

        fun collectHovers(c: Component): List<String> {
            val here = (c.hoverEvent()?.value() as? Component)?.let { listOf(plain.serialize(it)) } ?: emptyList()
            return here + c.children().flatMap(::collectHovers)
        }

        val header = render("help-header", "version" to "1.0.0", "xp_per_bottle" to "11")
        assertEquals("XP | MkExp v1.0.0 · 11 XP/butelkę", plain.serialize(header))

        val divider = render("help-divider")
        assertTrue(plain.serialize(divider).isNotEmpty())
        fun hasDarkGrayStrikethrough(
            c: Component,
            inheritedDarkGray: Boolean = false,
            inheritedStrike: Boolean = false,
        ): Boolean {
            val darkGray = c.color()?.let { it == NamedTextColor.DARK_GRAY } ?: inheritedDarkGray
            val strike = when (c.decoration(TextDecoration.STRIKETHROUGH)) {
                TextDecoration.State.TRUE -> true
                TextDecoration.State.FALSE -> false
                TextDecoration.State.NOT_SET -> inheritedStrike
            }
            return (darkGray && strike) || c.children().any { hasDarkGrayStrikethrough(it, darkGray, strike) }
        }
        assertTrue(hasDarkGrayStrikethrough(divider))

        val getXp = render("help-getxp")
        assertTrue(plain.serialize(getXp).contains("/getxp <ilość>"))
        assertTrue(hasClickEvent(getXp))
        assertTrue(collectHovers(getXp).isNotEmpty())

        for (key in listOf("help-getxpmax", "help-getxpinfo", "help-extractor-cmd", "help-jacuzzi-cmd", "help-reload-cmd")) {
            val rendered = render(key)
            assertTrue(hasClickEvent(rendered), "$key should have click event")
            assertTrue(collectHovers(rendered).isNotEmpty(), "$key should have hover event")
        }

        val extractorCmd = render("help-extractor-cmd")
        val extractorPlain = plain.serialize(extractorCmd)
        assertTrue(extractorPlain.contains("🔒"))
        assertTrue(extractorPlain.contains("/getxpextractor"))
        assertTrue(collectHovers(extractorCmd).joinToString("\n").contains("mkexp.admin"))

        val jacuzziCmd = render("help-jacuzzi-cmd")
        val jacuzziPlain = plain.serialize(jacuzziCmd)
        assertTrue(jacuzziPlain.contains("🔒"))
        assertTrue(jacuzziPlain.contains("/getxpjacuzzi"))
        assertTrue(collectHovers(jacuzziCmd).joinToString("\n").contains("mkexp.admin"))

        val reloadCmd = render("help-reload-cmd")
        val reloadPlain = plain.serialize(reloadCmd)
        assertTrue(reloadPlain.contains("🔒"))
        assertTrue(reloadPlain.contains("/mkexp reload"))
        assertTrue(collectHovers(reloadCmd).joinToString("\n").contains("mkexp.admin"))

        val reloaded = render("reloaded", "xp_per_bottle" to "7-11")
        assertEquals("XP | Przeładowano konfigurację i wiadomości (7-11 XP/butelkę).", plain.serialize(reloaded))

        val tip = render("help-extractor-tip")
        val tipHoverText = collectHovers(tip).joinToString("\n")
        assertTrue(tipHoverText.contains("Stół rzemieślniczy:"))
        assertTrue(tipHoverText.contains("Szlam"))

        val jacuzziTip = render("help-jacuzzi-tip")
        val jacuzziTipHover = collectHovers(jacuzziTip).joinToString("\n")
        assertTrue(jacuzziTipHover.contains("Stół rzemieślniczy:"))
        assertTrue(jacuzziTipHover.contains("Pusta butelka"))

        val jacuzziActionbar = render("jacuzzi-actionbar", "xp" to "44", "rate" to "8", "total_xp" to "1 000")
        assertEquals("+44 XP (8/s) | Masz 1 000 XP", plain.serialize(jacuzziActionbar))
    }

    @Test
    fun rollAbsorptionRespectsFixedAndRangeCosts() {
        val rng = Random(42L)
        assertEquals(110L, rollAbsorption(10, 11, 11, rng))

        val ranged = rollAbsorption(20, 7, 11, rng)
        assertTrue(ranged in (20L * 7)..(20L * 11))

        assertEquals(0L, rollAbsorption(0, 7, 11, rng))
        assertEquals(0L, rollAbsorption(-3, 7, 11, rng))
        assertEquals(Int.MAX_VALUE.toLong() * 11L, rollAbsorption(Int.MAX_VALUE, 11, 11, rng))
    }

    @Test
    fun missingKeysInUserMessagesFallBackToDefaults() {
        val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("messages.yml"))
        val bundled = stream.bufferedReader(Charsets.UTF_8).use { YamlConfiguration.loadConfiguration(it) }
        val userYaml = YamlConfiguration().apply { setDefaults(bundled) }

        val template = userYaml.getString("help-header") ?: "help-header"
        val prefix = userYaml.getString("prefix") ?: ""
        val rendered = MiniMessage.miniMessage().deserialize(
            template,
            TagResolver.builder()
                .resolver(Placeholder.parsed("prefix", prefix))
                .resolver(Placeholder.unparsed("version", "1.0.0"))
                .resolver(Placeholder.unparsed("xp_per_bottle", "11"))
                .build()
        )
        assertEquals("XP | MkExp v1.0.0 · 11 XP/butelkę", PlainTextComponentSerializer.plainText().serialize(rendered))
        assertFalse(userYaml.getString("help-divider").isNullOrEmpty())
        assertFalse(userYaml.getString("jacuzzi-name").isNullOrEmpty())
        assertFalse(userYaml.getString("help-jacuzzi-cmd").isNullOrEmpty())
        assertFalse(userYaml.getString("help-jacuzzi-tip").isNullOrEmpty())
        assertFalse(userYaml.getString("reloaded").isNullOrEmpty())
        assertFalse(userYaml.getString("help-reload-cmd").isNullOrEmpty())
    }

    @Test
    fun helpCommandKeysFilterAdminCommandsByPermission() {
        val playerPerms = setOf("mkexp.help", "mkexp.getxp", "mkexp.getxpmax", "mkexp.getxpinfo")
        val playerKeys = helpCommandKeys { it in playerPerms }
        assertEquals(
            listOf("help-getxp", "help-getxpmax", "help-getxpinfo", "help-extractor-tip", "help-jacuzzi-tip"),
            playerKeys
        )
        assertFalse("help-extractor-cmd" in playerKeys)
        assertFalse("help-jacuzzi-cmd" in playerKeys)
        assertFalse("help-reload-cmd" in playerKeys)

        val adminWithPlayerPerms = playerPerms + "mkexp.admin"
        assertEquals(
            listOf(
                "help-getxp", "help-getxpmax", "help-getxpinfo",
                "help-extractor-cmd", "help-jacuzzi-cmd", "help-reload-cmd",
                "help-extractor-tip", "help-jacuzzi-tip"
            ),
            helpCommandKeys { it in adminWithPlayerPerms }
        )

        val adminOnlyPerms = setOf("mkexp.admin")
        assertEquals(
            listOf("help-extractor-cmd", "help-jacuzzi-cmd", "help-reload-cmd", "help-extractor-tip", "help-jacuzzi-tip"),
            helpCommandKeys { it in adminOnlyPerms }
        )

        val helpOnlyPerms = setOf("mkexp.help")
        assertEquals(emptyList<String>(), helpCommandKeys { it in helpOnlyPerms })
    }
}
