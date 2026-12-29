package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** LOW_PILLAR: up out of a shaft whose floor is soul sand, and back down into it. */
class NavLowPillarTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    /** Stone with a one-wide shaft at (4,4): the floor's cell is y 2, the rim's stand y 7. */
    static Grid shaft(int floor) {
        int n = 9, ny = 12;
        Grid g = new Grid(0, 0, 0, n, ny, n, new char[n * ny * n], 1, 1, 1, 3, SimplePalette.AIR);
        for (int x = 0; x < n; x++) for (int z = 0; z < n; z++) for (int y = 0; y <= 6; y++) g.set(x, y, z, SimplePalette.STONE);
        for (int y = 3; y <= 6; y++) g.set(4, y, 4, SimplePalette.AIR);
        g.set(4, 2, 4, floor);
        return g;
    }
    static Nav nav(Grid g, IntOpenHashSet own, boolean low) { Nav v = new Nav(g, own); v.towersOn = false; v.gapOn = false; v.lowPillar = low; return v; }

    @Test void upFromSoulSand() {
        Nav v = nav(shaft(SimplePalette.SOUL_SAND), new IntOpenHashSet(), true);
        assertTrue(v.search(4, 2, 4, 6, 7, 4, 20000, (x, y, z) -> true));
        assertEquals(Nav.PILLAR, v.move[1]);
        assertEquals(4, v.path[4], "two up: the first block lies on the soul sand");
    }

    @Test void notForAWalkerThatCannot() {
        assertFalse(nav(shaft(SimplePalette.SOUL_SAND), new IntOpenHashSet(), false).search(4, 2, 4, 6, 7, 4, 20000, (x, y, z) -> true));
    }

    @Test void notWhereNoBlockMayGo() {
        assertFalse(nav(shaft(SimplePalette.SOUL_SAND), new IntOpenHashSet(), true).search(4, 2, 4, 6, 7, 4, 20000, (x, y, z) -> y != 3));
    }

    @Test void notUnderACeiling() {
        Grid g = shaft(SimplePalette.SOUL_SAND);
        g.set(4, 5, 4, SimplePalette.STONE);
        assertFalse(nav(g, new IntOpenHashSet(), true).search(4, 2, 4, 6, 7, 4, 20000, (x, y, z) -> true));
    }

    @Test void backDownOntoTheSoulSand() {
        Grid g = shaft(SimplePalette.SOUL_SAND);
        IntOpenHashSet own = new IntOpenHashSet();
        for (int y = 3; y <= 6; y++) { g.set(4, y, 4, SimplePalette.DIRT); own.add(g.idx(4, y, 4)); }
        Nav v = nav(g, own, true);
        assertTrue(v.search(6, 7, 4, 4, 2, 4, 20000, null));
        assertEquals(Nav.DIG, v.move[v.length - 1]);
    }

    /** MINE_HEAD: out sideways through a wall one thick, by breaking, with a room of full floor behind it. */
    static Grid beside(int floor, boolean open) {
        Grid g = shaft(floor);
        for (int y = 2; y <= 4; y++) { g.set(6, y, 4, SimplePalette.AIR); if (open && y < 4) g.set(5, y, 4, SimplePalette.AIR); }
        return g;
    }
    static boolean breakOut(Grid g, java.util.List<Integer> asked) {
        Nav v = nav(g, new IntOpenHashSet(), true);
        v.mine = (x, y, z) -> { if (x == 5 && z == 4) asked.add(y); return x == 5 && z == 4 ? 10 : -1; };
        return v.search(4, 2, 4, 6, 2, 4, 20000, null);
    }
    @Test void theThirdCellGoesTooFromSoulSand() {
        var asked = new java.util.ArrayList<Integer>();
        assertTrue(breakOut(beside(SimplePalette.SOUL_SAND, false), asked));
        assertTrue(asked.contains(4), "the head is in the third cell: " + asked);
    }
    @Test void theThirdCellAloneInTheWay() { assertTrue(breakOut(beside(SimplePalette.SOUL_SAND, true), new java.util.ArrayList<>())); }
    @Test void notFromAFullFloor() {
        var asked = new java.util.ArrayList<Integer>();
        assertTrue(breakOut(beside(SimplePalette.AIR, false), asked));
        assertFalse(asked.contains(4), "two cells do: " + asked);
    }

    /** LOW_STEP: a low floor (here a slab), beside it an open trapdoor one lower, behind that a floor one higher. */
    static Grid rim(int below) {
        Grid g = shaft(SimplePalette.SLAB_BOTTOM);
        for (int y = 2; y <= 4; y++) g.set(5, y, 4, SimplePalette.AIR);
        g.set(5, 1, 4, below);
        for (int y = 3; y <= 4; y++) g.set(6, y, 4, SimplePalette.AIR);
        return g;
    }
    /** The search from the slab to the floor behind; the palette's open trapdoor is a full floor in the middle of its cell, a real one is not. */
    static Nav overRim(int below, boolean low, Nav.CellRule rule) {
        Grid.colTopS(0);
        var was = Grid.standCol[SimplePalette.HATCH_OPEN];
        Grid.standCol[SimplePalette.HATCH_OPEN] = 0;
        try {
            Nav v = nav(rim(below), new IntOpenHashSet(), low);
            return v.search(4, 2, 4, 6, 3, 4, 20000, rule) ? v : null;
        } finally { Grid.standCol[SimplePalette.HATCH_OPEN] = was; }
    }
    @Test void ontoABlockOnTheRimOfAnOpenTrapdoor() {
        Nav v = overRim(SimplePalette.HATCH_OPEN, true, (x, y, z) -> true);
        assertNotNull(v);
        assertEquals(Nav.BRIDGE, v.move[1]);
        assertEquals(3, v.path[4], "one up: the block lies level with the feet");
        assertEquals(1, v.scaffoldMoves, "counted as a loose block: what a trip may lend for (MCB_LENDBLOCK)");
    }
    @Test void noStepWithoutARim() { assertNull(overRim(SimplePalette.WATER, true, (x, y, z) -> y == 2)); }
    @Test void noStepForAWalkerThatCannot() { assertNull(overRim(SimplePalette.HATCH_OPEN, false, (x, y, z) -> true)); }
    @Test void noStepWhereNoBlockMayGo() { assertNull(overRim(SimplePalette.HATCH_OPEN, true, (x, y, z) -> y != 2)); }
}
