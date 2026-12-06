package com.mkexp;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

public final class MkExpPlugin extends JavaPlugin {

    public static final int DEFAULT_XP_PER_BOTTLE = 11;

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final Locale NUMBER_LOCALE = Locale.of("pl", "PL");

    private int minXpPerBottle = DEFAULT_XP_PER_BOTTLE;
    private int maxXpPerBottle = DEFAULT_XP_PER_BOTTLE;
    private XpExtractorBlock.RampConfig extractorRampConfig = XpExtractorBlock.RampConfig.DEFAULT;
    private YamlConfiguration messages;
    private XpExtractorBlock extractorBlock;

    public record RollResult(int bottles, int xpSpent) {
    }

    @Override
    public void onEnable() {
        loadSettings();
        loadMessages();
        this.extractorBlock = new XpExtractorBlock(this);
        this.extractorBlock.register();
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> registerCommands(event.registrar()));
    }

    private void loadSettings() {
        saveDefaultConfig();
        int min = getConfig().getInt("xp-per-bottle.min", DEFAULT_XP_PER_BOTTLE);
        int max = getConfig().getInt("xp-per-bottle.max", DEFAULT_XP_PER_BOTTLE);
        if (min < 1) {
            getLogger().warning("xp-per-bottle.min musi być >= 1, ustawiam 1.");
            min = 1;
        }
        if (max < 1) {
            getLogger().warning("xp-per-bottle.max musi być >= 1, ustawiam 1.");
            max = 1;
        }
        if (min > max) {
            getLogger().warning("xp-per-bottle.min > max (" + min + " > " + max + "), zamieniam wartości.");
            int tmp = min;
            min = max;
            max = tmp;
        }
        this.minXpPerBottle = min;
        this.maxXpPerBottle = max;

        double startBps = getConfig().getDouble(
                "extractor.start-bottles-per-second",
                XpExtractorBlock.RampConfig.DEFAULT_START_BPS
        );
        double maxBps = getConfig().getDouble(
                "extractor.max-bottles-per-second",
                XpExtractorBlock.RampConfig.DEFAULT_MAX_BPS
        );
        if (!Double.isFinite(startBps) || startBps <= 0.0) {
            getLogger().warning("extractor.start-bottles-per-second musi być > 0, ustawiam domyślną wartość.");
            startBps = XpExtractorBlock.RampConfig.DEFAULT_START_BPS;
        }
        if (!Double.isFinite(maxBps) || maxBps <= 0.0) {
            getLogger().warning("extractor.max-bottles-per-second musi być > 0, ustawiam domyślną wartość.");
            maxBps = XpExtractorBlock.RampConfig.DEFAULT_MAX_BPS;
        }
        if (startBps > maxBps) {
            getLogger().warning("extractor.start-bottles-per-second > max-bottles-per-second, zamieniam wartości.");
            double tmp = startBps;
            startBps = maxBps;
            maxBps = tmp;
        }

        double rampSeconds = getConfig().getDouble(
                "extractor.ramp-seconds",
                XpExtractorBlock.RampConfig.DEFAULT_RAMP_SECONDS
        );
        if (!Double.isFinite(rampSeconds) || rampSeconds < 0.0) {
            getLogger().warning("extractor.ramp-seconds musi być >= 0, ustawiam domyślną wartość.");
            rampSeconds = XpExtractorBlock.RampConfig.DEFAULT_RAMP_SECONDS;
        }

        double exponent = getConfig().getDouble(
                "extractor.exponent",
                XpExtractorBlock.RampConfig.DEFAULT_EXPONENT
        );
        if (!Double.isFinite(exponent) || exponent <= 0.0) {
            getLogger().warning("extractor.exponent musi być > 0, ustawiam domyślną wartość.");
            exponent = XpExtractorBlock.RampConfig.DEFAULT_EXPONENT;
        }

        this.extractorRampConfig = new XpExtractorBlock.RampConfig(startBps, maxBps, rampSeconds, exponent);
    }

    private void loadMessages() {
        File file = new File(getDataFolder(), "messages.yml");
        if (!file.exists()) {
            saveResource("messages.yml", false);
        }

        messages = YamlConfiguration.loadConfiguration(file);
        try (InputStream defaultStream = getResource("messages.yml")) {
            if (defaultStream != null) {
                YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                        new InputStreamReader(defaultStream, StandardCharsets.UTF_8)
                );
                messages.setDefaults(defaults);
            }
        } catch (IOException e) {
            getLogger().warning("Nie udało się wczytać domyślnego messages.yml: " + e.getMessage());
        }
    }

    public int getMinXpPerBottle() {
        return minXpPerBottle;
    }

    public int getMaxXpPerBottle() {
        return maxXpPerBottle;
    }

    public XpExtractorBlock.RampConfig getExtractorRampConfig() {
        return extractorRampConfig;
    }

    private void registerCommands(Commands registrar) {
        registrar.register(
                Commands.literal("getxp")
                        .requires(source -> source.getSender().hasPermission("mkexp.getxp"))
                        .then(Commands.argument("bottles", IntegerArgumentType.integer(1))
                                .suggests(this::suggestBottles)
                                .executes(this::handleGetXp))
                        .build(),
                "Zamień XP na wybraną liczbę butelek z zaklęciami",
                List.of()
        );

        registrar.register(
                Commands.literal("getxpmax")
                        .requires(source -> source.getSender().hasPermission("mkexp.getxpmax"))
                        .executes(this::handleGetXpMax)
                        .build(),
                "Zamień maksymalną możliwą ilość XP na butelki z zaklęciami",
                List.of()
        );

        registrar.register(
                Commands.literal("getxpinfo")
                        .requires(source -> source.getSender().hasPermission("mkexp.getxpinfo"))
                        .executes(this::handleGetXpInfo)
                        .build(),
                "Sprawdź aktualne XP i możliwą liczbę butelek",
                List.of()
        );

        registrar.register(
                Commands.literal("getxpextractor")
                        .requires(source -> source.getSender().hasPermission("mkexp.admin"))
                        .executes(ctx -> {
                            Player self = requirePlayer(ctx.getSource().getSender());
                            if (self != null) {
                                giveExtractor(ctx.getSource().getSender(), self, 1);
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(Commands.argument("player", ArgumentTypes.player())
                                .executes(ctx -> {
                                    Player target = ctx.getArgument("player", PlayerSelectorArgumentResolver.class)
                                            .resolve(ctx.getSource()).getFirst();
                                    giveExtractor(ctx.getSource().getSender(), target, 1);
                                    return Command.SINGLE_SUCCESS;
                                })
                                .then(Commands.argument("amount", IntegerArgumentType.integer(1, 64))
                                        .executes(ctx -> {
                                            Player target = ctx.getArgument("player", PlayerSelectorArgumentResolver.class)
                                                    .resolve(ctx.getSource()).getFirst();
                                            int amount = IntegerArgumentType.getInteger(ctx, "amount");
                                            giveExtractor(ctx.getSource().getSender(), target, amount);
                                            return Command.SINGLE_SUCCESS;
                                        })))
                        .build(),
                "Daj sobie lub graczowi Ekstraktor XP",
                List.of()
        );
    }

    private void giveExtractor(CommandSender sender, Player target, int amount) {
        ItemStack item = extractorBlock.createExtractorItem();
        item.setAmount(amount);
        var overflow = target.getInventory().addItem(item);
        for (ItemStack dropped : overflow.values()) {
            target.getWorld().dropItemNaturally(target.getLocation(), dropped);
        }

        sendMessage(target, "extractor-given", Placeholder.unparsed("amount", fmt(amount)));
        if (!sender.equals(target)) {
            sendMessage(sender, "extractor-given-other",
                    Placeholder.unparsed("amount", fmt(amount)),
                    Placeholder.unparsed("player", target.getName()));
        }
    }

    private CompletableFuture<Suggestions> suggestBottles(
            CommandContext<CommandSourceStack> context,
            SuggestionsBuilder builder
    ) {
        if (!(context.getSource().getSender() instanceof Player player)) {
            return builder.buildFuture();
        }

        int xp = currentXp(player);
        int space = availableBottleSpace(player);
        int maxPossible = Math.min(possibleBottles(xp, minXpPerBottle), space);
        int guaranteed = Math.min(possibleBottles(xp, maxXpPerBottle), space);
        if (maxPossible <= 0) {
            return builder.buildFuture();
        }

        Set<Integer> suggestions = new LinkedHashSet<>();
        for (int preset : new int[]{1, 16, 32, 64}) {
            if (preset <= maxPossible) {
                suggestions.add(preset);
            }
        }
        if (guaranteed > 0) {
            suggestions.add(guaranteed);
        }
        suggestions.add(maxPossible);

        String remaining = builder.getRemaining();
        for (int count : suggestions) {
            if (Integer.toString(count).startsWith(remaining)) {
                builder.suggest(count);
            }
        }
        return builder.buildFuture();
    }

    private int handleGetXp(CommandContext<CommandSourceStack> context) {
        Player player = requirePlayer(context.getSource().getSender());
        if (player == null) {
            return Command.SINGLE_SUCCESS;
        }

        int requested = IntegerArgumentType.getInteger(context, "bottles");
        int xp = currentXp(player);
        long minRequired = xpCost(requested, minXpPerBottle);
        long maxRequired = xpCost(requested, maxXpPerBottle);

        if (minRequired > xp) {
            String requiredText = minXpPerBottle == maxXpPerBottle
                    ? fmt(minRequired)
                    : fmt(minRequired) + "-" + fmt(maxRequired);
            sendMessage(player, "not-enough-xp",
                    Placeholder.unparsed("bottles", fmt(requested)),
                    Placeholder.unparsed("bottle_word", bottleWord(requested)),
                    Placeholder.unparsed("required_xp", requiredText),
                    Placeholder.unparsed("xp", fmt(xp)),
                    Placeholder.unparsed("max_bottles", fmt(possibleBottles(xp, minXpPerBottle))));
            return Command.SINGLE_SUCCESS;
        }

        int space = availableBottleSpace(player);
        if (space < requested) {
            if (space == 0) {
                sendMessage(player, "inventory-full");
            } else {
                sendMessage(player, "not-enough-space",
                        Placeholder.unparsed("space", fmt(space)),
                        Placeholder.unparsed("bottle_word", bottleWord(space)));
            }
            return Command.SINGLE_SUCCESS;
        }

        RollResult result = extractBottles(player, xp, requested);
        if (result.bottles() <= 0) {
            sendMessage(player, "not-enough-xp-max",
                    Placeholder.unparsed("xp", fmt(xp)),
                    Placeholder.unparsed("needed_xp", fmt(Math.max(1, maxXpPerBottle - xp))),
                    Placeholder.unparsed("xp_per_bottle", formatCostRange()));
            return Command.SINGLE_SUCCESS;
        }

        notifyConverted(player, result);
        return Command.SINGLE_SUCCESS;
    }

    private int handleGetXpMax(CommandContext<CommandSourceStack> context) {
        Player player = requirePlayer(context.getSource().getSender());
        if (player == null) {
            return Command.SINGLE_SUCCESS;
        }

        int xp = currentXp(player);
        int maxPossible = possibleBottles(xp, minXpPerBottle);
        if (maxPossible <= 0) {
            sendMessage(player, "not-enough-xp-max",
                    Placeholder.unparsed("xp", fmt(xp)),
                    Placeholder.unparsed("needed_xp", fmt(xpNeededForNextBottle(xp, minXpPerBottle))),
                    Placeholder.unparsed("xp_per_bottle", formatCostRange()));
            return Command.SINGLE_SUCCESS;
        }

        int space = availableBottleSpace(player);
        if (space <= 0) {
            sendMessage(player, "inventory-full");
            return Command.SINGLE_SUCCESS;
        }

        int target = Math.min(maxPossible, space);
        RollResult result = extractBottles(player, xp, target);
        if (result.bottles() <= 0) {
            sendMessage(player, "not-enough-xp-max",
                    Placeholder.unparsed("xp", fmt(xp)),
                    Placeholder.unparsed("needed_xp", fmt(Math.max(1, maxXpPerBottle - xp))),
                    Placeholder.unparsed("xp_per_bottle", formatCostRange()));
            return Command.SINGLE_SUCCESS;
        }

        notifyConverted(player, result);

        int remainingXp = currentXp(player);
        int stillPossible = possibleBottles(remainingXp, minXpPerBottle);
        if (result.bottles() == space && stillPossible > 0) {
            sendMessage(player, "max-stopped-full",
                    Placeholder.unparsed("remaining_bottles", fmt(stillPossible)),
                    Placeholder.unparsed("bottle_word", bottleWord(stillPossible)));
        }
        return Command.SINGLE_SUCCESS;
    }

    private int handleGetXpInfo(CommandContext<CommandSourceStack> context) {
        Player player = requirePlayer(context.getSource().getSender());
        if (player == null) {
            return Command.SINGLE_SUCCESS;
        }

        int xp = currentXp(player);
        int minBottles = possibleBottles(xp, maxXpPerBottle);
        int maxBottles = possibleBottles(xp, minXpPerBottle);
        int space = availableBottleSpace(player);

        if (maxBottles > 0) {
            if (minXpPerBottle == maxXpPerBottle) {
                int leftover = xp - maxBottles * minXpPerBottle;
                sendMessage(player, "info-possible-bottles",
                        Placeholder.unparsed("xp", fmt(xp)),
                        Placeholder.unparsed("level", fmt(player.getLevel())),
                        Placeholder.unparsed("bottles", fmt(maxBottles)),
                        Placeholder.unparsed("bottle_word", bottleWord(maxBottles)),
                        Placeholder.unparsed("xp_per_bottle", fmt(minXpPerBottle)),
                        Placeholder.unparsed("leftover_xp", fmt(leftover)));
            } else {
                String bottleRange = minBottles == maxBottles
                        ? fmt(maxBottles)
                        : fmt(minBottles) + "-" + fmt(maxBottles);
                sendMessage(player, "info-possible-bottles-range",
                        Placeholder.unparsed("xp", fmt(xp)),
                        Placeholder.unparsed("level", fmt(player.getLevel())),
                        Placeholder.unparsed("bottles", bottleRange),
                        Placeholder.unparsed("bottle_word", bottleWord(maxBottles)),
                        Placeholder.unparsed("min_xp", fmt(minXpPerBottle)),
                        Placeholder.unparsed("max_xp", fmt(maxXpPerBottle)));
            }
        } else {
            sendMessage(player, "info-no-bottles",
                    Placeholder.unparsed("xp", fmt(xp)),
                    Placeholder.unparsed("level", fmt(player.getLevel())),
                    Placeholder.unparsed("needed_xp", fmt(xpNeededForNextBottle(xp, minXpPerBottle))));
        }

        if (space < maxBottles) {
            if (space > 0) {
                sendMessage(player, "info-inventory-space",
                        Placeholder.unparsed("space", fmt(space)),
                        Placeholder.unparsed("bottle_word", bottleWord(space)));
            } else {
                sendMessage(player, "info-inventory-full");
            }
        }
        return Command.SINGLE_SUCCESS;
    }

    private void notifyConverted(Player player, RollResult result) {
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.1f);

        int remainingXp = currentXp(player);
        sendMessage(player, "converted",
                Placeholder.unparsed("xp_spent", fmt(result.xpSpent())),
                Placeholder.unparsed("bottles", fmt(result.bottles())),
                Placeholder.unparsed("bottle_word", bottleWord(result.bottles())),
                Placeholder.unparsed("remaining_xp", fmt(remainingXp)),
                Placeholder.unparsed("remaining_level", fmt(player.getLevel())));
    }

    RollResult extractBottles(Player player, int currentXp, int maxBottles) {
        RollResult result = rollExtraction(currentXp, maxBottles, minXpPerBottle, maxXpPerBottle, ThreadLocalRandom.current());
        if (result.bottles() <= 0) {
            return result;
        }

        player.setExperienceLevelAndProgress(Math.max(0, currentXp - result.xpSpent()));

        int maxStack = Material.EXPERIENCE_BOTTLE.getMaxStackSize();
        int remaining = result.bottles();
        while (remaining > 0) {
            int stackSize = Math.min(remaining, maxStack);
            var overflow = player.getInventory().addItem(ItemStack.of(Material.EXPERIENCE_BOTTLE, stackSize));
            for (ItemStack dropped : overflow.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), dropped);
            }
            remaining -= stackSize;
        }
        return result;
    }

    private String formatCostRange() {
        return minXpPerBottle == maxXpPerBottle
                ? fmt(minXpPerBottle)
                : fmt(minXpPerBottle) + "-" + fmt(maxXpPerBottle);
    }

    Component renderMessage(String key, TagResolver... resolvers) {
        String template = messages.getString(key, key);
        String prefix = messages.getString("prefix", "");
        TagResolver allResolvers = TagResolver.builder()
                .resolver(Placeholder.parsed("prefix", prefix))
                .resolvers(resolvers)
                .build();
        return MINI_MESSAGE.deserialize(template, allResolvers);
    }

    private void sendMessage(CommandSender sender, String key, TagResolver... resolvers) {
        sender.sendMessage(renderMessage(key, resolvers));
    }

    String bottleWord(int count) {
        String one = messages.getString("bottle-forms.one", "butelkę");
        String few = messages.getString("bottle-forms.few", "butelki");
        String many = messages.getString("bottle-forms.many", "butelek");
        return polishPlural(count, one, few, many);
    }

    private Player requirePlayer(CommandSender sender) {
        if (sender instanceof Player player) {
            return player;
        }
        sendMessage(sender, "only-players");
        return null;
    }

    static int currentXp(Player player) {
        return Math.max(0, player.calculateTotalExperiencePoints());
    }

    static int availableBottleSpace(Player player) {
        ItemStack plainBottle = ItemStack.of(Material.EXPERIENCE_BOTTLE);
        int maxStack = Material.EXPERIENCE_BOTTLE.getMaxStackSize();
        int space = 0;

        for (ItemStack slot : player.getInventory().getStorageContents()) {
            if (slot == null || slot.isEmpty()) {
                space += maxStack;
            } else if (slot.isSimilar(plainBottle)) {
                space += Math.max(0, maxStack - slot.getAmount());
            }
        }
        return space;
    }

    static RollResult rollExtraction(int availableXp, int requestedBottles, int minCost, int maxCost, RandomGenerator random) {
        if (availableXp < minCost || requestedBottles <= 0) {
            return new RollResult(0, 0);
        }
        if (minCost == maxCost) {
            int count = Math.min(requestedBottles, availableXp / minCost);
            return new RollResult(count, count * minCost);
        }

        int given = 0;
        int spent = 0;
        int remaining = availableXp;
        for (int i = 0; i < requestedBottles; i++) {
            if (remaining < minCost) {
                break;
            }
            int cost = random.nextInt(minCost, maxCost + 1);
            if (cost > remaining) {
                break;
            }
            remaining -= cost;
            spent += cost;
            given++;
        }
        return new RollResult(given, spent);
    }

    static int possibleBottles(int totalXp, int costPerBottle) {
        return totalXp <= 0 ? 0 : totalXp / costPerBottle;
    }

    static long xpCost(int bottles, int costPerBottle) {
        return (long) bottles * costPerBottle;
    }

    static int xpNeededForNextBottle(int totalXp, int costPerBottle) {
        int safeXp = Math.max(0, totalXp);
        return costPerBottle - (safeXp % costPerBottle);
    }

    static String polishPlural(int count, String one, String few, String many) {
        int abs = Math.abs(count);
        if (abs == 1) {
            return one;
        }
        int mod10 = abs % 10;
        int mod100 = abs % 100;
        if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) {
            return few;
        }
        return many;
    }

    static String fmt(long value) {
        return NumberFormat.getIntegerInstance(NUMBER_LOCALE)
                .format(value)
                .replace('\u00A0', ' ')
                .replace('\u202F', ' ');
    }
}
