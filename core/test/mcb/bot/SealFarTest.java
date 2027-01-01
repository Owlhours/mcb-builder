package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcb.schem.Schem;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.Target;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** MCB_SEALFAR: a search that ran out of steps is no way out when a longer one sees every place and finds none. */
class SealFarTest {
    @BeforeAll static void tables() { FinishTest.tables(); }
    @AfterEach void off() { Moves.SEALFAR = false; }

    /** A roof of n x n blocks ten up, a column of scaffolding through a hole in it as the only way down, the player next to the hole. */
    private static Builder roof(int n) {
        char[] tgt = new char[n * 12 * n];
        Grid g = new Grid(0, 1, 0, n, 12, n, tgt, 4, 4, 4, 4, SimplePalette.STONE);
        FinishTest.Still c = new FinishTest.Still();
        c.g = g;
        for (int k = 0; k < 4; k++) c.put(k, k < 2 ? SimplePalette.I_MOSS : SimplePalette.I_SCAFFOLDING, 64);
        Site site = new Site(new Target(new Schem(n, 12, n, tgt)), 0, 1, 0, Map.of());
        Site.Stock start = new Site.Stock(SimplePalette.I_AIR, 0, 0, 1, 0, 0);
        start.ay = 1; start.px = start.pz = 0.5;
        site.stock.add(start);
        Builder b = new Builder(c, g, site, new LeftOutBuilderTest.AnyClick(), Rules.client(48));
        for (int x = 0; x < n; x++) for (int z = 0; z < n; z++) if (x != 5 || z != 5) g.set(x, 10, z, SimplePalette.STONE);
        FinishTest.column(b, 5, 5, 9);
        c.x = 6.5; c.y = 11; c.z = 5.5;
        return b;
    }

    @Test void aLongerSearchSeesThatTheLastWayDownIsClosed() {
        for (int n : new int[] {20, 90}) for (boolean on : new boolean[] {false, true}) {
            Moves.SEALFAR = on;
            Builder b = roof(n);
            assertTrue(b.wayOut(6, 11, 5), "down the column");
            if (n == 90) assertFalse(b.sealsIn(5, 10, 5, SimplePalette.STONE), "during the main build");
            b.mainDone = true;
            assertEquals(n == 20 || on, b.sealsIn(5, 10, 5, SimplePalette.STONE), "roof of " + n + ", switch " + on + ", unknown " + b.exitUnknown + ", " + b.sealDbg);
        }
    }

    /** Out of its column the bot climbed on a loose block that is still there. */
    @Test void aBlockOnTopOfItsOwnLid() {
        for (boolean on : new boolean[] {false, true}) {
            Moves.SEALFAR = on;
            Builder b = roof(20);
            b.mainDone = true;
            FinishTest.put(b, 5, 10, 5, SimplePalette.MOSS);
            assertFalse(b.wayOut(6, 11, 5), "the lid is on");
            assertEquals(on, b.sealsIn(5, 11, 5, SimplePalette.STONE));
            assertFalse(b.sealsIn(8, 11, 5, SimplePalette.STONE), "somewhere else");
            assertEquals(SimplePalette.MOSS, b.g.get(5, 10, 5));
            assertEquals(0, b.g.get(5, 11, 5));
        }
    }
}
