package com.mkexp

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import io.papermc.paper.command.brigadier.argument.ArgumentTypes
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.command.CommandSender
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.io.IOException
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ThreadLocalRandom
import java.util.random.RandomGenerator
import kotlin.math.abs

private val MINI_MESSAGE = MiniMessage.miniMessage()
private val NUMBER_LOCALE = Locale.of("pl", "PL")

data class RollResult(val bottles: Int, val xpSpent: Int)

class MkExpPlugin : JavaPlugin() {

    var minXpPerBottle = DEFAULT_XP_PER_BOTTLE
        private set
    var maxXpPerBottle = DEFAULT_XP_PER_BOTTLE
        private set
    var extractorRampConfig = RampConfig.DEFAULT
        private set
    var jacuzziRampConfig = RampConfig.DEFAULT
        private set

    private lateinit var messages: YamlConfiguration
    private lateinit var extractorBlock: XpExtractorBlock
    private lateinit var jacuzziBlock: XpJacuzziBlock

    override fun onEnable() {
        loadSettings()
        loadMessages()
        extractorBlock = XpExtractorBlock(this).apply { register() }
        jacuzziBlock = XpJacuzziBlock(this).apply { register() }
        lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            registerCommands(event.registrar())
        }
    }

    private fun loadSettings() {
        saveDefaultConfig()
        reloadConfig()

        var min = config.getInt("xp-per-bottle.min", DEFAULT_XP_PER_BOTTLE)
        var max = config.getInt("xp-per-bottle.max", DEFAULT_XP_PER_BOTTLE)
        if (min < 1) {
            logger.warning("xp-per-bottle.min musi być >= 1, ustawiam 1.")
            min = 1
        }
        if (max < 1) {
            logger.warning("xp-per-bottle.max musi być >= 1, ustawiam 1.")
            max = 1
        }
        if (min > max) {
            logger.warning("xp-per-bottle.min > max ($min > $max), zamieniam wartości.")
            min = max.also { max = min }
        }
        minXpPerBottle = min
        maxXpPerBottle = max

        extractorRampConfig = loadRampConfig("extractor")
        jacuzziRampConfig = loadRampConfig("jacuzzi")
    }

    private fun loadRampConfig(section: String): RampConfig {
        var startBps = config.getDouble("$section.start-bottles-per-second", RampConfig.DEFAULT_START_BPS)
        if (!startBps.isFinite() || startBps <= 0.0) {
            logger.warning("$section.start-bottles-per-second musi być > 0, ustawiam domyślną wartość.")
            startBps = RampConfig.DEFAULT_START_BPS
        }

        var acceleration = config.getDouble("$section.acceleration", RampConfig.DEFAULT_ACCELERATION)
        if (!acceleration.isFinite() || acceleration < 0.0) {
            logger.warning("$section.acceleration musi być >= 0, ustawiam domyślną wartość.")
            acceleration = RampConfig.DEFAULT_ACCELERATION
        }

        var exponent = config.getDouble("$section.exponent", RampConfig.DEFAULT_EXPONENT)
        if (!exponent.isFinite() || exponent <= 0.0) {
            logger.warning("$section.exponent musi być > 0, ustawiam domyślną wartość.")
            exponent = RampConfig.DEFAULT_EXPONENT
        }

        return RampConfig(startBps, acceleration, exponent)
    }

    private fun loadMessages() {
        val file = File(dataFolder, "messages.yml")
        if (!file.exists()) {
            saveResource("messages.yml", false)
        }

        messages = YamlConfiguration.loadConfiguration(file)
        try {
            getResource("messages.yml")?.use { stream ->
                stream.bufferedReader(Charsets.UTF_8).use { reader ->
                    messages.setDefaults(YamlConfiguration.loadConfiguration(reader))
                }
            }
        } catch (e: IOException) {
            logger.warning("Nie udało się wczytać domyślnego messages.yml: ${e.message}")
        }
    }

    private fun registerCommands(registrar: Commands) {
        registrar.register(
            Commands.literal("mkexp")
                .requires { it.sender.hasPermission("mkexp.help") || it.sender.hasPermission("mkexp.admin") }
                .executes(::handleHelp)
                .then(
                    Commands.literal("reload")
                        .requires { it.sender.hasPermission("mkexp.admin") }
                        .executes(::handleReload)
                )
                .build(),
            "Wyświetl pomoc pluginu MkExp",
            listOf("getxphelp")
        )

        registrar.register(
            Commands.literal("getxp")
                .requires {
                    val s = it.sender
                    s.hasPermission("mkexp.getxp") || s.hasPermission("mkexp.getxpmax") ||
                        s.hasPermission("mkexp.getxpinfo") || s.hasPermission("mkexp.help") ||
                        s.hasPermission("mkexp.admin")
                }
                .executes(::handleHelp)
                .then(
                    Commands.literal("max")
                        .requires { it.sender.hasPermission("mkexp.getxpmax") }
                        .executes(::handleGetXpMax)
                )
                .then(
                    Commands.literal("info")
                        .requires { it.sender.hasPermission("mkexp.getxpinfo") }
                        .executes(::handleGetXpInfo)
                )
                .then(
                    Commands.literal("help")
                        .requires { it.sender.hasPermission("mkexp.help") }
                        .executes(::handleHelp)
                )
                .then(
                    Commands.literal("reload")
                        .requires { it.sender.hasPermission("mkexp.admin") }
                        .executes(::handleReload)
                )
                .then(
                    Commands.argument("bottles", IntegerArgumentType.integer(1))
                        .requires { it.sender.hasPermission("mkexp.getxp") }
                        .suggests(::suggestBottles)
                        .executes(::handleGetXp)
                )
                .build(),
            "Zamień XP na butelki z zaklęciami",
            emptyList()
        )

        registrar.register(
            Commands.literal("getxpmax")
                .requires { it.sender.hasPermission("mkexp.getxpmax") }
                .executes(::handleGetXpMax)
                .build(),
            "Zamień maksymalną możliwą ilość XP na butelki z zaklęciami",
            emptyList()
        )

        registrar.register(
            Commands.literal("getxpinfo")
                .requires { it.sender.hasPermission("mkexp.getxpinfo") }
                .executes(::handleGetXpInfo)
                .build(),
            "Sprawdź aktualne XP i możliwą liczbę butelek",
            emptyList()
        )

        registerGiveBlockCommand(registrar, "getxpextractor", "Daj sobie lub graczowi Ekstraktor XP") { sender, target, amount ->
            giveCustomBlock(sender, target, amount, extractorBlock.createItem(), "extractor-given", "extractor-given-other")
        }
        registerGiveBlockCommand(registrar, "getxpjacuzzi", "Daj sobie lub graczowi Expowe Jacuzzi") { sender, target, amount ->
            giveCustomBlock(sender, target, amount, jacuzziBlock.createItem(), "jacuzzi-given", "jacuzzi-given-other")
        }
    }

    private fun registerGiveBlockCommand(
        registrar: Commands,
        literal: String,
        description: String,
        give: (CommandSender, Player, Int) -> Unit,
    ) {
        registrar.register(
            Commands.literal(literal)
                .requires { it.sender.hasPermission("mkexp.admin") }
                .executes { ctx ->
                    requirePlayer(ctx.source.sender)?.let { give(ctx.source.sender, it, 1) }
                    Command.SINGLE_SUCCESS
                }
                .then(
                    Commands.argument("player", ArgumentTypes.player())
                        .executes { ctx ->
                            val target = ctx.getArgument("player", PlayerSelectorArgumentResolver::class.java)
                                .resolve(ctx.source).first()
                            give(ctx.source.sender, target, 1)
                            Command.SINGLE_SUCCESS
                        }
                        .then(
                            Commands.argument("amount", IntegerArgumentType.integer(1, 64))
                                .executes { ctx ->
                                    val target = ctx.getArgument("player", PlayerSelectorArgumentResolver::class.java)
                                        .resolve(ctx.source).first()
                                    val amount = IntegerArgumentType.getInteger(ctx, "amount")
                                    give(ctx.source.sender, target, amount)
                                    Command.SINGLE_SUCCESS
                                }
                        )
                )
                .build(),
            description,
            emptyList()
        )
    }

    private fun giveCustomBlock(
        sender: CommandSender,
        target: Player,
        amount: Int,
        baseItem: ItemStack,
        selfKey: String,
        otherKey: String,
    ) {
        val item = baseItem.apply { this.amount = amount }
        target.inventory.addItem(item).values.forEach { dropped ->
            target.world.dropItemNaturally(target.location, dropped)
        }

        sendMessage(target, selfKey, "amount" to fmt(amount))
        if (sender != target) {
            sendMessage(sender, otherKey, "amount" to fmt(amount), "player" to target.name)
        }
    }

    private fun suggestBottles(
        context: CommandContext<CommandSourceStack>,
        builder: SuggestionsBuilder,
    ): CompletableFuture<Suggestions> {
        val player = context.source.sender as? Player ?: return builder.buildFuture()

        val xp = player.currentXp()
        val space = player.inventory.availableBottleSpace()
        val maxPossible = minOf(possibleBottles(xp, minXpPerBottle), space)
        if (maxPossible <= 0) return builder.buildFuture()

        val guaranteed = minOf(possibleBottles(xp, maxXpPerBottle), space)
        val suggestions = linkedSetOf<Int>()
        for (preset in intArrayOf(1, 16, 32, 64)) {
            if (preset <= maxPossible) suggestions.add(preset)
        }
        if (guaranteed > 0) suggestions.add(guaranteed)
        suggestions.add(maxPossible)

        val remaining = builder.remaining
        for (count in suggestions) {
            if (count.toString().startsWith(remaining)) {
                builder.suggest(count)
            }
        }
        return builder.buildFuture()
    }

    private fun handleGetXp(context: CommandContext<CommandSourceStack>): Int {
        val player = requirePlayer(context.source.sender) ?: return Command.SINGLE_SUCCESS

        val requested = IntegerArgumentType.getInteger(context, "bottles")
        val xp = player.currentXp()
        val minRequired = xpCost(requested, minXpPerBottle)
        val maxRequired = xpCost(requested, maxXpPerBottle)

        if (minRequired > xp) {
            val requiredText = if (minXpPerBottle == maxXpPerBottle) {
                fmt(minRequired)
            } else {
                "${fmt(minRequired)}-${fmt(maxRequired)}"
            }
            sendMessage(
                player,
                "not-enough-xp",
                "bottles" to fmt(requested),
                "bottle_word" to bottleWord(requested),
                "required_xp" to requiredText,
                "xp" to fmt(xp),
                "max_bottles" to fmt(possibleBottles(xp, minXpPerBottle))
            )
            return Command.SINGLE_SUCCESS
        }

        val space = player.inventory.availableBottleSpace()
        if (space < requested) {
            if (space == 0) {
                sendMessage(player, "inventory-full")
            } else {
                sendMessage(player, "not-enough-space", "space" to fmt(space), "bottle_word" to bottleWord(space))
            }
            return Command.SINGLE_SUCCESS
        }

        val result = extractBottles(player, xp, requested)
        if (result.bottles <= 0) {
            sendMessage(
                player,
                "not-enough-xp-max",
                "xp" to fmt(xp),
                "needed_xp" to fmt((maxXpPerBottle - xp).coerceAtLeast(1)),
                "xp_per_bottle" to formatCostRange()
            )
            return Command.SINGLE_SUCCESS
        }

        notifyConverted(player, result)
        return Command.SINGLE_SUCCESS
    }

    private fun handleGetXpMax(context: CommandContext<CommandSourceStack>): Int {
        val player = requirePlayer(context.source.sender) ?: return Command.SINGLE_SUCCESS

        val xp = player.currentXp()
        val maxPossible = possibleBottles(xp, minXpPerBottle)
        if (maxPossible <= 0) {
            sendMessage(
                player,
                "not-enough-xp-max",
                "xp" to fmt(xp),
                "needed_xp" to fmt(xpNeededForNextBottle(xp, minXpPerBottle)),
                "xp_per_bottle" to formatCostRange()
            )
            return Command.SINGLE_SUCCESS
        }

        val space = player.inventory.availableBottleSpace()
        if (space <= 0) {
            sendMessage(player, "inventory-full")
            return Command.SINGLE_SUCCESS
        }

        val target = minOf(maxPossible, space)
        val result = extractBottles(player, xp, target)
        if (result.bottles <= 0) {
            sendMessage(
                player,
                "not-enough-xp-max",
                "xp" to fmt(xp),
                "needed_xp" to fmt((maxXpPerBottle - xp).coerceAtLeast(1)),
                "xp_per_bottle" to formatCostRange()
            )
            return Command.SINGLE_SUCCESS
        }

        notifyConverted(player, result)

        val stillPossible = possibleBottles(player.currentXp(), minXpPerBottle)
        if (result.bottles == space && stillPossible > 0) {
            sendMessage(
                player,
                "max-stopped-full",
                "remaining_bottles" to fmt(stillPossible),
                "bottle_word" to bottleWord(stillPossible)
            )
        }
        return Command.SINGLE_SUCCESS
    }

    private fun handleGetXpInfo(context: CommandContext<CommandSourceStack>): Int {
        val player = requirePlayer(context.source.sender) ?: return Command.SINGLE_SUCCESS

        val xp = player.currentXp()
        val minBottles = possibleBottles(xp, maxXpPerBottle)
        val maxBottles = possibleBottles(xp, minXpPerBottle)
        val space = player.inventory.availableBottleSpace()

        if (maxBottles > 0) {
            if (minXpPerBottle == maxXpPerBottle) {
                val leftover = xp - maxBottles * minXpPerBottle
                sendMessage(
                    player,
                    "info-possible-bottles",
                    "xp" to fmt(xp),
                    "level" to fmt(player.level),
                    "bottles" to fmt(maxBottles),
                    "bottle_word" to bottleWord(maxBottles),
                    "xp_per_bottle" to fmt(minXpPerBottle),
                    "leftover_xp" to fmt(leftover)
                )
            } else {
                val bottleRange = if (minBottles == maxBottles) fmt(maxBottles) else "${fmt(minBottles)}-${fmt(maxBottles)}"
                sendMessage(
                    player,
                    "info-possible-bottles-range",
                    "xp" to fmt(xp),
                    "level" to fmt(player.level),
                    "bottles" to bottleRange,
                    "bottle_word" to bottleWord(maxBottles),
                    "min_xp" to fmt(minXpPerBottle),
                    "max_xp" to fmt(maxXpPerBottle)
                )
            }
        } else {
            sendMessage(
                player,
                "info-no-bottles",
                "xp" to fmt(xp),
                "level" to fmt(player.level),
                "needed_xp" to fmt(xpNeededForNextBottle(xp, minXpPerBottle))
            )
        }

        if (space < maxBottles) {
            if (space > 0) {
                sendMessage(player, "info-inventory-space", "space" to fmt(space), "bottle_word" to bottleWord(space))
            } else {
                sendMessage(player, "info-inventory-full")
            }
        }
        return Command.SINGLE_SUCCESS
    }

    private fun handleHelp(context: CommandContext<CommandSourceStack>): Int {
        val sender = context.source.sender
        sendMessage(
            sender,
            "help-header",
            "version" to pluginMeta.version,
            "xp_per_bottle" to formatCostRange()
        )
        if (!messages.getString("help-divider").isNullOrEmpty()) {
            sendMessage(sender, "help-divider")
        }
        for (key in helpCommandKeys(sender::hasPermission)) {
            sendMessage(sender, key)
        }
        return Command.SINGLE_SUCCESS
    }

    private fun handleReload(context: CommandContext<CommandSourceStack>): Int {
        loadSettings()
        loadMessages()
        extractorBlock.reload()
        jacuzziBlock.reload()
        sendMessage(context.source.sender, "reloaded", "xp_per_bottle" to formatCostRange())
        return Command.SINGLE_SUCCESS
    }

    private fun notifyConverted(player: Player, result: RollResult) {
        player.playSound(player.location, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.1f)
        sendMessage(
            player,
            "converted",
            "xp_spent" to fmt(result.xpSpent),
            "bottles" to fmt(result.bottles),
            "bottle_word" to bottleWord(result.bottles),
            "remaining_xp" to fmt(player.currentXp()),
            "remaining_level" to fmt(player.level)
        )
    }

    internal fun extractBottles(
        player: Player,
        currentXp: Int,
        maxBottles: Int,
        destination: Inventory = player.inventory,
    ): RollResult {
        val result = rollExtraction(currentXp, maxBottles, minXpPerBottle, maxXpPerBottle, ThreadLocalRandom.current())
        if (result.bottles <= 0) return result

        player.setExperienceLevelAndProgress((currentXp - result.xpSpent).coerceAtLeast(0))

        val maxStack = minOf(Material.EXPERIENCE_BOTTLE.maxStackSize, destination.maxStackSize)
        var remaining = result.bottles
        while (remaining > 0) {
            val stackSize = minOf(remaining, maxStack)
            destination.addItem(ItemStack.of(Material.EXPERIENCE_BOTTLE, stackSize)).values.forEach { dropped ->
                player.world.dropItemNaturally(player.location, dropped)
            }
            remaining -= stackSize
        }
        return result
    }

    private fun formatCostRange() =
        if (minXpPerBottle == maxXpPerBottle) fmt(minXpPerBottle) else "${fmt(minXpPerBottle)}-${fmt(maxXpPerBottle)}"

    internal fun renderMessage(key: String, vararg placeholders: Pair<String, String>): Component {
        val template = messages.getString(key) ?: key
        val prefix = messages.getString("prefix") ?: ""
        val resolvers = TagResolver.builder().resolver(Placeholder.parsed("prefix", prefix))
        for ((name, value) in placeholders) {
            resolvers.resolver(Placeholder.unparsed(name, value))
        }
        return MINI_MESSAGE.deserialize(template, resolvers.build())
    }

    private fun sendMessage(sender: CommandSender, key: String, vararg placeholders: Pair<String, String>) {
        sender.sendMessage(renderMessage(key, *placeholders))
    }

    internal fun bottleWord(count: Int): String = polishPlural(
        count,
        messages.getString("bottle-forms.one") ?: "butelkę",
        messages.getString("bottle-forms.few") ?: "butelki",
        messages.getString("bottle-forms.many") ?: "butelek"
    )

    private fun requirePlayer(sender: CommandSender): Player? =
        (sender as? Player) ?: run {
            sendMessage(sender, "only-players")
            null
        }

    companion object {
        const val DEFAULT_XP_PER_BOTTLE = 11
    }
}

