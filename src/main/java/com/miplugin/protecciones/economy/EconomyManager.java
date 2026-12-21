package com.miplugin.protecciones.economy;

import com.miplugin.protecciones.ProteccionesPlugin;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

public class EconomyManager {

    private final ProteccionesPlugin plugin;
    private Economy economy;
    private boolean enabled = false;

    public EconomyManager(ProteccionesPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean setup() {
        // Invalidar primero cualquier proveedor anterior: nunca conservar una conexión obsoleta.
        economy = null;
        enabled = false;

        try {
            var vault = plugin.getServer().getPluginManager().getPlugin("Vault");
            if (vault == null || !vault.isEnabled()) {
                plugin.getLogger().warning("Vault no está instalado o no está activo. Las compras quedan desactivadas.");
                return false;
            }

            RegisteredServiceProvider<Economy> rsp = plugin.getServer()
                    .getServicesManager()
                    .getRegistration(Economy.class);

            if (rsp == null || rsp.getProvider() == null) {
                plugin.getLogger().warning("No hay un proveedor de economía activo registrado en Vault. Las compras quedan desactivadas.");
                return false;
            }

            Economy candidate = rsp.getProvider();
            String providerName = candidate.getName();
            if (providerName == null || providerName.isBlank()) {
                plugin.getLogger().warning("El proveedor de Vault devolvió un nombre inválido. Las compras quedan desactivadas.");
                return false;
            }

            economy = candidate;
            enabled = true;
            plugin.getLogger().info("Conectado correctamente con Vault (" + providerName + ").");
            return true;
        } catch (Exception ex) {
            economy = null;
            enabled = false;
            plugin.getLogger().log(java.util.logging.Level.SEVERE,
                    "Falló la inicialización de Vault. Las operaciones económicas quedan bloqueadas.", ex);
            return false;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public double getBalance(Player player) {
        if (player == null || !enabled || economy == null) return 0;
        try {
            double balance = economy.getBalance(player);
            return Double.isFinite(balance) && balance >= 0.0 ? balance : 0.0;
        } catch (Exception e) {
            plugin.getLogger().warning("Error al consultar saldo de " + player.getName() + ": " + e.getMessage());
            return 0.0;
        }
    }

    public boolean has(Player player, double amount) {
        if (player == null || !enabled || economy == null || !Double.isFinite(amount) || amount <= 0.0) return false;
        try {
            return economy.has(player, amount);
        } catch (Exception e) {
            plugin.getLogger().warning("Error al consultar saldo de " + player.getName() + ": " + e.getMessage());
            return false;
        }
    }

    public boolean withdraw(Player player, double amount) {
        if (player == null || !enabled || economy == null || !Double.isFinite(amount) || amount <= 0.0) return false;
        try {
            return economy.withdrawPlayer(player, amount).transactionSuccess();
        } catch (Exception e) {
            plugin.getLogger().warning("Error al cobrar con Vault a " + player.getName() + ": " + e.getMessage());
            return false;
        }
    }

    public boolean deposit(Player player, double amount) {
        if (player == null || !enabled || economy == null || !Double.isFinite(amount) || amount <= 0.0) return false;
        try {
            return economy.depositPlayer(player, amount).transactionSuccess();
        } catch (Exception e) {
            plugin.getLogger().warning("Error al reembolsar con Vault a " + player.getName() + ": " + e.getMessage());
            return false;
        }
    }

    public String format(double amount) {
        if (enabled && economy != null && Double.isFinite(amount)) {
            try {
                String formatted = economy.format(amount);
                if (formatted != null && !formatted.isBlank()) return formatted;
            } catch (Exception e) {
                plugin.getLogger().warning("El proveedor de Vault falló al formatear una cantidad: " + e.getMessage());
            }
        }
        return "$" + (Double.isFinite(amount) ? amount : 0.0);
    }
}
