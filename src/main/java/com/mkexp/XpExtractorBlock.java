package com.mkexp;

import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.Iterator;
import java.util.List;

/**
 * Convenience block crafted from 4 Experience Bottles, 4 Stone, and 1 Slimeball/Slime Block in the center.
 * Standing and crouching on the block converts player XP at 16 bottles per second (4 bottles every 5 ticks).
 */
public final class XpExtractorBlock implements Listener {

    public static final Material BLOCK_MATERIAL = Material.CHISELED_STONE_BRICKS;
    public static final long TICK_INTERVAL = 5L; // 4 times per second
    public static final int BOTTLES_PER_PULSE = 4; // 4 * 4 = 16 bottles/second

    private final MkExpPlugin plugin;
    private final NamespacedKey itemKey;
    private final NamespacedKey chunkBlocksKey;
    private final List<NamespacedKey> recipeKeys;

    public XpExtractorBlock(MkExpPlugin plugin) {
        this.plugin = plugin;
        this.itemKey = new NamespacedKey(plugin, "xp_extractor");
        this.chunkBlocksKey = new NamespacedKey(plugin, "xp_extractor_blocks");
        this.recipeKeys = List.of(
                new NamespacedKey(plugin, "xp_extractor"),
                new NamespacedKey(plugin, "xp_extractor_alt")
        );
    }

