package com.miplugin.protecciones.integration;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.bukkit.WorldGuardPlugin;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.protection.regions.RegionManager;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Puente opcional con WorldGuard. Esta clase SOLO se instancia (y por lo tanto solo
 * se carga en la JVM) si el plugin "WorldGuard" está presente en el servidor — así,
 * en servidores sin WorldGuard, estas clases nunca se referencian y no hay riesgo
 * de errores de classloading.
 *
 * Objetivo: antes de crear una protección, verificamos que el jugador tenga permiso
 * de construir (según el flag BUILD de WorldGuard) en el área elegida, para evitar que
 * el sistema de protecciones de este plugin choque con regiones ya definidas por
 * WorldGuard (por ejemplo, el spawn del servidor).
 */
public class WorldGuardHook {

    public WorldGuardHook() {
        // El solo hecho de instanciar esta clase ya fuerza a la JVM a cargar las
        // clases de WorldGuard referenciadas arriba; si la versión instalada en el
        // servidor no es compatible, fallará aquí con un error claro en consola en
        // vez de fallar silenciosamente más adelante durante el juego.
    }

    /**
     * Deniega la creación si el volumen completo de la protección intersecta
     * cualquier región WorldGuard no global. Es deliberadamente conservador:
     * evita huecos verticales y regiones pequeñas interiores; el propietario
     * puede pedir a un administrador que ajuste primero la región de WorldGuard.
     */
    public boolean canClaimArea(World world, int minX, int maxX, int minZ, int maxZ) {
        try {
            RegionManager manager = WorldGuard.getInstance().getPlatform()
                    .getRegionContainer().get(BukkitAdapter.adapt(world));
            if (manager == null) return false;

            ProtectedCuboidRegion proposed = new ProtectedCuboidRegion(
                    "__proteccionesareas_check__",
                    BlockVector3.at(minX, world.getMinHeight(), minZ),
                    BlockVector3.at(maxX, world.getMaxHeight() - 1, maxZ));

            for (var region : manager.getApplicableRegions(proposed)) {
                if (!"__global__".equalsIgnoreCase(region.getId())) {
                    return false;
                }
            }
            return true;
        } catch (Exception ex) {
            // Fallo cerrado: no crear si no se puede verificar el volumen.
            return false;
        }
    }

    public static boolean isPresent(Plugin worldGuardPlugin) {
        return worldGuardPlugin != null && worldGuardPlugin.isEnabled();
    }
}
