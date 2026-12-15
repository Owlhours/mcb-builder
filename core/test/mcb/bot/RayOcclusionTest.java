package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Ray picking on a made-up {@link SimplePalette} world: first solid cube, face normal and occlusion. */
class RayOcclusionTest {
    @BeforeAll static void tables() { SimplePalette.install(); Ray.init(); }

    static Grid site() {
        int sx = 9, sy = 6, sz = 9;
        return new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 2, SimplePalette.STONE);
    }

    private static void assertHit(Ray r, Grid g,
                                  double ex, double ey, double ez,
                                  double tx, double ty, double tz, double max,
                                  int hx, int hy, int hz, int face,
                                  double px, double py, double pz, double dist) {
        assertTrue(r.cast(g, ex, ey, ez, tx, ty, tz, max), "expected a hit");
        assertEquals(hx, r.hx);
        assertEquals(hy, r.hy);
        assertEquals(hz, r.hz);
        assertEquals(face, r.face);
        assertEquals(px, r.px, 1e-9);
        assertEquals(py, r.py, 1e-9);
        assertEquals(pz, r.pz, 1e-9);
        assertEquals(dist, r.dist, 1e-9);
    }

    @Test void axisAlignedRaysHitEveryFaceWithExactNormal() {
        Grid g = site();
        g.set(4, 3, 4, SimplePalette.STONE);
        Ray r = new Ray();

        // west -> +x hits the west face (normal -x, face 4)
        assertHit(r, g, 2.5, 3.5, 4.5, 8.5, 3.5, 4.5, 10,
                  4, 3, 4, 4, 4.0, 3.5, 4.5, 1.5);
        // east -> -x hits the east face (normal +x, face 5)
        assertHit(r, g, 6.5, 3.5, 4.5, 1.5, 3.5, 4.5, 10,
                  4, 3, 4, 5, 5.0, 3.5, 4.5, 1.5);
        // below -> +y hits the bottom face (normal -y, face 0)
        assertHit(r, g, 4.5, 1.5, 4.5, 4.5, 7.5, 4.5, 10,
                  4, 3, 4, 0, 4.5, 3.0, 4.5, 1.5);
        // above -> -y hits the top face (normal +y, face 1)
        assertHit(r, g, 4.5, 5.5, 4.5, 4.5, 0.5, 4.5, 10,
                  4, 3, 4, 1, 4.5, 4.0, 4.5, 1.5);
        // north -> +z hits the north face (normal -z, face 2)
        assertHit(r, g, 4.5, 3.5, 2.5, 4.5, 3.5, 7.5, 10,
                  4, 3, 4, 2, 4.5, 3.5, 4.0, 1.5);
        // south -> -z hits the south face (normal +z, face 3)
        assertHit(r, g, 4.5, 3.5, 6.5, 4.5, 3.5, 1.5, 10,
                  4, 3, 4, 3, 4.5, 3.5, 5.0, 1.5);
    }

    @Test void diagonalRayHitsClearFaceAtExactPoint() {
        Grid g = site();
        g.set(4, 2, 4, SimplePalette.STONE);
        Ray r = new Ray();

        // Direction (4, 0, 4): crosses z=4 at x=4.5, so it enters through the north face, not a corner.
        assertHit(r, g, 1.5, 2.5, 1.0, 5.5, 2.5, 5.0, 10,
                  4, 2, 4, 2, 4.5, 2.5, 4.0, 3.0 * Math.sqrt(2.0));
    }

    @Test void stopsOnFirstOccludingBlockAlongRay() {
        Grid g = site();
        g.set(4, 2, 3, SimplePalette.STONE);
        g.set(6, 2, 3, SimplePalette.STONE);
        Ray r = new Ray();

        // From the west the x=4 block occludes the x=6 block behind it.
        assertHit(r, g, 1.5, 2.5, 3.5, 9.5, 2.5, 3.5, 10,
                  4, 2, 3, 4, 4.0, 2.5, 3.5, 2.5);
        // From the east the x=6 block is encountered first.
        assertHit(r, g, 9.5, 2.5, 3.5, 0.5, 2.5, 3.5, 10,
                  6, 2, 3, 5, 7.0, 2.5, 3.5, 2.5);
    }

    @Test void emptyRayMissesAndMaxDistanceIsRespected() {
        Grid empty = site();
        Ray r = new Ray();
        assertFalse(r.cast(empty, 1.5, 2.5, 3.5, 8.5, 2.5, 3.5, 20.0));

        Grid g = site();
        g.set(4, 2, 3, SimplePalette.STONE);
        Ray shortRay = new Ray();
        assertFalse(shortRay.cast(g, 1.5, 2.5, 3.5, 8.5, 2.5, 3.5, 2.0));

        assertHit(shortRay, g, 1.5, 2.5, 3.5, 8.5, 2.5, 3.5, 2.6,
                  4, 2, 3, 4, 4.0, 2.5, 3.5, 2.5);
    }
}
