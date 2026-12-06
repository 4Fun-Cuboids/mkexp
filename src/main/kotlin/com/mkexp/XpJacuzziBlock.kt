package com.mkexp

import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Container
import org.bukkit.block.Hopper
import org.bukkit.block.data.Waterlogged
import org.bukkit.block.data.type.Hopper as HopperData
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import java.util.ArrayDeque
import java.util.concurrent.ThreadLocalRandom
import java.util.random.RandomGenerator
import kotlin.math.roundToLong

internal data class HopperInputSources(
    val hasAttachedHopper: Boolean,
    val inventories: List<Inventory>,
)

/**
 * Convenience block crafted with 4 Glass Bottles, 4 Stone, and 1 Slimeball/Slime Block.
 * Placed underwater with hopper(s) feeding Experience Bottles from the side; crouching in water
 * restores XP back to the player with bubble and green particle effects.
 */
class XpJacuzziBlock(plugin: MkExpPlugin) : CustomXpBlock(
    plugin = plugin,
    blockMaterial = BLOCK_MATERIAL,
    itemKeyName = "xp_jacuzzi",
    chunkBlocksKeyName = "xp_jacuzzi_blocks",
    recipeGroup = "mkexp_jacuzzi",
    bottleIngredient = Material.GLASS_BOTTLE,
    nameMessageKey = "jacuzzi-name",
    loreMessageKey = "jacuzzi-lore"
) {

    override fun tickSneakingPlayers() {
        val ramp = plugin.jacuzziRampConfig

        for (player in plugin.server.onlinePlayers) {
            val playerId = player.uniqueId
            if (!player.isSneaking || !player.hasPermission("mkexp.getxp")) {
                sessions.remove(playerId)
                continue
            }

            val jacuzzi = findJacuzziUnderPlayer(player)
            if (jacuzzi == null) {
                sessions.remove(playerId)
                val dry = getBlockUnderFeet(player)
                if (dry != null && dry.type == BLOCK_MATERIAL && isTrackedBlock(dry) &&
                    !isWaterBlock(dry.getRelative(BlockFace.UP))
                ) {
                    player.sendActionBar(plugin.renderMessage("jacuzzi-needs-water"))
                }
                continue
            }

            val sources = resolveHopperInputs(jacuzzi)
            if (!sources.hasAttachedHopper) {
                sessions.remove(playerId)
                player.sendActionBar(plugin.renderMessage("jacuzzi-no-hopper"))
                continue
            }
            if (sources.inventories.isEmpty()) {
                sessions.remove(playerId)
                continue
            }
            if (!hasExperienceBottles(sources.inventories)) {
                sessions.remove(playerId)
                player.sendActionBar(plugin.renderMessage("jacuzzi-no-bottles"))
                continue
            }

            val currentXp = player.currentXp()
            val maxSafeBottles = (Int.MAX_VALUE - currentXp) / plugin.maxXpPerBottle
            if (maxSafeBottles <= 0) {
                sessions.remove(playerId)
                continue
            }

            val session = sessions.getOrPut(playerId) { CrouchSession() }
            val rate = ramp.rateAt(session.elapsedSeconds)
            val desired = session.nextPulseBottles(ramp, PULSE_SECONDS)
            if (desired <= 0) continue

            val consumed = consumeExperienceBottles(sources.inventories, minOf(desired, maxSafeBottles))
            if (consumed <= 0) {
                sessions.remove(playerId)
                player.sendActionBar(plugin.renderMessage("jacuzzi-no-bottles"))
                continue
            }
            if (consumed < desired) {
                session.bottleCarry = 0.0
            }

            val xpGained = rollAbsorption(consumed, plugin.minXpPerBottle, plugin.maxXpPerBottle, ThreadLocalRandom.current())
            val newXp = (currentXp.toLong() + xpGained).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            player.setExperienceLevelAndProgress(newXp)

            val world = jacuzzi.world
            world.spawnParticle(
                Particle.BUBBLE_COLUMN_UP,
                jacuzzi.location.add(0.5, 1.25, 0.5),
                minOf(20, 6 + consumed / 4), 0.3, 0.2, 0.3, 0.02
            )
            world.spawnParticle(
                Particle.BUBBLE_POP,
                jacuzzi.location.add(0.5, 1.85, 0.5),
                minOf(12, 3 + consumed / 8), 0.35, 0.08, 0.35, 0.02
            )
            world.spawnParticle(
                Particle.HAPPY_VILLAGER,
                jacuzzi.location.add(0.5, 1.5, 0.5),
                minOf(14, 3 + consumed / 8), 0.35, 0.3, 0.35, 0.0
            )

            player.playSound(
                player.location,
                Sound.BLOCK_BUBBLE_COLUMN_BUBBLE_POP,
                0.6f,
                minOf(1.5f, 0.9f + 0.01f * minOf(consumed, 60))
            )
            val xpVolume = when {
                consumed >= 64 -> 0.55f
                consumed >= 8 -> 0.7f
                else -> 0.5f
            }
            player.playSound(
                player.location,
                soundForAmount(consumed),
                xpVolume,
                minOf(1.8f, 0.9f + 0.015f * minOf(consumed, 60))
            )

            player.sendActionBar(
                plugin.renderMessage(
                    "jacuzzi-actionbar",
                    "xp" to fmt(xpGained),
                    "bottles" to fmt(consumed),
                    "bottle_word" to plugin.bottleWord(consumed),
                    "total_xp" to fmt(player.currentXp()),
                    "rate" to fmt(rate.roundToLong())
                )
            )
        }
    }

    private fun findJacuzziUnderPlayer(player: Player): Block? {
        val feet = player.location.block
        if (!isWaterBlock(feet)) return null
        val down1 = feet.getRelative(BlockFace.DOWN)
        if (down1.type == BLOCK_MATERIAL && isTrackedBlock(down1)) return down1
        if (isWaterBlock(down1)) {
            val down2 = down1.getRelative(BlockFace.DOWN)
            if (down2.type == BLOCK_MATERIAL && isTrackedBlock(down2)) return down2
        }
        return null
    }

    companion object {
        val BLOCK_MATERIAL = Material.PRISMARINE_BRICKS
    }
}

