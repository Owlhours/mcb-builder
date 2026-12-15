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
}
