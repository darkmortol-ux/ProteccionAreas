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

    @Test
    void restoresValidBackupAndPreservesCorruptPrimary() throws Exception {
        Path primary = tempDir.resolve("claims.yml");
        Path backup = tempDir.resolve("claims.yml.bak");
        Files.writeString(primary, "claims: [broken");
        Files.writeString(backup, "claims:\\n  sample: {}\\n");
        assertTrue(BackupRecovery.restore(primary.toFile(), backup.toFile(), "claims"));
        assertTrue(YamlIntegrity.hasValidRoot(primary.toFile(), "claims"));
        assertTrue(Files.exists(tempDir.resolve("claims.yml.corrupt")));
        assertTrue(Files.readString(tempDir.resolve("claims.yml.corrupt")).contains("broken"));
    }

    @Test
    void refusesCorruptBackupWithoutChangingPrimary() throws Exception {
        Path primary = tempDir.resolve("claims.yml");
        Path backup = tempDir.resolve("claims.yml.bak");
        Files.writeString(primary, "claims: [broken");
        Files.writeString(backup, "claims: [also-broken");
        assertFalse(BackupRecovery.restore(primary.toFile(), backup.toFile(), "claims"));
        assertEquals("claims: [broken", Files.readString(primary));
    }

    @Test
    void refusesBackupWithWrongRootWithoutChangingPrimary() throws Exception {
        Path primary = tempDir.resolve("vidas.yml");
        Path backup = tempDir.resolve("vidas.yml.bak");
        Files.writeString(primary, "jugadores: [broken");
        Files.writeString(backup, "other:\\n  value: 1\\n");
        assertFalse(BackupRecovery.restore(primary.toFile(), backup.toFile(), "jugadores"));
        assertEquals("jugadores: [broken", Files.readString(primary));
    }

    @Test
    void doesNotRecoverWhenBackupIsMissing() throws Exception {
        Path primary = tempDir.resolve("vidas.yml");
        Files.writeString(primary, "jugadores: [broken");
        assertFalse(BackupRecovery.restore(primary.toFile(),
                tempDir.resolve("missing.bak").toFile(), "jugadores"));
        assertEquals("jugadores: [broken", Files.readString(primary));
    }
 
    @Test
    void rejectsClaimsBackupWithInvalidOwnerUuid() throws Exception {
        Path backup = tempDir.resolve("claims.yml.bak");
        Files.writeString(backup, "claims:\n  123e4567-e89b-12d3-a456-426614174000:\n    owner: bad-uuid\n    world: world\n    centerX: 0\n    centerZ: 0\n    size: 16\n    createdAt: 1\n");
        assertFalse(BackupRecovery.hasSemanticallyValidBackup(backup.toFile(), "claims"));
    }

    @Test
    void rejectsClaimsBackupWithOverlappingClaims() throws Exception {
        Path backup = tempDir.resolve("claims-overlap.yml");
        Files.writeString(backup, "claims:\n  123e4567-e89b-12d3-a456-426614174000:\n    owner: 123e4567-e89b-12d3-a456-426614174001\n    world: world\n    centerX: 0\n    centerZ: 0\n    size: 16\n    createdAt: 1\n  123e4567-e89b-12d3-a456-426614174002:\n    owner: 123e4567-e89b-12d3-a456-426614174003\n    world: world\n    centerX: 8\n    centerZ: 0\n    size: 16\n    createdAt: 2\n");
        assertFalse(BackupRecovery.hasSemanticallyValidBackup(backup.toFile(), "claims"));
    }

    @Test
    void rejectsLivesBackupWithInvalidPlayerUuid() throws Exception {
        Path backup = tempDir.resolve("vidas-invalid.yml");
        Files.writeString(backup, "jugadores:\n  invalid-player:\n    muertes: 0\n    vidasExtra: 0\n    hitosTiempoJugado: 0\n");
        assertFalse(BackupRecovery.hasSemanticallyValidBackup(backup.toFile(), "jugadores"));
    }

    @Test
    void acceptsSemanticallyValidLivesBackup() throws Exception {
        Path backup = tempDir.resolve("vidas-valid.yml");
        Files.writeString(backup, "jugadores:\n  123e4567-e89b-12d3-a456-426614174000:\n    muertes: 2\n    vidasExtra: 3\n    hitosTiempoJugado: 1\n");
        assertTrue(BackupRecovery.hasSemanticallyValidBackup(backup.toFile(), "jugadores"));
    }

}
