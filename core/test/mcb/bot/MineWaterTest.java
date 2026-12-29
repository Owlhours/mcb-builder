package mcb.bot;

import static mcb.bot.PourGame.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.StateInfo;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Water and lava are never a way that can be dug, not on the last try either. */
class MineWaterTest {
    @BeforeAll static void tables() { PourGame.install(); }
    @AfterAll static void untables() { PourGame.restore(); }

    @Test void waterUnderTheFeetIsNoWayDown() {
        int[][][] plan = new int[1][5][5];
        for (int[] r : plan[0]) java.util.Arrays.fill(r, S);
        plan[0][2][2] = W;
        PourGame c = new PourGame(1.5, 2, 1.5, plan);
        c.set.put(key(2, 1, 2), W);
        float was = StateInfo.destroyTime[W];
        StateInfo.destroyTime[W] = 100;   // (the game's)
        try {
            Builder b = c.builder();
            for (int x = 1; x < 4; x++) b.g.set(x, 1, 1, S);
            b.g.set(2, 1, 2, W);
            assertEquals(-1, b.mineTicks(2, 1, 2));
            b.desperate = true;
            assertTrue(b.mineTicks(2, 1, 1) > 0, "stone still goes on the last try");
            assertEquals(-1, b.mineTicks(2, 1, 2));
        } finally { StateInfo.destroyTime[W] = was; }
    }

    @Test void waterIsNotHitAt() {
        int[][][] plan = new int[1][5][5];
        for (int[] r : plan[0]) java.util.Arrays.fill(r, S);
        plan[0][2][2] = W;
        PourGame c = new PourGame(1.5, 2, 1.5, plan);
        c.set.put(key(2, 1, 2), W);
        Builder b = c.builder();
        b.g.set(2, 1, 2, W);
        long from = b.ticks;
        assertFalse(b.breakBlock(2, 1, 2, 2.5, 1.03, 2.5, 3620));
        assertEquals(0, b.ticks - from);
        assertEquals("fluid", b.breakRefusal);
    }
}
