package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** (MCB_AFLOAT) A bot in a pool no way leads out of puts a block under itself. The pool: floor at y = 1, water from y = 2 up, stone round it up to y = 5. */
class AfloatTest {
    private static final int S = PourGame.S, W = PourGame.W, F = PourGame.F;

    @BeforeAll static void tables() { PourGame.install(); }
    @AfterAll static void restore() { PourGame.restore(); }
    @BeforeEach void on() { BuildState.AFLOAT = true; }
    @AfterEach void off() { BuildState.AFLOAT = false; }

    /** The game's body in water: with jump held it rises until 0.4 of it are left under water, and bobs on out of it; else it sinks. */
    private static final class Game extends PourGame {
        final double lift;
        /** @param lift how far it bobs up beyond that */
        Game(double lift, int wide, int... water) {
            super(1.5, 1 + water.length + 0.4, 1.5, walls(wide));
            this.lift = lift;
            for (int k = 0; k < water.length; k++) for (int i = 1; i <= wide; i++) setBlock(i, 2 + k, 1, water[k]);
            ground = false;
        }
        private static int[][][] walls(int wide) {
            int[][][] p = new int[5][3][wide + 2];
            for (int y = 0; y < 5; y++) for (int z = 0; z < 3; z++) for (int i = 0; i < wide + 2; i++) p[y][z][i] = y > 0 && z == 1 && i > 0 && i <= wide ? 0 : S;
            return p;
        }
        private double under() {
            int bx = (int) Math.floor(x), bz = (int) Math.floor(z), top = (int) Math.floor(y);
            if (!StateInfo.water[blockAt(bx, top, bz)]) return 0;
            while (StateInfo.water[blockAt(bx, top + 1, bz)]) top++;
            return top + (blockAt(bx, top, bz) == W ? 8 : 5) / 9.0 - y;
        }
        @Override public void tick() {
            double u = under();
            if (u > 0) { if (jump) { ground = false; vy = u > 0.4 ? 0.135 : vy > 0 ? Math.sqrt(lift * 0.16) : vy; } else vy = Math.max(vy, -0.05); }
            super.tick();
        }
        boolean wet() { return StateInfo.water[blockAt((int) Math.floor(x), (int) Math.floor(y + 0.01), (int) Math.floor(z))]; }
        /** A way to the wall's top, or to where a gap is in it. */
        boolean wayOut() { return b.route(0, blockAt(0, 4, 1) == 0 ? 4 : 6, 1, 20000); }
    }

    @Test void withoutTheSwitchItFloatsOn() {
        BuildState.AFLOAT = false;
        Game c = new Game(0.6, 1, W, W);
        c.builder();
        assertFalse(c.wayOut());
        assertFalse(c.ground);
        assertEquals(64, c.b.count(SimplePalette.I_MOSS));
    }

    @Test void aBlockIntoTheSurface() {
        Game c = new Game(0.6, 1, W, W);
        c.builder();
        assertTrue(c.wayOut(), "stands at " + c.y);
        assertEquals(SimplePalette.MOSS, c.at(1, 3, 1));
        assertEquals(4, c.b.cy());
        assertEquals(1, c.b.afloatStood);
        assertTrue(c.b.scaffold.contains(c.b.g.idx(1, 3, 1)), "one of its temporary blocks: the clean-up takes it away");
    }

    /** Thin water, or a body that does not bob that far: one lower, and it stands in the water. */
    @Test void elseOneLower() {
        Game c = new Game(0.1, 1, F, F);
        c.builder();
        c.wayOut();
        assertEquals(SimplePalette.MOSS, c.at(1, 2, 1));
        assertEquals(F, c.at(1, 3, 1));
        assertEquals(1, c.b.afloatStood);
    }

    /** On its feet in one block of water it is shut in just the same. */
    @Test void standingInIt() {
        Game c = new Game(0.6, 1, W);
        c.builder();
        assertTrue(c.wayOut(), "stands at " + c.y);
        assertEquals(SimplePalette.MOSS, c.at(1, 2, 1));
        assertFalse(c.wet());
    }

    @Test void aPoolOfThree() {
        Game c = new Game(0.6, 3, W, W);
        c.x = 2.5;   // (nothing beside this cell to put a block against at the surface but the walls north and south)
        c.builder();
        assertTrue(c.wayOut());
        assertEquals(1, c.b.afloatTries);
    }

    /** A bank the water lifts it over: the search finds that, and nothing is put anywhere. */
    @Test void aPoolWithAWayOut() {
        Game c = new Game(0.6, 1, W, W);
        c.setBlock(0, 4, 1, 0); c.setBlock(0, 5, 1, 0);
        c.builder();
        assertTrue(c.wayOut());
        assertEquals(0, c.b.afloatTries);
    }

    /** Held up under a lid, the way out at the bottom: down there and out. */
    @Test void underALid() {
        Game c = new Game(0.6, 1, W, W);
        c.setBlock(1, 4, 1, S); c.setBlock(0, 2, 1, 0); c.setBlock(0, 3, 1, 0);
        c.y = 2.2;
        Builder b = c.builder();
        assertTrue(b.route(0, 2, 1, 20000), "at " + c.x + "," + c.y + "," + c.z);
        assertEquals(1, b.afloatStood);
        assertEquals(64, b.count(SimplePalette.I_MOSS));
    }

    /** What it stands on there it does not break from under itself: it would float again. */
    @Test void keepsTheBlockUnderItsFeet() {
        Game c = new Game(0.1, 1, W, W, W);
        c.setBlock(1, 3, 1, SimplePalette.MOSS);
        c.y = 4; c.ground = true;
        Builder b = c.builder();
        assertTrue(b.noFootingUnder(1, 3, 1));
        BuildState.AFLOAT = false;
        assertFalse(b.noFootingUnder(1, 3, 1), "as before without the switch");
        BuildState.AFLOAT = true;
        c.setBlock(0, 5, 1, 0); c.setBlock(0, 4, 1, 0);
        assertFalse(c.builder().noFootingUnder(1, 3, 1), "with a way out of the water it may go");
    }

    /** Down inside a column of scaffolding, but not to where the head would be under water. */
    @Test void notDownIntoWaterInsideScaffolding() {
        char dry = StateInfo.dewater[SimplePalette.SCAFFOLDING];
        try {
            for (int wet = 0; wet < 2; wet++) {
                Game c = new Game(0.6, 1);
                for (int y = 2; y < 5; y++) c.setBlock(1, y, 1, SimplePalette.SCAFFOLDING);
                c.setBlock(0, 2, 1, 0); c.setBlock(0, 3, 1, 0);   // (the way out, at the bottom)
                c.y = 5; c.ground = true;
                StateInfo.dewater[SimplePalette.SCAFFOLDING] = wet == 1 ? 0 : dry;
                assertEquals(wet == 0, c.builder().route(0, 2, 1, 20000), wet == 1 ? "under water" : "dry");
            }
        } finally { StateInfo.dewater[SimplePalette.SCAFFOLDING] = dry; }
    }
}
