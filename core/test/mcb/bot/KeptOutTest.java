package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.game.Vec3;
import mcb.schem.Schem;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** KEPT_OUT (Moves.routePlan): a bot that may break out is asked for the way to many column spots in one plan. */
class KeptOutTest {
    /** The last rounds of the clean-up: other prices, four times the budget. */
    static boolean cleaning;
    static final int SX = 70, SY = 14, SZ = 30;

    @BeforeAll static void tables() {
        SimplePalette.install();
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);
    }

    static final class Still extends OwnToolsTest.Inv {
        Grid g;
        @Override public double x() { return 5.5; }
        @Override public double y() { return 9; }
        @Override public double z() { return 15.5; }
        @Override public Vec3 eye() { return new Vec3(5.5, 10.62, 15.5); }
        @Override public int blockAt(int x, int y, int z) { return g.get(x, y, z); }
    }

    /** Two platforms with 10 blocks of nothing between them; the bot stands on the first and has no loose blocks to bridge with. */
    static Builder site(boolean kept) {
        Grid g = new Grid(0, 1, 0, SX, SY, SZ, new char[SX * SY * SZ], 4, 4, 4, 4, SimplePalette.STONE);
        java.util.Arrays.fill(g.cur, (char) 0);
        for (int z = 0; z < SZ; z++) for (int x = 0; x < SX; x++) if (x < 30 || x >= 40) g.set(x, 8, z, SimplePalette.STONE);
        Still c = new Still();
        c.g = g;
        Builder b = new Builder(c, g, new Site(new Target(new Schem(SX, SY, SZ, new char[SX * SY * SZ])), 0, 1, 0, Map.of()), new HomeStandTest.NoOracle());
        b.haveScaffold = b.haveTower = false;
        b.keptOut = kept;
        b.forceMine = true;
        b.cleaning = cleaning;
        return b;
    }

    /** The answers to 80 spots, 40 on each platform; [80] the cells looked at for them. */
    static long[] ask(boolean kept) { return ask(kept, 20000); }
    static long[] ask(boolean kept, int budget) {
        Builder b = site(kept);
        long[] r = new long[81];
        long before = b.nav.totalExpanded;
        for (int k = 0; k < 80; k++) r[k] = b.routePlan((k < 40 ? 45 : 12) + k % 8, 9, 5 + k % 40 / 8 * 4, budget) ? b.nav.goalCost : -1;
        r[80] = b.nav.totalExpanded - before;
        return r;
    }

    @Test void soInTheCleanUp() {
        cleaning = true;
        try { theAnswersStayAndTheWorkGoes(); aNoForLackOfBudgetIsForeseen(); } finally { cleaning = false; }
    }

    @Test void theAnswersStayAndTheWorkGoes() {
        long[] old = ask(false), now = ask(true);
        System.out.println("KeptOutTest: cells looked at " + old[80] + " -> " + now[80]);
        assertTrue(old[0] < 0 && old[79] > 0, "one platform is out of reach, the other is not");
        assertArrayEquals(java.util.Arrays.copyOf(old, 80), java.util.Arrays.copyOf(now, 80));
        assertTrue(now[80] * 5 < old[80], old[80] + " -> " + now[80]);
    }

    /** The next plan goes on with the searches of the last one, unless the world has changed. */
    @Test void theNextPlanGoesOnWithThem() {
        Builder b = site(true);
        long first = spent(b, 45), next = spent(b, 53);
        assertTrue(first > 1000 && next * 5 < first, first + " then " + next);
        b.g.set(12, 9, 15, SimplePalette.STONE);
        assertTrue(spent(b, 61) > 1000, "a new world is searched anew");
    }
    static long spent(Builder b, int x) {
        b.plans++;
        long before = b.nav.totalExpanded;
        for (int k = 0; k < 8; k++) assertTrue(!b.routePlan(x + k, 9, 15, 20000));
        return b.nav.totalExpanded - before;
    }

    /** Spots a search from zero gives up on although the kept one, by now, has reached them: no four searches for each of those. */
    @Test void aNoForLackOfBudgetIsForeseen() {
        for (int budget : new int[] {200, 300, 400, 500}) {
            long[] old = detour(false, budget), now = detour(true, budget);
            int other = 0, no = 0;
            for (int k = 0; k < 60; k++) { if (old[k] < 0) no++; if (old[k] < 0 != now[k] < 0) other++; }
            System.out.println("KeptOutTest: budget " + budget + ": " + no + " times no, " + other + " answers changed, cells looked at " + old[60] + " -> " + now[60]);
            assertTrue(other <= 3 && now[60] < old[60], other + " others");
        }
    }
    /** The answers to 60 spots beyond a slit five wide that is open to the void but for the row z = 0; [60] the cells looked at. */
    static long[] detour(boolean kept, int budget) {
        Builder b = site(kept);
        for (int z = 1; z < SZ; z++) for (int x = 15; x < 20; x++) b.g.set(x, 8, z, 0);
        long[] r = new long[61];
        long before = b.nav.totalExpanded;
        for (int k = 0; k < 60; k++) r[k] = b.routePlan(20 + k % 10, 9, 27 - k / 10 * 5, budget) ? b.nav.goalCost : -1;
        r[60] = b.nav.totalExpanded - before;
        return r;
    }
}
