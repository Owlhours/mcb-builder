package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** MCB_LAVAWAY: no way down through lava, and none onto a hanging piece of scaffolding from lower than its bottom. */
class NavLavaWayTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    private static Grid world(int sx, int sy, int sz) {
        Grid g = new Grid(0, 0, 0, sx, sy, sz, new char[sx * sy * sz], 1, 1, 1, 1, SimplePalette.AIR);
        g.noWade = true;   // (a build that pours: it stands in no lava)
        return g;
    }

    /** 46968c5a: a plateau (feet 4) with a one-wide shaft down to the ground (feet 1) in it, `inShaft` half way down; does the bot get down?
     *  Everything else is walled in, so the shaft is the only way. */
    private static boolean down(int inShaft) {
        int sx = 7, sy = 8, sz = 5;
        Grid g = world(sx, sy, sz);
        for (int x = 0; x < sx; x++) for (int z = 0; z < sz; z++) for (int y = 0; y <= 7; y++)
            g.set(x, y, z, y == 0 || y <= 3 && !(z == 2 && x >= 3 && x <= 5 && y <= 2) || x == 0 || x == sx - 1 || z == 0 || z == sz - 1 ? SimplePalette.STONE : SimplePalette.AIR);
        g.set(3, 3, 2, inShaft);   // (the shaft: x 3, level 3; below it a room from x 3 to 5)
        return new Nav(g, new IntOpenHashSet()).search(2, 4, 2, 5, 1, 2, 200000, (x, y, z) -> false);
    }

    @Test void downAnEmptyShaft() { assertTrue(down(SimplePalette.AIR)); }

    @Test void notDownThroughLava() { assertEquals(!Nav.LAVA_WAY, down(SimplePalette.LAVA)); }

    /** d1fd403a: along a corridor two high (feet 2; no way over the top), over a piece of scaffolding that hangs over lava at x 4, coming from `floor`. */
    private static boolean over(int floor) {
        int sx = 9, sy = 6, sz = 3;
        Grid g = world(sx, sy, sz);
        for (int x = 0; x < sx; x++) for (int z = 0; z < sz; z++) for (int y = 0; y < sy; y++)
            g.set(x, y, z, y <= 1 || y >= 4 || z != 1 || x == 0 || x == sx - 1 ? SimplePalette.STONE : SimplePalette.AIR);
        for (int x = 1; x <= 3; x++) g.set(x, 1, 1, floor);
        g.set(4, 1, 1, SimplePalette.LAVA);
        g.set(4, 2, 1, SimplePalette.SCAFFOLDING_HANG);
        g.hangFloor = true;
        int feet = floor == SimplePalette.STONE ? 2 : 1;   // (on soul sand they are inside its cell)
        return new Nav(g, new IntOpenHashSet()).search(1, feet, 1, 7, 2, 1, 200000, (x, y, z) -> false);
    }

    @Test void overAHangingPieceFromAFullBlock() { assertTrue(over(SimplePalette.STONE)); }

    @Test void notOntoAHangingPieceFromSoulSand() { assertEquals(!Nav.LAVA_WAY, over(SimplePalette.SOUL_SAND)); }
}