    public void register() {
        registerRecipes();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        discoverForOnlinePlayers();
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::tickSneakingPlayers, TICK_INTERVAL, TICK_INTERVAL);
    }

    private void registerRecipes() {
        ItemStack result = createExtractorItem();
        RecipeChoice slimeChoice = new RecipeChoice.MaterialChoice(Material.SLIME_BALL, Material.SLIME_BLOCK);

        NamespacedKey key1 = recipeKeys.get(0);
        plugin.getServer().removeRecipe(key1);
        ShapedRecipe stoneCorners = new ShapedRecipe(key1, result);
        stoneCorners.shape("SES", "ELE", "SES");
        stoneCorners.setIngredient('S', Material.STONE);
        stoneCorners.setIngredient('E', Material.EXPERIENCE_BOTTLE);
        stoneCorners.setIngredient('L', slimeChoice);
        stoneCorners.setGroup("mkexp_extractor");
        plugin.getServer().addRecipe(stoneCorners);

        NamespacedKey key2 = recipeKeys.get(1);
        plugin.getServer().removeRecipe(key2);
        ShapedRecipe bottleCorners = new ShapedRecipe(key2, result);
        bottleCorners.shape("ESE", "SLS", "ESE");
        bottleCorners.setIngredient('S', Material.STONE);
        bottleCorners.setIngredient('E', Material.EXPERIENCE_BOTTLE);
        bottleCorners.setIngredient('L', slimeChoice);
        bottleCorners.setGroup("mkexp_extractor");
        plugin.getServer().addRecipe(bottleCorners);
    }

    private void discoverForOnlinePlayers() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            player.discoverRecipes(recipeKeys);
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        event.getPlayer().discoverRecipes(recipeKeys);
    }

    @EventHandler
    public void onServerLoad(ServerLoadEvent event) {
        for (NamespacedKey key : recipeKeys) {
            if (!plugin.getServer().hasRecipe(key)) {
                registerRecipes();
                discoverForOnlinePlayers();
                return;
            }
        }
    }

    @EventHandler
    public void onResourcesReloaded(ServerResourcesReloadedEvent event) {
        registerRecipes();
        discoverForOnlinePlayers();
    }

    public ItemStack createExtractorItem() {
        ItemStack item = ItemStack.of(BLOCK_MATERIAL);
        ItemMeta meta = item.getItemMeta();
        Component name = plugin.renderMessage("extractor-name")
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
        Component lore = plugin.renderMessage("extractor-lore")
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);

        meta.displayName(name);
        meta.lore(List.of(lore));
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isExtractorItem(ItemStack item) {
        if (item == null || item.getType() != BLOCK_MATERIAL || !item.hasItemMeta()) {
            return false;
        }
        return item.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    private void tickSneakingPlayers() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (!player.isSneaking() || !player.hasPermission("mkexp.getxp")) {
                continue;
            }

            Block standingOn = getBlockUnderFeet(player);
            if (standingOn == null || standingOn.getType() != BLOCK_MATERIAL || !isExtractorBlock(standingOn)) {
                continue;
            }

            int xp = MkExpPlugin.currentXp(player);
            if (xp < plugin.getMinXpPerBottle()) {
                continue;
            }

            int space = MkExpPlugin.availableBottleSpace(player);
            if (space <= 0) {
                player.sendActionBar(plugin.renderMessage("extractor-no-space"));
                continue;
            }

            int target = Math.min(BOTTLES_PER_PULSE, space);
            MkExpPlugin.RollResult result = plugin.extractBottles(player, xp, target);
            if (result.bottles() <= 0) {
                continue;
            }

            int remainingXp = MkExpPlugin.currentXp(player);
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.35f, 1.35f);
            standingOn.getWorld().spawnParticle(
                    Particle.HAPPY_VILLAGER,
                    standingOn.getLocation().add(0.5, 1.05, 0.5),
                    3, 0.25, 0.05, 0.25, 0
            );
            player.sendActionBar(plugin.renderMessage("extractor-actionbar",
                    Placeholder.unparsed("bottles", MkExpPlugin.fmt(result.bottles())),
                    Placeholder.unparsed("bottle_word", plugin.bottleWord(result.bottles())),
                    Placeholder.unparsed("remaining_xp", MkExpPlugin.fmt(remainingXp))));
        }
    }

    private static Block getBlockUnderFeet(Player player) {
        Location loc = player.getLocation();
        Block below = loc.clone().subtract(0.0, 0.1, 0.0).getBlock();
        double dy = loc.getY() - below.getY();
        if (dy < 0.9 || dy > 1.15) {
            return null;
        }
        return below;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Block block = event.getBlockPlaced();
        if (isExtractorItem(event.getItemInHand())) {
            addExtractorBlock(block);
        } else {
            // Clear any stale entry if a previous extractor was replaced externally
            removeExtractorBlock(block);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (block.getType() != BLOCK_MATERIAL || !removeExtractorBlock(block)) {
            return;
        }
        if (event.getPlayer().getGameMode() != GameMode.CREATIVE) {
            event.setDropItems(false);
            block.getWorld().dropItemNaturally(block.getLocation().toCenterLocation(), createExtractorItem());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        handleExplosion(event.blockList());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        handleExplosion(event.blockList());
    }

    private void handleExplosion(List<Block> blocks) {
        Iterator<Block> it = blocks.iterator();
        while (it.hasNext()) {
            Block block = it.next();
            if (block.getType() == BLOCK_MATERIAL && removeExtractorBlock(block)) {
                it.remove();
                block.setType(Material.AIR);
                block.getWorld().dropItemNaturally(block.getLocation().toCenterLocation(), createExtractorItem());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        for (Block block : event.getBlocks()) {
            if (block.getType() == BLOCK_MATERIAL && isExtractorBlock(block)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        for (Block block : event.getBlocks()) {
            if (block.getType() == BLOCK_MATERIAL && isExtractorBlock(block)) {
                event.setCancelled(true);
                return;
            }
        }
    }

    private boolean isExtractorBlock(Block block) {
        long target = packLocalPos(block.getX(), block.getY(), block.getZ());
        long[] stored = block.getChunk().getPersistentDataContainer().get(chunkBlocksKey, PersistentDataType.LONG_ARRAY);
        if (stored == null) {
            return false;
        }
        for (long pos : stored) {
            if (pos == target) {
                return true;
            }
        }
        return false;
    }

    private void addExtractorBlock(Block block) {
        long target = packLocalPos(block.getX(), block.getY(), block.getZ());
        PersistentDataContainer pdc = block.getChunk().getPersistentDataContainer();
        long[] stored = pdc.get(chunkBlocksKey, PersistentDataType.LONG_ARRAY);
        if (stored == null || stored.length == 0) {
            pdc.set(chunkBlocksKey, PersistentDataType.LONG_ARRAY, new long[]{target});
            return;
        }
        for (long pos : stored) {
            if (pos == target) {
                return;
            }
        }
        long[] updated = new long[stored.length + 1];
        System.arraycopy(stored, 0, updated, 0, stored.length);
        updated[stored.length] = target;
        pdc.set(chunkBlocksKey, PersistentDataType.LONG_ARRAY, updated);
    }

    private boolean removeExtractorBlock(Block block) {
        long target = packLocalPos(block.getX(), block.getY(), block.getZ());
        PersistentDataContainer pdc = block.getChunk().getPersistentDataContainer();
        long[] stored = pdc.get(chunkBlocksKey, PersistentDataType.LONG_ARRAY);
        if (stored == null || stored.length == 0) {
            return false;
        }

        int foundIndex = -1;
        for (int i = 0; i < stored.length; i++) {
            if (stored[i] == target) {
                foundIndex = i;
                break;
            }
        }
        if (foundIndex < 0) {
            return false;
        }

        if (stored.length == 1) {
            pdc.remove(chunkBlocksKey);
        } else {
            long[] updated = new long[stored.length - 1];
            System.arraycopy(stored, 0, updated, 0, foundIndex);
            System.arraycopy(stored, foundIndex + 1, updated, foundIndex, stored.length - foundIndex - 1);
            pdc.set(chunkBlocksKey, PersistentDataType.LONG_ARRAY, updated);
        }
        return true;
    }

    static long packLocalPos(int x, int y, int z) {
        return ((long) (x & 15) << 36) | ((long) (z & 15) << 32) | (y & 0xFFFFFFFFL);
    }
}
