package com.miplugin.protecciones.claims;

import com.miplugin.protecciones.persistence.YamlIntegrity;
import com.miplugin.protecciones.persistence.BackupRecovery;
import com.miplugin.protecciones.persistence.PersistenceValidation;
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
    private final File file;
    // Evita sobrescribir datos originales si la carga falla o queda incompleta.
    private boolean loadedSuccessfully = false;

    public ClaimManager(ProteccionesPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "claims.yml");
    }

    public List<Claim> getAll() {
        return new ArrayList<>(claimsById.values());
    }

    public List<Claim> getClaimsOf(UUID owner) {
        List<Claim> result = new ArrayList<>();
        for (Claim c : claimsById.values()) {
            if (c.getOwner().equals(owner)) result.add(c);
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
        if (!loadedSuccessfully) {
            throw new IllegalStateException("Los datos de protecciones no se cargaron correctamente; no se permiten cambios.");
        }
        Claim claim = new Claim(UUID.randomUUID(), owner, world, centerX, centerZ, sizeBlocks, System.currentTimeMillis());
        claimsById.put(claim.getId(), claim);
        indexClaim(claim);
        if (!save()) {
            claimsById.remove(claim.getId());
            unindexClaim(claim);
            throw new IllegalStateException("No se pudo guardar la protección. No se aplicaron los cambios.");
        }
        return claim;
    }

    public boolean deleteClaim(Claim claim) {
        if (claim == null || !loadedSuccessfully) return false;
        Claim existing = claimsById.remove(claim.getId());
        if (existing == null) return false;
        unindexClaim(existing);
        if (save()) return true;
        claimsById.put(existing.getId(), existing);
        indexClaim(existing);
        return false;
    }

    private void recoverBackupIfPrimaryUnreadable(String rootKey, String backupName) {
        if (!file.exists()) return;
        try {
            if (BackupRecovery.hasSemanticallyValidBackup(file, rootKey)) return;
            File backup = new File(plugin.getDataFolder(), backupName);
            if (!BackupRecovery.restore(file, backup, rootKey)) {
                plugin.getLogger().severe("No se pudo validar el respaldo " + backupName
                        + ". Se conserva el archivo principal sin modificar.");
                return;
            }
            plugin.getLogger().warning("Se recuperó " + file.getName() + " desde " + backupName
                    + "; el original se conservó como " + file.getName() + ".corrupt");
        } catch (IOException | InvalidConfigurationException ex) {
            plugin.getLogger().severe("Falló la recuperación de " + file.getName()
                    + ". Se conserva el archivo principal: " + ex.getMessage());
        }
    }

    public void load() {
        // Recuperación conservadora: solo sustituir el principal si el respaldo es YAML legible
        // y contiene la estructura raíz esperada. El original se conserva como .corrupt.
        recoverBackupIfPrimaryUnreadable("claims", "claims.yml.bak");
        claimsById.clear();
        claimsByChunk.clear();
        loadedSuccessfully = false;
        if (!file.exists()) {
            loadedSuccessfully = true;
            return;
        }

        YamlConfiguration yaml = new YamlConfiguration();
        try {
            // Propaga YAML malformado; nunca tratar un archivo ilegible como claims vacíos.
            yaml.load(file);
        } catch (IOException | InvalidConfigurationException ex) {
            throw new IllegalStateException(
                    "No se pudo leer claims.yml. Se conserva el archivo original y se cancela el inicio para evitar pérdida de protecciones.",
                    ex);
        }

        var section = yaml.getConfigurationSection("claims");
        if (section == null && !yaml.getKeys(false).isEmpty()) {
            throw new IllegalStateException(
                    "claims.yml no contiene una sección 'claims' válida. No se sobrescribirá el archivo.");
        }

        if (section != null) {
            for (String key : section.getKeys(false)) {
                var c = section.getConfigurationSection(key);
                if (c == null) {
                    throw new IllegalStateException("Registro de protección inválido: " + key);
                }
                try {
                    UUID id = UUID.fromString(key);
                    UUID owner = UUID.fromString(c.getString("owner"));
                    String world = c.getString("world");
                    int centerX = c.getInt("centerX");
                    int centerZ = c.getInt("centerZ");
                    int size = c.getInt("size");
                    long createdAt = c.getLong("createdAt");

                    if (!PersistenceValidation.isValidClaimRecord(owner.toString(), world,
                            centerX, centerZ, size, createdAt)) {
                        throw new IllegalArgumentException("campos fuera de rango o incompletos");
                    }
                    if (claimsById.containsKey(id)) {
                        throw new IllegalArgumentException("UUID duplicado");
                    }
                    if (overlapsAny(world, centerX, centerZ, size)) {
                        throw new IllegalArgumentException("se solapa con otra protección");
                    }

                    Claim claim = new Claim(id, owner, world, centerX, centerZ, size, createdAt);
                    for (String trustedStr : c.getStringList("trusted")) {
                        try {
                            claim.getTrusted().add(UUID.fromString(trustedStr));
                        } catch (IllegalArgumentException invalidTrustedId) {
                            throw new IllegalArgumentException("UUID trusted inválido en la protección " + key,
                                    invalidTrustedId);
                        }
                    }
                    claimsById.put(id, claim);
                    indexClaim(claim);
                } catch (Exception ex) {
                    claimsById.clear();
                    claimsByChunk.clear();
                    throw new IllegalStateException(
                            "Registro de protección '" + key + "' inválido. Se cancela la carga para no perder datos.",
                            ex);
                }
            }
        }

        loadedSuccessfully = true;
        plugin.getLogger().info("Se cargaron " + claimsById.size() + " protecciones correctamente.");
    }

    public boolean save() {
        if (!loadedSuccessfully) {
            plugin.getLogger().severe("Se omitió el guardado de claims.yml porque la carga no terminó correctamente. El archivo original se conserva.");
            return false;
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

        File tempFile = new File(plugin.getDataFolder(), "claims.yml.tmp");
        File backupTemp = new File(plugin.getDataFolder(), "claims.yml.bak.tmp");
        try {
            if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) {
                throw new IOException("No se pudo crear el directorio de datos.");
            }

            // Escribir y volver a leer el temporal antes de tocar los archivos válidos.
            yaml.save(tempFile);
            YamlConfiguration verification = new YamlConfiguration();
            verification.load(tempFile);
            var verifiedClaims = verification.getConfigurationSection("claims");
            if ((verifiedClaims == null && !claimsById.isEmpty())
                    || (verifiedClaims != null && verifiedClaims.getKeys(false).size() != claimsById.size())) {
                throw new IOException("La verificación del archivo temporal de claims falló.");
            }

            // Preparar el respaldo en otro temporal para no dejar un .bak parcial.
            if (file.exists()) {
                YamlConfiguration current = new YamlConfiguration();
                current.load(file);
                if (!current.getKeys(false).isEmpty()
                        && current.getConfigurationSection("claims") == null) {
                    throw new IOException("El archivo actual de claims no es válido; se conserva el respaldo existente.");
                }
                Files.copy(file.toPath(), backupTemp.toPath(), StandardCopyOption.REPLACE_EXISTING);
                YamlConfiguration backupCheck = new YamlConfiguration();
                backupCheck.load(backupTemp);
                if (!backupCheck.getKeys(false).isEmpty()
                        && backupCheck.getConfigurationSection("claims") == null) {
                    throw new IOException("No se pudo validar el respaldo temporal de claims.");
                }
                moveReplacing(backupTemp, new File(plugin.getDataFolder(), "claims.yml.bak"));
            }

            moveReplacing(tempFile, file);
            return true;
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().severe("No se pudo guardar claims.yml de forma segura: " + e.getMessage());
            return false;
        } finally {
            try { Files.deleteIfExists(tempFile.toPath()); } catch (IOException ignored) { }
            try { Files.deleteIfExists(backupTemp.toPath()); } catch (IOException ignored) { }
        }
    }

    private void moveReplacing(File source, File target) throws IOException {
        try {
            Files.move(source.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
