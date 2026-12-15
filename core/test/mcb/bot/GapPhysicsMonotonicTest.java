package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Monotonicity and safety checks for {@link Gap}'s reach and flight calculations. */
class GapPhysicsMonotonicTest {

    @Test
    void walkReachIsMonotonicAsLandingDrops() {
        int previous = Gap.walkMax(1);
        for (int dy = 0; dy >= -16; dy--) {
            int reach = Gap.walkMax(dy);
            assertTrue(reach >= previous,
                "walk reach dropped from dy=" + (dy + 1) + " to dy=" + dy);
            previous = reach;
        }
    }

    @Test
    void sprintReachIsMonotonicAndAtLeastWalkReach() {
        int previous = Gap.sprintMax(1);
        for (int dy = 1; dy >= -16; dy--) {
            int sprint = Gap.sprintMax(dy);
            int walk = Gap.walkMax(dy);
            assertTrue(sprint >= walk, "sprint reach below walk reach at dy=" + dy);
            if (dy < 1) {
                assertTrue(sprint >= previous,
                    "sprint reach dropped from dy=" + (dy + 1) + " to dy=" + dy);
            }
            previous = sprint;
        }
    }

    @Test
    void plannedReachIsCappedAndRejectsRisesAboveOne() {
        assertEquals(0, Gap.maxGap(2), "no gap planned onto a block 2+ higher");
        assertEquals(0, Gap.maxGap(100), "no gap planned onto a much higher block");
        assertTrue(Gap.maxGap(1) >= Gap.maxGap(2), "lowering from +2 to +1 must not reduce planned reach");

        int previous = Gap.maxGap(1);
        for (int dy = 0; dy >= -16; dy--) {
            int planned = Gap.maxGap(dy);
            assertTrue(planned >= previous,
                "planned reach dropped from dy=" + (dy + 1) + " to dy=" + dy);
            assertTrue(planned <= Gap.MAX, "planned reach exceeded MAX at dy=" + dy);
            assertEquals(Math.min(Gap.MAX, Gap.sprintMax(dy)), planned,
                "planned reach should follow capped sprint reach at dy=" + dy);
            previous = planned;
        }
    }

    @Test
    void steepDropsClampToDeepestReachEntry() {
        int walk = Gap.walkMax(-6);
        int sprint = Gap.sprintMax(-6);
        int planned = Gap.maxGap(-6);
        int[] drops = {-7, -8, -12, -20, -100, -10000};
        for (int dy : drops) {
            assertEquals(walk, Gap.walkMax(dy), "walk reach changed below the clamp at dy=" + dy);
            assertEquals(sprint, Gap.sprintMax(dy), "sprint reach changed below the clamp at dy=" + dy);
            assertEquals(planned, Gap.maxGap(dy), "planned reach changed below the clamp at dy=" + dy);
        }
    }

    @Test
    void flightDistanceDoesNotShrinkForLowerLandingsOrSprinting() {
        double previous = passingDistance(0.15);
        double[] heights = {0.3, 0.6, 1.0, 1.5, 2.0};
        for (double height : heights) {
            double distance = passingDistance(height);
            assertTrue(distance >= previous,
                "flight distance shrank for a lower landing at height=" + height);
            previous = distance;
        }

        double walk = Gap.fly(0, 0.2, 1.0, 0.2, 1, false, 100)[1];
        double sprint = Gap.fly(0, 0.2, 1.0, 0.2, 1, true, 100)[1];
        assertTrue(sprint >= walk, "sprint flight came down short of walking flight");
    }

    private static double passingDistance(double heightAboveLanding) {
        return Gap.fly(0, 0.2, heightAboveLanding, 0.2, 1, false, 100)[1];
    }
}
