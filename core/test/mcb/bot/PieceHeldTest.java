package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** MCB_PIECEHOLD: which pieces of scaffolding the game leaves standing (ScaffoldingBlock.getDistance: six sideways at most, to a column on a full top). */
class PieceHeldTest {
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
    private boolean held(int x, int y, int z) { return b.pieceHeld(x, y, z, false, 0, 0, 0); }

    @Test void sixPiecesSidewaysAndNoMore() {
        for (int y = 0; y <= 3; y++) put(-3, y, 0, S);
        for (int x = -2; x <= 4; x++) put(x, 3, 0, S);
        assertTrue(held(-3, 3, 0));
        for (int x = -2; x <= 3; x++) assertTrue(held(x, 3, 0), "" + x);
        assertFalse(held(4, 3, 0), "the seventh");
        assertFalse(b.pieceHeld(2, 3, 0, true, -3, 0, 0), "the foot of the column gone");
        assertFalse(b.pieceHeld(2, 3, 0, true, 0, 3, 0), "a piece of the arm gone");
        assertTrue(b.pieceHeld(2, 3, 0, true, 4, 3, 0));
        put(1, 2, 0, STONE);
        assertTrue(b.pieceHeld(2, 3, 0, true, 0, 3, 0), "the arm has a second foot");
        assertTrue(held(4, 3, 0));
    }

    /** Down through a hanging column costs nothing: what is under it carries it, and a piece beside a lower one counts from there. */
    @Test void downThroughPiecesCostsNothing() {
        put(0, 0, 0, S); put(0, 1, 0, S);
        put(1, 1, 0, S); put(1, 2, 0, S); put(1, 3, 0, S);
        assertTrue(held(1, 3, 0));
        assertFalse(b.pieceHeld(1, 3, 0, true, 1, 2, 0));
        assertFalse(b.pieceHeld(1, 3, 0, true, 0, 0, 0));
        assertFalse(b.pieceHeld(1, 3, 0, true, 1, 1, 0));
    }
}
