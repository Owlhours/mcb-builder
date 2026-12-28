package mcb.build;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import mcb.schem.Schem;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** (MCB_FLUIDS) The water buckets a site still asks for. */
class BucketsNeededTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    /** Glass and moss stand in for one waterlogged fence with other arms: planks and a chest are the two without the water. */
    @Test void aWetBlockWithOtherArmsWantsNoBucket() {
        char canon = StateInfo.canon[CHEST];
        StateInfo.dewater[GLASS] = PLANKS; StateInfo.dewater[MOSS] = CHEST; StateInfo.canon[CHEST] = StateInfo.canon[PLANKS];
        try {
            Site s = new Site(new Target(new Schem(2, 1, 1, new char[] {GLASS, WATER})), 0, 0, 0);
            assertEquals(2, needed(s, 0, 0));
            assertEquals(2, needed(s, CHEST, WATER_FLOW), "dry, and no source");
            assertEquals(1, needed(s, GLASS, 0));
            assertEquals(1, needed(s, MOSS, 0), "wet, only its arms differ");
            assertEquals(0, needed(s, MOSS, WATER));
        } finally { StateInfo.dewater[GLASS] = GLASS; StateInfo.dewater[MOSS] = MOSS; StateInfo.canon[CHEST] = canon; }
    }
    private static int needed(Site s, int a, int b) { return s.bucketsNeeded((x, y, z) -> x == 0 ? a : b, false); }
}
