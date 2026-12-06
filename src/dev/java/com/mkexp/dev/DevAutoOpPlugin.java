package com.mkexp.dev;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Dev-server-only helper plugin that grants operator status to every player who joins.
 */
public final class DevAutoOpPlugin extends JavaPlugin implements Listener {

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        for (Player player : getServer().getOnlinePlayers()) {
            grantOp(player);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        grantOp(event.getPlayer());
    }

    private void grantOp(Player player) {
        if (!player.isOp()) {
            player.setOp(true);
            player.updateCommands();
        }
    }
}
