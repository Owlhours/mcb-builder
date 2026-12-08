package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The orderings the stance search relies on: the ring of offsets it tries nearest first and the four lean
 *  directions. */
class StanceOrderTest {
    @Test void ringIsNearestFirstAndComplete() {
        int[][] ring = BuildState.RING;
        assertArrayEquals(new int[] {0, 0}, ring[0]);   // the cell's own column first
        Set<Long> seen = new HashSet<>();
        int prev = -1;
        for (int[] o : ring) {
            int d = o[0] * o[0] + o[1] * o[1];
            assertTrue(d >= prev, "not nearest first at " + o[0] + "," + o[1]);
            assertTrue(d <= 17);
            assertTrue(seen.add(((long) o[0] << 32) ^ (o[1] & 0xffffffffL)), "twice: " + o[0] + "," + o[1]);
            prev = d;
        }
        // every offset within the radius, and each with its mirror images (no side of the cell preferred by omission)
        int want = 0;
        for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) if (dx * dx + dz * dz <= 17) want++;
        assertEquals(want, ring.length);
        for (int[] o : ring) {
            assertTrue(seen.contains(((long) -o[0] << 32) ^ (o[1] & 0xffffffffL)));
            assertTrue(seen.contains(((long) o[1] << 32) ^ (o[0] & 0xffffffffL)));
        }
        // the 4 direct neighbours come right after the centre (the cheapest stances to check)
        for (int k = 1; k <= 4; k++) assertEquals(1, ring[k][0] * ring[k][0] + ring[k][1] * ring[k][1]);
    }

    @Test void leanDirectionsAreTheFourNeighbours() {
        Set<String> d = new HashSet<>();
        for (int k = 0; k < 4; k++) {
            assertEquals(1, Math.abs(BuildState.DXH[k]) + Math.abs(BuildState.DZH[k]));
            d.add(BuildState.DXH[k] + "," + BuildState.DZH[k]);
        }
        assertEquals(4, d.size());
    }
}
