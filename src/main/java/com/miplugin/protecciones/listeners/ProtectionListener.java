package com.miplugin.protecciones.listeners;

import com.miplugin.protecciones.ProteccionesPlugin;
import com.miplugin.protecciones.claims.Claim;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.Entity;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.block.data.Directional;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;

import java.util.Set;
import java.util.List;
import java.util.Objects;

public class ProtectionListener implements Listener {

    private final ProteccionesPlugin plugin;

    // Bloques considerados "contenedor/interactivo" que solo dueño/trusted pueden usar
    // (a menos que el dueño esté en estado RAID).
    private static final Set<Material> INTERACTIVE_BLOCKS = Set.of(
            Material.CHEST, Material.TRAPPED_CHEST, Material.BARREL, Material.ENDER_CHEST,
            Material.FURNACE, Material.BLAST_FURNACE, Material.SMOKER,
            Material.CRAFTING_TABLE, Material.ENCHANTING_TABLE,
            Material.ANVIL, Material.CHIPPED_ANVIL, Material.DAMAGED_ANVIL,
            Material.BREWING_STAND, Material.CARTOGRAPHY_TABLE, Material.FLETCHING_TABLE,
            Material.GRINDSTONE, Material.LOOM, Material.SMITHING_TABLE, Material.STONECUTTER,
            Material.SHULKER_BOX, Material.BEACON, Material.LECTERN,
            Material.DISPENSER, Material.DROPPER, Material.HOPPER
    );

    public ProtectionListener(ProteccionesPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onBreak(BlockBreakEvent event) {
        Claim claim = plugin.getClaimManager().getClaimAt(event.getBlock().getLocation());
        Player player = event.getPlayer();
        if (!canBuildInWorldGuard(player, event.getBlock().getLocation())) {
            event.setCancelled(true);
            player.sendMessage(ChatColor.RED + "WorldGuard no permite modificar este bloque.");
            return;
        }
        if (claim == null) return;
        if (canBuild(player, claim)) return;

        event.setCancelled(true);
        player.sendMessage(ChatColor.RED + "Esta zona está protegida. No puedes romper bloques aquí.");
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent event) {
        Claim claim = plugin.getClaimManager().getClaimAt(event.getBlock().getLocation());
        Player player = event.getPlayer();
        if (!canBuildInWorldGuard(player, event.getBlock().getLocation())) {
            event.setCancelled(true);
            player.sendMessage(ChatColor.RED + "WorldGuard no permite colocar bloques aquí.");
            return;
        }
        if (claim == null) {
            trackIfHeavyTnt(event);
            return;
        }
        if (!canBuild(player, claim)) {
            event.setCancelled(true);
            player.sendMessage(ChatColor.RED + "Esta zona está protegida. No puedes colocar bloques aquí.");
            return;
        }
        trackIfHeavyTnt(event);
    }

    private void trackIfHeavyTnt(BlockPlaceEvent event) {
        if (event.getBlock().getType() == Material.TNT
                && plugin.getCustomItems().isHeavyTnt(event.getItemInHand())) {
            plugin.getExplosionListener().markHeavyTntBlock(event.getBlock().getLocation());
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK && event.getAction() != Action.PHYSICAL) return;
        Block block = event.getClickedBlock();
        if (block == null) return;
        if (!canInteractInWorldGuard(event.getPlayer(), block.getLocation())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(ChatColor.RED + "WorldGuard no permite interactuar aquí.");
            return;
        }

        // La colocación de entidades (armor stands, barcos y vagonetas) no genera
        // BlockPlaceEvent. Validarla aquí evita introducir entidades en claims ajenos.
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && isEntityPlacementItem(event.getItem())) {
            String placementItem = event.getItem().getType().name();
            Block placementBlock = placementItem.equals("MINECART") || placementItem.endsWith("_MINECART")
                    ? block : block.getRelative(event.getBlockFace());
            Claim placementClaim = plugin.getClaimManager().getClaimAt(placementBlock.getLocation());
            if (placementClaim != null && !canBuild(event.getPlayer(), placementClaim)) {
                event.setCancelled(true);
                event.getPlayer().sendMessage(ChatColor.RED + "No puedes colocar entidades dentro de esta protección.");
                return;
            }
        }

        if (!isInteractive(block.getType()) && !(block.getState() instanceof Container)) return;

        Claim claim = plugin.getClaimManager().getClaimAt(block.getLocation());
        if (claim == null) return;

        Player player = event.getPlayer();
        if (player.hasPermission("proteccion.admin")) return;
        if (claim.isOwnerOrTrusted(player.getUniqueId())) return;

        // Si el dueño ya perdió todas sus vidas, la protección queda "raideable": cualquiera puede usar cofres, etc.
        if (plugin.getLivesManager().isRaided(claim.getOwner())) return;

        event.setCancelled(true);
        player.sendMessage(ChatColor.RED + "No tienes permiso para usar esto. Pertenece a la protección de otro jugador.");
    }


