package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The quarry leaves a block alone that has a hollow under it ({@link Supplies#floorUnder}). */
class QuarryFloorTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    @Test void onlyOverAFullBlockAlsoBelowTheMap() {
        int sx = 9, sy = 6, sz = 9;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 2, SimplePalette.STONE);
        int bottom = g.y0;
        g.outside = (x, y, z) -> x == 3 ? 0 : SimplePalette.STONE;   // (a hollow under the map's bottom at x 3)
        assertFalse(Supplies.floorUnder(g, 3, bottom, 3));
        assertTrue(Supplies.floorUnder(g, 4, bottom, 3));
        g.set(5, 2, 5, SimplePalette.STONE);
        assertFalse(Supplies.floorUnder(g, 5, 2, 5));   // (nothing at 5,1,5)
    }
}
