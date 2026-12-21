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
    @Test
    void acceptsValidPlayerUuid() {
        assertTrue(PersistenceValidation.isValidUuid("123e4567-e89b-12d3-a456-426614174000"));
    }

    @Test
    void rejectsInvalidOrMissingPlayerUuid() {
        assertFalse(PersistenceValidation.isValidUuid("not-a-uuid"));
        assertFalse(PersistenceValidation.isValidUuid(""));
        assertFalse(PersistenceValidation.isValidUuid(null));
    }

    @Test
    void validatesLivesCountersAtBoundaries() {
        assertTrue(PersistenceValidation.isValidLivesRecord(0, -1_000_000, 1_000_000));
        assertTrue(PersistenceValidation.isValidLivesRecord(1_000_000, 1_000_000, 0));
        assertFalse(PersistenceValidation.isValidLivesRecord(-1, 0, 0));
        assertFalse(PersistenceValidation.isValidLivesRecord(0, 1_000_001, 0));
        assertFalse(PersistenceValidation.isValidLivesRecord(0, 0, -1));
    }

    @Test
    void validatesClaimFieldsAndWorldBounds() {
        String owner = "123e4567-e89b-12d3-a456-426614174000";
        assertTrue(PersistenceValidation.isValidClaimRecord(owner, "world", 0, 0, 16, 0));
        assertTrue(PersistenceValidation.isValidClaimRecord(owner, "world", 0, 0, 32, 123L));
        assertFalse(PersistenceValidation.isValidClaimRecord("bad-uuid", "world", 0, 0, 16, 0));
        assertFalse(PersistenceValidation.isValidClaimRecord(owner, " ", 0, 0, 16, 0));
        assertFalse(PersistenceValidation.isValidClaimRecord(owner, "world", 0, 0, 24, 0));
        assertFalse(PersistenceValidation.isValidClaimRecord(owner, "world", 29_999_985, 0, 16, 0));
        assertFalse(PersistenceValidation.isValidClaimRecord(owner, "world", 0, 0, 16, -1));
    }

    @Test
    void detectsClaimOverlapAndAllowsSeparateClaims() {
        assertTrue(PersistenceValidation.overlaps(0, 0, 16, 15, 0, 16));
        assertTrue(PersistenceValidation.overlaps(0, 0, 32, 0, 0, 16));
        assertFalse(PersistenceValidation.overlaps(0, 0, 16, 16, 0, 16));
        assertFalse(PersistenceValidation.overlaps(0, 0, 16, 0, 16, 16));
        assertFalse(PersistenceValidation.overlaps(0, 0, 12, 0, 0, 16));
    }

}
