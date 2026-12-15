package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The horizontal ring and vertical offsets Stances uses when looking for a natural place to stand. */
class StancesRingCoverageTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    private static long key(int dx, int dz) {
        return ((long) dx << 32) ^ (dz & 0xffffffffL);
    }

    private static Set<Long> ringKeys() {
        Set<Long> keys = new HashSet<>();
        for (int[] offset : Stances.RING) {
            assertNotNull(offset);
            assertTrue(offset.length >= 2);
            assertTrue(keys.add(key(offset[0], offset[1])),
                "duplicate offset " + offset[0] + "," + offset[1]);
        }
        return keys;
    }

    @Test void ringHasNoDuplicateHorizontalOffsets() {
        ringKeys();
    }

    @Test void ringCoversEveryImmediateHorizontalNeighbor() {
        Set<Long> keys = ringKeys();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                assertTrue(keys.contains(key(dx, dz)), "missing offset " + dx + "," + dz);
            }
        }
    }

    @Test void ringIsSymmetricInBothHorizontalAxes() {
        Set<Long> keys = ringKeys();
        for (int[] offset : Stances.RING) {
            int dx = offset[0];
            int dz = offset[1];
            assertTrue(keys.contains(key(-dx, dz)), "missing x reflection for " + dx + "," + dz);
            assertTrue(keys.contains(key(dx, -dz)), "missing z reflection for " + dx + "," + dz);
            assertTrue(keys.contains(key(-dx, -dz)), "missing opposite for " + dx + "," + dz);
        }
    }

    @Test void verticalOffsetsAreUniqueAndOrderedByCloseness() {
        assertTrue(Stances.DYS.length > 0);
        Set<Integer> seen = new HashSet<>();
        int previousAbs = -1;
        for (int dy : Stances.DYS) {
            assertTrue(seen.add(dy), "duplicate vertical offset " + dy);
            int abs = Math.abs(dy);
            assertTrue(abs >= previousAbs, "vertical offsets are not closest-first");
            previousAbs = abs;
        }
        assertTrue(seen.contains(0));
    }
}
