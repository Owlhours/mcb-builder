package mcb.bot;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.StateInfo;
import mcb.build.Target;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Where the cover tour may stop to work: as for a chosen stand, not on magma nor on leaves about to decay. (MCB_HOTFLOOR and MCB_DECAYSTAND are on
 *  in the client mod only and read once in a process, so the test fills the table they make: moss stands for magma.) */
class CoverSpotTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }

    @Test void noStopOnMagma() throws Exception {
        Target t = LeftOutTest.wall(new int[] {STONE, STONE, STONE});
        char[] now = {(char) STONE, (char) MOSS, (char) STONE};
        Builder b = LeftOutBuilderTest.builder(LeftOut.of(t, now, it -> false, LeftOutTest.SURVIVAL), now, new long[1]);
        var table = BuildState.class.getDeclaredField("shaky");
        table.setAccessible(true);
        Object was = table.get(null);
        boolean[] hot = new boolean[StateInfo.N];
        hot[MOSS] = true;
        try {
            table.set(null, new boolean[StateInfo.N]);
            assertTrue(b.coverSpot(4, 1, 0), "with the switches off it is a floor as any other");
            table.set(null, hot);
            assertTrue(b.coverSpot(3, 1, 0), "stone");
            assertFalse(b.coverSpot(4, 1, 0), "magma");
        } finally { table.set(null, was); }
        assertFalse(b.coverSpot(3, 0, 0), "inside a block");
        b.scaffold.add(b.g.idx(5, 0, 0));
        assertFalse(b.coverSpot(5, 1, 0), "on a piece of the bot's own");
    }
}
