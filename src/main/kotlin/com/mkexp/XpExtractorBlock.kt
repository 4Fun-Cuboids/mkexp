package com.mkexp

import io.papermc.paper.event.server.ServerResourcesReloadedEvent
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.block.Barrel
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Chest
import org.bukkit.block.Container
import org.bukkit.block.Dispenser
import org.bukkit.block.Dropper
import org.bukkit.block.Hopper
import org.bukkit.block.ShulkerBox
import org.bukkit.block.data.type.Hopper as HopperData
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.server.ServerLoadEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import org.bukkit.inventory.ShapedRecipe
import org.bukkit.persistence.PersistentDataType
import java.util.UUID
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToLong

data class RampConfig(
    val startBottlesPerSecond: Double = DEFAULT_START_BPS,
    val acceleration: Double = DEFAULT_ACCELERATION,
    val exponent: Double = DEFAULT_EXPONENT,
) {
    fun rateAt(elapsedSeconds: Double): Double =
        startBottlesPerSecond + acceleration * elapsedSeconds.coerceAtLeast(0.0).pow(exponent)

    companion object {
        const val DEFAULT_START_BPS = 4.0
        const val DEFAULT_ACCELERATION = 4.0
        const val DEFAULT_EXPONENT = 2.0
        val DEFAULT = RampConfig()
    }
}

internal class CrouchSession {
    var elapsedSeconds = 0.0
    var bottleCarry = 0.0

    fun nextPulseBottles(config: RampConfig, pulseSeconds: Double): Int {
        val rate = config.rateAt(elapsedSeconds)
        elapsedSeconds += pulseSeconds
        bottleCarry += rate * pulseSeconds
        val whole = if (bottleCarry >= Int.MAX_VALUE) Int.MAX_VALUE else floor(bottleCarry + 1e-9).toInt()
        bottleCarry = if (bottleCarry.isFinite()) (bottleCarry - whole).coerceAtLeast(0.0) else 0.0
        return whole
    }
}

/**
 * Convenience block crafted from 4 Experience Bottles, 4 Stone, and 1 Slimeball/Slime Block in the center.
 * Standing and crouching converts XP at a configurable accelerating rate into a hopper-connected chest or player inventory.
 */
class XpExtractorBlock(private val plugin: MkExpPlugin) : Listener {

    private val itemKey = NamespacedKey(plugin, "xp_extractor")
    private val chunkBlocksKey = NamespacedKey(plugin, "xp_extractor_blocks")
    private val recipeKeys = listOf(
        NamespacedKey(plugin, "xp_extractor"),
        NamespacedKey(plugin, "xp_extractor_alt")
    )
    private val sessions = HashMap<UUID, CrouchSession>()

    fun register() {
        registerRecipes()
        plugin.server.pluginManager.registerEvents(this, plugin)
        discoverForOnlinePlayers()
        plugin.server.scheduler.runTaskTimer(plugin, Runnable(::tickSneakingPlayers), TICK_INTERVAL, TICK_INTERVAL)
    }

    private fun registerRecipes() {
        val result = createExtractorItem()
        val slimeChoice = RecipeChoice.MaterialChoice(Material.SLIME_BALL, Material.SLIME_BLOCK)
        val patterns = listOf(
            arrayOf("SES", "ELE", "SES"),
            arrayOf("ESE", "SLS", "ESE")
        )

        for ((key, pattern) in recipeKeys.zip(patterns)) {
            plugin.server.removeRecipe(key)
            val recipe = ShapedRecipe(key, result).apply {
                shape(*pattern)
                setIngredient('S', Material.STONE)
                setIngredient('E', Material.EXPERIENCE_BOTTLE)
                setIngredient('L', slimeChoice)
                group = "mkexp_extractor"
            }
            plugin.server.addRecipe(recipe)
        }
    }

    private fun discoverForOnlinePlayers() {
        for (player in plugin.server.onlinePlayers) {
            player.discoverRecipes(recipeKeys)
        }
    }

    @EventHandler
    fun onPlayerJoin(event: PlayerJoinEvent) {
        event.player.discoverRecipes(recipeKeys)
    }

    @EventHandler
    fun onPlayerQuit(event: PlayerQuitEvent) {
        sessions.remove(event.player.uniqueId)
    }

    @EventHandler
    fun onServerLoad(event: ServerLoadEvent) {
        if (recipeKeys.any { !plugin.server.hasRecipe(it) }) {
            registerRecipes()
            discoverForOnlinePlayers()
        }
    }

    @EventHandler
    fun onResourcesReloaded(event: ServerResourcesReloadedEvent) {
        registerRecipes()
        discoverForOnlinePlayers()
    }

