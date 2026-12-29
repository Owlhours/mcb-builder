package mcb.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import mcb.schem.Schem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** {@link GrassSpread} answers as {@link GrassSpreadPlain} does, and a large box does not hold the game up. */
class GrassSpreadSameTest {
    static final char GRASS = (char) SimplePalette.GRASS, DIRT = (char) SimplePalette.DIRT, PLANKS = (char) SimplePalette.PLANKS;
    boolean[] kills, full;

    @BeforeAll static void tables() { SimplePalette.install(); }

    @BeforeEach void cubes() {
        kills = StateInfo.killsGrass;
        full = StateInfo.fullCube.clone();
        StateInfo.killsGrass = new boolean[StateInfo.air.length];
        StateInfo.killsGrass[PLANKS] = true;
        StateInfo.fullCube[PLANKS] = StateInfo.fullCube[DIRT] = StateInfo.fullCube[GRASS] = true;
    }

    @AfterEach void restore() { StateInfo.killsGrass = kills; StateInfo.fullCube = full; }

    static char some(Random r, double grass, double dirt, double planks) {
        double d = r.nextDouble();
        return d < grass ? GRASS : d < grass + dirt ? DIRT : d < grass + dirt + planks ? PLANKS : 0;
    }

    @Test void theSamePlanOnRandomBoxes() {
        int wanting = 0, placed = 0, most = 0;
        for (int n = 0; n < 2000; n++) {
            Random r = new Random(n);
            int sx = 1 + r.nextInt(n % 5 == 0 ? 24 : 8), sy = 1 + r.nextInt(7), sz = 1 + r.nextInt(n % 5 == 0 ? 24 : 8);
            double grass = r.nextDouble() * r.nextDouble(), dirt = r.nextDouble() * 0.3, planks = r.nextDouble() * r.nextDouble() * 0.4;
            char[] ids = new char[sx * sy * sz], now = new char[ids.length];
            double already = r.nextInt(3) * 0.03;
            int cells = 0;
            for (int i = 0; i < ids.length; i++) {
                ids[i] = some(r, grass, dirt, planks);
                now[i] = r.nextInt(4) == 0 ? some(r, already, 0.4, 0.2) : 0;
                if (ids[i] == GRASS) cells++;
            }
            // the land round it: nothing, a lawn at some height, or single blocks strewn about
            int kind = r.nextInt(3), top = r.nextInt(5) - 3;
            char[] strewn = new char[4096];
            for (int i = 0; i < strewn.length; i++) strewn[i] = some(r, 0.02, 0.05, 0.05);
            BlockView world = (x, y, z) -> kind == 0 || y > 40 || y < -40 ? 0 : kind == 1 ? y == top ? GRASS : y < top ? DIRT : 0
                : strewn[(x * 31 + y * 1009 + z * 173) & 4095];
            int real = r.nextInt(3) == 0 ? 0 : r.nextInt(cells + 2);
            Target t = new Target(new Schem(sx, sy, sz, ids));
            GrassSpreadPlain.Plan a = GrassSpreadPlain.plan(t, now.clone(), world, real);
            GrassSpread.Plan b = GrassSpread.plan(t, now, world, real);
            String at = "box " + n + ", " + real + " real of " + cells;
            assertEquals(a.dirt(), b.dirt(), at);
            assertEquals(a.unreached(), b.unreached(), at);
            assertEquals(a.wanting(), b.wanting(), at);
            assertEquals(GrassSpreadPlain.reach(t, now, world), GrassSpread.reach(t, now, world), at);
            assertEquals(GrassSpreadPlain.reachBuilt(t, now, world), GrassSpread.reachBuilt(t, now, world), at);
            if (a.wanting() > 0) wanting++;
            if (real > 0 && real < cells && a.wanting() > 0) placed++;
            most = Math.max(most, a.wanting());
        }
        assertTrue(wanting > 300 && placed > 100 && most > 5, "too tame: " + wanting + " want grass, " + placed + " with some to be had, at most " + most);
    }

    /** Forty by forty gardens of three by three on a roof no grass gets up to, 200 grass blocks to be had. */
    @Test void aLargeBoxDoesNotHoldTheGameUp() {
        int s = 160;
        char[] ids = new char[s * 20 * s];
        for (int z = 0; z < s; z++) for (int x = 0; x < s; x++) if (x % 4 < 3 && z % 4 < 3) ids[(19 * s + z) * s + x] = GRASS;
        Target t = new Target(new Schem(s, 20, s, ids));
        BlockView lawn = (x, y, z) -> y == -1 ? GRASS : y < -1 ? DIRT : 0;
        GrassSpread.plan(t, new char[ids.length], lawn, 1);
        long from = worked();
        GrassSpread.Plan p = GrassSpread.plan(t, new char[ids.length], lawn, 200);
        long ms = (worked() - from) / 1_000_000;
        System.out.println("grass plan, " + s + " x 20 x " + s + ": " + ms + " ms");
        assertEquals((1600 - 200) * 9, p.unreached().cardinality());
        assertTrue(ms < 5000, ms + " ms");   // (1 s on a machine at load 130; the plan before this one takes 53 s there)
    }

    /** One lawn over the whole box that no grass gets to: every try walks all of it. */
    @Test void oneLargeLawnDoesNotEither() {
        int s = 160;
        char[] ids = new char[s * 20 * s];
        java.util.Arrays.fill(ids, 19 * s * s, 20 * s * s, GRASS);
        Target t = new Target(new Schem(s, 20, s, ids));
        long from = worked();
        GrassSpread.Plan p = GrassSpread.plan(t, new char[ids.length], NOTHING, 0);
        long ms = (worked() - from) / 1_000_000;
        System.out.println("grass plan, one lawn: " + ms + " ms");
        assertEquals(1, p.wanting());
        assertTrue(ms < 5000, ms + " ms");
    }

    /** This thread's own computing time: a busy machine makes the clock on the wall run on, and says nothing about the plan. */
    static long worked() { return java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime(); }

    static final BlockView NOTHING = (x, y, z) -> 0;
}
