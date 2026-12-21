package com.miplugin.protecciones.listeners;

import com.miplugin.protecciones.ProteccionesPlugin;
import com.miplugin.protecciones.claims.Claim;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.block.BlockState;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.GlowItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

public class EntityProtectionListener implements Listener {
    private final ProteccionesPlugin plugin;

    public EntityProtectionListener(ProteccionesPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent event) {
        Claim claim = plugin.getClaimManager().getClaimAt(event.getEntity().getLocation());
        if (claim != null && !canAccess(event.getPlayer(), claim)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(ChatColor.RED + "No puedes colocar cuadros ni marcos dentro de esta protección.");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHangingBreak(HangingBreakEvent event) {
        Claim claim = plugin.getClaimManager().getClaimAt(event.getEntity().getLocation());
        if (claim == null) return;

        Entity remover = event instanceof org.bukkit.event.hanging.HangingBreakByEntityEvent byEntity
                ? byEntity.getRemover() : null;
        if (!(remover instanceof Player player) || !canAccess(player, claim)) {
            event.setCancelled(true);
            if (remover instanceof Player player) {
                player.sendMessage(ChatColor.RED + "No puedes retirar cuadros ni marcos de esta protección.");
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onArmorStandManipulate(PlayerArmorStandManipulateEvent event) {
        Claim claim = plugin.getClaimManager().getClaimAt(event.getRightClicked().getLocation());
        if (claim != null && !canAccess(event.getPlayer(), claim)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(ChatColor.RED + "No puedes modificar soportes de armadura dentro de esta protección.");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityDamage(EntityDamageByEntityEvent event) {
        Entity target = event.getEntity();
        if (!(target instanceof ArmorStand) && !(target instanceof ItemFrame)
                && !(target instanceof GlowItemFrame)) return;

        Claim claim = plugin.getClaimManager().getClaimAt(target.getLocation());
        if (claim == null) return;

        Player attacker = event.getDamager() instanceof Player p ? p : null;
        if (attacker == null || !canAccess(attacker, claim)) {
            event.setCancelled(true);
            if (attacker != null) attacker.sendMessage(ChatColor.RED + "No puedes dañar objetos decorativos de esta protección.");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityInteract(PlayerInteractEntityEvent event) {
        Entity target = event.getRightClicked();
        if (!(target instanceof ArmorStand) && !(target instanceof ItemFrame)
                && !(target instanceof GlowItemFrame)) return;

        Claim claim = plugin.getClaimManager().getClaimAt(target.getLocation());
        if (claim != null && !canBuild(event.getPlayer(), claim)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(ChatColor.RED + "No puedes interactuar con objetos de esta protección.");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        Location location = getInventoryLocation(event.getInventory());
        if (location == null) return;

        Claim claim = plugin.getClaimManager().getClaimAt(location);
        if (claim == null) return;

        if (!(event.getPlayer() instanceof Player player) || !canAccess(player, claim)) {
            event.setCancelled(true);
            if (event.getPlayer() instanceof Player player) {
                player.sendMessage(ChatColor.RED + "No puedes abrir inventarios de esta protección.");
            }
        }
    }


    @EventHandler(ignoreCancelled = true)
    public void onVehicleDestroy(VehicleDestroyEvent event) {
        Claim claim = plugin.getClaimManager().getClaimAt(event.getVehicle().getLocation());
        if (claim == null || isRaided(claim)) return;

        Entity attacker = event.getAttacker();
        if (!(attacker instanceof Player player) || !canBuild(player, claim)) {
            event.setCancelled(true);
            if (attacker instanceof Player player) {
                player.sendMessage(ChatColor.RED + "No puedes destruir vehículos dentro de esta protección.");
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onItemPickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        Claim claim = plugin.getClaimManager().getClaimAt(event.getItem().getLocation());
        if (claim != null && !canAccess(player, claim)) {
            event.setCancelled(true);
            player.sendMessage(ChatColor.RED + "No puedes recoger objetos dentro de esta protección.");
        }
    }

    private Location getInventoryLocation(Inventory inventory) {
        Location location = inventory.getLocation();
        if (location != null) return location;
        InventoryHolder holder = inventory.getHolder();
        if (holder instanceof Entity entity) return entity.getLocation();
        if (holder instanceof BlockState state) return state.getLocation();
        if (holder instanceof DoubleChest doubleChest) return doubleChest.getLocation();
        return null;
    }


    private boolean canAccess(Player player, Claim claim) {
        return canBuild(player, claim) || isRaided(claim);
    }

    private boolean isRaided(Claim claim) {
        return plugin.getLivesManager().isRaided(claim.getOwner());
    }

    private boolean canBuild(Player player, Claim claim) {
        return player.hasPermission("proteccion.admin") || claim.isOwnerOrTrusted(player.getUniqueId());
    }
}