    fun createExtractorItem(): ItemStack {
        val item = ItemStack.of(BLOCK_MATERIAL)
        val meta = item.itemMeta
        meta.displayName(plugin.renderMessage("extractor-name").decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE))
        meta.lore(listOf(plugin.renderMessage("extractor-lore").decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)))
        meta.setEnchantmentGlintOverride(true)
        meta.persistentDataContainer.set(itemKey, PersistentDataType.BYTE, 1)
        item.itemMeta = meta
        return item
    }

    private fun isExtractorItem(item: ItemStack?): Boolean =
        item != null && item.type == BLOCK_MATERIAL && item.hasItemMeta() &&
            item.itemMeta.persistentDataContainer.has(itemKey, PersistentDataType.BYTE)

    private fun tickSneakingPlayers() {
        val ramp = plugin.extractorRampConfig

        for (player in plugin.server.onlinePlayers) {
            val playerId = player.uniqueId
            if (!player.isSneaking || !player.hasPermission("mkexp.getxp")) {
                sessions.remove(playerId)
                continue
            }

            val standingOn = getBlockUnderFeet(player)
            if (standingOn == null || standingOn.type != BLOCK_MATERIAL || !isExtractorBlock(standingOn)) {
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

    private fun soundForAmount(bottles: Int): Sound = when {
        bottles >= 64 -> Sound.ENTITY_PLAYER_LEVELUP
        bottles >= 32 -> Sound.BLOCK_VAULT_EJECT_ITEM
        bottles >= 8 -> Sound.BLOCK_NOTE_BLOCK_BELL
        else -> Sound.ENTITY_EXPERIENCE_ORB_PICKUP
    }

    private fun getBlockUnderFeet(player: Player): Block? {
        val loc = player.location
        val below = loc.clone().subtract(0.0, 0.1, 0.0).block
        return if (loc.y - below.y in 0.9..1.15) below else null
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockPlace(event: BlockPlaceEvent) {
        val block = event.blockPlaced
        if (isExtractorItem(event.itemInHand)) {
            addExtractorBlock(block)
        } else {
            // Clear any stale entry if a previous extractor was replaced externally
            removeExtractorBlock(block)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBlockBreak(event: BlockBreakEvent) {
        val block = event.block
        if (block.type != BLOCK_MATERIAL || !removeExtractorBlock(block)) return
        if (event.player.gameMode != GameMode.CREATIVE) {
            event.isDropItems = false
            block.world.dropItemNaturally(block.location.toCenterLocation(), createExtractorItem())
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onEntityExplode(event: EntityExplodeEvent) = handleExplosion(event.blockList())

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBlockExplode(event: BlockExplodeEvent) = handleExplosion(event.blockList())

    private fun handleExplosion(blocks: MutableList<Block>) {
        val it = blocks.iterator()
        while (it.hasNext()) {
            val block = it.next()
            if (block.type == BLOCK_MATERIAL && removeExtractorBlock(block)) {
                it.remove()
                block.type = Material.AIR
                block.world.dropItemNaturally(block.location.toCenterLocation(), createExtractorItem())
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPistonExtend(event: BlockPistonExtendEvent) {
        if (event.blocks.any { it.type == BLOCK_MATERIAL && isExtractorBlock(it) }) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPistonRetract(event: BlockPistonRetractEvent) {
        if (event.blocks.any { it.type == BLOCK_MATERIAL && isExtractorBlock(it) }) {
            event.isCancelled = true
        }
    }

    private fun isExtractorBlock(block: Block): Boolean {
        val target = packLocalPos(block.x, block.y, block.z)
        val stored = block.chunk.persistentDataContainer.get(chunkBlocksKey, PersistentDataType.LONG_ARRAY) ?: return false
        return target in stored
    }

    private fun addExtractorBlock(block: Block) {
        val target = packLocalPos(block.x, block.y, block.z)
        val pdc = block.chunk.persistentDataContainer
        val stored = pdc.get(chunkBlocksKey, PersistentDataType.LONG_ARRAY)
        if (stored == null || stored.isEmpty()) {
            pdc.set(chunkBlocksKey, PersistentDataType.LONG_ARRAY, longArrayOf(target))
            return
        }
        if (target in stored) return
        pdc.set(chunkBlocksKey, PersistentDataType.LONG_ARRAY, stored + target)
    }

    private fun removeExtractorBlock(block: Block): Boolean {
        val target = packLocalPos(block.x, block.y, block.z)
        val pdc = block.chunk.persistentDataContainer
        val stored = pdc.get(chunkBlocksKey, PersistentDataType.LONG_ARRAY) ?: return false
        val index = stored.indexOf(target)
        if (index < 0) return false

        if (stored.size == 1) {
            pdc.remove(chunkBlocksKey)
        } else {
            val updated = LongArray(stored.size - 1)
            stored.copyInto(updated, 0, 0, index)
            stored.copyInto(updated, index, index + 1)
            pdc.set(chunkBlocksKey, PersistentDataType.LONG_ARRAY, updated)
        }
        return true
    }

    companion object {
        val BLOCK_MATERIAL = Material.CHISELED_STONE_BRICKS
        const val TICK_INTERVAL = 5L
        const val PULSE_SECONDS = TICK_INTERVAL / 20.0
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
        if (state is Chest || state is Barrel || state is ShulkerBox || state is Dropper || state is Dispenser) {
            return (state as Container).inventory
        }
        return (lastHopper.getState(false) as? Hopper)?.inventory
    }

    return (lastHopper?.getState(false) as? Hopper)?.inventory
}

internal fun packLocalPos(x: Int, y: Int, z: Int): Long =
    ((x and 15).toLong() shl 36) or ((z and 15).toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)
