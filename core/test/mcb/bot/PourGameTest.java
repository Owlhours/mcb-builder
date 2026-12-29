package mcb.bot;

import static mcb.bot.PourGame.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The plain pour in the small game the other pour tests use: a pool of three and a block that is to hold water. */
class PourGameTest {
    @BeforeAll static void tables() { PourGame.install(); }
    @AfterAll static void untables() { PourGame.restore(); }

    @Test void aPoolAndAWaterloggedBlockAreFilled() {
        PourGame c = new PourGame(-1.5, 2, 1.5, new int[][][] {{{S, S, S, S, S, S, S}, {S, W, W, W, S, CUBE_WET, S}, {S, S, S, S, S, S, S}}});
        for (int k = 1; k <= 4; k++) c.give(k, FULL);
        Pour p = new Pour(c.builder());
        p.run();
        for (int x = 1; x <= 3; x++) assertEquals(W, c.at(x, 1, 1), "cell " + x);
        assertEquals(CUBE_WET, c.at(5, 1, 1));
        assertEquals(4, c.emptied);
        assertEquals(0, p.unreachedCells);
    }
}
