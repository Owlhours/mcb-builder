package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The orderings the stance search relies on: the ring of offsets it tries nearest first, the four lean directions,
 *  and the stance kinds and pick of the planner ({@link Plan}). */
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

    static BuildState.Stance stance(int lean, int column, boolean cap, int cost) {
        BuildState.Stance s = new BuildState.Stance();
        s.lean = lean; s.column = column; s.cap = cap; s.cost = cost;
        return s;
    }

    @Test void stanceKinds() {
        assertEquals('N', Plan.kind(stance(-1, 0, false, 0)));   // natural: stands on what is there
        assertEquals('L', Plan.kind(stance(2, 0, false, 0)));    // leans over an edge
        assertEquals('L', Plan.kind(stance(0, 3, false, 0)));    // (a lean wins over the column it stands on)
        assertEquals('P', Plan.kind(stance(-1, 3, false, 0)));   // on a temporary column
        assertEquals('P', Plan.kind(stance(-1, 0, true, 0)));    // on a block capping a column
    }

    @Test void defaultPickKeepsTheFirstPlan() {
        // MCB_PLAN_PICK unset = "a": the planner's own stance, whatever the alternative costs
        if (!"a".equals(Plan.PICK)) return;
        BuildState.Stance a = stance(-1, 0, false, 50), b = stance(-1, 0, false, 1);
        Plan.Rec r = new Plan.Rec();
        assertSame(a, Plan.choose(null, a, b, r));
        assertSame(a, Plan.choose(null, a, null, new Plan.Rec()));
        assertTrue(!r.tookB);
        Plan.reset();
    }
}
