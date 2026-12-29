package mcb.bot;

import static mcb.bot.PourGame.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The builder pours before the clean-up and once more at the end, with the same {@link Pour}: what did not go in the first time is
 *  tried again. */
class PourAgainTest {
    @BeforeAll static void tables() { PourGame.install(); }
    @AfterAll static void untables() { PourGame.restore(); }

    private static PourGame oneSource() { return new PourGame(-3.5, 2, 1.5, new int[][][] {{{S, S, S}, {S, W, S}, {S, S, S}}}); }

    @Test void aCellThatHadNoBucketIsFilledAtTheEnd() {
        PourGame c = oneSource();
        Pour p = new Pour(c.builder());
        p.run();
        assertEquals(0, c.at(1, 1, 1));
        c.give(1, FULL);
        p.run();
        assertEquals(W, c.at(1, 1, 1));
    }

    /** A look that a temporary block spoilt marks its place as bad: the clean-up took the block away. */
    @Test void placesThatWereBadAreAskedAgain() {
        PourGame c = oneSource().give(1, FULL);
        Builder b = c.builder();
        for (int i = 0; i < b.g.cur.length; i++) b.badStand.add(i);
        Pour p = new Pour(b);
        p.run();
        assertEquals(0, c.at(1, 1, 1));
        p.run();
        assertEquals(W, c.at(1, 1, 1));
    }

    /** Nothing failed: what the builder learned about places stays. */
    @Test void withoutAFailureNothingIsForgotten() {
        Builder b = oneSource().give(1, FULL).builder();
        b.badStand.add(b.g.idx(-5, 2, -5));
        Pour p = new Pour(b);
        p.run();
        p.run();
        assertEquals(1, b.badStand.size());
    }
}
