package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.Map;
import mcb.build.ItemInfo;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.game.Client;
import mcb.game.Hit;
import mcb.game.Oracle;
import mcb.game.Stack;
import mcb.schem.Schem;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The way-out questions (Moves.wayOut, plainWayOut, exitLevel) when the first registered container and the floor of its
 * stand are gone, as after a creeper at the hut: a second chest stands, so "the chests" are still within a walk. Asking
 * for the first entry's stand all the same, no search could arrive.
 */
class HomeStandTest {
    static final int Y = 1;   // the first air layer; the ground is y = 0

    @BeforeAll static void tables() {
        SimplePalette.install();
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);   // (the made-up palette holds only some of them)
    }

    /** A 9x6x9 build box on flat ground, margin 6, with a chest west of it (first in the list) and one east of it. */
    static Builder site() {
        Grid g = new Grid(0, Y, 0, 9, 6, 9, new char[9 * 6 * 9], 6, 6, 6, 6, SimplePalette.STONE);
        Site site = new Site(new Target(new Schem(9, 6, 9, new char[9 * 6 * 9])), 0, Y, 0, Map.of());
        site.stock.add(chest(g, -4, 4));
        site.stock.add(chest(g, 12, 4));
        return new Builder(client(), g, site, new NoOracle());
    }

    /** a chest at (x, Y, z), opened from the cell south of it */
    static Site.Stock chest(Grid g, int x, int z) {
        g.set(x, Y, z, SimplePalette.CHEST);
        Site.Stock s = new Site.Stock(SimplePalette.I_STONE, 64, x, Y, z, 0);
        s.ax = x; s.ay = Y; s.az = z + 1; s.px = x + 0.5; s.py = Y + 0.5; s.pz = z + 1;
        return s;
    }

    /** the creeper: container gone, and the floor under its stand */
    static void blast(Builder b, int k) {
        Site.Stock s = b.stock.get(k);
        b.g.set(s.chestX, s.chestY, s.chestZ, SimplePalette.AIR);
        for (int y = s.ay - 1; y >= b.g.y0; y--) b.g.set(s.ax, y, s.az, SimplePalette.AIR);
        assertTrue(b.g.stand16(s.ax, s.ay, s.az) < 0, "nothing to stand on at the lost chest");
    }

    @Test void untouchedSiteAsksForTheFirstContainer() {
        Builder b = site();
        assertSame(b.stock.get(0), b.home());
        assertTrue(b.plainWayOut(4, Y, 4)); assertEquals(2, b.exitLevel(4, Y, 4)); assertTrue(b.wayOut(4, Y, 4));
    }

    @Test void theQuestionLeavesTowersOffAsItWas() {
        Builder b = site();
        for (boolean off : new boolean[] {true, false}) {
            b.towersOff = off;
            assertTrue(b.wayOut(4, Y, 4));
            assertEquals(off, b.towersOff);
        }
    }

    @Test void lostFirstContainerIsNotTheGoal() {
        Builder b = site();
        blast(b, 0);
        assertTrue(b.plainWayOut(4, Y, 4), "the second chest is a walk away");
        assertEquals(2, b.exitLevel(4, Y, 4));
        long unknown = b.exitUnknown;
        assertTrue(b.wayOut(4, Y, 4));
        assertEquals(unknown, b.exitUnknown, "a way was found, not assumed");
        assertSame(b.stock.get(1), b.home());
    }

    @Test void shutInIsStillShutIn() {
        Builder b = site();
        blast(b, 0);
        for (int y = Y; y <= Y + 2; y++) for (int d = -1; d <= 1; d++) for (int e = -1; e <= 1; e++)
            if (d != 0 || e != 0 || y == Y + 2) b.g.set(4 + d, y, 4 + e, SimplePalette.STONE);
        assertFalse(b.plainWayOut(4, Y, 4)); assertFalse(b.wayOut(4, Y, 4)); assertEquals(0, b.exitLevel(4, Y, 4));
    }

    @Test void nothingLeftFallsBackToTheFirst() {
        Builder b = site();
        blast(b, 0); blast(b, 1);
        assertSame(b.stock.get(0), b.home());
    }

    static final class NoOracle extends Oracle {
        @Override public Hit pick(Client c, float yaw, float pitch) { return null; }
        @Override public int predict(int item, Hit hit, float yaw, float pitch, boolean sneak) { return 0; }
        @Override public boolean survivesWithout(int x, int y, int z, int gx, int gy, int gz) { return true; }
        @Override public boolean floats(int stateId) { return false; }
        @Override public char[] table(int item) { return new char[TABLE_SIZE]; }
    }

    /** a client that stands at (4, Y, 4) with empty pockets and does nothing */
    static Client client() {
        return (Client) Proxy.newProxyInstance(HomeStandTest.class.getClassLoader(), new Class<?>[] {Client.class}, (p, m, a) -> switch (m.getName()) {
            case "x", "z" -> 4.5;
            case "y" -> (double) Y;
            case "reach" -> 4.5;
            case "onGround", "loaded" -> true;
            case "inventorySlot", "menuSlot", "cursor" -> new Stack(ItemInfo.AIR, 0);
            case "changes" -> new int[0];
            case "takeLoadedChunks" -> new long[0];
            default -> {
                Class<?> r = m.getReturnType();
                yield r == boolean.class ? (Object) false : r == int.class ? (Object) 0 : r == long.class ? (Object) 0L : r == float.class ? (Object) 0f : r == double.class ? (Object) 0.0 : null;
            }
        });
    }
}
