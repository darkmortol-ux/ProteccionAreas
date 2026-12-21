package com.miplugin.protecciones.claims;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ClaimTest {

    @Test
    void createsExpectedBoundsForEvenSizedClaim() {
        Claim claim = new Claim(UUID.randomUUID(), UUID.randomUUID(), "world", 0, 0, 16, 1L);

        assertEquals(-8, claim.getMinX());
        assertEquals(7, claim.getMaxX());
        assertEquals(-8, claim.getMinZ());
        assertEquals(7, claim.getMaxZ());
        assertEquals(16, claim.getSizeBlocks());
    }

    @Test
    void detectsOverlapAtSharedBoundary() {
        Claim claim = new Claim(UUID.randomUUID(), UUID.randomUUID(), "world", 0, 0, 16, 1L);

        assertTrue(claim.overlaps("world", 15, 0, 16));
        assertTrue(claim.overlaps("world", 0, 15, 16));
    }

    @Test
    void allowsAdjacentClaimsWithoutSharedBlocks() {
        Claim claim = new Claim(UUID.randomUUID(), UUID.randomUUID(), "world", 0, 0, 16, 1L);

        assertFalse(claim.overlaps("world", 16, 0, 16));
        assertFalse(claim.overlaps("world", 0, 16, 16));
    }

    @Test
    void doesNotOverlapAcrossDifferentWorlds() {
        Claim claim = new Claim(UUID.randomUUID(), UUID.randomUUID(), "world", 0, 0, 16, 1L);

        assertFalse(claim.overlaps("world_nether", 0, 0, 32));
    }

    @Test
    void detectsContainmentAndPartialOverlapWithDifferentSizes() {
        Claim claim = new Claim(UUID.randomUUID(), UUID.randomUUID(), "world", 0, 0, 32, 1L);

        assertTrue(claim.overlaps("world", 0, 0, 16));
        assertTrue(claim.overlaps("world", 20, 0, 16));
        assertFalse(claim.overlaps("world", 24, 0, 16));
    }

    @Test
    void ownerAndTrustedAccessAreEvaluatedCorrectly() {
        UUID owner = UUID.randomUUID();
        UUID trusted = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        Claim claim = new Claim(UUID.randomUUID(), owner, "world", 0, 0, 16, 1L);
        claim.getTrusted().add(trusted);

        assertTrue(claim.isOwnerOrTrusted(owner));
        assertTrue(claim.isOwnerOrTrusted(trusted));
        assertFalse(claim.isOwnerOrTrusted(stranger));
    }

    @Test
    void handlesNegativeCoordinatesAcrossChunkBoundaries() {
        Claim claim = new Claim(UUID.randomUUID(), UUID.randomUUID(), "world", -16, -16, 16, 1L);

        assertEquals(-24, claim.getMinX());
        assertEquals(-9, claim.getMaxX());
        assertTrue(claim.overlaps("world", -1, -16, 16));
        assertFalse(claim.overlaps("world", 0, -16, 16));
    }
}
