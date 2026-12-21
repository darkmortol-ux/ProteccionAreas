package com.miplugin.protecciones.persistence;

import org.bukkit.configuration.InvalidConfigurationException;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;

/** Recuperación conservadora: nunca sustituye el principal con un respaldo no validado. */
public final class BackupRecovery {
    private BackupRecovery() {}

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
            if (!YamlIntegrity.hasValidRoot(temp, rootKey)) {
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
