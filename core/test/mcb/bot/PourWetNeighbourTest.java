package mcb.bot;

import static mcb.bot.PourGame.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A water source beside a block that is waterlogged already: a bucket used on that block is emptied and does nothing (BucketItem and
 *  SimpleWaterloggedBlock in 26.2), so another face is taken, or the bot sneaks. */
class PourWetNeighbourTest {
    @BeforeAll static void tables() { PourGame.install(); }
    @AfterAll static void untables() { PourGame.restore(); }

    /** One source cell at (3, 2, 3) in a floor two deep, {@code round} beside it and {@code under} below it; the bot stands next to it. */
    private static PourGame hole(int under, int round) {
        int[][][] plan = new int[2][7][7];
        for (int[][] l : plan) for (int[] r : l) java.util.Arrays.fill(r, S);
        plan[0][3][3] = under;
        plan[1][3][3] = W;
        for (int[] d : new int[][] {{2, 3}, {4, 3}, {3, 2}, {3, 4}}) plan[1][d[0]][d[1]] = round;
        PourGame c = new PourGame(2.5, 3, 3.5, plan);
        c.set.put(key(3, 1, 3), under);   // (the wet blocks are wet already)
        for (int[] d : new int[][] {{2, 3}, {4, 3}, {3, 2}, {3, 4}}) c.set.put(key(d[1], 2, d[0]), round);
        return c;
    }

    @Test void theWallIsClickedAndNotTheWetBlockBelow() {
        PourGame c = hole(CUBE_WET, S);
        for (int k = 1; k <= 3; k++) c.give(k, FULL);
        new Pour(c.builder()).run();
        assertEquals(W, c.at(3, 2, 3));
        assertEquals(1, c.emptied);
    }

    /** Only wet blocks round it: the bot sneaks, and the water goes before the clicked face. */
    @Test void withWetBlocksAllRoundItSneaks() {
        PourGame c = hole(CUBE_WET, CUBE_WET);
        for (int k = 1; k <= 3; k++) c.give(k, FULL);
        Pour p = new Pour(c.builder());
        p.run();
        assertEquals(W, c.at(3, 2, 3));
        assertEquals(1, c.emptied);
        assertEquals(1, p.sneakPours);
    }

    /** Running water in the cell is not the source: a bucket that brings none is a failure, and three of them end it. */
    @Test void runningWaterInTheCellIsNoSuccess() {
        PourGame c = hole(S, S);
        c.set.put(key(3, 2, 3), F);
        c.astray = Integer.MAX_VALUE;
        for (int k = 1; k <= 8; k++) c.give(k, FULL);
        Pour p = new Pour(c.builder());
        p.run();
        assertEquals(Pour.MAX_FAILS, c.emptied);
        assertEquals(0, p.pours);
        assertEquals(1, p.unreachedCells);
        assertEquals(0, p.unreachedLava);   // (it is water)
    }
}
