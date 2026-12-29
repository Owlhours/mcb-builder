package mcb.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.schem.Schem;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The judge's counting and its 3 % rule, on the made-up states of {@link SimplePalette}. */
class JudgeTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    /** A solid block of planks, sx * sy * sz, as a target. */
    static Target planks(int sx, int sy, int sz) {
        char[] ids = new char[sx * sy * sz];
        java.util.Arrays.fill(ids, (char) SimplePalette.PLANKS);
        return new Target(new Schem(sx, sy, sz, ids));
    }

    @Test void exactBuildPasses() {
        Target t = planks(4, 4, 4);
        Judge.Result r = Judge.judge(t, t.ids.clone());
        assertTrue(r.pass);
        assertEquals(0, r.missing + r.wrong + r.leftover);
        assertEquals(64, r.targetCells);
        assertEquals(1, r.sections);
    }

    @Test void countsMissingWrongAndLeftover() {
        Target t = new Target(new Schem(2, 1, 1, new char[] {(char) SimplePalette.PLANKS, 0}));
        char[] w = {(char) SimplePalette.STONE, (char) SimplePalette.DIRT};
        Judge.Result r = Judge.judge(t, w);
        assertEquals(1, r.wrong);
        assertEquals(1, r.leftover);
        assertEquals(0, r.missing);
        assertFalse(r.pass);
        r = Judge.judge(t, new char[2]);
        assertEquals(1, r.missing);
    }

    @Test void threePercentPerSection() {
        // 16 x 16 x 1 = 256 judged cells in one section: 7 bad cells is 2.7 % (passes), 8 is 3.1 % (fails)
        Target t = planks(16, 1, 16);
        char[] w = t.ids.clone();
        for (int i = 0; i < 7; i++) w[i] = 0;
        assertTrue(Judge.judge(t, w).pass);
        w[7] = 0;
        assertFalse(Judge.judge(t, w).pass);
    }

    /** The 4 x 4 x 4 hut with one cell missing: the 3 % rule passes it (1/64 = 1.6 %), the strict
     *  reading does not; a left-behind block fails it too. */
    @Test void strictFailsOnOneBadCell() {
        Target t = planks(4, 4, 4);
        char[] w = t.ids.clone();
        assertTrue(Judge.judge(t, w).passStrict);
        w[0] = 0;
        Judge.Result r = Judge.judge(t, w);
        assertTrue(r.pass);
        assertFalse(r.passStrict);
        Target u = new Target(new Schem(2, 1, 1, new char[] {(char) SimplePalette.PLANKS, 0}));
        assertFalse(Judge.judge(u, new char[] {(char) SimplePalette.PLANKS, (char) SimplePalette.DIRT}).passStrict);
    }

    @Test void sectionsAreSixteenCubed() {
        Target t = planks(17, 1, 1);   // two sections along x
        char[] w = t.ids.clone();
        w[16] = 0;                     // the second section's only cell is missing
        Judge.Result r = Judge.judge(t, w);
        assertEquals(2, r.sections);
        assertEquals(1, r.failedSections);
    }

    /** (owner 2026-12-11, 95ff4e4f) a one-layer grass floor under terrain: dirt counts as right when the WORLD block above
     *  the box kills grass; with air above (or no layer given) dirt stays wrong. */
    @Test void topLayerGrassUnderTerrainAcceptsDirt() {
        boolean[] kg = StateInfo.killsGrass;
        StateInfo.killsGrass = new boolean[StateInfo.air.length];
        StateInfo.killsGrass[SimplePalette.STONE] = true;
        try {
            Target t = new Target(new Schem(2, 1, 1, new char[] {(char) SimplePalette.GRASS, (char) SimplePalette.GRASS}));
            char[] w = {(char) SimplePalette.DIRT, (char) SimplePalette.DIRT};
            Judge.Result r = Judge.judge(t, w, null, new char[] {(char) SimplePalette.STONE, (char) SimplePalette.STONE});
            assertTrue(r.pass);
            assertEquals(0, r.wrong);
            assertEquals(2, r.grassDirt);
            r = Judge.judge(t, w, null, new char[] {(char) SimplePalette.STONE, 0});   // the second cell has air above
            assertEquals(1, r.wrong);
            r = Judge.judge(t, w);                                                     // no layer given: as before
            assertEquals(2, r.wrong);
        } finally { StateInfo.killsGrass = kg; }
    }

    /** (owner 2026-12-11 Q9) the reverse: a dirt target holding grass counts right with AIR directly above in the world
     *  (inside the box: the world cell one up; on the top layer: the given layer above); with a block above that kills grass
     *  it is right too (it turns to dirt by itself); on the top layer with no layer given, as before. */
    @Test void dirtTargetHoldingGrassUnderAirIsRight() {
        boolean[] kg = StateInfo.killsGrass;
        StateInfo.killsGrass = new boolean[StateInfo.air.length];
        StateInfo.killsGrass[SimplePalette.STONE] = true;
        try {
            // two layers: y0 = dirt targets, y1 = target air; world: grass at y0, at y1 air over cell 0 and stone over cell 1
            Target t = new Target(new Schem(2, 2, 1, new char[] {(char) SimplePalette.DIRT, (char) SimplePalette.DIRT, 0, 0}));
            char[] w = {(char) SimplePalette.GRASS, (char) SimplePalette.GRASS, 0, (char) SimplePalette.STONE};
            Judge.Result r = Judge.judge(t, w);
            assertEquals(2, r.dirtGrass);        // cell 0: air above; cell 1: stone above, it will be dirt
            assertEquals(0, r.wrong);
            // top layer: the layer above the box decides
            Target t1 = new Target(new Schem(2, 1, 1, new char[] {(char) SimplePalette.DIRT, (char) SimplePalette.DIRT}));
            char[] w1 = {(char) SimplePalette.GRASS, (char) SimplePalette.GRASS};
            r = Judge.judge(t1, w1, null, new char[] {0, (char) SimplePalette.STONE});
            assertEquals(2, r.dirtGrass);
            assertEquals(0, r.wrong);
            assertEquals(2, Judge.judge(t1, w1).wrong);   // no layer given: as before
        } finally { StateInfo.killsGrass = kg; }
    }

    /** grass stays under anything that does not kill it - a sapling - so a dirt cell holding it there counts right; under
     *  stone too (it turns to dirt), under water it does not. The made-up torch stands in for the sapling. */
    @Test void dirtTargetHoldingGrassUnderASaplingIsRight() {
        StateInfo.water[SimplePalette.WATER] = true;   // (the palette marks it a fluid only)
        boolean[] kg = StateInfo.killsGrass;
        StateInfo.killsGrass = new boolean[StateInfo.air.length];
        StateInfo.killsGrass[SimplePalette.STONE] = true;
        try {
            char d = (char) SimplePalette.DIRT, g = (char) SimplePalette.GRASS, torch = (char) SimplePalette.TORCH;
            char stone = (char) SimplePalette.STONE, water = (char) SimplePalette.WATER;
            Target t = new Target(new Schem(3, 2, 1, new char[] {d, d, d, torch, stone, water}));
            Judge.Result r = Judge.judge(t, new char[] {g, g, g, torch, stone, water});
            assertEquals(3, r.dirtGrass);
            assertEquals(0, r.wrong);
            assertTrue(r.passStrict);
            assertTrue(r.grassOk.get(0));
            assertTrue(r.grassOk.get(1));
            assertTrue(r.grassOk.get(2));
            StateInfo.lava[water] = true;   // (the palette has no lava)
            try { assertEquals(1, Judge.judge(t, new char[] {g, g, g, torch, stone, water}).wrong); } finally { StateInfo.lava[water] = false; }
        } finally { StateInfo.killsGrass = kg; }
    }

    /** (judge parity 12-12) one top-layer cell, judged WITH the layer above the box (what the survival harness and, from
     *  next4, the client env / client mod pass) and WITHOUT it: the five cases of the parity note. */
    @Test void topLayerSoilWithAndWithoutTheAboveLayer() {
        boolean[] kg = StateInfo.killsGrass;
        StateInfo.killsGrass = new boolean[StateInfo.air.length];
        StateInfo.killsGrass[SimplePalette.STONE] = true;
        try {
            int G = SimplePalette.GRASS, D = SimplePalette.DIRT, S = SimplePalette.STONE, A = SimplePalette.AIR;
            int[][] cases = { {G, D, S, 1, 0}, {G, D, A, 0, 0}, {D, G, A, 1, 0}, {D, G, S, 1, 0}, {D, D, A, 1, 1} };   // target, world, above, pass with, pass without
            for (int[] k : cases) {
                Target t = new Target(new Schem(1, 1, 1, new char[] {(char) k[0]}));
                char[] w = {(char) k[1]};
                assertEquals(k[3] == 1, Judge.judge(t, w, null, new char[] {(char) k[2]}).pass, java.util.Arrays.toString(k) + " with the layer");
                assertEquals(k[4] == 1, Judge.judge(t, w).pass, java.util.Arrays.toString(k) + " without the layer");
            }
        } finally { StateInfo.killsGrass = kg; }
    }

    @Test void decorationIsExempt() {
        // (the palette has no flower: its torch stands in under another name)
        String torch = StateInfo.blockName[SimplePalette.TORCH];
        Target t = new Target(new Schem(2, 1, 1, new char[] {(char) SimplePalette.PLANKS, (char) SimplePalette.TORCH}));
        try {
            StateInfo.blockName[SimplePalette.TORCH] = "poppy";
            Judge.Result r = Judge.judge(t, new char[] {(char) SimplePalette.PLANKS, 0});
            assertTrue(r.pass);
            assertEquals(1, r.exemptCells);
            assertEquals(1, r.targetCells);
        } finally { StateInfo.blockName[SimplePalette.TORCH] = torch; }
    }

    /** (MCB_COUNTDECOR, on) what does something is required, a torch included; off, it is decoration as before. */
    @Test void aBlockThatDoesSomethingIsRequired() {
        Target t = new Target(new Schem(2, 1, 1, new char[] {(char) SimplePalette.PLANKS, (char) SimplePalette.TORCH}));
        char[] built = {(char) SimplePalette.PLANKS, 0};
        boolean was = StateInfo.COUNT_DECOR;
        try {
            StateInfo.COUNT_DECOR = true;
            Judge.Result on = Judge.judge(t, built);
            assertFalse(on.pass);
            assertEquals(1, on.missing);
            StateInfo.COUNT_DECOR = false;
            assertTrue(Judge.judge(t, built).pass);
        } finally { StateInfo.COUNT_DECOR = was; }
    }

    /** The item places a propagule on the ground only: one that hangs from the leaves is decoration, the planted one is required. */
    @Test void aHangingPropaguleIsExempt() {
        String block = StateInfo.blockName[SimplePalette.TORCH], name = StateInfo.name[SimplePalette.TORCH];
        boolean was = StateInfo.COUNT_DECOR;
        Target t = new Target(new Schem(2, 1, 1, new char[] {(char) SimplePalette.PLANKS, (char) SimplePalette.TORCH}));
        char[] built = {(char) SimplePalette.PLANKS, 0};
        try {
            StateInfo.COUNT_DECOR = true;
            StateInfo.blockName[SimplePalette.TORCH] = "mangrove_propagule";
            StateInfo.name[SimplePalette.TORCH] = "mangrove_propagule[age=4,hanging=true,stage=0,waterlogged=false]";
            assertTrue(Judge.judge(t, built).passStrict);
            StateInfo.name[SimplePalette.TORCH] = "mangrove_propagule[age=4,hanging=false,stage=0,waterlogged=false]";
            assertEquals(1, Judge.judge(t, built).missing);
        } finally { StateInfo.COUNT_DECOR = was; StateInfo.blockName[SimplePalette.TORCH] = block; StateInfo.name[SimplePalette.TORCH] = name; }
    }

    @Test void fluidsAreNotPartOfTheTarget() {
        Target t = new Target(new Schem(2, 1, 1, new char[] {(char) SimplePalette.PLANKS, (char) SimplePalette.WATER}));
        assertEquals(1, t.blocks);
    }

    /** what grew from a vine of the build is right; a vine from anywhere else is left over. */
    @Test void grownVinesAreRight() {
        String was = StateInfo.blockName[SimplePalette.TORCH];
        StateInfo.blockName[SimplePalette.TORCH] = "vine";
        try {
            char v = (char) SimplePalette.TORCH, p = (char) SimplePalette.PLANKS;
            // x: a vine of the build, room, room, room; planks above
            Target t = new Target(new Schem(4, 2, 1, new char[] {v, 0, 0, 0, p, p, p, p}));
            Judge.Result r = Judge.judge(t, new char[] {v, v, v, 0, p, p, p, p});
            assertEquals(0, r.leftover);
            assertEquals(2, r.vineGrown);
            assertTrue(r.pass);
            // the gap parts the last one from the build's vine
            assertEquals(1, Judge.judge(t, new char[] {v, v, 0, v, p, p, p, p}).leftover);
            // the vine of the build is not there: nothing grew from it
            assertEquals(1, Judge.judge(t, new char[] {0, v, 0, 0, p, p, p, p}).leftover);
            // a vine where a block belongs is wrong as before
            assertEquals(1, Judge.judge(t, new char[] {v, v, 0, 0, p, v, p, p}).wrong);
        } finally { StateInfo.blockName[SimplePalette.TORCH] = was; }
    }

    /**  a wild vine that came in during the build is not left over; one that stood there from the start, or stone, is. */
    @Test void whatGrewInFromOutsideIsNotLeftOver() {
        String was = StateInfo.blockName[SimplePalette.TORCH];
        StateInfo.blockName[SimplePalette.TORCH] = "vine";
        try {
            char v = (char) SimplePalette.TORCH, p = (char) SimplePalette.PLANKS;
            char[] target = {0, 0, 0, 0, p, p, p, p};
            Target t = new Target(new Schem(4, 2, 1, target));
            mcb.bot.Grid g = new mcb.bot.Grid(10, 64, 20, 4, 2, 1, target, 2, 2, 2, 3, SimplePalette.PLANKS);
            g.cur[g.idx(12, 64, 20)] = v;      // from the start
            g.set(12, 64, 20, v);
            g.set(10, 64, 20, v);              // came in
            g.set(11, 64, 20, p);              // a block, not a growth
            java.util.BitSet in = g.grewInBox();
            assertEquals("{0}", in.toString());
            Judge.Result r = Judge.judge(t, new char[] {v, p, v, 0, p, p, p, p}, Judge.defaultSurvival, null, null, in);
            assertEquals(1, r.grewIn);
            assertEquals(2, r.leftover);
            assertEquals(3, Judge.judge(t, new char[] {v, p, v, 0, p, p, p, p}).leftover);
            assertTrue(Judge.judge(t, new char[] {v, 0, 0, 0, p, p, p, p}, Judge.defaultSurvival, null, null, in).pass);
            // cleared, then grown in again: the wild one there no longer counts
            g.set(12, 64, 20, 0); g.now += 100; g.set(12, 64, 20, v);
            assertEquals("{0, 2}", g.grewInBox().toString());
            // a block where it stood ends it
            g.set(10, 64, 20, p); g.set(10, 64, 20, v);
            assertEquals("{2}", g.grewInBox().toString());
            // a refused break: the client shows air, the server puts the block back: it did not grow
            g.now += 1000; g.set(12, 64, 20, 0); g.now += 20; g.set(12, 64, 20, v);
            assertEquals("{}", g.grewInBox().toString());
            // what the bot has in its hand it may have put there itself
            g.set(12, 64, 20, 0); g.now += 1000; g.ownPlaced = s -> s == v; g.set(12, 64, 20, v);
            assertEquals("{}", g.grewInBox().toString());
            g.ownPlaced = null; g.set(12, 64, 20, 0); g.now += 1000; g.set(12, 64, 20, v);
            assertEquals("{2}", g.grewInBox().toString());
        } finally { StateInfo.blockName[SimplePalette.TORCH] = was; }
    }
}