    /**
     * Los pistones solo pueden mover bloques dentro de la misma protección.
     * Se cancela cualquier movimiento que cruce un límite de claim.
     */
    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (crossesClaimBoundary(event.getBlock(), event.getBlocks(), event.getDirection())
                || !worldGuardAllowsAutomation(event.getBlock().getLocation(), event.getBlocks(),
                    event.getDirection())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        BlockFace movement = event.getDirection().getOppositeFace();
        if (crossesClaimBoundary(event.getBlock(), event.getBlocks(), movement)
                || !worldGuardAllowsAutomation(event.getBlock().getLocation(), event.getBlocks(), movement)) {
            event.setCancelled(true);
        }
    }

    private boolean crossesClaimBoundary(Block piston, List<Block> movedBlocks, BlockFace movementDirection) {
        Claim pistonClaim = plugin.getClaimManager().getClaimAt(piston.getLocation());
        for (Block moved : movedBlocks) {
            Claim sourceClaim = plugin.getClaimManager().getClaimAt(moved.getLocation());
            Claim destinationClaim = plugin.getClaimManager().getClaimAt(moved.getRelative(movementDirection).getLocation());
            if (!sameClaim(pistonClaim, sourceClaim) || !sameClaim(sourceClaim, destinationClaim)) {
                return true;
            }
        }
        return false;
    }

    private boolean sameClaim(Claim first, Claim second) {
        if (first == null || second == null) return first == second;
        return Objects.equals(first.getId(), second.getId());
    }

    /**
     * Evita que agua o lava entren o salgan de una protección por flujo natural.
     * El flujo dentro de una misma zona (o fuera de todas) sigue funcionando normalmente.
     */
    @EventHandler(ignoreCancelled = true)
    public void onFluidFlow(BlockFromToEvent event) {
        Claim source = plugin.getClaimManager().getClaimAt(event.getBlock().getLocation());
        Claim destination = plugin.getClaimManager().getClaimAt(event.getToBlock().getLocation());
        if (!sameClaim(source, destination)
                || !worldGuardAllowsAutomation(event.getBlock().getLocation(), List.of(event.getToBlock()), BlockFace.SELF)) {
            event.setCancelled(true);
        }
    }


