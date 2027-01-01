package mcb.bot;

import static mcb.bot.PourGame.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A source with nothing but dry blocks that can hold water round it is poured sneaking, and now and then such a bucket goes astray. */
class PourLastBucketTest {
    @BeforeAll static void tables() { PourGame.install(); }
    @AfterAll static void untables() { PourGame.restore(); }

    /** Such a cell at (2, 1, 2), one full bucket, and three sources in a row to fill it at. */
    private static PourGame one() {
        PourGame c = new PourGame(1.5, 2, 1.5, new int[][][] {{{S, S, S, S, S, S, S, S}, {S, S, CUBE, S, S, W, S, S}, {S, CUBE, W, CUBE, S, W, S, S}, {S, S, CUBE, S, S, W, S, S}, {S, S, S, S, S, S, S, S}}});
        for (int z = 1; z <= 3; z++) c.set.put(key(5, 1, z), W);
        // (below the cell too: the box begins above it)
        c.set.put(key(2, 0, 2), CUBE);
        return c.give(1, FULL);
    }

    @Test void theLastBucketGoneAstrayIsFetchedAgain() {
        PourGame c = one();
        c.astray = 1;
        Pour p = new Pour(c.builder());
        p.run();
        assertEquals(W, c.at(2, 1, 2));
        assertEquals(2, c.emptied);
        assertEquals(1, p.poursFailed);
    }

    @Test void itEndsAfterThree() {
        PourGame c = one();
        c.astray = Integer.MAX_VALUE;
        Pour p = new Pour(c.builder());
        p.run();
        assertEquals(0, c.at(2, 1, 2));
        assertEquals(Pour.MAX_FAILS, c.emptied);
    }

    /** A player that gets up a tick after the sneak key is let go. */
    private static class Crouched extends PourGame {
        int down = 1, ticks;
        Crouched() { super(1.5, 2, 1.5, new int[][][] {{{S, S, S, S}, {S, S, S, S}, {S, S, S, S}, {S, S, S, S}}, {{0, 0, 0, 0}, {0, 0, 0, 0}, {0, 0, 0, 0}, {0, 0, 0, 0}}}); }
        @Override public void tick() { super.tick(); ticks++; if (!sneaking() && down > 0) down--; }
        @Override public mcb.game.Vec3 eye() { mcb.game.Vec3 e = super.eye(); return down > 0 ? new mcb.game.Vec3(e.x, y() + 1.27, e.z) : e; }
    }

    @Test void noBucketIsAimedFromTheEyeOfACrouchingPlayer() {
        boolean was = Pour.STAND;
        try {
            for (boolean on : new boolean[] {false, true}) {
                Pour.STAND = on;
                Crouched c = new Crouched();
                c.sneak(true);
                Pour p = new Pour(c.builder());
                int t = c.ticks;
                p.stand();
                assertEquals(on ? 1 : 0, c.ticks - t);
                assertEquals(!on, c.sneaking());
                assertEquals(on ? 1.62 : 1.27, c.eye().y - c.y(), 1e-6);
                p.stand();
                assertEquals(on ? 1 : 0, c.ticks - t, "standing already");
            }
        } finally { Pour.STAND = was; }
    }
}
