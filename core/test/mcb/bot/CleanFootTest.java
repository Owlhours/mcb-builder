package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The clean-up walks to the ground below a hanging piece it can't reach from afar ({@link Scaffolds#footBelow}). */
class CleanFootTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    @Test void theGroundBesideTheColumn() {
        int sx = 9, sy = 20, sz = 9;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 2, SimplePalette.STONE);
        for (int x = 0; x < sx; x++) for (int z = 0; z < sz; z++) g.set(x, 1, z, SimplePalette.STONE);
        g.set(4, 15, 4, SimplePalette.STONE);   // (the hanging piece)
        int[] f = Scaffolds.footBelow(g, 4, 15, 4);
        assertArrayEquals(new int[] {2, 1}, new int[] {f[1], (f[0] - 4) * (f[0] - 4) + (f[2] - 4) * (f[2] - 4)});
    }

    @Test void noneWhereNothingLiesBelow() {
        int sx = 9, sy = 20, sz = 9;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 2, SimplePalette.STONE);
        g.outside = (x, y, z) -> 0;
        for (int x = g.x0; x < g.x0 + g.nx; x++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int y = g.y0; y < 15; y++) g.set(x, y, z, 0);
        assertNull(Scaffolds.footBelow(g, 4, 15, 4));
    }
}
