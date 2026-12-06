package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Gap jumps ({@link Gap}, on by default since 2026-12-04): the measured reach tables, the route cost, the take-off
 *  moment and the in-air steering, on their own (no world needed). */
class GapTest {
    @Test void reachTables() {
        // up more than one block: never
        for (int dy = 2; dy <= 5; dy++) { assertEquals(0, Gap.maxGap(dy)); }
        // the measured values (JumpTest/CtlTest in the gaps experiment)
        assertEquals(2, Gap.sprintMax(1)); assertEquals(3, Gap.sprintMax(0)); assertEquals(4, Gap.sprintMax(-3));
        assertEquals(5, Gap.sprintMax(-6));
        assertEquals(1, Gap.walkMax(1)); assertEquals(2, Gap.walkMax(0)); assertEquals(3, Gap.walkMax(-6));
        for (int dy = 1; dy >= -40; dy--) {
            // a lower landing never shortens the reach, a walking jump never beats a sprint jump
            assertTrue(Gap.sprintMax(dy - 1) >= Gap.sprintMax(dy), "sprint dy " + dy);
            assertTrue(Gap.walkMax(dy - 1) >= Gap.walkMax(dy), "walk dy " + dy);
            assertTrue(Gap.walkMax(dy) <= Gap.sprintMax(dy), "dy " + dy);
            // deep drops use the last row of the table (no index out of bounds)
            assertTrue(Gap.maxGap(dy) >= 1 && Gap.maxGap(dy) <= Gap.MAX, "dy " + dy);
        }
        assertEquals(Gap.sprintMax(-6), Gap.sprintMax(-1000));
    }

    @Test void costGrowsWithGapAndDrop() {
        for (int dy = 1; dy >= -6; dy--) for (int gap = 1; gap < 6; gap++) {
            assertTrue(Gap.cost(gap + 1, dy) > Gap.cost(gap, dy));
            assertTrue(Gap.cost(gap, dy - 2) >= Gap.cost(gap, dy));
        }
        // even the shortest jump costs more than walking the same cells (5 a step), so a flat walk is never replaced
        assertTrue(Gap.cost(1, 0) > 5 * 2);
    }

    @Test void takeOffOnTheLastTickOnTheBlock() {
        // standing in the middle: not yet; at the edge with walking speed: now (no later chance)
        assertFalse(Gap.jumpNow(0.0, 0.1, false));
        assertTrue(Gap.jumpNow(0.6, 0.1, false));
        assertTrue(Gap.jumpNow(0.55, 0.13, true));
        // the sprint push carries further in one tick, so it jumps a little earlier
        double u = 0.0;
        while (!Gap.jumpNow(u, 0.1, false)) u += 0.001;
        double w = 0.0;
        while (!Gap.jumpNow(w, 0.1, true)) w += 0.001;
        assertTrue(w < u);
    }

    @Test void steersTowardsTheLandingBlock() {
        int L = 3;   // landing block's middle 3 blocks on
        // high up and slow, far short: hold forward
        assertEquals(1, Gap.steer(0.5, 0.05, 1.0, 0.2, false, L));
        // already past the far edge going fast: back
        assertEquals(-1, Gap.steer(L + 0.7, 0.3, 0.6, 0.1, false, L));
        // steer agrees with fly: when some held key comes down on the block, the key it picks does too, and nearest
        // the middle (over a grid of states in the air)
        for (double u = 0; u <= L + 1; u += 0.25) for (double v = 0; v <= 0.4; v += 0.05) for (double vy = -0.3; vy <= 0.4; vy += 0.1) {
            boolean any = false; double best = Double.MAX_VALUE;
            for (int in = 1; in >= -1; in--) {
                double[] r = Gap.fly(u, v, 0.5, vy, in, false, L);
                if (!Double.isNaN(r[0])) { any = true; best = Math.min(best, Math.abs(r[0] - L)); }
            }
            int k = Gap.steer(u, v, 0.5, vy, false, L);
            double[] r = Gap.fly(u, v, 0.5, vy, k, false, L);
            if (any) {
                assertFalse(Double.isNaN(r[0]), "u " + u + " v " + v + " vy " + vy);
                assertEquals(best, Math.abs(r[0] - L), 1e-9);
            }
        }
    }
}
