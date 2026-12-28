package mcb.build;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** (85.2) The state a cell counts as exact with: the waterlogged one where the schematic has it and the bot pours. Glass
 *  stands in for waterlogged planks. */
class TargetExactTest {
    @Test void aWaterloggedCellIsExactOnlyWaterlogged() {
        SimplePalette.install();
        char was = StateInfo.dewater[GLASS];
        StateInfo.dewater[GLASS] = (char) PLANKS;
        try {
            Target t = LeftOutTest.wall(new int[] {GLASS, PLANKS, WATER, AIR});
            assertEquals(PLANKS, t.ids[0]);
            assertEquals(GLASS, t.exact(0, true));
            assertEquals(PLANKS, t.exact(0, false));   // MCB_FLUIDS off: the bot leaves it dry
            assertEquals(PLANKS, t.exact(1, true));
            assertEquals(0, t.exact(2, true));         // a source is no block
            assertEquals(0, t.exact(3, true));
        } finally { StateInfo.dewater[GLASS] = was; }
    }
}
