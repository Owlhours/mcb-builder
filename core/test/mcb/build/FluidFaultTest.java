package mcb.build;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** (85.3) The fluid faults the trace writes down are the ones the judge counts with the fluid cells in. Glass stands in for waterlogged planks. */
class FluidFaultTest {
    @Test void sameCellsAsTheJudge() {
        SimplePalette.install();
        char dry = StateInfo.dewater[GLASS], canon = StateInfo.canon[GLASS];
        StateInfo.dewater[GLASS] = StateInfo.canon[GLASS] = (char) PLANKS;
        try {
            Target t = LeftOutTest.wall(new int[] {WATER, WATER, WATER, GLASS, GLASS, GLASS, GLASS, PLANKS});
            char[] world = {WATER, 0, STONE, GLASS, PLANKS, 0, STONE, PLANKS};
            int[] want = {0, 1, 1, 0, 2, 0, 0, 0};   // (a missing or other block is no fluid fault: the plain rules have it)
            int faults = 0;
            for (int i = 0; i < want.length; i++) {
                int f = Judge.fluidFault(t, i, world[i]);
                assertEquals(want[i], f, "cell " + i);
                if (f != 0) faults++;
            }
            assertEquals(faults, Judge.judge(t, world, null, true).fluidBad);
        } finally { StateInfo.dewater[GLASS] = dry; StateInfo.canon[GLASS] = canon; }
    }
}
