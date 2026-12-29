package mcb.bot;

import static mcb.bot.PourGame.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import mcb.game.Stack;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** MCB_CANEWAIT: sugar cane is not clicked before it can stand, and goes in once it can. The palette's lantern stands in for the cane. */
class CaneWaitTest {
    static final int CANE = SimplePalette.LANTERN, I_CANE = SimplePalette.I_LANTERN;
    private static Object[] was;
    private static boolean decor;

    @BeforeAll static void tables() {
        PourGame.install();
        was = new Object[] {StateInfo.name[CANE], StateInfo.blockName[CANE], StateInfo.descriptionId[CANE], StateInfo.noCollision[CANE], StateInfo.walkThrough[CANE], StateInfo.decorWide[CANE], StateInfo.colTop[CANE], StateInfo.anyTop[CANE]};
        StateInfo.name[CANE] = "sugar_cane[age=0]"; StateInfo.blockName[CANE] = "sugar_cane"; StateInfo.descriptionId[CANE] = "block.minecraft.sugar_cane";
        StateInfo.noCollision[CANE] = StateInfo.walkThrough[CANE] = true; StateInfo.decorWide[CANE] = false; StateInfo.colTop[CANE] = StateInfo.anyTop[CANE] = 0;
        decor = StateInfo.COUNT_DECOR;
        StateInfo.COUNT_DECOR = true;
        BuildState.CANE_WAIT = true;
        Pour.forget(); Ray.forget();
    }
    @AfterAll static void untables() {
        StateInfo.name[CANE] = (String) was[0]; StateInfo.blockName[CANE] = (String) was[1]; StateInfo.descriptionId[CANE] = (String) was[2];
        StateInfo.noCollision[CANE] = (boolean) was[3]; StateInfo.walkThrough[CANE] = (boolean) was[4]; StateInfo.decorWide[CANE] = (boolean) was[5]; StateInfo.colTop[CANE] = (byte) was[6]; StateInfo.anyTop[CANE] = (byte) was[7];
        StateInfo.COUNT_DECOR = decor;
        BuildState.CANE_WAIT = Sw.env("MCB_CANEWAIT") != null && mcb.build.Target.FLUIDS;
        PourGame.restore();
        Ray.forget();
    }

    /** 5 x 5 of stone two high with `side` let in at (2, 2), and cane beside it at (1, 2), `high` pieces, none standing yet. */
    static class Game extends PourGame {
        int vain, planted;
        final int high;
        Game(int side, int high) {
            super(-1.5, 2, 2.5, plan(side, high));
            this.high = high;
            for (int k = 0; k < high; k++) set.put(key(1, 3 + k, 2), 0);
            put(1, I_CANE, 64);
        }
        private static int[][][] plan(int side, int high) {
            int[][][] p = new int[2 + high][5][5];
            for (int l = 0; l < 2; l++) for (int[] r : p[l]) java.util.Arrays.fill(r, S);
            p[1][2][2] = side;
            for (int k = 0; k < high; k++) p[2 + k][2][1] = CANE;
            return p;
        }
        @Override void setBlock(int x, int y, int z, int s) {
            if (s != CANE) { super.setBlock(x, y, z, s); return; }
            boolean ok = blockAt(x, y - 1, z) == CANE;
            for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) ok |= blockAt(x, y - 1, z) != 0 && wet(blockAt(x + d[0], y - 1, z + d[1]));
            if (ok) { super.setBlock(x, y, z, s); planted++; } else vain++;
        }
        /** The game asks the fluid in the block, whatever the block is. */
        private static boolean wet(int s) { return StateInfo.water[s] || StateInfo.dewater[s] != s; }
        Builder putOff() {
            Builder b = builder();
            for (int k = 0; k < high; k++) b.deferred.add(b.g.idx(1, 3 + k, 2));
            return b;
        }
    }

    @Test void noClickBeforeTheWaterAndAllInAfterIt() {
        Game c = new Game(W, 3);
        Builder b = c.putOff();
        long t0 = b.ticks;
        b.deferredPass(false);
        assertEquals(0, c.vain); assertEquals(0, c.planted);
        assertEquals(t0, b.ticks, "waiting costs no time");
        assertEquals(3, b.deferred.size(), "put off, not given up");
        c.setBlock(2, 2, 2, W);
        b.tick();   // (the bot sees it)
        b.deferredPass(false);
        assertEquals(3, c.planted, "the upper ones in the same pass as the lowest"); assertEquals(0, c.vain);
        assertTrue(b.deferred.isEmpty());
    }

    /** What the game takes for water beside the ground: a source, a stream, a waterlogged block. */
    @Test void besideWaterItGoesInAsBefore() {
        for (int wet : new int[] {W, F, CUBE_WET, POST_WET}) {
            Game c = new Game(S, 1);
            c.set.put(WaterCellTest.World.key(2, 2, 2), wet);
            c.putOff().deferredPass(false);
            assertEquals(1, c.planted, StateInfo.name[wet]); assertEquals(0, c.vain);
        }
    }

    @Test void onlyCaneWaits() {
        Game c = new Game(S, 1);
        Builder b = c.putOff();
        assertTrue(b.waitsForWater(1, 3, 2, CANE));
        assertTrue(!b.waitsForWater(1, 3, 2, S));
    }

    /** The fault: off, it is clicked in vain. */
    @Test void withoutTheSwitchItIsClickedInVain() {
        BuildState.CANE_WAIT = false;
        try {
            Game c = new Game(S, 1);
            c.putOff().deferredPass(false);
            assertTrue(c.vain > 0); assertEquals(0, c.planted);
        } finally { BuildState.CANE_WAIT = true; }
    }

    /** The whole run: water that never comes gives one skip with its reason, water that is poured gives the canes. */
    @Test void aWholeRunSkipsOnceWithTheReason() {
        Game c = new Game(S, 2);
        Builder b = c.builder();
        b.mainDone = false; b.layerNow = 0;
        b.run();
        assertEquals(0, c.vain); assertEquals(0, c.planted);
        assertEquals(2, b.skipReasons.get(BuildState.NO_WATER));
    }

    @Test void aWholeRunPoursAndPlants() {
        org.junit.jupiter.api.Assumptions.assumeTrue(mcb.build.Target.FLUIDS, "needs MCB_FLUIDS");
        Game c = new Game(W, 2);
        c.set.put(WaterCellTest.World.key(2, 2, 2), 0);
        c.give(2, FULL);
        Builder b = c.builder();
        b.mainDone = false; b.layerNow = 0;
        b.run();
        assertEquals(W, c.at(2, 2, 2));
        assertEquals(0, c.vain); assertEquals(2, c.planted);
    }
}
