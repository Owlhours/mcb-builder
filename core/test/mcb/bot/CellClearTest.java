package mcb.bot;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.Target;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * MCB_CELLCLEAR: a block in the way of a cell is broken while building only if the clear before the build might have broken it.
 * What that clear spares (the player's supply chests, blocks the preview says it leaves) is spared here too.
 */
class CellClearTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }

    /** One cell at (3, 0, 0), to be stone; dirt stands there. */
    static Builder builder() {
        Target t = LeftOutTest.wall(new int[] {STONE});
        char[] now = {(char) DIRT};
        return LeftOutBuilderTest.builder(LeftOut.of(t, now, it -> false, LeftOutTest.SURVIVAL), now, new long[1]);
    }

    @Test void whatTheClearSparesIsSpared() {
        Builder b = builder();
        int i = b.g.idx(3, 0, 0);
        b.clearBox(k -> k != i);
        assertFalse(b.cellClearable(i, DIRT), "a supply chest, say, or a block too hard for the preview");
    }

    @Test void whatTheClearMayBreakIsCleared() {
        Builder b = builder();
        int i = b.g.idx(3, 0, 0);
        assertTrue(b.cellClearable(i, DIRT), "no clear before the build: as before");
        b.clearAllowed = k -> true;
        assertTrue(b.cellClearable(i, DIRT));
    }
}
