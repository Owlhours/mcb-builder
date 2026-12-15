package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Tests the outside-world cache used by {@link Grid#get(int, int, int)}. */
class GridOutsideCacheTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    static final class CountingOutside implements Grid.Outside {
        int calls;
        int value;
        int lastX, lastY, lastZ;

        @Override public int get(int x, int y, int z) {
            calls++;
            lastX = x;
            lastY = y;
            lastZ = z;
            return value;
        }
    }

    static Grid site() {
        int sx = 3, sy = 3, sz = 3;
        // Grid bounds are x/z -1..3 and y -1..3; target box is 0..2 on each axis.
        return new Grid(0, 0, 0, sx, sy, sz, new char[sx * sy * sz], 1, 1, 1, 1, SimplePalette.STONE);
    }

    @Test void outOfBoundsReadsComeFromOutside() {
        Grid g = site();
        CountingOutside out = new CountingOutside();
        out.value = SimplePalette.DIRT;
        g.outside = out;

        assertEquals(SimplePalette.DIRT, g.get(-2, 0, 0));
        assertEquals(1, out.calls);
        assertEquals(-2, out.lastX);
        assertEquals(0, out.lastY);
        assertEquals(0, out.lastZ);

        assertEquals(SimplePalette.DIRT, g.get(0, 4, 0));
        assertEquals(2, out.calls);
        assertEquals(0, out.lastX);
        assertEquals(4, out.lastY);
        assertEquals(0, out.lastZ);
    }

    @Test void readsOfOutsideCellsAreCachedWithinAnEpoch() {
        Grid g = site();
        CountingOutside out = new CountingOutside();
        out.value = SimplePalette.STONE;
        g.outside = out;

        int[][] cells = {
            {-2, 0, 0}, {4, 0, 0},
            {0, -2, 0}, {0, 4, 0},
            {0, 0, -2}, {0, 0, 4}
        };
        for (int[] c : cells) {
            assertEquals(SimplePalette.STONE, g.get(c[0], c[1], c[2]));
        }
        assertEquals(cells.length, out.calls);

        for (int[] c : cells) {
            assertEquals(SimplePalette.STONE, g.get(c[0], c[1], c[2]));
        }
        assertEquals(cells.length, out.calls);
    }

    @Test void epochAdvanceRefreshesCachedOutsideValue() {
        Grid g = site();
        CountingOutside out = new CountingOutside();
        out.value = SimplePalette.DIRT;
        g.outside = out;

        assertEquals(SimplePalette.DIRT, g.get(-2, 0, 0));
        assertEquals(1, out.calls);

        out.value = SimplePalette.STONE;
        assertEquals(SimplePalette.DIRT, g.get(-2, 0, 0));
        assertEquals(1, out.calls);

        g.outsideEpoch++;
        assertEquals(SimplePalette.STONE, g.get(-2, 0, 0));
        assertEquals(2, out.calls);

        out.value = SimplePalette.GLASS;
        assertEquals(SimplePalette.STONE, g.get(-2, 0, 0));
        assertEquals(2, out.calls);

        g.outsideEpoch++;
        assertEquals(SimplePalette.GLASS, g.get(-2, 0, 0));
        assertEquals(3, out.calls);
    }

    @Test void inBoundsCellsNeverConsultOutside() {
        Grid g = site();
        CountingOutside out = new CountingOutside();
        out.value = SimplePalette.DIRT;
        g.outside = out;

        assertEquals(SimplePalette.STONE, g.get(-1, -1, -1));
        assertEquals(SimplePalette.AIR, g.get(3, 3, 3));
        assertEquals(SimplePalette.AIR, g.get(0, 0, 0));
        assertEquals(0, out.calls);

        assertEquals(SimplePalette.DIRT, g.get(-2, 3, 3));
        assertEquals(1, out.calls);
        assertEquals(SimplePalette.DIRT, g.get(3, 4, 3));
        assertEquals(2, out.calls);
    }

    @Test void nullOutsideKeepsTheHeadlessFallback() {
        Grid g = site();
        g.outside = null;

        assertEquals(SimplePalette.STONE, g.get(-2, -2, 0));
        assertEquals(SimplePalette.AIR, g.get(-2, 0, 0));
        assertEquals(SimplePalette.AIR, g.get(0, 4, 0));
    }
}
