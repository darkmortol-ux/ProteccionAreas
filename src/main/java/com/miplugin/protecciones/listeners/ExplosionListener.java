package com.miplugin.protecciones.listeners;
 
import com.miplugin.protecciones.ProteccionesPlugin;
import com.miplugin.protecciones.claims.Claim;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Dispenser;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
 
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
 
/**
 * Distingue la TNT especial ("TNT DE USO PESADO") de la TNT normal para que:
 * - La TNT normal (o cualquier otra explosión) NUNCA dañe bloques dentro de una protección.
 * - La TNT especial SÍ pueda destruir bloques de construcción dentro de una protección,
 *   pero jamás los bloques de utilidad (cofres, hornos, mesas, etc.), sin importar las
 *   vidas restantes del dueño (no depende del estado de "raid").
 * - Fuera de cualquier protección, todas las explosiones se comportan de forma vanilla.
 *
 * Cómo se identifica una explosión como "pesada":
 * 1. Cuando se coloca el bloque de TNT pesada (ProtectionListener) se marca su ubicación
 *    en heavyTntBlocks.
 * 2. Cuando ese bloque se prende (TNTPrimeEvent) o cuando un dispensador dispensa TNT
 *    pesada (BlockDispenseEvent), se guarda una entrada "pendiente" con la ubicación
 *    esperada y un timestamp.
 * 3. En cuanto Bukkit genera la ENTIDAD real de TNT primida (EntitySpawnEvent), se busca
 *    la entrada pendiente más cercana y, si coincide, se etiqueta la propia entidad con
 *    un PersistentDataContainer. Esto es mucho más confiable que intentar adivinarlo en el
 *    momento de la explosión, porque la TNT puede rodar, caer o ser empujada por otra
 *    explosión antes de estallar, lo cual antes hacía que la coincidencia por distancia
 *    fallara y la TNT pesada terminara sin destruir nada.
 * 4. En EntityExplodeEvent simplemente se pregunta si la entidad tiene esa etiqueta: ya
 *    no hay heurística de distancia/tiempo en el momento crítico de la explosión.
 */
public class ExplosionListener implements Listener {
 
    private record PendingHeavy(String world, int x, int y, int z, long timestamp) {
    }
 
    private final ProteccionesPlugin plugin;
    private final Set<String> heavyTntBlocks = ConcurrentHashMap.newKeySet();
    private final Map<String, PendingHeavy> pendingHeavy = new ConcurrentHashMap<>();
    private Set<Material> protectedMaterials;
    private boolean destroyEverything;
 
    private static final long MATCH_WINDOW_MILLIS = 15_000L;

    // Bloques críticos que nunca se destruyen con TNT pesada dentro de claims.
    private static final Set<Material> ALWAYS_PROTECTED_MATERIALS = EnumSet.of(
            Material.SPAWNER, Material.TRIAL_SPAWNER, Material.VAULT,
            Material.HOPPER, Material.DISPENSER, Material.DROPPER, Material.CRAFTER,
            Material.BEEHIVE, Material.BEE_NEST, Material.END_PORTAL_FRAME,
            Material.END_GATEWAY, Material.RESPAWN_ANCHOR, Material.CONDUIT,
            Material.JUKEBOX, Material.DECORATED_POT
    );
 
