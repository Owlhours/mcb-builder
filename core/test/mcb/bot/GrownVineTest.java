package mcb.bot;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.Judge;
import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.StateInfo;
import mcb.build.Target;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** (MCB_VINEGROWN) Bot and judge say the same of a vine that grew in the box; one that grew out of it is left alone. (A ladder state stands for the vine.) */
class GrownVineTest {
    static final int VINE = LADDER_SOUTH;
    static String wasName;

    @BeforeAll static void tables() { LeftOutTest.tables(); wasName = StateInfo.blockName[VINE]; StateInfo.blockName[VINE] = "vine"; }
    @AfterAll static void restore() { StateInfo.blockName[VINE] = wasName; LeftOutTest.restore(); }

    /** The box is x 3..5 at z 0: a vine of the build at x 3, nothing at x 4 and 5. In the world: {@code now}. */
    static Target target() { return LeftOutTest.wall(new int[] {VINE, 0, 0}); }
    static Builder builder(char... now) { return LeftOutBuilderTest.builder(LeftOut.of(target(), now, it -> false, LeftOutTest.SURVIVAL), now, new long[1]); }

    @Test void joinedInTheBox() {
        char[] now = {VINE, VINE, VINE};
        Builder b = builder(now);
        assertEquals(0, Judge.judge(target(), now).leftover);
        assertEquals(0, b.badKind(b.g.idx(5, 0, 0)));
    }

    @Test void joinedOnlyRoundTheOutside() {
        char[] now = {VINE, 0, VINE};
        Builder b = builder(now);
        b.g.cur[b.g.idx(4, 0, 1)] = (char) VINE;    // (outside the box, at the corner of both)
        assertEquals(1, Judge.judge(target(), now).leftover);
        assertEquals(3, b.badKind(b.g.idx(5, 0, 0)), "left over for the bot too");
    }

    @Test void whatGrewOutOfTheBoxIsNoStray() {
        Builder b = builder((char) VINE, (char) 0, (char) 0);
        int out = b.g.idx(4, 0, 1), alone = b.g.idx(5, 0, 3);
        b.g.cur[out] = b.g.cur[alone] = (char) VINE;
        assertTrue(b.grownVine(out), "beside the build's vine");
        assertFalse(b.grownVine(alone), "from anywhere else");
    }
}
