package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A bridge of scaffolding over lava, held up by a column at each rim ({@link Grid#hangsOverLava}). */
class HangsOverLavaTest {
    static final int SCAF = SimplePalette.SCAFFOLDING, LAVA = SimplePalette.GLASS;
    boolean lavaWas;
    Grid g;

    @BeforeEach void bridge() {
        SimplePalette.install();
        lavaWas = StateInfo.lava[LAVA];
        StateInfo.lava[LAVA] = true;
        g = new Grid(0, 1, 0, 20, 12, 9, new char[20 * 12 * 9], 2, 2, 2, 2, SimplePalette.STONE);
        for (int x = 0; x < 20; x++) for (int z = 0; z < 9; z++) { g.set(x, 1, z, SimplePalette.STONE); g.set(x, 2, z, x >= 2 && x <= 6 ? LAVA : SimplePalette.STONE); }
        for (int x = 1; x <= 7; x++) g.set(x, 4, 4, SCAF);
        g.set(1, 3, 4, SCAF); g.set(7, 3, 4, SCAF);
    }
    @AfterEach void back() { StateInfo.lava[LAVA] = lavaWas; }

    @Test void onTheBridgeOverTheLava() {
        for (int x = 2; x <= 6; x++) { assertTrue(g.hangsOverLava(x, 5, 4, 1, 3, 4)); assertTrue(g.hangsOverLava(x, 5, 4, 7, 3, 4)); }
    }
    @Test void onTheColumnsAndBesideThem() {
        assertFalse(g.hangsOverLava(1, 5, 4, 7, 3, 4));   // (a column of its own)
        assertFalse(g.hangsOverLava(8, 3, 4, 7, 3, 4));   // (on the stone rim)
    }
    @Test void overStoneOrFarAway() {
        for (int x = 2; x <= 6; x++) g.set(x, 2, 4, SimplePalette.STONE);
        assertFalse(g.hangsOverLava(4, 5, 4, 7, 3, 4));
        g.set(4, 2, 4, LAVA);
        assertFalse(g.hangsOverLava(4, 5, 4, 15, 3, 4));
    }
}
