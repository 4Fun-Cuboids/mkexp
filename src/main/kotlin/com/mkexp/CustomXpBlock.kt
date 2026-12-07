package com.mkexp

import io.papermc.paper.event.server.ServerResourcesReloadedEvent
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Sound
import org.bukkit.block.Barrel
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.block.Chest
import org.bukkit.block.Dispenser
import org.bukkit.block.Dropper
import org.bukkit.block.ShulkerBox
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
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.RecipeChoice
import org.bukkit.inventory.ShapedRecipe
import org.bukkit.persistence.PersistentDataType
import java.util.UUID
import kotlin.math.floor
import kotlin.math.pow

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
 * Shared infrastructure for MkExp custom convenience blocks: alternating 3x3 recipes,
 * chunk PDC placement tracking, survival/explosion drops, piston protection, and crouch-tick loop.
 */
abstract class CustomXpBlock(
    protected val plugin: MkExpPlugin,
    protected val blockMaterial: Material,
    itemKeyName: String,
    chunkBlocksKeyName: String,
    private val recipeGroup: String,
    private val bottleIngredient: Material,
    private val nameMessageKey: String,
    private val loreMessageKey: String,
) : Listener {

    private val itemKey = NamespacedKey(plugin, itemKeyName)
    private val chunkBlocksKey = NamespacedKey(plugin, chunkBlocksKeyName)
    private val recipeKeys = listOf(
        NamespacedKey(plugin, itemKeyName),
        NamespacedKey(plugin, "${itemKeyName}_alt")
    )
    internal val sessions = HashMap<UUID, CrouchSession>()

    fun register() {
        registerRecipes()
        plugin.server.pluginManager.registerEvents(this, plugin)
        discoverForOnlinePlayers()
        plugin.server.scheduler.runTaskTimer(plugin, Runnable(::tickSneakingPlayers), TICK_INTERVAL, TICK_INTERVAL)
    }

    fun reload() {
        sessions.clear()
        registerRecipes()
        discoverForOnlinePlayers()
    }

    private fun registerRecipes() {
        val result = createItem()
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
                setIngredient('E', bottleIngredient)
                setIngredient('L', slimeChoice)
                group = recipeGroup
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

    fun createItem(): ItemStack {
        val item = ItemStack.of(blockMaterial)
        val meta = item.itemMeta
        meta.displayName(plugin.renderMessage(nameMessageKey).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE))
        meta.lore(listOf(plugin.renderMessage(loreMessageKey).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)))
        meta.setEnchantmentGlintOverride(true)
        meta.persistentDataContainer.set(itemKey, PersistentDataType.BYTE, 1)
        item.itemMeta = meta
        return item
    }

    protected fun isCustomItem(item: ItemStack?): Boolean =
        item != null && item.type == blockMaterial && item.hasItemMeta() &&
            item.itemMeta.persistentDataContainer.has(itemKey, PersistentDataType.BYTE)

    protected abstract fun tickSneakingPlayers()

    protected fun soundForAmount(bottles: Int): Sound = when {
        bottles >= 64 -> Sound.ENTITY_PLAYER_LEVELUP
        bottles >= 32 -> Sound.BLOCK_VAULT_EJECT_ITEM
        bottles >= 8 -> Sound.BLOCK_NOTE_BLOCK_BELL
        else -> Sound.ENTITY_EXPERIENCE_ORB_PICKUP
    }

    protected fun getBlockUnderFeet(player: Player): Block? {
        val loc = player.location
        val below = loc.clone().subtract(0.0, 0.1, 0.0).block
        return if (loc.y - below.y in 0.9..1.15) below else null
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockPlace(event: BlockPlaceEvent) {
        val block = event.blockPlaced
        if (isCustomItem(event.itemInHand)) {
            addTrackedBlock(block)
        } else {
            // Clear any stale entry if a previous custom block was replaced externally
            removeTrackedBlock(block)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBlockBreak(event: BlockBreakEvent) {
        val block = event.block
        if (block.type != blockMaterial || !removeTrackedBlock(block)) return
        if (event.player.gameMode != GameMode.CREATIVE) {
            event.isDropItems = false
            block.world.dropItemNaturally(block.location.toCenterLocation(), createItem())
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
            if (block.type == blockMaterial && removeTrackedBlock(block)) {
                it.remove()
                block.type = Material.AIR
                block.world.dropItemNaturally(block.location.toCenterLocation(), createItem())
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPistonExtend(event: BlockPistonExtendEvent) {
        if (event.blocks.any { it.type == blockMaterial && isTrackedBlock(it) }) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPistonRetract(event: BlockPistonRetractEvent) {
        if (event.blocks.any { it.type == blockMaterial && isTrackedBlock(it) }) {
            event.isCancelled = true
        }
    }

    protected fun isTrackedBlock(block: Block): Boolean {
        val target = packLocalPos(block.x, block.y, block.z)
        val stored = block.chunk.persistentDataContainer.get(chunkBlocksKey, PersistentDataType.LONG_ARRAY) ?: return false
        return target in stored
    }

    private fun addTrackedBlock(block: Block) {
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

    private fun removeTrackedBlock(block: Block): Boolean {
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
        const val TICK_INTERVAL = 5L
        const val PULSE_SECONDS = TICK_INTERVAL / 20.0
    }
}

internal fun isStorageContainer(state: BlockState): Boolean =
    state is Chest || state is Barrel || state is ShulkerBox || state is Dropper || state is Dispenser

internal fun packLocalPos(x: Int, y: Int, z: Int): Long =
    ((x and 15).toLong() shl 36) or ((z and 15).toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)