private val HORIZONTAL_FACES = arrayOf(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)
private const val MAX_HOPPERS = 16

internal fun isWaterBlock(block: Block): Boolean =
    block.type == Material.WATER || (block.blockData as? Waterlogged)?.isWaterlogged == true

internal fun resolveHopperInputs(jacuzziBlock: Block): HopperInputSources {
    var hasAttachedHopper = false
    val visitedHoppers = HashSet<Block>()
    val queue = ArrayDeque<Block>()
    val seenLocations = HashSet<Location>()
    val inventories = ArrayList<Inventory>()

    for (face in HORIZONTAL_FACES) {
        val adj = jacuzziBlock.getRelative(face)
        if (!adj.chunk.isLoaded || adj.type != Material.HOPPER) continue
        val hopperData = adj.blockData as HopperData
        if (hopperData.facing == face.oppositeFace) {
            hasAttachedHopper = true
            if (hopperData.isEnabled && visitedHoppers.size < MAX_HOPPERS && visitedHoppers.add(adj)) {
                queue.addLast(adj)
            }
        }
    }

    while (queue.isNotEmpty()) {
        val hopperBlock = queue.removeFirst()
        val hopperInv = (hopperBlock.getState(false) as? Hopper)?.inventory
        if (hopperInv != null && seenLocations.add(hopperInv.location ?: hopperBlock.location)) {
            inventories.add(hopperInv)
        }

        val above = hopperBlock.getRelative(BlockFace.UP)
        if (above.chunk.isLoaded) {
            if (above.type == Material.HOPPER) {
                val aboveData = above.blockData as HopperData
                if (aboveData.isEnabled && aboveData.facing == BlockFace.DOWN &&
                    visitedHoppers.size < MAX_HOPPERS && visitedHoppers.add(above)
                ) {
                    queue.addLast(above)
                }
            } else {
                val state = above.getState(false)
                if (isStorageContainer(state)) {
                    val containerInv = (state as Container).inventory
                    if (seenLocations.add(containerInv.location ?: above.location)) {
                        inventories.add(containerInv)
                    }
                }
            }
        }

        for (face in HORIZONTAL_FACES) {
            val side = hopperBlock.getRelative(face)
            if (!side.chunk.isLoaded || side.type != Material.HOPPER) continue
            val sideData = side.blockData as HopperData
            if (sideData.isEnabled && sideData.facing == face.oppositeFace &&
                visitedHoppers.size < MAX_HOPPERS && visitedHoppers.add(side)
            ) {
                queue.addLast(side)
            }
        }
    }

    return HopperInputSources(hasAttachedHopper, inventories)
}

internal fun hasExperienceBottles(inventories: List<Inventory>): Boolean {
    val plain = ItemStack.of(Material.EXPERIENCE_BOTTLE)
    return inventories.any { inv ->
        inv.storageContents.any { stack -> stack != null && !stack.isEmpty && stack.isSimilar(plain) }
    }
}

internal fun consumeExperienceBottles(inventories: List<Inventory>, requested: Int): Int {
    if (requested <= 0) return 0
    val plain = ItemStack.of(Material.EXPERIENCE_BOTTLE)
    var remaining = requested

    for (inv in inventories) {
        val contents = inv.storageContents
        for (i in contents.indices) {
            val stack = contents[i] ?: continue
            if (stack.isEmpty || !stack.isSimilar(plain)) continue
            val take = minOf(remaining, stack.amount)
            inv.setItem(i, if (take >= stack.amount) null else stack.apply { amount -= take })
            remaining -= take
            if (remaining <= 0) return requested
        }
    }
    return requested - remaining
}

internal fun rollAbsorption(
    bottles: Int,
    minXpPerBottle: Int,
    maxXpPerBottle: Int,
    random: RandomGenerator,
): Long {
    if (bottles <= 0) return 0L
    if (minXpPerBottle == maxXpPerBottle) return bottles.toLong() * minXpPerBottle

    var total = 0L
    repeat(bottles) {
        total += random.nextInt(minXpPerBottle, maxXpPerBottle + 1)
    }
    return total
}