internal fun Player.currentXp(): Int = calculateTotalExperiencePoints().coerceAtLeast(0)

internal fun Inventory.availableBottleSpace(): Int {
    val plain = ItemStack.of(Material.EXPERIENCE_BOTTLE)
    val maxStack = minOf(Material.EXPERIENCE_BOTTLE.maxStackSize, maxStackSize)
    return storageContents.sumOf { slot ->
        when {
            slot == null || slot.isEmpty -> maxStack
            slot.isSimilar(plain) -> (maxStack - slot.amount).coerceAtLeast(0)
            else -> 0
        }
    }
}

internal fun rollExtraction(
    availableXp: Int,
    requestedBottles: Int,
    minCost: Int,
    maxCost: Int,
    random: RandomGenerator,
): RollResult {
    if (availableXp < minCost || requestedBottles <= 0) return RollResult(0, 0)
    if (minCost == maxCost) {
        val count = minOf(requestedBottles, availableXp / minCost)
        return RollResult(count, count * minCost)
    }

    var given = 0
    var spent = 0
    var remaining = availableXp
    repeat(requestedBottles) {
        if (remaining < minCost) return RollResult(given, spent)
        val cost = random.nextInt(minCost, maxCost + 1)
        if (cost > remaining) return RollResult(given, spent)
        remaining -= cost
        spent += cost
        given++
    }
    return RollResult(given, spent)
}

