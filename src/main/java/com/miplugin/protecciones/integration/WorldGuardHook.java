package com.miplugin.protecciones.integration;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.bukkit.WorldGuardPlugin;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Puente opcional con WorldGuard. Solo se instancia cuando WorldGuard está habilitado.
 * Ante cualquier error de consulta, deniega la acción (fail-closed).
 */
public class WorldGuardHook {

    private static final long LOG_INTERVAL_MILLIS = 60_000L;
    private static final ConcurrentMap<String, Long> LAST_LOGGED = new ConcurrentHashMap<>();

    public WorldGuardHook() {
    }

    /** Verifica el flag BUILD de WorldGuard. */
    public boolean canBuild(Player player, Location location) {
        try {
            LocalPlayer localPlayer = WorldGuardPlugin.inst().wrapPlayer(player);
            RegionQuery query = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();
            return query.testState(BukkitAdapter.adapt(location), localPlayer, Flags.BUILD);
        } catch (Throwable error) {
            logFailure("canBuild", error);
            return false;
        }
    }

    /** Verifica el flag INTERACT de WorldGuard. */
    public boolean canInteract(Player player, Location location) {
        try {
            LocalPlayer localPlayer = WorldGuardPlugin.inst().wrapPlayer(player);
            RegionQuery query = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();
            return query.testState(BukkitAdapter.adapt(location), localPlayer, Flags.INTERACT);
        } catch (Throwable error) {
            logFailure("canInteract", error);
            return false;
        }
    }

    /**
     * Consulta BUILD para mecanismos automáticos sin jugador responsable.
     * WorldGuard evalúa las reglas regionales/globales sin atribuir un actor.
     */
    public boolean canBuildAt(Location location) {
        try {
            RegionQuery query = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();
            return query.testState(BukkitAdapter.adapt(location), null, Flags.BUILD);
        } catch (Throwable error) {
            logFailure("canBuildAt", error);
            return false;
        }
    }

    /** Consulta INTERACT para mecanismos automáticos sin jugador responsable. */
    public boolean canInteractAt(Location location) {
        try {
            RegionQuery query = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();
            return query.testState(BukkitAdapter.adapt(location), null, Flags.INTERACT);
        } catch (Throwable error) {
            logFailure("canInteractAt", error);
            return false;
        }
    }

    private void logFailure(String operation, Throwable error) {
        long now = System.currentTimeMillis();
        String key = operation + ":" + error.getClass().getName();
        Long previous = LAST_LOGGED.put(key, now);
        if (previous == null || now - previous >= LOG_INTERVAL_MILLIS) {
            Bukkit.getLogger().severe("[ProteccionesAreas] Falló la consulta de WorldGuard en "
                    + operation + "; la acción fue denegada por seguridad. Causa: "
                    + error.getClass().getSimpleName() + ": " + String.valueOf(error.getMessage()));
        }
    }

    public static boolean isPresent(Plugin worldGuardPlugin) {
        return worldGuardPlugin != null && worldGuardPlugin.isEnabled();
    }
}
