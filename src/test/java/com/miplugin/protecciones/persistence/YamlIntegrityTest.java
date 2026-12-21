package com.miplugin.protecciones.persistence;

import org.bukkit.configuration.InvalidConfigurationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class YamlIntegrityTest {

    @TempDir
    Path tempDir;

    @Test
    void acceptsFileWithExpectedRootSection() throws IOException, InvalidConfigurationException {
        Path file = tempDir.resolve("claims.yml");
        Files.writeString(file, "claims:\n  123e4567-e89b-12d3-a456-426614174000:\n    world: world\n");
        assertTrue(YamlIntegrity.hasValidRoot(file.toFile(), "claims"));
    }

    @Test
    void rejectsEmptyYaml() throws IOException, InvalidConfigurationException {
        Path file = tempDir.resolve("empty.yml");
        Files.writeString(file, "");
        assertFalse(YamlIntegrity.hasValidRoot(file.toFile(), "claims"));
    }

    @Test
    void rejectsYamlWithoutExpectedRoot() throws IOException, InvalidConfigurationException {
        Path file = tempDir.resolve("wrong-root.yml");
        Files.writeString(file, "other:\n  value: 1\n");
        assertFalse(YamlIntegrity.hasValidRoot(file.toFile(), "claims"));
    }

    @Test
    void rejectsMalformedYaml() throws IOException {
        Path file = tempDir.resolve("broken.yml");
        Files.writeString(file, "claims: [unterminated");
        assertThrows(InvalidConfigurationException.class,
                () -> YamlIntegrity.hasValidRoot(file.toFile(), "claims"));
    }

    @Test
    void rejectsMissingFile() throws IOException, InvalidConfigurationException {
        Path file = tempDir.resolve("missing.yml");
        assertFalse(YamlIntegrity.hasValidRoot(file.toFile(), "claims"));
    }
}