internal fun possibleBottles(totalXp: Int, costPerBottle: Int): Int =
    if (totalXp <= 0) 0 else totalXp / costPerBottle

internal fun xpCost(bottles: Int, costPerBottle: Int): Long = bottles.toLong() * costPerBottle

internal fun xpNeededForNextBottle(totalXp: Int, costPerBottle: Int): Int =
    costPerBottle - (totalXp.coerceAtLeast(0) % costPerBottle)

internal fun polishPlural(count: Int, one: String, few: String, many: String): String {
    val n = abs(count)
    return when {
        n == 1 -> one
        n % 10 in 2..4 && n % 100 !in 12..14 -> few
        else -> many
    }
}

internal fun fmt(value: Int): String = fmt(value.toLong())

internal fun fmt(value: Long): String = NumberFormat.getIntegerInstance(NUMBER_LOCALE)
    .format(value)
    .replace('\u00A0', ' ')
    .replace('\u202F', ' ')

internal fun helpCommandKeys(hasPermission: (String) -> Boolean): List<String> = buildList {
    if (hasPermission("mkexp.getxp")) add("help-getxp")
    if (hasPermission("mkexp.getxpmax")) add("help-getxpmax")
    if (hasPermission("mkexp.getxpinfo")) add("help-getxpinfo")
    if (hasPermission("mkexp.admin")) {
        add("help-extractor-cmd")
        add("help-jacuzzi-cmd")
        add("help-reload-cmd")
    }
    if (hasPermission("mkexp.getxp") || hasPermission("mkexp.admin")) {
        add("help-extractor-tip")
        add("help-jacuzzi-tip")
    }
}
