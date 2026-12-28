package mcb.bot;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.Target;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A stream that runs into the box, or grass outside it that turned to dirt, is not the bot's temporary block; a block or a source that turned up is. */
class StreamStrayTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }

    /** What the clean-up's list holds after one block turned up at (x, 0, 0): the box is x 3 and 4, 3 to be stone and 4 empty. */
    static int listed(int x, int state) {
        Target t = LeftOutTest.wall(new int[] {STONE, 0});
        char[] now = {0, 0};
        Builder b = LeftOutBuilderTest.builder(LeftOut.of(t, now, it -> false, LeftOutTest.SURVIVAL), now, new long[1]);
        b.onBlockChange(x, 0, 0, state);
        b.reconcile();
        return b.scaffold.size();
    }

    @Test void runningWaterIsNoStray() {
        assertEquals(0, listed(4, WATER_FLOW), "in a cell the plan leaves empty");
        assertEquals(0, listed(3, WATER_FLOW), "in a cell still to be built");
        assertEquals(0, listed(2, WATER_FLOW), "beside the box");
    }

    @Test void theRestIsAsBefore() {
        assertEquals(1, listed(4, MOSS), "a block in an empty cell");
        assertEquals(1, listed(3, MOSS), "another block than the plan's");
        assertEquals(1, listed(4, WATER), "a source");
    }

    /** What the list holds after the ground at (x, 0, 0) went from one state to another. */
    static int listedAfter(int x, int before, int now) {
        Target t = LeftOutTest.wall(new int[] {STONE, 0});
        char[] none = {0, 0};
        Builder b = LeftOutBuilderTest.builder(LeftOut.of(t, none, it -> false, LeftOutTest.SURVIVAL), none, new long[1]);
        b.g.cur[b.g.idx(x, 0, 0)] = (char) before;
        b.onBlockChange(x, 0, 0, now);
        b.reconcile();
        return b.scaffold.size();
    }

    @Test void groundThatTurnedOutsideTheBoxIsNoStray() {
        assertEquals(0, listedAfter(2, GRASS, DIRT), "grass that water ran over");
        assertEquals(0, listedAfter(2, DIRT, GRASS), "dirt that grass spread onto");
        assertEquals(1, listedAfter(2, 0, DIRT), "dirt that was put there");
        assertEquals(1, listedAfter(4, GRASS, DIRT), "in the box, as before");
    }
}
