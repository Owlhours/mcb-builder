package mcb.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.BitSet;
import mcb.schem.Schem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Which grass cells may stand as dirt because grass gets there by itself, and that the judge still fails the rest. */
class GrassSpreadTest {
    static final char GRASS = (char) SimplePalette.GRASS, DIRT = (char) SimplePalette.DIRT, PLANKS = (char) SimplePalette.PLANKS;
    boolean[] kills, full;

    @BeforeAll static void tables() { SimplePalette.install(); }

    @BeforeEach void cubes() {
        kills = StateInfo.killsGrass;
        full = StateInfo.fullCube.clone();
        StateInfo.killsGrass = new boolean[StateInfo.air.length];
        StateInfo.killsGrass[PLANKS] = true;
        StateInfo.fullCube[PLANKS] = StateInfo.fullCube[DIRT] = StateInfo.fullCube[GRASS] = true;
    }

    @AfterEach void restore() { StateInfo.killsGrass = kills; StateInfo.fullCube = full; }

    static Target target(int sx, int sy, int sz, char fill) {
        char[] ids = new char[sx * sy * sz];
        java.util.Arrays.fill(ids, fill);
        return new Target(new Schem(sx, sy, sz, ids));
    }

    static char[] filled(int n, char c) { char[] w = new char[n]; java.util.Arrays.fill(w, c); return w; }

    /** Flat ground whose grass surface is at height {@code top} (in box coordinates), dirt below, air above. */
    static BlockView ground(int top) { return (x, y, z) -> y == top ? GRASS : y < top ? DIRT : 0; }

    static final BlockView NOTHING = (x, y, z) -> 0;

    @Test void aLawnOnTheGroundMayStandAsDirt_theOldVerdictFailedIt() {
        Target t = target(5, 1, 5, GRASS);
        char[] world = filled(25, DIRT);
        BitSet will = GrassSpread.reach(t, world, ground(-1));
        assertEquals(25, will.cardinality());
        Judge.Result old = Judge.judge(t, world, null, null), now = Judge.judge(t, world, null, null, will);
        assertFalse(old.passStrict);
        assertEquals(25, old.wrong);
        assertTrue(now.passStrict);
        assertEquals(25, now.grassLater);
    }

    /** the headless judges' question, asked of a box standing at world coordinates: open grass cells
     *  holding dirt are right where grass can still get to them, and wrong where none can. */
    @Test void aSiteKnowsWhereGrassStillGets() {
        Target t = target(5, 1, 5, GRASS);
        char[] world = filled(25, DIRT);
        Site site = new Site(t, 100, 64, -200, null);
        BlockView lawnRound = (x, y, z) -> y == 63 ? GRASS : y < 63 ? DIRT : 0;
        Judge.Result r = Judge.judge(t, world, null, null, site.grassReach(world, lawnRound));
        assertEquals(0, r.wrong);
        assertEquals(25, r.grassLater);
        r = Judge.judge(t, world, null, null, site.grassReach(world, NOTHING));
        assertEquals(25, r.wrong);
    }

    @Test void aWrongMissingOrExtraBlockStillFails() {
        Target t = target(5, 2, 5, GRASS);
        for (int i = 25; i < 50; i++) t.ids[i] = 0;
        char[] world = new char[50];
        java.util.Arrays.fill(world, 0, 25, DIRT);
        world[3] = PLANKS;            // a wrong block in a grass cell
        world[4] = 0;                 // a hole
        world[30] = DIRT;             // a block left behind
        Judge.Result r = Judge.judge(t, world, null, null, GrassSpread.reach(t, world, ground(-1)));
        assertFalse(r.passStrict);
        assertEquals(1, r.wrong);
        assertEquals(1, r.missing);
        assertEquals(1, r.leftover);
    }

    @Test void aDirtCellOfAnotherKindIsNotExcused() {
        // the set only ever holds grass cells: planks asked and dirt there stays wrong, whatever grass is near
        Target t = target(3, 1, 1, PLANKS);
        char[] world = filled(3, DIRT);
        BitSet will = GrassSpread.reach(t, world, ground(-1));
        assertEquals(0, will.cardinality());
        assertEquals(3, Judge.judge(t, world, null, null, will).wrong);
    }

    @Test void noGrassAnywhereReachesNothing_oneRealBlockReachesAll() {
        Target t = target(5, 1, 5, GRASS);
        char[] world = filled(25, DIRT);
        assertEquals(0, GrassSpread.reach(t, world, NOTHING).cardinality());
        assertFalse(Judge.judge(t, world, null, null, new BitSet()).passStrict);
        world[12] = GRASS;
        assertEquals(25, GrassSpread.reach(t, world, NOTHING).cardinality());
    }

