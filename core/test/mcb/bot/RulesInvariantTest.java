package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Preset invariants for {@link Rules}: headless/depot versus client/fall-damage worlds. */
class RulesInvariantTest {
    /** Vanilla safe fall distance: three blocks, expressed in sixteenths. */
    private static final int VANILLA_SAFE_FALL16 = 3 * 16;

    @Test void headlessPresetDisablesFallDamageAndUncapsDrops() {
        Rules r = Rules.headless();

        assertFalse(r.fallDamage);
        assertEquals(Nav.NO_FALL_LIMIT, r.maxFall16);
        assertFalse(r.ownBlocksOnly);
        assertFalse(r.readWorld);
        assertFalse(r.timedClimb);
    }

    @Test void clientPresetEnablesFallDamageAtVanillaSafeFallCap() {
        Rules r = Rules.client(VANILLA_SAFE_FALL16);

        assertTrue(r.fallDamage);
        assertEquals(48, r.maxFall16);
        assertNotEquals(Nav.NO_FALL_LIMIT, r.maxFall16);
        assertTrue(r.ownBlocksOnly);
        assertTrue(r.readWorld);
        assertTrue(r.timedClimb);
    }

    @Test void clientPresetKeepsEveryRequestedCapUnchanged() {
        int[] caps = {0, 16, VANILLA_SAFE_FALL16, 64, 1024};

        for (int cap : caps) {
            Rules r = Rules.client(cap);
            assertTrue(r.fallDamage);
            assertEquals(cap, r.maxFall16);
        }
    }

    @Test void factoriesReturnFreshIndependentRules() {
        Rules h1 = Rules.headless();
        Rules h2 = Rules.headless();
        assertNotSame(h1, h2);

        h1.fallDamage = true;
        h1.maxFall16 = 1;
        h1.ownBlocksOnly = true;
        h1.readWorld = true;
        h1.timedClimb = true;

        assertFalse(h2.fallDamage);
        assertEquals(Nav.NO_FALL_LIMIT, h2.maxFall16);
        assertFalse(h2.ownBlocksOnly);
        assertFalse(h2.readWorld);
        assertFalse(h2.timedClimb);

        Rules c1 = Rules.client(VANILLA_SAFE_FALL16);
        Rules c2 = Rules.client(VANILLA_SAFE_FALL16);
        assertNotSame(c1, c2);

        c1.fallDamage = false;
        c1.maxFall16 = Nav.NO_FALL_LIMIT;
        c1.ownBlocksOnly = false;
        c1.readWorld = false;
        c1.timedClimb = false;

        assertTrue(c2.fallDamage);
        assertEquals(48, c2.maxFall16);
        assertTrue(c2.ownBlocksOnly);
        assertTrue(c2.readWorld);
        assertTrue(c2.timedClimb);
    }

    @Test void headlessAndClientPresetsDifferOnEveryFlagAndCap() {
        Rules h = Rules.headless();
        Rules c = Rules.client(VANILLA_SAFE_FALL16);

        assertNotEquals(h.fallDamage, c.fallDamage);
        assertNotEquals(h.maxFall16, c.maxFall16);
        assertNotEquals(h.ownBlocksOnly, c.ownBlocksOnly);
        assertNotEquals(h.readWorld, c.readWorld);
        assertNotEquals(h.timedClimb, c.timedClimb);
    }
}