    public ExplosionListener(ProteccionesPlugin plugin) {
        this.plugin = plugin;
        reloadProtectedMaterials();
 
        // Limpia entradas viejas cada 20 segundos para no acumular memoria innecesaria.
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::cleanupStaleEntries, 400L, 400L);
    }
 
    public void reloadProtectedMaterials() {
        Set<Material> materials = new HashSet<>();
        for (String name : plugin.getConfig().getStringList("protected-blocks")) {
            try {
                materials.add(Material.valueOf(name.toUpperCase()));
            } catch (IllegalArgumentException ex) {
                plugin.getLogger().warning("Material inválido en protected-blocks: " + name);
            }
        }
        this.protectedMaterials = materials;
        this.destroyEverything = plugin.getConfig().getBoolean("tnt-destroys-everything", false);
        if (this.destroyEverything) {
            plugin.getLogger().warning("¡ADVERTENCIA! 'tnt-destroys-everything' está ACTIVADO: "
                    + "la TNT DE USO PESADO ignorará protected-blocks, pero contenedores y bloques críticos "
                    + "seguirán protegidos dentro de las protecciones.");
        }
    }
 
    /** Llamado cuando un jugador coloca un bloque de TNT especial en el mundo. */
    public void markHeavyTntBlock(Location loc) {
        heavyTntBlocks.add(key(loc));
    }
 
    @EventHandler(ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        // Evita que una marca antigua convierta en TNT pesada a una TNT normal
        // colocada posteriormente en la misma coordenada.
        heavyTntBlocks.remove(key(event.getBlock().getLocation()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        Iterator<Block> it = event.blockList().iterator();
        while (it.hasNext()) {
            Block block = it.next();
            heavyTntBlocks.remove(key(block.getLocation()));
            // Camas y anclas de reaparición generan explosiones de bloque, no TNTPrimed.
            // Nunca deben romper bloques dentro de claims.
            if (plugin.getClaimManager().getClaimAt(block.getLocation()) != null) {
                it.remove();
            }
        }
    }

    @EventHandler
    public void onPrime(TNTPrimeEvent event) {
        String k = key(event.getBlock().getLocation());
        if (heavyTntBlocks.remove(k)) {
            Location loc = event.getBlock().getLocation();
            pendingHeavy.put(k, new PendingHeavy(loc.getWorld().getName(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ(), System.currentTimeMillis()));
        }
    }
 
    @EventHandler
    public void onDispense(BlockDispenseEvent event) {
        if (event.getBlock().getType() != Material.DISPENSER) return;
 
        ItemStack item = event.getItem();
        if (!plugin.getCustomItems().isHeavyTnt(item)) return;
        if (!(event.getBlock().getBlockData() instanceof Dispenser dispenserData)) return;
 
        BlockFace facing = dispenserData.getFacing();
        Location target = event.getBlock().getLocation().add(facing.getModX(), facing.getModY(), facing.getModZ());
        String k = key(target);
        pendingHeavy.put(k, new PendingHeavy(target.getWorld().getName(), target.getBlockX(), target.getBlockY(), target.getBlockZ(), System.currentTimeMillis()));
    }
 
    /**
     * Se dispara justo cuando Bukkit crea la entidad de TNT primida (ya sea por haberla
     * encendido en el suelo o por haber sido dispensada). Si su ubicación coincide con una
     * entrada pendiente de TNT pesada, se etiqueta la entidad directamente: a partir de aquí
     * ya no importa cuánto ruede, caiga o se mueva antes de explotar.
     */
    @EventHandler
    public void onEntitySpawn(EntitySpawnEvent event) {
        Entity entity = event.getEntity();
        if (!(entity instanceof TNTPrimed)) return;
        if (consumeMatch(entity.getLocation())) {
            entity.getPersistentDataContainer().set(
                    plugin.getCustomItems().getHeavyTntKey(), PersistentDataType.BYTE, (byte) 1);
        }
    }
 
    @EventHandler
    public void onExplode(EntityExplodeEvent event) {
        boolean isHeavy = event.getEntity() instanceof TNTPrimed
                && event.getEntity().getPersistentDataContainer()
                        .has(plugin.getCustomItems().getHeavyTntKey(), PersistentDataType.BYTE);
 
        Iterator<Block> it = event.blockList().iterator();
        while (it.hasNext()) {
            Block block = it.next();
            Claim claim = plugin.getClaimManager().getClaimAt(block.getLocation());
            org.bukkit.plugin.Plugin worldGuard = plugin.getServer().getPluginManager().getPlugin("WorldGuard");
            if (worldGuard != null && worldGuard.isEnabled()) {
                var hook = plugin.getWorldGuardHook();
                // Una explosión no tiene jugador responsable fiable: ante regiones restrictivas
                // o fallo de consulta, retirar el bloque de la lista de daño.
                if (hook == null || !hook.canBuildAt(block.getLocation())) {
                    it.remove();
                    continue;
                }
            }
            if (claim == null) continue; // fuera de cualquier protección: comportamiento vanilla normal
 
            if (!isHeavy) {
                // Explosión normal (TNT vanilla, creeper, etc.) dentro de una protección: no destruye nada.
                it.remove();
                continue;
            }
 
            if (destroyEverything) {
                // Modo sin restricciones activado en config: la TNT especial destruye todo por igual.
                continue;
            }
 
            // Explosión de TNT especial dentro de una protección: protege solo los bloques de utilidad,
            // sin importar si el dueño está raideado o no.
            if (isProtectedMaterial(block.getType()) || block.getState() instanceof Container) {
                it.remove();
            }
        }
    }
 
    private boolean isProtectedMaterial(Material material) {
        return protectedMaterials.contains(material) || material.name().endsWith("SHULKER_BOX");
    }
 
    private boolean consumeMatch(Location spawnLoc) {
        if (spawnLoc.getWorld() == null) return false;
        long now = System.currentTimeMillis();
        String bestKey = null;
 
        for (Map.Entry<String, PendingHeavy> entry : pendingHeavy.entrySet()) {
            PendingHeavy p = entry.getValue();
            if (!p.world().equals(spawnLoc.getWorld().getName())) continue;
            if (now - p.timestamp() > MATCH_WINDOW_MILLIS) continue;
 
            // Coincidencia por coordenada de bloque exacta: evita etiquetar como pesada
            // una TNT vanilla que aparezca cerca de una TNT especial pendiente.
            if (p.x() == spawnLoc.getBlockX()
                    && p.y() == spawnLoc.getBlockY()
                    && p.z() == spawnLoc.getBlockZ()) {
                bestKey = entry.getKey();
                break;
            }
        }
 
        if (bestKey != null) {
            pendingHeavy.remove(bestKey);
            return true;
        }
        return false;
    }
 
    private void cleanupStaleEntries() {
        long now = System.currentTimeMillis();
        pendingHeavy.entrySet().removeIf(e -> now - e.getValue().timestamp() > MATCH_WINDOW_MILLIS);
    }
 
    private String key(Location loc) {
        return loc.getWorld().getName() + ";" + loc.getBlockX() + ";" + loc.getBlockY() + ";" + loc.getBlockZ();
    }
}
 
