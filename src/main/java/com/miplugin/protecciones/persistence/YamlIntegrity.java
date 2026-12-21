package com.miplugin.protecciones.persistence;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;

/**
 * Strict structural checks for persisted plugin YAML files.
 * A file is valid only when it parses and contains the expected root section.
 */
public final class YamlIntegrity {
    private YamlIntegrity() {
    }

    public static boolean hasValidRoot(File file, String rootKey)
            throws IOException, InvalidConfigurationException {
        if (file == null || rootKey == null || rootKey.isBlank() || !file.isFile()) {
            return false;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(file);
        return yaml.getConfigurationSection(rootKey) != null;
    }
}
