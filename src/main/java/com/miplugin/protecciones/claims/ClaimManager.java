package com.miplugin.protecciones.claims;

import com.miplugin.protecciones.ProteccionesPlugin;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.configuration.InvalidConfigurationException;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

public class ClaimManager {

    private final ProteccionesPlugin plugin;
    private final Map<UUID, Claim> claimsById = new LinkedHashMap<>();
    private final Map<String, Map<Long, Set<UUID>>> claimsByChunk = new HashMap<>();
    private final Map<UUID, Set<UUID>> claimIdsByOwner = new HashMap<>();
    private final File file;
    private boolean persistenceBlocked;

    public ClaimManager(ProteccionesPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "claims.yml");
    }

    public List<Claim> getAll() {
        return new ArrayList<>(claimsById.values());
    }

    public List<Claim> getClaimsOf(UUID owner) {
        Set<UUID> ids = claimIdsByOwner.get(owner);
        if (ids == null || ids.isEmpty()) return new ArrayList<>();

        List<Claim> result = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            Claim claim = claimsById.get(id);
            if (claim != null) result.add(claim);
        }
        return result;
    }

    /** Devuelve la protección que contiene esa ubicación, o null si no hay ninguna. */
    public Claim getClaimAt(Location loc) {
        if (loc == null || loc.getWorld() == null) return null;
        String world = loc.getWorld().getName();
        long key = chunkKey(loc.getBlockX() >> 4, loc.getBlockZ() >> 4);
        Map<Long, Set<UUID>> index = claimsByChunk.get(world);
        if (index == null) return null;
        Set<UUID> candidates = index.get(key);
        if (candidates == null) return null;
        for (UUID id : candidates) {
            Claim claim = claimsById.get(id);
            if (claim != null && claim.contains(loc)) return claim;
        }
        return null;
    }

    public boolean overlapsAny(String world, int centerX, int centerZ, int sizeBlocks) {
        if (world == null || world.isBlank() || sizeBlocks <= 0) return false;
        int half = sizeBlocks / 2;
        int minX = centerX - half, maxX = centerX + half - 1;
        int minZ = centerZ - half, maxZ = centerZ + half - 1;
        Map<Long, Set<UUID>> index = claimsByChunk.get(world);
        if (index == null) return false;
        Set<UUID> checked = new HashSet<>();
        for (int x = minX >> 4; x <= maxX >> 4; x++) {
            for (int z = minZ >> 4; z <= maxZ >> 4; z++) {
                Set<UUID> ids = index.get(chunkKey(x, z));
                if (ids == null) continue;
                for (UUID id : ids) {
                    if (!checked.add(id)) continue;
                    Claim claim = claimsById.get(id);
                    if (claim != null && claim.overlaps(world, centerX, centerZ, sizeBlocks)) return true;
                }
            }
        }
        return false;
    }

    private long chunkKey(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    private void indexClaim(Claim claim) {
        Map<Long, Set<UUID>> index = claimsByChunk.computeIfAbsent(claim.getWorld(), k -> new HashMap<>());
        for (int x = claim.getMinX() >> 4; x <= claim.getMaxX() >> 4; x++) {
            for (int z = claim.getMinZ() >> 4; z <= claim.getMaxZ() >> 4; z++) {
                index.computeIfAbsent(chunkKey(x, z), k -> new HashSet<>()).add(claim.getId());
            }
        }
    }

    private void indexOwner(Claim claim) {
        claimIdsByOwner.computeIfAbsent(claim.getOwner(), k -> new LinkedHashSet<>()).add(claim.getId());
    }

    private void unindexOwner(Claim claim) {
        Set<UUID> ids = claimIdsByOwner.get(claim.getOwner());
        if (ids == null) return;
        ids.remove(claim.getId());
        if (ids.isEmpty()) claimIdsByOwner.remove(claim.getOwner());
    }

    private void unindexClaim(Claim claim) {
        Map<Long, Set<UUID>> index = claimsByChunk.get(claim.getWorld());
        if (index == null) return;
        for (int x = claim.getMinX() >> 4; x <= claim.getMaxX() >> 4; x++) {
            for (int z = claim.getMinZ() >> 4; z <= claim.getMaxZ() >> 4; z++) {
                long key = chunkKey(x, z);
                Set<UUID> ids = index.get(key);
                if (ids != null) {
                    ids.remove(claim.getId());
                    if (ids.isEmpty()) index.remove(key);
                }
            }
        }
        if (index.isEmpty()) claimsByChunk.remove(claim.getWorld());
    }

    public Claim createClaim(UUID owner, String world, int centerX, int centerZ, int sizeBlocks) {
        if (owner == null || world == null || world.isBlank()
                || (sizeBlocks != 16 && sizeBlocks != 32)
                || Math.abs((long) centerX) > 29_999_984L
                || Math.abs((long) centerZ) > 29_999_984L) {
            throw new IllegalArgumentException("Datos de protección inválidos.");
        }
        if (overlapsAny(world, centerX, centerZ, sizeBlocks)) {
            throw new IllegalArgumentException("La protección se solapa con otra existente.");
        }
        Claim claim = new Claim(UUID.randomUUID(), owner, world, centerX, centerZ, sizeBlocks, System.currentTimeMillis());
        claimsById.put(claim.getId(), claim);
        indexClaim(claim);
        indexOwner(claim);
        save();
        return claim;
    }

    public void deleteClaim(Claim claim) {
        if (claim == null) return;
        claimsById.remove(claim.getId());
        unindexClaim(claim);
        unindexOwner(claim);
        save();
    }

    public void load() {
        claimsById.clear();
        claimsByChunk.clear();
        claimIdsByOwner.clear();
        persistenceBlocked = false;
        if (!file.exists()) return;

        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            persistenceBlocked = true;
            plugin.getLogger().severe("claims.yml está dañado o no se puede leer. Se conservará sin sobrescribir para evitar pérdida de datos: " + e.getMessage());
            return;
        }
        var section = yaml.getConfigurationSection("claims");
        if (section == null) {
            persistenceBlocked = true;
            plugin.getLogger().severe("claims.yml no contiene la sección 'claims'. Se conservará el archivo original y se bloqueará el guardado automático.");
            return;
        }

        for (String key : section.getKeys(false)) {
            var c = section.getConfigurationSection(key);
            if (c == null) {
                persistenceBlocked = true;
                plugin.getLogger().warning("La entrada '" + key + "' de claims.yml no es válida. Se bloqueará el guardado automático.");
                continue;
            }
            try {
                UUID id = UUID.fromString(key);
                UUID owner = UUID.fromString(c.getString("owner"));
                String world = c.getString("world");
                int centerX = c.getInt("centerX");
                int centerZ = c.getInt("centerZ");
                int size = c.getInt("size");
                long createdAt = c.getLong("createdAt");

                if (world == null || world.isBlank()
                        || (size != 16 && size != 32)
                        || Math.abs((long) centerX) > 29_999_984L
                        || Math.abs((long) centerZ) > 29_999_984L
                        || createdAt < 0L) {
                    persistenceBlocked = true;
                    plugin.getLogger().warning("Se omitió la protección " + key + " por contener datos inválidos; se bloqueará el guardado automático para conservar el archivo original.");
                    continue;
                }
                if (overlapsAny(world, centerX, centerZ, size)) {
                    persistenceBlocked = true;
                    plugin.getLogger().warning("Se omitió la protección " + key + " porque se solapa con otra ya cargada; se bloqueará el guardado automático para conservar el archivo original.");
                    continue;
                }

                Claim claim = new Claim(id, owner, world, centerX, centerZ, size, createdAt);
                if (c.isSet("trusted") && !(c.get("trusted") instanceof List<?>)) {
                    throw new IllegalArgumentException("La lista trusted no tiene un formato válido.");
                }
                for (String trustedStr : c.getStringList("trusted")) {
                    try {
                        claim.getTrusted().add(UUID.fromString(trustedStr));
                    } catch (IllegalArgumentException ex) {
                        throw new IllegalArgumentException("UUID inválido en trusted: " + trustedStr, ex);
                    }
                }
                claimsById.put(id, claim);
                indexClaim(claim);
                indexOwner(claim);
            } catch (Exception e) {
                persistenceBlocked = true;
                plugin.getLogger().warning("No se pudo cargar la protección " + key + "; se bloqueará el guardado automático para conservar el archivo original: " + e.getMessage());
            }
        }
    }

    public void save() {
        if (persistenceBlocked) {
            plugin.getLogger().severe("Se omitió el guardado de claims.yml porque la carga detectó datos dañados o inválidos. Corrige o respalda el archivo y reinicia el servidor.");
            return;
        }

        YamlConfiguration yaml = new YamlConfiguration();
        for (Claim claim : claimsById.values()) {
            String path = "claims." + claim.getId();
            int centerX = (claim.getMinX() + claim.getMaxX() + 1) / 2;
            int centerZ = (claim.getMinZ() + claim.getMaxZ() + 1) / 2;

            yaml.set(path + ".owner", claim.getOwner().toString());
            yaml.set(path + ".world", claim.getWorld());
            yaml.set(path + ".centerX", centerX);
            yaml.set(path + ".centerZ", centerZ);
            yaml.set(path + ".size", claim.getSizeBlocks());
            yaml.set(path + ".createdAt", claim.getCreatedAt());

            List<String> trustedList = new ArrayList<>();
            for (UUID u : claim.getTrusted()) trustedList.add(u.toString());
            yaml.set(path + ".trusted", trustedList);
        }

        try {
            if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) {
                throw new IOException("No se pudo crear el directorio de datos.");
            }

            // Escribir primero a un archivo temporal y reemplazar el principal al final.
            // Así un apagado durante el guardado no deja claims.yml truncado o vacío.
            File tempFile = new File(plugin.getDataFolder(), "claims.yml.tmp");
            yaml.save(tempFile);
            try {
                Files.move(tempFile.toPath(), file.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tempFile.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            plugin.getLogger().severe("No se pudo guardar claims.yml de forma segura: " + e.getMessage());
        }
    }
}
