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
}
