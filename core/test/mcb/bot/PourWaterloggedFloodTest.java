package mcb.bot;

import static mcb.bot.PourGame.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The flood forecast (MCB_FLUIDS_WETSIDES): a waterlogged block is a source, and a source runs to the sides as soon as water stands below it
 *  (FlowingFluid.spread in 26.2), so an open cell below keeps nothing dry beside it. */
class PourWaterloggedFloodTest {
    @BeforeAll static void tables() { PourGame.install(); Pour.WET_SIDES = true; }
    @AfterAll static void untables() { PourGame.restore(); }

    /** {@code block} to be filled over a hole one deep, {@code beside} it and out to the edge of the box: 5 x 5 on the ground. */
    private static PourGame overAHole(int block, int beside, int rim) {
        int[][][] plan = new int[3][5][5];
        for (int l = 0; l < 2; l++) for (int[] r : plan[l]) java.util.Arrays.fill(r, S);
        plan[1][2][2] = 0;
        for (int[] r : plan[2]) java.util.Arrays.fill(r, rim);
        for (int z = 1; z <= 3; z++) for (int x = 1; x <= 3; x++) plan[2][z][x] = beside;
        plan[2][2][2] = block;
        return new PourGame(-1.5, 2, 2.5, plan).give(1, FULL);
    }

    private static Pour pour(PourGame c) { Pour p = new Pour(c.builder()); p.run(); return p; }

    @Test void aWaterloggedFenceOverAnOpenCellRunsOutOfTheBox() {
        PourGame c = overAHole(POST_WET, 0, 0);
        assertEquals(1, pour(c).unsafeCells);
        assertEquals(0, c.emptied);
    }

    @Test void itWashesAwayWhatStandsBesideIt() {
        PourGame c = overAHole(POST_WET, SimplePalette.TORCH, S);
        assertEquals(1, pour(c).unsafeCells);
        assertEquals(0, c.emptied);
    }

    /** With the switch off: poured, and the water runs off. */
    @Test void withoutTheSwitchItIsPouredAsBefore() {
        Pour.WET_SIDES = false;
        try { assertEquals(0, pour(overAHole(POST_WET, 0, 0)).unsafeCells); } finally { Pour.WET_SIDES = true; }
    }

    /** With blocks round it, it is filled as before. */
    @Test void behindARimItIsFilled() {
        PourGame c = overAHole(POST_WET, 0, S);
        assertEquals(0, pour(c).unsafeCells);
    }

    /** Leaves, grates and the like are whole cubes: the game lets no water out of them, and they are filled as before. */
    @Test void aWaterloggedCubeIsFilledAsBefore() {
        PourGame c = overAHole(CUBE_WET, 0, 0);
        assertEquals(0, pour(c).unsafeCells);
        assertEquals(CUBE_WET, c.at(2, 3, 2));
    }
}