    @Test void heightLimits_oneUpThreeDown() {
        Target t = target(1, 1, 1, GRASS);
        char[] world = {DIRT};
        BlockView beside1below = (x, y, z) -> x == 1 && y == -1 && z == 0 ? GRASS : 0;
        BlockView beside2below = (x, y, z) -> x == 1 && y == -2 && z == 0 ? GRASS : 0;
        BlockView beside3above = (x, y, z) -> x == 1 && y == 3 && z == 0 ? GRASS : 0;
        BlockView beside4above = (x, y, z) -> x == 1 && y == 4 && z == 0 ? GRASS : 0;
        BlockView twoAway = (x, y, z) -> x == 2 && y == 0 && z == 0 ? GRASS : 0;
        assertEquals(1, GrassSpread.reach(t, world, beside1below).cardinality());
        assertEquals(0, GrassSpread.reach(t, world, beside2below).cardinality());
        assertEquals(1, GrassSpread.reach(t, world, beside3above).cardinality());
        assertEquals(0, GrassSpread.reach(t, world, beside4above).cardinality());
        assertEquals(0, GrassSpread.reach(t, world, twoAway).cardinality());
    }

    @Test void coveredGrassOutsideIsNoSource() {
        Target t = target(1, 1, 1, GRASS);
        BlockView covered = (x, y, z) -> x == 1 && z == 0 ? (y == 0 ? GRASS : y == 1 ? PLANKS : 0) : 0;
        assertEquals(0, GrassSpread.reach(t, new char[] {DIRT}, covered).cardinality());
    }

    @Test void underARoofGrassComesInOneCellAndStops() {
        // a floor of 4 cells in a row; planks two above cells 1..3: they are open, but only cell 0 sees the sky
        Target t = target(4, 3, 1, (char) 0);
        for (int x = 0; x < 4; x++) t.ids[t.index(x, 0, 0)] = GRASS;
        for (int x = 1; x < 4; x++) t.ids[t.index(x, 2, 0)] = PLANKS;
        char[] world = t.ids.clone();
        for (int x = 0; x < 4; x++) world[x] = DIRT;
        BlockView left = (x, y, z) -> x == -1 && y == 0 && z == 0 ? GRASS : 0;
        BitSet will = GrassSpread.reach(t, world, left);
        assertTrue(will.get(0));
        assertTrue(will.get(1));
        assertFalse(will.get(2));
        assertFalse(will.get(3));
        Judge.Result r = Judge.judge(t, world, null, null, will);
        assertEquals(2, r.wrong);
        assertTrue(r.firstBad.endsWith("@2,0,0"), r.firstBad);   // (named: the grass cell that stays dirt)
    }

    @Test void planUsesDirtAndNamesWhatGrassCannotReach() {
        Target t = target(3, 1, 3, GRASS);
        char[] world = filled(9, (char) 0);
        GrassSpread.Plan near = GrassSpread.plan(t, world, ground(-1), 0);
        assertEquals(9, near.dirt().cardinality());
        assertTrue(near.unreached().isEmpty());
        GrassSpread.Plan bare = GrassSpread.plan(t, world, NOTHING, 0);
        assertEquals(9, bare.unreached().cardinality());
        assertTrue(bare.text(t, 100, 64, 100).contains("one grass block among or next to them is needed (first at 100 64 100"), bare.text(t, 100, 64, 100));
        // one real block: one cell stays grass, the other eight turn from it
        GrassSpread.Plan one = GrassSpread.plan(t, world, NOTHING, 1);
        assertEquals(8, one.dirt().cardinality());
        assertTrue(one.unreached().isEmpty(), one.unreached().toString());
        GrassSpread.Plan all = GrassSpread.plan(t, world, NOTHING, 9);
        assertTrue(all.dirt().isEmpty());
        assertEquals(null, all.text(t, 0, 0, 0));
    }

    @Test void grassOnADirtCellNeedsNoDirt() {
        Target t = target(2, 1, 1, DIRT);
        Site s = new Site(t, 0, 0, 0);
        s.grassForDirt = true;
        BlockView lawn = (x, y, z) -> y == 0 && x == 0 ? GRASS : 0;
        assertEquals(1, s.stillNeeded(lawn).values().stream().mapToInt(Integer::intValue).sum());
        s.grassForDirt = false;
        assertEquals(2, s.stillNeeded(lawn).values().stream().mapToInt(Integer::intValue).sum());
    }

