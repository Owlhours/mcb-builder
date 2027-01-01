package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** MCB_KEEPEXIT: is a temporary piece the bot's only way out from where it stands? */
class KeepExitTest {
    private static final int STONE = SimplePalette.STONE, S = SimplePalette.SCAFFOLDING;
    private Builder b;

    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }
    @BeforeEach void world() {
        char[] now = {0};
        b = LeftOutBuilderTest.builder(LeftOut.of(LeftOutTest.wall(new int[] {STONE}), now, i -> false, LeftOutTest.SURVIVAL), now, new long[1]);
        java.util.Arrays.fill(b.g.cur, (char) 0);
        for (int x = -4; x <= 11; x++) for (int z = -6; z <= 6; z++) put(x, -1, z, STONE);
    }
    private void put(int x, int y, int z, int s) { b.g.cur[b.g.idx(x, y, z)] = (char) s; }
    private boolean goes(int x, int y, int z) { return b.exitGoes(b.g.idx(x, y, z)); }

    @Test void onOpenGroundNothingIsTheOnlyWay() {
        int x = b.cx(), y = b.cy(), z = b.cz();
        put(x + 1, y, z, STONE);
        assertFalse(goes(x + 1, y, z));
        assertEquals(STONE, b.g.cur[b.g.idx(x + 1, y, z)], "put back after the question");
    }

    /** In a pit two deep with a step in it: the step is the way out, a block of the rim is not. */
    @Test void theStepInThePitIs() {
        int x = b.cx(), y = b.cy(), z = b.cz();
        b.site.stock.get(0).ax = x + 8;
        b.noScaffoldNav = true;   // (or it goes up on a column of its own)
        for (int a = x - 1; a <= x + 2; a++) for (int c = z - 1; c <= z + 1; c++) for (int h = y; h <= y + 1; h++) if (a < x || a > x + 1 || c != z) put(a, h, c, STONE);
        assertFalse(b.wayOut(x, y, z));
        assertFalse(goes(x - 1, y + 1, z), "shut in with it as well");
        put(x + 1, y, z, STONE);
        assertTrue(b.wayOut(x, y, z));
        assertTrue(goes(x + 1, y, z));
        assertEquals(STONE, b.g.cur[b.g.idx(x + 1, y, z)]);
        assertFalse(goes(x - 1, y + 1, z), "a block of the rim");
    }
}
