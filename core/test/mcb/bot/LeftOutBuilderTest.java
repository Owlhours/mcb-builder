package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.Target;
import mcb.game.Client;
import mcb.game.Hit;
import mcb.game.Oracle;
import mcb.game.Stack;
import mcb.game.Vec3;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The builder itself, set up as mcbc.Job sets it up, on what is left of a target with nothing but left-out
 *  cells: it never asks for the item, gives no cell up, and its strict sections pass, so no repair round starts. */
class LeftOutBuilderTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }

    /** A player standing at (0, 0, 0) on flat ground with temporary blocks and scaffolding, who never gets anywhere. */
    static Client standing(long[] ticks) {
        return (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] {Client.class}, (p, m, a) -> {
            switch (m.getName()) {
                case "tick": ticks[0]++; return null;
                case "x": case "z": return 0.5;
                case "reach": return 4.5;
                case "onGround": case "loaded": return true;
                case "health": return 20f;
                case "velocity": return new Vec3(0, 0, 0);
                case "eye": return new Vec3(0.5, 1.62, 0.5);
                case "blockAt": return (int) a[1] < 0 ? SimplePalette.GRASS : 0;
                case "changes": return new int[0];
                case "takeLoadedChunks": return new long[0];
                case "inventorySlot": return (int) a[0] == 0 ? new Stack(SimplePalette.I_MOSS, 64) : (int) a[0] == 1 ? new Stack(SimplePalette.I_SCAFFOLDING, 64) : new Stack(SimplePalette.I_AIR, 0);
                case "menuSlot": return new Stack(SimplePalette.I_AIR, 0);
                case "menuName": return "";
                default:
                    if (m.isDefault()) return java.lang.reflect.InvocationHandler.invokeDefault(p, m, a);
                    Class<?> r = m.getReturnType();
                    return r == boolean.class ? (Object) false : r == int.class ? (Object) 0 : r == double.class ? (Object) 0.0 : r == float.class ? (Object) 0f : null;
            }
        });
    }

    /** Every click gives the item's block. */
    static final class AnyClick extends Oracle {
        public Hit pick(Client c, float yaw, float pitch) { return null; }
        public int predict(int item, Hit hit, float yaw, float pitch, boolean sneak) { return 0; }
        public boolean survivesWithout(int x, int y, int z, int gx, int gy, int gz) { return true; }
        public boolean floats(int s) { return true; }
        public char[] table(int item) {
            char[] t = new char[TABLE_SIZE];
            for (int s = 1; s < mcb.build.StateInfo.N; s++) if (mcb.build.StateInfo.item[s] == item) { java.util.Arrays.fill(t, (char) s); break; }
            return t;
        }
    }

    /** The builder as mcbc.Job makes it, for a box at (3, 0, 0) that holds {@code now}. */
    static Builder builder(LeftOut out, char[] now, long[] ticks) {
        Target left = out.target;
        Site site = new Site(left, 3, 0, 0, Map.of(SimplePalette.I_MOSS, 64));
        Site.Stock here = new Site.Stock(SimplePalette.I_AIR, 0, 0, 0, 0, 0);   // (inventory only: Job.addPlaceholders)
        here.px = here.pz = 0.5;
        site.stock.add(here);
        Grid g = new Grid(3, 0, 0, left.sx, left.sy, left.sz, out.gridIds(), -4, -6, 16, 13, 8, SimplePalette.GRASS, true);
        for (int y = 0; y < left.sy; y++) for (int z = 0; z < left.sz; z++) for (int x = 0; x < left.sx; x++) g.cur[g.idx(3 + x, y, z)] = now[left.index(x, y, z)];
        return new Builder(standing(ticks), g, site, new AnyClick(), Rules.client(48));
    }

    /** The box clearing leaves a player's own block in a left-out cell alone when a wanted lantern stands on it, and only then. */
    @Test void doesNotClearWhatHoldsAWantedBlockUp() {
        int S = SimplePalette.STONE, L = SimplePalette.LANTERN, B = SimplePalette.BEDROCK;
        Target t = LeftOutTest.wall(new int[] {B, B}, new int[] {L, L});
        char[] now = {(char) S, (char) S, (char) L, 0};
        Builder b = builder(LeftOut.of(t, now, it -> false, LeftOutTest.SURVIVAL), now, new long[1]);
        assertFalse(b.clearWanted(b.g.idx(3, 0, 0)), "the stone under the lantern");
        assertFalse(b.clearWanted(b.g.idx(3, 1, 0)), "the lantern");
        assertTrue(b.clearWanted(b.g.idx(4, 0, 0)), "the stone that holds nothing");
    }

    /** (MCB_TOOLWORK) Dirt where farmland goes stays: the needs list counts on it, only the hoe's use is missing. */
    @Test void doesNotClearSoilTheToolIsUsedOn() {
        int soil = SimplePalette.PLANKS;   // (stands for farmland, which the palette lacks)
        Target t = LeftOutTest.wall(new int[] {soil, soil}, new int[] {SimplePalette.AIR, SimplePalette.AIR});
        char[] now = {(char) SimplePalette.DIRT, (char) SimplePalette.STONE, 0, 0};
        mcb.build.StateInfo.workTool[soil] = 4;
        try {
            Builder b = builder(LeftOut.of(t, now, it -> false, LeftOutTest.SURVIVAL), now, new long[1]);
            assertFalse(b.clearWanted(b.g.idx(3, 0, 0)), "dirt");
            assertTrue(b.clearWanted(b.g.idx(4, 0, 0)), "stone");
        } finally { mcb.build.StateInfo.workTool[soil] = 0; }
    }

    @Test void neverAsksForNorRetriesLeftOutCells() {
        Target t = LeftOutTest.wall(new int[] {SimplePalette.BEDROCK, SimplePalette.GLASS}, new int[] {SimplePalette.LANTERN, SimplePalette.AIR});
        long[] ticks = new long[1];
        Builder b = builder(LeftOut.of(t, new char[4], it -> false, LeftOutTest.SURVIVAL), new char[4], ticks);
        List<Integer> asked = new ArrayList<>();
        b.shortage = item -> { asked.add(item); return false; };
        b.maxTicks = 100_000;
        b.strictSections = true;
        b.run();
        assertEquals(List.of(), asked);
        assertEquals("done", b.status);
        assertEquals(Map.of(), Map.copyOf(b.skipReasons));
        assertTrue(b.failingSections(new long[1]).isEmpty());
        assertTrue(ticks[0] < 2000, ticks[0] + " ticks for nothing to build");
    }

    /** In a gathered build one bad cell fails the build: the repair takes up a cell given up beside a machine block as any other.
     *  Under the 3 % rule such a section is left alone. */
    @Test void repairTakesUpACellGivenUpInAMachineSection() {
        int P = SimplePalette.PLANKS;   // (stands for an observer, which the palette lacks)
        mcb.build.StateInfo.machine[P] = true;
        try {
            for (boolean strict : new boolean[] {true, false}) {
                Target t = LeftOutTest.wall(new int[] {P, SimplePalette.STONE});
                char[] now = {(char) P, 0};
                Builder b = builder(LeftOut.of(t, now, it -> true, LeftOutTest.SURVIVAL), now, new long[1]);
                List<Integer> asked = new ArrayList<>();
                boolean[] before = new boolean[1];
                b.shortage = item -> { if (b.inRepair) asked.add(item); else before[0] = true; return false; };
                b.maxTicks = 100_000;
                b.strictSections = strict;
                b.run();
                assertTrue(before[0] && b.skipReasons.containsKey("out of stock"), "given up before the repair: " + b.skipReasons);
                assertEquals(strict, asked.contains(SimplePalette.I_STONE), "strict " + strict + ": asked for in the repair: " + asked);
            }
        } finally { mcb.build.StateInfo.machine[P] = false; }
    }

    /** (MCB_GRASSDIRT) The repair counts dirt in a grass cell under a covering block as right, as the judge does, and leaves it
     *  standing. In a java of its own: the switch is read once. */
    @Test void repairLeavesDirtUnderACoverAlone() throws Exception {
        List<String> cp = new ArrayList<>();
        for (Class<?> c : List.of(Builder.class, LeftOutBuilderTest.class, Test.class, it.unimi.dsi.fastutil.ints.IntArrayList.class))
            cp.add(java.nio.file.Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
        ProcessBuilder own = new ProcessBuilder(java.nio.file.Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx200m", "-cp",
            String.join(java.io.File.pathSeparator, cp), CoveredDirt.class.getName()).redirectErrorStream(true);
        own.environment().put("MCB_GRASSDIRT", "1");
        Process p = own.start();
        String said = new String(p.getInputStream().readAllBytes());
        assertEquals(0, p.waitFor(), said);
    }

    static final class CoveredDirt {
        public static void main(String[] a) {
            LeftOutTest.tables();
            int G = SimplePalette.GRASS, P = SimplePalette.PLANKS;
            mcb.build.StateInfo.killsGrass = new boolean[mcb.build.StateInfo.N];
            mcb.build.StateInfo.killsGrass[P] = true;
            // dirt under planks, dirt under nothing
            Target t = LeftOutTest.wall(new int[] {G, G}, new int[] {P, SimplePalette.AIR});
            char[] now = {(char) SimplePalette.DIRT, (char) SimplePalette.DIRT, (char) P, 0};
            Builder b = builder(LeftOut.of(t, now, it -> true, LeftOutTest.SURVIVAL), now, new long[1]);
            int covered = b.g.idx(3, 0, 0), open = b.g.idx(4, 0, 0);
            assertFalse(b.needs(covered));
            assertEquals(0, b.badKind(covered), "dirt under planks");
            assertEquals(2, b.badKind(open), "dirt under the sky");
            b.strictSections = true;
            long[] bad = new long[1];
            b.failingSections(bad);
            assertEquals(1, bad[0]);
            assertTrue(b.tryCell(covered));
            assertEquals(SimplePalette.DIRT, b.g.cur[covered]);
        }
    }
}
