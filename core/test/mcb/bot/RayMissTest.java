package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Ray misses through open air and handles Grid-boundary crossings without crashing. */
class RayMissTest {
    @BeforeAll static void tables() {
        SimplePalette.install();
        Ray.init();
    }

    static Grid site() {
        int sx = 9, sy = 6, sz = 9;
        return new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 2, SimplePalette.STONE);
    }

    @Test void openAirWithinReachMisses() {
        Grid g = site();
        Ray r = new Ray();
        assertFalse(r.cast(g, 1.5, 1.5, 1.5, 5.5, 1.5, 1.5, 4.5));
        assertFalse(r.cast(g, 1.5, 1.5, 1.5, 4.5, 1.5, 4.5, 4.5));
        assertFalse(r.cast(g, 1.5, 1.5, 1.5, 1.5, 5.5, 1.5, 4.5));
    }

    @Test void rayLeavingGridThroughOpenAirMisses() {
        Grid g = site();
        Ray r = new Ray();
        assertFalse(r.cast(g, 9.5, 2.5, 3.5, 15.5, 2.5, 3.5, 7.0));
    }

    @Test void rayEnteringFromOutsideHitsBoundaryBlock() {
        Grid g = site();
        g.set(10, 2, 2, SimplePalette.STONE);
        Ray r = new Ray();
        assertTrue(r.cast(g, 16.5, 2.5, 2.5, 8.5, 2.5, 2.5, 10.0));
        assertEquals(10, r.hx);
        assertEquals(2, r.hy);
        assertEquals(2, r.hz);
        assertEquals(5, r.face);
    }

    @Test void diagonalRayCrossingGridCornerMisses() {
        Grid g = site();
        Ray r = new Ray();
        assertFalse(r.cast(g, 9.5, 7.5, 9.5, 15.5, 13.5, 15.5, 8.0));
    }
}
