package com.mkexp

import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Container
import org.bukkit.block.Hopper
import org.bukkit.block.data.type.Hopper as HopperData
import org.bukkit.inventory.Inventory
import kotlin.math.roundToLong

/**
 * Convenience block crafted from 4 Experience Bottles, 4 Stone, and 1 Slimeball/Slime Block in the center.
 * Standing and crouching converts XP at a configurable accelerating rate into a hopper-connected chest or player inventory.
 */
class XpExtractorBlock(plugin: MkExpPlugin) : CustomXpBlock(
    plugin = plugin,
    blockMaterial = BLOCK_MATERIAL,
    itemKeyName = "xp_extractor",
    chunkBlocksKeyName = "xp_extractor_blocks",
    recipeGroup = "mkexp_extractor",
    bottleIngredient = Material.EXPERIENCE_BOTTLE,
    nameMessageKey = "extractor-name",
    loreMessageKey = "extractor-lore"
) {

    override fun tickSneakingPlayers() {
        val ramp = plugin.extractorRampConfig

        for (player in plugin.server.onlinePlayers) {
            val playerId = player.uniqueId
            if (!player.isSneaking || !player.hasPermission("mkexp.getxp")) {
                sessions.remove(playerId)
                continue
            }

            val standingOn = getBlockUnderFeet(player)
            if (standingOn == null || standingOn.type != BLOCK_MATERIAL || !isTrackedBlock(standingOn)) {
                sessions.remove(playerId)
                continue
            }

            val xp = player.currentXp()
            if (xp < plugin.minXpPerBottle) {
                sessions.remove(playerId)
                continue
            }

            val hopperOutput = resolveHopperOutput(standingOn)
            val destination = hopperOutput ?: player.inventory
            val space = destination.availableBottleSpace()
            if (space <= 0) {
                sessions.remove(playerId)
                player.sendActionBar(plugin.renderMessage(if (hopperOutput != null) "extractor-container-full" else "extractor-no-space"))
                continue
            }

            val session = sessions.getOrPut(playerId) { CrouchSession() }
            val rate = ramp.rateAt(session.elapsedSeconds)
            val desired = session.nextPulseBottles(ramp, PULSE_SECONDS)
            if (desired <= 0) continue

            val extracted = plugin.extractBottles(player, xp, minOf(desired, space), destination).bottles
            if (extracted <= 0) {
                sessions.remove(playerId)
                continue
            }
            if (extracted < desired) {
                session.bottleCarry = 0.0
            }

            val volume = when {
                extracted >= 64 -> 0.6f
                extracted >= 8 -> 0.8f
                else -> 0.5f
            }
            val pitch = minOf(1.8f, 0.9f + 0.015f * minOf(extracted, 60))
            val particles = minOf(12, 2 + extracted / 8)
            player.playSound(player.location, soundForAmount(extracted), volume, pitch)
            standingOn.world.spawnParticle(
                Particle.HAPPY_VILLAGER,
                standingOn.location.add(0.5, 1.05, 0.5),
                particles, 0.25, 0.05, 0.25, 0.0
            )
            player.sendActionBar(
                plugin.renderMessage(
                    "extractor-actionbar",
                    "bottles" to fmt(extracted),
                    "bottle_word" to plugin.bottleWord(extracted),
                    "remaining_xp" to fmt(player.currentXp()),
                    "rate" to fmt(rate.roundToLong())
                )
            )
        }
    }

    companion object {
        val BLOCK_MATERIAL = Material.CHISELED_STONE_BRICKS
        const val PULSE_SECONDS = CustomXpBlock.PULSE_SECONDS
    }
}

internal fun resolveHopperOutput(extractorBlock: Block): Inventory? {
    var current = extractorBlock.getRelative(BlockFace.DOWN)
    if (current.type != Material.HOPPER) return null

    val visited = HashSet<Block>()
    var lastHopper: Block? = null
    repeat(16) {
        if (!current.chunk.isLoaded || current.type != Material.HOPPER || !visited.add(current)) {
            return (lastHopper?.getState(false) as? Hopper)?.inventory
        }
        val hopperData = current.blockData as HopperData
        if (!hopperData.isEnabled) {
            return (lastHopper?.getState(false) as? Hopper)?.inventory
        }
        lastHopper = current
        val next = current.getRelative(hopperData.facing)
        if (!next.chunk.isLoaded) {
            return (lastHopper.getState(false) as? Hopper)?.inventory
        }
        if (next.type == Material.HOPPER) {
            current = next
            return@repeat
        }
        val state = next.getState(false)
        if (isStorageContainer(state)) {
            return (state as Container).inventory
        }
        return (lastHopper.getState(false) as? Hopper)?.inventory
    }

    return (lastHopper?.getState(false) as? Hopper)?.inventory
}
