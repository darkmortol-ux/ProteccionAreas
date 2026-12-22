package com.miplugin.protecciones.listeners;

import com.miplugin.protecciones.ProteccionesPlugin;
import com.miplugin.protecciones.lives.LivesManager;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

public class DeathListener implements Listener {

    private final ProteccionesPlugin plugin;

    public DeathListener(ProteccionesPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.getNametagManager().updateTag(event.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        LivesManager.DeathRegistrationResult result =
                plugin.getLivesManager().registerDeath(player.getUniqueId());

        if (result == LivesManager.DeathRegistrationResult.FAILED) {
            player.sendMessage(ChatColor.RED
                    + "No se pudo guardar el descuento de tu vida. Avísale a un administrador.");
            plugin.getLogger().severe("No se pudo registrar la muerte de "
                    + player.getName() + " (" + player.getUniqueId()
                    + "). El contador se revirtió; requiere revisión administrativa.");
            return;
        }

        if (result == LivesManager.DeathRegistrationResult.SAVED) {
            int remaining = plugin.getLivesManager().getRemainingLives(player.getUniqueId());
            if (remaining > 0) {
                String msg = plugin.getConfig().getString("death-warning", "&cTe quedan %vidas% vidas.")
                        .replace("%vidas%", String.valueOf(remaining));
                player.sendMessage(ChatColor.translateAlternateColorCodes('&', msg));
            }
            return;
        }

        String broadcast = plugin.getConfig().getString("raid-triggered-broadcast", "&4[RAID] &c%jugador% se quedó sin vidas.")
                .replace("%jugador%", player.getName());
        plugin.getServer().broadcastMessage(ChatColor.translateAlternateColorCodes('&', broadcast));
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        // Se actualiza en el siguiente tick para asegurar que el jugador ya esté completamente respawneado.
        plugin.getServer().getScheduler().runTask(plugin, () -> plugin.getNametagManager().updateTag(event.getPlayer()));
    }
}
