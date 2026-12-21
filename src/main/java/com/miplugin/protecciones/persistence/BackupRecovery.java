package com.miplugin.protecciones.persistence;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;

/** Recuperación conservadora: nunca sustituye el principal con un respaldo no validado. */
public final class BackupRecovery {
    private BackupRecovery() {}

    /** Valida estructura y semántica de cada registro antes de permitir una restauración. */
    public static boolean hasSemanticallyValidBackup(File backup, String rootKey)
            throws IOException, InvalidConfigurationException {
        if (!hasSemanticallyValidBackup(backup, rootKey)) return false;
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(backup);
        ConfigurationSection records = yaml.getConfigurationSection(rootKey);
        if (records == null) return false;
        Set<String> ids = new HashSet<>();
        if ("claims".equals(rootKey)) {
            List<int[]> geometry = new ArrayList<>();
            List<String> worlds = new ArrayList<>();
            for (String key : records.getKeys(false)) {
                ConfigurationSection c = records.getConfigurationSection(key);
                if (c == null || !PersistenceValidation.isValidUuid(key)
                        || !PersistenceValidation.isValidUuid(c.getString("owner"))
                        || !c.isInt("centerX") || !c.isInt("centerZ") || !c.isInt("size")
                        || !c.isLong("createdAt")) return false;
                int x = c.getInt("centerX"), z = c.getInt("centerZ"), size = c.getInt("size");
                if (!PersistenceValidation.isValidClaimRecord(c.getString("owner"), c.getString("world"),
                        x, z, size, c.getLong("createdAt"))) return false;
                List<String> trusted = c.getStringList("trusted");
                if (c.isSet("trusted") && trusted == null) return false;
                for (String trustedId : trusted) {
                    if (!PersistenceValidation.isValidUuid(trustedId) || !ids.add(key + ":" + trustedId)) return false;
                }
                for (int i = 0; i < geometry.size(); i++) {
                    int[] prior = geometry.get(i);
                    if (worlds.get(i).equals(c.getString("world"))
                            && PersistenceValidation.overlaps(prior[0], prior[1], prior[2], x, z, size)) return false;
                }
                geometry.add(new int[]{x, z, size});
                worlds.add(c.getString("world"));
            }
            return true;
        }
        if ("jugadores".equals(rootKey)) {
            for (String key : records.getKeys(false)) {
                ConfigurationSection p = records.getConfigurationSection(key);
                if (p == null || !PersistenceValidation.isValidUuid(key)) return false;
                int deaths = p.getInt("muertes", 0);
                int bonus = p.getInt("vidasExtra", 0);
                int milestones = p.getInt("hitosTiempoJugado", 0);
                if (!PersistenceValidation.isValidLivesRecord(deaths, bonus, milestones)) return false;
                if ((p.isSet("primeraProteccion.x") || p.isSet("primeraProteccion.z")
                        || p.isSet("primeraProteccion.world"))) {
                    if (!p.isInt("primeraProteccion.x") || !p.isInt("primeraProteccion.z")) return false;
                    String world = p.getString("primeraProteccion.world");
                    if (world == null || world.isBlank()
                            || Math.abs((long) p.getInt("primeraProteccion.x")) > 29_999_984L
                            || Math.abs((long) p.getInt("primeraProteccion.z")) > 29_999_984L) return false;
                }
            }
            return true;
        }
        return false;
    }

    public static boolean restore(File primary, File backup, String rootKey) throws IOException {
        if (primary == null || backup == null || rootKey == null || rootKey.isBlank()
                || !backup.isFile()) return false;
        try {
            if (!YamlIntegrity.hasValidRoot(backup, rootKey)) return false;
        } catch (InvalidConfigurationException ex) {
            return false;
        }

        File parent = primary.getAbsoluteFile().getParentFile();
        if (parent == null || (!parent.isDirectory() && !parent.mkdirs())) {
            throw new IOException("No se pudo preparar el directorio de recuperación.");
        }
        File temp = new File(parent, primary.getName() + ".restore.tmp");
        File corrupt = new File(parent, primary.getName() + ".corrupt");
        try {
            Files.copy(backup.toPath(), temp.toPath(), StandardCopyOption.REPLACE_EXISTING);
            if (!hasSemanticallyValidBackup(temp, rootKey)) {
                Files.deleteIfExists(temp.toPath());
                return false;
            }
            if (primary.exists()) {
                Files.copy(primary.toPath(), corrupt.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            try {
                Files.move(temp.toPath(), primary.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp.toPath(), primary.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (InvalidConfigurationException ex) {
            Files.deleteIfExists(temp.toPath());
            return false;
        } catch (IOException ex) {
            Files.deleteIfExists(temp.toPath());
            throw ex;
        }
    }
}
