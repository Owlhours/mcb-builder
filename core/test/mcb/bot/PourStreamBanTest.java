package mcb.bot;

import static mcb.bot.PourGame.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** No temporary block is put up while a stream is poured. That is for the stream: a waterlogged block elsewhere that only a pillar
 *  leads to gets its pillar. */
class PourStreamBanTest {
    @BeforeAll static void tables() { PourGame.install(); }
    @AfterAll static void untables() { PourGame.restore(); }

    /** A channel in the ground (a source and two cells it runs through) and a block of stone five high with a block to be waterlogged in the
     *  middle of its top. */
    private static PourGame channelAndTower() {
        int[][][] plan = new int[6][5][10];
        for (int[] r : plan[0]) java.util.Arrays.fill(r, S);
        plan[0][1][1] = W; plan[0][1][2] = F; plan[0][1][3] = F;
        for (int l = 1; l < 6; l++) for (int z = 1; z <= 3; z++) for (int x = 6; x <= 8; x++) plan[l][z][x] = S;
        plan[5][2][7] = CUBE_WET;
        PourGame c = new PourGame(-1.5, 2, 1.5, plan);
        for (int k = 1; k <= 3; k++) c.give(k, FULL);
        return c;
    }

    @Test void withTheStreamPouredEarlierTheTowerIsClimbed() {
        PourGame c = channelAndTower();
        c.set.put(key(1, 1, 1), W); c.set.put(key(2, 1, 1), F); c.set.put(key(3, 1, 1), F);
        Pour p = new Pour(c.builder());
        p.run();
        assertEquals(CUBE_WET, c.at(7, 6, 2));
        assertEquals(1, c.emptied);
        assertEquals(0, p.unreachedCells);
    }

    @Test void withTheStreamStillToPourBothGoIn() {
        PourGame c = channelAndTower();
        Pour p = new Pour(c.builder());
        p.run();
        assertEquals(W, c.at(1, 1, 1));
        assertEquals(CUBE_WET, c.at(7, 6, 2));
        assertEquals(2, c.emptied);
        assertEquals(0, p.unreachedCells);
    }

    /** What can be had without a temporary block is, with a stream to pour. */
    @Test void theStreamItselfPutsUpNothing() {
        PourGame c = channelAndTower();
        c.set.put(key(7, 6, 2), CUBE_WET);
        Builder b = c.builder();
        Pour p = new Pour(b);
        p.run();
        assertEquals(W, c.at(1, 1, 1));
        assertEquals(0, b.scaffoldPlaced);
        assertTrue(p.leftStream);
    }

    /** The stream runs already, and a longer way without a temporary block leads up to the ledge: that one is taken, and nothing has to be
     *  cleared away beside the running water. */
    @Test void aLongerWayWithoutATemporaryBlockIsTakenBesideAStreamThatRuns() {
        int[][][] plan = new int[3][7][16];
        for (int[] r : plan[0]) java.util.Arrays.fill(r, S);
        plan[0][1][1] = W; plan[0][1][2] = F; plan[0][1][3] = F;
        for (int z = 3; z <= 5; z++) for (int x = 5; x <= 14; x++) { plan[1][z][x] = S; if (x < 14) plan[2][z][x] = S; }   // (a step at its far end)
        plan[2][4][6] = CUBE_WET;
        PourGame c = new PourGame(3.5, 2, 4.5, plan).give(1, FULL);
        c.set.put(key(1, 1, 1), W); c.set.put(key(2, 1, 1), F); c.set.put(key(3, 1, 1), F);
        Builder b = c.builder();
        Pour p = new Pour(b);
        p.run();
        assertEquals(CUBE_WET, c.at(6, 3, 4));
        assertEquals(0, b.scaffoldPlaced);
        assertTrue(p.leftStream);
    }
}
