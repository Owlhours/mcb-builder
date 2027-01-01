package mcb.bot;

import static mcb.bot.PourGame.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** MCB_DRYSTOP: a source that gives no water is not gone to again for every dry cell; another one is, and all are again once something has changed. */
class PourDryStopTest {
    @BeforeAll static void tables() { PourGame.install(); }
    @AfterAll static void untables() { PourGame.restore(); }

    private static final int CELLS = 6;
    private static final int[][] DRY = {{2, 1}, {2, 3}, {8, 1}, {8, 3}, {10, 1}, {10, 3}};

    /** Flat stone with {@link #CELLS} dry cells and two pools of three sources, at x = 5 and x = 13; one empty bucket. */
    private static PourGame game(int bucket) {
        int[][][] plan = new int[1][5][16];
        for (int[] r : plan[0]) java.util.Arrays.fill(r, S);
        for (int[] d : DRY) plan[0][d[1]][d[0]] = W;
        for (int z = 1; z <= 3; z++) { plan[0][z][5] = W; plan[0][z][13] = W; }
        PourGame c = new PourGame(3.5, 2, 2.5, plan);
        for (int z = 1; z <= 3; z++) { c.set.put(key(5, 1, z), W); c.set.put(key(13, 1, z), W); }
        return c.give(1, bucket);
    }
    private static int filled(PourGame c) { int n = 0; for (int[] d : DRY) if (c.at(d[0], 1, d[1]) == W) n++; return n; }

    @Test void withNoSourceThatGivesTheOthersDoNotAsk() {
        PourGame c = game(EMPTY);
        c.barren = (g, x) -> true;
        new Pour(c.builder()).run();
        assertEquals(0, filled(c));
        assertTrue(c.scoopedNothing > 0 && c.scoopedNothing <= 2 * (Pour.REFILL_WAIT + CELLS + 1), "tried " + c.scoopedNothing);
    }

    @Test void theOtherPoolIsGoneTo() {
        PourGame c = game(EMPTY);
        c.barren = (g, x) -> x == 5;
        new Pour(c.builder()).run();
        assertEquals(CELLS, filled(c));
    }

    @Test void aPourMakesItAskAgain() {
        // (nothing gives water until the full bucket he comes with is emptied)
        PourGame c = game(FULL);
        c.give(2, EMPTY);
        c.barren = (g, x) -> g.emptied == 0;
        new Pour(c.builder()).run();
        assertEquals(CELLS, filled(c));
    }

    @Test void theNextRoundAsksAgain() {
        PourGame c = game(EMPTY);
        boolean[] gives = {false};
        c.barren = (g, x) -> !gives[0];
        Pour p = new Pour(c.builder());
        p.run(false);
        assertEquals(0, filled(c));
        gives[0] = true;
        p.run();
        assertEquals(CELLS, filled(c));
    }

    /** MCB_TRIPONCE: shut in away from the chests, dry cells ask for the water in them once a tick, not each for itself. */
    @Test void oneTripInVainIsEnough() {
        long[] fetches = new long[2];
        for (int on = 0; on < 2; on++) {
            PourGame c = game(0);
            for (int[] o : new int[][] {{-1, 0}, {1, 0}, {0, -1}, {0, 1}, {-1, -1}, {-1, 1}, {1, -1}, {1, 1}}) for (int y = 2; y <= 6; y++) c.set.put(key(3 + o[0], y, 2 + o[1]), S);
            c.set.put(key(3, 5, 2), S);
            c.unbreakable = true;
            Builder b = c.builder();
            mcb.build.Site.Stock s = new mcb.build.Site.Stock(FULL, 16, -4, 2, 0, 0);
            s.ax = -3; s.ay = 2; s.az = 0; s.px = -2.5; s.py = 2; s.pz = 0.5;
            b.stock.add(s);
            Pour p = new Pour(b);
            Pour.TRIP_ONCE = on == 1;
            try { p.run(); } finally { Pour.TRIP_ONCE = false; }
            assertEquals(0, filled(c));
            fetches[on] = p.fetches;
        }
        assertEquals(CELLS, fetches[0]);
        assertEquals(1, fetches[1]);
    }
}