    /**
     * Los cubos no deben permitir colocar ni extraer líquidos dentro de claims ajenos.
     */
    @EventHandler(ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        Block target = event.getBlockClicked().getRelative(event.getBlockFace());
        Claim claim = plugin.getClaimManager().getClaimAt(target.getLocation());
        if (!canBuildInWorldGuard(event.getPlayer(), target.getLocation())
                || (claim != null && !canBuild(event.getPlayer(), claim))) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(ChatColor.RED + "No puedes colocar líquidos dentro de esta protección.");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        Claim claim = plugin.getClaimManager().getClaimAt(event.getBlockClicked().getLocation());
        if (!canBuildInWorldGuard(event.getPlayer(), event.getBlockClicked().getLocation())
                || (claim != null && !canBuild(event.getPlayer(), claim))) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(ChatColor.RED + "No puedes retirar líquidos de esta protección.");
        }
    }

    /**
     * Evita usar tolvas para extraer objetos de inventarios protegidos o introducir
     * objetos desde fuera. Los movimientos dentro de la misma protección se permiten.
     */
    @EventHandler(ignoreCancelled = true)
    public void onInventoryMove(InventoryMoveItemEvent event) {
        org.bukkit.Location sourceLocation = getInventoryLocation(event.getSource());
        org.bukkit.Location destinationLocation = getInventoryLocation(event.getDestination());
        // Hopper y hopper-minecart deben poder resolverse a una ubicación física.
        // Si no se puede determinar uno de los extremos, cancelar evita transferencias
        // automatizadas que podrían cruzar un claim sin pasar por la comprobación.
        if (sourceLocation == null || destinationLocation == null) {
            event.setCancelled(true);
            return;
        }
        Claim source = plugin.getClaimManager().getClaimAt(sourceLocation);
        Claim destination = plugin.getClaimManager().getClaimAt(destinationLocation);
        if (!sameClaim(source, destination)
                || !worldGuardAllowsAutomation(sourceLocation, List.of(destinationLocation.getBlock()), BlockFace.SELF)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryPickup(InventoryPickupItemEvent event) {
        org.bukkit.Location inventoryLocation = getInventoryLocation(event.getInventory());
        // Este evento corresponde a inventarios físicos que recogen objetos.
        // Si no se resuelve su ubicación, se bloquea la recogida por seguridad.
        if (inventoryLocation == null) {
            event.setCancelled(true);
            return;
        }
        Claim inventoryClaim = plugin.getClaimManager().getClaimAt(inventoryLocation);
        Claim itemClaim = plugin.getClaimManager().getClaimAt(event.getItem().getLocation());
        if (!sameClaim(inventoryClaim, itemClaim)
                || !worldGuardAllowsAutomation(inventoryLocation, List.of(event.getItem().getLocation().getBlock()), BlockFace.SELF)) {
            event.setCancelled(true);
        }
    }

    /**
     * El fuego no debe destruir bloques de una zona protegida por propagación natural.
     */
    @EventHandler(ignoreCancelled = true)
    public void onBlockBurn(BlockBurnEvent event) {
        if (plugin.getClaimManager().getClaimAt(event.getBlock().getLocation()) != null) {
            event.setCancelled(true);
        }
    }



    /**
     * Los dispensadores no pueden colocar ni retirar líquidos cruzando límites de claims.
     */
    @EventHandler(ignoreCancelled = true)
    public void onDispenserLiquid(BlockDispenseEvent event) {
        Material type = event.getItem().getType();
        if (type != Material.WATER_BUCKET && type != Material.LAVA_BUCKET) return;
        if (!(event.getBlock().getBlockData() instanceof Directional directional)) return;

        Block sourceBlock = event.getBlock();
        Block targetBlock = sourceBlock.getRelative(directional.getFacing());
        Claim source = plugin.getClaimManager().getClaimAt(sourceBlock.getLocation());
        Claim target = plugin.getClaimManager().getClaimAt(targetBlock.getLocation());
        if (!sameClaim(source, target)
                || !worldGuardAllowsAutomation(sourceBlock.getLocation(), List.of(targetBlock), BlockFace.SELF)) {
            event.setCancelled(true);
        }
    }

    /**
     * Impide que fuego iniciado por jugadores o mecanismos se propague dentro de
     * una protección si el jugador no tiene permiso.
     */
    @EventHandler(ignoreCancelled = true)
    public void onBlockIgnite(BlockIgniteEvent event) {
        Claim claim = plugin.getClaimManager().getClaimAt(event.getBlock().getLocation());
        Player igniter = event.getPlayer();
        if (claim == null && igniter == null) return;
        if (igniter == null || !canBuildInWorldGuard(igniter, event.getBlock().getLocation())
                || (claim != null && !canBuild(igniter, claim))) {
            event.setCancelled(true);
            if (igniter != null) {
                igniter.sendMessage(ChatColor.RED + "No puedes iniciar fuego dentro de esta protección.");
            }
        }
    }


    /**
     * Evita que Endermen u otras entidades recojan, coloquen o transformen bloques
     * dentro de protecciones mediante eventos que no pasan por BlockBreak/Place.
     */
    @EventHandler(ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        Claim claim = plugin.getClaimManager().getClaimAt(event.getBlock().getLocation());
        if (claim != null) {
            event.setCancelled(true);
        }
    }


    /** Consulta WorldGuard en los extremos de mecanismos sin actor jugador. */
    private boolean worldGuardAllowsAutomation(org.bukkit.Location source, List<Block> affectedBlocks, BlockFace movement) {
        org.bukkit.plugin.Plugin wg = plugin.getServer().getPluginManager().getPlugin("WorldGuard");
        if (wg == null || !wg.isEnabled()) return true;
        var hook = plugin.getWorldGuardHook();
        if (hook == null || source == null || !hook.canBuildAt(source)) return false;
        for (Block affected : affectedBlocks) {
            if (affected == null || !hook.canBuildAt(affected.getLocation())) return false;
            if (movement != BlockFace.SELF
                    && !hook.canBuildAt(affected.getRelative(movement).getLocation())) return false;
        }
        return true;
    }

    private org.bukkit.Location getInventoryLocation(Inventory inventory) {
        org.bukkit.Location location = inventory.getLocation();
        if (location != null) return location;

        // Hopper minecarts expose their inventory through an entity holder,
        // whose location is not necessarily returned by Inventory#getLocation.
        InventoryHolder holder = inventory.getHolder();
        if (holder instanceof Entity entity) return entity.getLocation();
        if (holder instanceof BlockState state) return state.getLocation();
        if (holder instanceof DoubleChest doubleChest) return doubleChest.getLocation();
        return null;
    }

    private boolean canBuildInWorldGuard(Player player, org.bukkit.Location location) {
        org.bukkit.plugin.Plugin wg = plugin.getServer().getPluginManager().getPlugin("WorldGuard");
        if (wg == null || !wg.isEnabled()) return true;
        var hook = plugin.getWorldGuardHook();
        return hook != null && hook.canBuild(player, location);
    }

    private boolean canInteractInWorldGuard(Player player, org.bukkit.Location location) {
        org.bukkit.plugin.Plugin wg = plugin.getServer().getPluginManager().getPlugin("WorldGuard");
        if (wg == null || !wg.isEnabled()) return true;
        var hook = plugin.getWorldGuardHook();
        return hook != null && hook.canInteract(player, location);
    }

    private boolean canBuild(Player player, Claim claim) {
        if (player.hasPermission("proteccion.admin")) return true;
        return claim.isOwnerOrTrusted(player.getUniqueId());
    }


    private boolean isEntityPlacementItem(org.bukkit.inventory.ItemStack item) {
        if (item == null || item.getType().isAir()) return false;
        String name = item.getType().name();
        return name.equals("ARMOR_STAND")
                || name.equals("ITEM_FRAME")
                || name.equals("GLOW_ITEM_FRAME")
                || name.equals("PAINTING")
                || name.endsWith("_BOAT")
                || name.endsWith("_CHEST_BOAT")
                || name.equals("MINECART")
                || name.endsWith("_MINECART");
    }

    private boolean isInteractive(Material material) {
        String name = material.name();
        return INTERACTIVE_BLOCKS.contains(material)
                || name.endsWith("SHULKER_BOX")
                // Puertas, trampillas, portones, botones y palancas también deben respetar el claim.
                || name.endsWith("_DOOR")
                || name.endsWith("_TRAPDOOR")
                || name.endsWith("_FENCE_GATE")
                || name.endsWith("_BUTTON")
                || material == Material.LEVER
                // Evita activar mecanismos de presión dentro de protecciones ajenas.
                || name.endsWith("_PRESSURE_PLATE")
                || material == Material.TRIPWIRE;
    }
}