    /** Dirt wanted, natural grass there and a block on top: the game turns it into dirt, so it counts right. */
    @Test void buriedGrassWhereDirtIsWantedIsRight() {
        Target t = new Target(new Schem(1, 2, 1, new char[] {DIRT, PLANKS}));
        assertTrue(Judge.judge(t, new char[] {GRASS, PLANKS}, null, null).passStrict);
        Judge.Result other = Judge.judge(t, new char[] {PLANKS, PLANKS}, null, null);
        assertFalse(other.passStrict);
        assertEquals(1, other.wrong);
        assertFalse(Judge.judge(t, new char[] {0, PLANKS}, null, null).passStrict, "a hole is a hole");
    }

    @Test void aSlabRoofKeepsTheSkyOffAsAFullBlockDoes() {
        // the same row as under planks, the roof now a block with a body that is no full cube
        boolean was = StateInfo.fullCube[PLANKS];
        StateInfo.fullCube[PLANKS] = false;
        try {
            underARoofGrassComesInOneCellAndStops();
        } finally { StateInfo.fullCube[PLANKS] = was; }
    }

    @Test void twoPatchesFarApartWantTwoBlocks() {
        Target t = target(9, 1, 1, (char) 0);
        for (int x : new int[] {0, 1, 7, 8}) t.ids[x] = GRASS;
        GrassSpread.Plan p = GrassSpread.plan(t, new char[9], NOTHING, 0);
        assertEquals(2, p.wanting());
        assertTrue(p.text(t, 0, 0, 0).contains("2 grass blocks among or next to them are needed"), p.text(t, 0, 0, 0));
        assertEquals(1, GrassSpread.plan(t, new char[9], NOTHING, 1).wanting());
        assertEquals(0, GrassSpread.plan(t, new char[9], NOTHING, 2).wanting());
    }

    /** Real grass goes to the lone cells no grass can get to, not to the lawn below that turns green by itself. */
    @Test void realGrassGoesWhereNoGrassGets() {
        Target t = target(5, 9, 5, (char) 0);
        for (int i = 0; i < 25; i++) t.ids[i] = GRASS;                  // a lawn on the ground
        int one = t.index(0, 8, 0), two = t.index(4, 8, 4);            // two planters high above it
        t.ids[one] = t.ids[two] = GRASS;
        char[] now = new char[t.ids.length];
        GrassSpread.Plan none = GrassSpread.plan(t, now, ground(-1), 0);
        assertEquals(2, none.unreached().cardinality());
        assertEquals(2, none.wanting());
        GrassSpread.Plan p = GrassSpread.plan(t, now, ground(-1), 1);
        assertFalse(p.dirt().get(one));
        assertEquals(1, p.unreached().cardinality());
        assertEquals(1, p.wanting());
        p = GrassSpread.plan(t, now, ground(-1), 3);
        assertFalse(p.dirt().get(one) || p.dirt().get(two));
        assertTrue(p.unreached().isEmpty());
        assertEquals(0, p.wanting());
        assertEquals(24, p.dirt().cardinality(), "the third one goes into the lawn");
    }

    /** Cells that help no other come first in the box, more of them than are tried at once: the patch behind them is still found. */
    @Test void aPatchBehindManyLoneCellsIsFound() {
        int lone = GrassSpread.SEEDS + 6;
        Target t = target(2 * lone + 3, 1, 1, (char) 0);
        for (int k = 0; k < lone; k++) t.ids[2 * k] = GRASS;
        for (int x = 2 * lone; x < 2 * lone + 3; x++) t.ids[x] = GRASS;
        GrassSpread.Plan p = GrassSpread.plan(t, new char[t.ids.length], NOTHING, lone + 1);
        assertTrue(p.unreached().isEmpty(), p.unreached().toString());
        assertEquals(2, p.dirt().cardinality());
    }

    @Test void aWrongBlockPassesNoGrassOn() {
        Target t = target(3, 1, 1, GRASS);
        BlockView left = (x, y, z) -> x == -1 && y == 0 && z == 0 ? GRASS : 0;
        char[] world = {DIRT, PLANKS, DIRT};
        BitSet will = GrassSpread.reachBuilt(t, world, left);
        assertTrue(will.get(0));
        assertFalse(will.get(2));
        // (asked before the build, the terrain still in the box says nothing about the finished floor)
        assertTrue(GrassSpread.reach(t, world, left).get(2));
    }
}
