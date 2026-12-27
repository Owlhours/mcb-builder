package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Standing-height and headroom checks around {@link Grid#stand16}. */
class GridHazardStandTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    static Grid site() {
        int sx = 9, sy = 6, sz = 9;
        return new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 2, SimplePalette.STONE);
    }

    @Test void standsOnGroundAndChecksTheHeadCell() {
        Grid g = site();
        assertEquals(0, g.stand16(3, 1, 3));

        g.set(3, 2, 3, SimplePalette.STONE);
        assertEquals(-1, g.stand16(3, 1, 3));

        Grid aboveHead = site();
        aboveHead.set(3, 3, 3, SimplePalette.STONE);
        assertEquals(0, aboveHead.stand16(3, 1, 3));
    }

    @Test void bottomSlabRaisesTheStandingHeight() {
        Grid g = site();
        g.set(3, 1, 3, SimplePalette.SLAB_BOTTOM);
        assertEquals(8, g.stand16(3, 1, 3));
    }

    @Test void immediateHeadCellBlocksEvenWhenItIsOnlyASlab() {
        Grid stone = site();
        stone.set(3, 1, 3, SimplePalette.SLAB_BOTTOM);
        stone.set(3, 2, 3, SimplePalette.STONE);
        assertEquals(-1, stone.stand16(3, 1, 3));

        Grid topSlab = site();
        topSlab.set(3, 1, 3, SimplePalette.SLAB_BOTTOM);
        topSlab.set(3, 2, 3, SimplePalette.SLAB_TOP);
        assertEquals(-1, topSlab.stand16(3, 1, 3));

        Grid bottomSlab = site();
        bottomSlab.set(3, 1, 3, SimplePalette.SLAB_BOTTOM);
        bottomSlab.set(3, 2, 3, SimplePalette.SLAB_BOTTOM);
        assertEquals(-1, bottomSlab.stand16(3, 1, 3));
    }

    @Test void raisedFeetNeedOnlyTheLowerPartOfTheSecondCellAbove() {
        Grid topSlabHigh = site();
        topSlabHigh.set(3, 1, 3, SimplePalette.SLAB_BOTTOM);
        topSlabHigh.set(3, 3, 3, SimplePalette.SLAB_TOP);
        assertEquals(8, topSlabHigh.stand16(3, 1, 3));

        Grid bottomSlabHigh = site();
        bottomSlabHigh.set(3, 1, 3, SimplePalette.SLAB_BOTTOM);
        bottomSlabHigh.set(3, 3, 3, SimplePalette.SLAB_BOTTOM);
        assertEquals(-1, bottomSlabHigh.stand16(3, 1, 3));

        Grid fullBlockHigh = site();
        fullBlockHigh.set(3, 1, 3, SimplePalette.SLAB_BOTTOM);
        fullBlockHigh.set(3, 3, 3, SimplePalette.STONE);
        assertEquals(-1, fullBlockHigh.stand16(3, 1, 3));
    }

    @Test void fullAndDoubleSlabsAreFloorsButNotFeetCells() {
        Grid stone = site();
        stone.set(3, 1, 3, SimplePalette.STONE);
        assertEquals(-1, stone.stand16(3, 1, 3));
        assertEquals(0, stone.stand16(3, 2, 3));

        Grid doubleSlab = site();
        doubleSlab.set(3, 1, 3, SimplePalette.SLAB_DOUBLE);
        assertEquals(-1, doubleSlab.stand16(3, 1, 3));
        assertEquals(0, doubleSlab.stand16(3, 2, 3));

        Grid topSlab = site();
        topSlab.set(3, 1, 3, SimplePalette.SLAB_TOP);
        assertEquals(-1, topSlab.stand16(3, 1, 3));
        assertEquals(0, topSlab.stand16(3, 2, 3));

        Grid bottomSlab = site();
        bottomSlab.set(3, 1, 3, SimplePalette.SLAB_BOTTOM);
        assertEquals(8, bottomSlab.stand16(3, 1, 3));
        assertEquals(-1, bottomSlab.stand16(3, 2, 3));
    }

    /** MCB_QUARRYHILL: a pond at the foot of the slope is no way for the bot; water where it always saw it stays as it was. */
    @Test void noStandInWaterInTheFartherPartOfTheWorld() {
        org.junit.jupiter.api.Assumptions.assumeFalse(Grid.WATERMOVE);   // (MCB_WATERMOVE wades through a pond with the head dry)
        int sx = 3, sy = 6, sz = 3;
        Grid g = new Grid(0, 10, 0, sx, sy, sz, new char[sx * sy * sz], -8, 2, -8, 19, 19, 16, SimplePalette.STONE, true);
        int[][] ponds = {{1, 3, 1}, {1, 11, 1}, {-3, 10, 1}, {-7, 10, 1}, {1, 10, 10}};   // deep below; in the box; in the usual margin; beyond it
        for (int[] p : ponds) { g.set(p[0], p[1] - 1, p[2], SimplePalette.STONE); g.set(p[0], p[1], p[2], SimplePalette.WATER); }
        for (int[] p : ponds) assertEquals(0, g.stand16(p[0], p[1], p[2]), "without the rule");
        g.dryFar = 6;
        int[] want = {-1, 0, 0, -1, -1};
        for (int k = 0; k < ponds.length; k++) assertEquals(want[k], g.stand16(ponds[k][0], ponds[k][1], ponds[k][2]), "pond " + k);
    }

    /** MCB_QUARRYHILL: the client mod stops the job with lava within 4 blocks; out there, and everywhere on a trip for dirt, the bot keeps a step more. */
    @Test void noStandNearLavaInTheFartherPartOfTheWorldNorOnATrip() {
        int lava = SimplePalette.LANTERN;   // (the small palette has no lava: this state stands in)
        mcb.build.StateInfo.lava[lava] = true;
        try {
            int sx = 3, sy = 6, sz = 3;
            Grid g = new Grid(0, 10, 0, sx, sy, sz, new char[sx * sy * sz], -12, 2, -12, 27, 27, 16, SimplePalette.STONE, true);
            int[][] floor = {{-9, 10, 1}, {-8, 10, 1}, {-3, 10, 1}, {2, 10, 1}};   // 3 and 4 from the lava, out there; 9 and 14 from it, near the box
            for (int[] p : floor) g.set(p[0], p[1] - 1, p[2], SimplePalette.STONE);
            g.set(1, 9, 10, SimplePalette.STONE); g.set(1, 9, 1, SimplePalette.STONE);
            g.set(-12, 9, 1, lava);
            g.farRules(6);
            assertEquals(-1, g.stand16(-9, 10, 1));
            assertEquals(-1, g.stand16(-8, 10, 1));
            assertEquals(0, g.stand16(-3, 10, 1));
            assertEquals(0, g.stand16(1, 10, 10), "out there, no lava near");
            Grid h = new Grid(0, 10, 0, sx, sy, sz, new char[sx * sy * sz], -12, 2, -12, 27, 27, 16, SimplePalette.STONE, true);
            h.set(-3, 9, 1, SimplePalette.STONE); h.set(-5, 9, 1, lava);
            h.farRules(6);
            assertEquals(0, h.stand16(-3, 10, 1), "near the box as ever");
            h.trip = true;
            assertEquals(-1, h.stand16(-3, 10, 1), "but not on a trip");
        } finally { mcb.build.StateInfo.lava[lava] = false; }
    }
}
