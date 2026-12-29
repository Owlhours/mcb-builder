package mcb.bot;

import static mcb.bot.PourGame.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The bot stands in the pool it built, two deep, and climbs out on a block of its own. When that block cannot be taken out again the
 *  pool waits for the clean-up; only the last pour, which no other follows, goes on round it. */
class PourLeftoverTest {
    private static boolean was;
    // (the pool is two deep: MCB_DEEPOUT would leave it out)
    @BeforeAll static void tables() { PourGame.install(); was = mcb.build.Target.DEEP_OUT; mcb.build.Target.DEEP_OUT = false; }
    @AfterAll static void untables() { mcb.build.Target.DEEP_OUT = was; PourGame.restore(); }

    private static PourGame inThePool() {
        int[][] floor = {{S, S, S, S}, {S, S, S, S}, {S, S, S, S}}, pool = {{S, S, S, S}, {S, W, W, S}, {S, S, S, S}};
        PourGame c = new PourGame(1.5, 2, 1.5, new int[][][] {floor, pool, pool});
        for (int k = 1; k <= 4; k++) c.give(k, FULL);
        return c;
    }
    private static int wet(PourGame c) { int n = 0; for (int y = 2; y <= 3; y++) for (int x = 1; x <= 2; x++) if (c.at(x, y, 1) == W) n++; return n; }

    @Test void itsBlockComesOutAndThePoolIsFilled() {
        PourGame c = inThePool();
        Builder b = c.builder();
        new Pour(b).run(false);
        assertTrue(b.scaffoldPlaced > 0);
        assertTrue(b.scaffold.isEmpty());
        assertEquals(4, wet(c));
    }

    @Test void beforeTheCleanUpThePoolWaitsForTheBlockLeftInIt() {
        PourGame c = inThePool();
        c.unbreakable = true;
        Builder b = c.builder();
        Pour p = new Pour(b);
        p.run(false);
        assertFalse(b.scaffold.isEmpty());
        assertEquals(0, wet(c));
        assertEquals(0, c.emptied);
        // the clean-up gets it out, and the pour at the end fills the whole pool
        for (int i : b.scaffold.toIntArray()) { int x = b.g.xOf(i), y = b.g.yOf(i), z = b.g.zOf(i); c.set.put(key(x, y, z), 0); b.g.set(x, y, z, 0); b.scaffold.remove(i); }
        p.run(true);
        assertEquals(4, wet(c));
    }

    @Test void theLastPourGoesOnRoundIt() {
        PourGame c = inThePool();
        c.unbreakable = true;
        Builder b = c.builder();
        new Pour(b).run(true);
        assertFalse(b.scaffold.isEmpty());
        assertTrue(wet(c) > 0);
    }

    /** While the build goes up the body stays on the list, and is not looked at again until the block is gone. */
    @Test void whileTheBuildGoesUpItWaitsToo() {
        PourGame c = inThePool();
        c.unbreakable = true;
        Builder b = c.builder();
        Pour p = new Pour(b);
        p.earlyRest();
        assertFalse(b.scaffold.isEmpty());
        assertEquals(0, wet(c));
        assertEquals(1, p.earlyBodies);
        long placed = b.scaffoldPlaced;
        p.earlyRest();
        assertEquals(1, p.earlyBodies);
        assertEquals(placed, b.scaffoldPlaced);
        for (int i : b.scaffold.toIntArray()) { int x = b.g.xOf(i), y = b.g.yOf(i), z = b.g.zOf(i); c.set.put(key(x, y, z), 0); b.g.set(x, y, z, 0); b.scaffold.remove(i); }
        c.unbreakable = false;
        p.earlyRest();
        assertEquals(4, wet(c));
    }
}
