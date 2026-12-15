package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Grid index/coordinate round-trips and build-box containment on negative coordinates. */
class GridCoordRoundtripTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    private static Grid grid() {
        int ox = -5, oy = -2, oz = -4;
        int sx = 4, sy = 3, sz = 3;
        char[] target = new char[sx * sy * sz];
        for (int i = 0; i < target.length; i++) target[i] = (char) (i + 1);
        return new Grid(ox, oy, oz, sx, sy, sz, target, 2, 3, 1, 2, SimplePalette.STONE);
    }

    @Test void idxAndCoordinatesRoundTripEveryCell() {
        Grid g = grid();
        int volume = g.nx * g.ny * g.nz;
        boolean[] seen = new boolean[volume];

        for (int y = g.y0; y < g.y0 + g.ny; y++) {
            for (int z = g.z0; z < g.z0 + g.nz; z++) {
                for (int x = g.x0; x < g.x0 + g.nx; x++) {
                    int i = g.idx(x, y, z);
                    assertTrue(i >= 0 && i < volume);
                    assertFalse(seen[i]);
                    seen[i] = true;
                    assertEquals(x, g.xOf(i));
                    assertEquals(y, g.yOf(i));
                    assertEquals(z, g.zOf(i));
                }
            }
        }

        for (boolean b : seen) assertTrue(b);
    }

    @Test void idxUsesRowMajorStridesAtNegativeOriginsAndFarCorner() {
        Grid g = grid();
        int maxX = g.x0 + g.nx - 1;
        int maxY = g.y0 + g.ny - 1;
        int maxZ = g.z0 + g.nz - 1;

        assertEquals(0, g.idx(g.x0, g.y0, g.z0));
        assertEquals(g.nx * g.ny * g.nz - 1, g.idx(maxX, maxY, maxZ));
        assertEquals(1, g.idx(g.x0 + 1, g.y0, g.z0) - g.idx(g.x0, g.y0, g.z0));
        assertEquals(g.nx, g.idx(g.x0, g.y0, g.z0 + 1) - g.idx(g.x0, g.y0, g.z0));
        assertEquals(g.nx * g.nz, g.idx(g.x0, g.y0 + 1, g.z0) - g.idx(g.x0, g.y0, g.z0));

        int corner = g.idx(maxX, maxY, maxZ);
        assertEquals(maxX, g.xOf(corner));
        assertEquals(maxY, g.yOf(corner));
        assertEquals(maxZ, g.zOf(corner));
    }

    @Test void inCoversWholeGridAndRejectsNeighbours() {
        Grid g = grid();
        int maxX = g.x0 + g.nx - 1;
        int maxY = g.y0 + g.ny - 1;
        int maxZ = g.z0 + g.nz - 1;

        assertTrue(g.in(g.x0, g.y0, g.z0));
        assertTrue(g.in(maxX, maxY, maxZ));

        assertFalse(g.in(g.x0 - 1, g.y0, g.z0));
        assertFalse(g.in(maxX + 1, maxY, maxZ));
        assertFalse(g.in(g.x0, g.y0 - 1, g.z0));
        assertFalse(g.in(maxX, maxY + 1, maxZ));
        assertFalse(g.in(g.x0, g.y0, g.z0 - 1));
        assertFalse(g.in(maxX, maxY, maxZ + 1));
    }

    @Test void inBoxSelectsOnlyBuildBoxNotMargins() {
        Grid g = grid();
        int bx0 = g.ox, by0 = g.oy, bz0 = g.oz;
        int bx1 = g.ox + g.sx - 1;
        int by1 = g.oy + g.sy - 1;
        int bz1 = g.oz + g.sz - 1;

        assertTrue(g.inBox(bx0, by0, bz0));
        assertTrue(g.inBox(bx1, by1, bz1));

        assertTrue(g.in(bx0 - 1, by0, bz0));
        assertFalse(g.inBox(bx0 - 1, by0, bz0));
        assertTrue(g.in(bx1 + 1, by0, bz0));
        assertFalse(g.inBox(bx1 + 1, by0, bz0));

        assertTrue(g.in(bx0, by0 - 1, bz0));
        assertFalse(g.inBox(bx0, by0 - 1, bz0));
        assertTrue(g.in(bx0, by1 + 1, bz0));
        assertFalse(g.inBox(bx0, by1 + 1, bz0));

        assertTrue(g.in(bx0, by0, bz0 - 1));
        assertFalse(g.inBox(bx0, by0, bz0 - 1));
        assertTrue(g.in(bx0, by0, bz1 + 1));
        assertFalse(g.inBox(bx0, by0, bz1 + 1));

        assertFalse(g.in(bx0 - 3, by0, bz0));
        assertFalse(g.inBox(bx0 - 3, by0, bz0));
    }

    @Test void everyGridCellAgreesWithInAndInBox() {
        Grid g = grid();
        int boxCount = 0;

        for (int y = g.y0; y < g.y0 + g.ny; y++) {
            for (int z = g.z0; z < g.z0 + g.nz; z++) {
                for (int x = g.x0; x < g.x0 + g.nx; x++) {
                    assertTrue(g.in(x, y, z));
                    boolean expected = x >= g.ox && x < g.ox + g.sx
                        && y >= g.oy && y < g.oy + g.sy
                        && z >= g.oz && z < g.oz + g.sz;
                    assertEquals(expected, g.inBox(x, y, z));
                    if (expected) boxCount++;
                }
            }
        }

        assertEquals(g.sx * g.sy * g.sz, boxCount);
    }
}
