package com.miplugin.protecciones.persistence;

import java.util.UUID;

/** Reglas puras de validación para datos persistidos. No accede al servidor Bukkit. */
public final class PersistenceValidation {
    private static final long WORLD_BORDER_LIMIT = 29_999_984L;
    private static final int MAX_PLAYER_VALUE = 1_000_000;

    private PersistenceValidation() {
    }

    public static boolean isValidUuid(String value) {
        if (value == null || value.isBlank()) return false;
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public static boolean isValidLivesRecord(int deaths, int bonusLives, int milestones) {
        return deaths >= 0 && deaths <= MAX_PLAYER_VALUE
                && bonusLives >= -MAX_PLAYER_VALUE && bonusLives <= MAX_PLAYER_VALUE
                && milestones >= 0 && milestones <= MAX_PLAYER_VALUE;
    }

    public static boolean isValidClaimRecord(String owner, String world,
                                             int centerX, int centerZ,
                                             int size, long createdAt) {
        return isValidUuid(owner)
                && world != null && !world.isBlank()
                && (size == 16 || size == 32)
                && Math.abs((long) centerX) <= WORLD_BORDER_LIMIT
                && Math.abs((long) centerZ) <= WORLD_BORDER_LIMIT
                && createdAt >= 0L;
    }

    public static boolean overlaps(int firstX, int firstZ, int firstSize,
                                   int secondX, int secondZ, int secondSize) {
        if ((firstSize != 16 && firstSize != 32)
                || (secondSize != 16 && secondSize != 32)) return false;
        long firstHalf = firstSize / 2L;
        long secondHalf = secondSize / 2L;
        long firstMinX = (long) firstX - firstHalf;
        long firstMaxX = (long) firstX + firstHalf - 1L;
        long firstMinZ = (long) firstZ - firstHalf;
        long firstMaxZ = (long) firstZ + firstHalf - 1L;
        long secondMinX = (long) secondX - secondHalf;
        long secondMaxX = (long) secondX + secondHalf - 1L;
        long secondMinZ = (long) secondZ - secondHalf;
        long secondMaxZ = (long) secondZ + secondHalf - 1L;
        return firstMinX <= secondMaxX && firstMaxX >= secondMinX
                && firstMinZ <= secondMaxZ && firstMaxZ >= secondMinZ;
    }
}
