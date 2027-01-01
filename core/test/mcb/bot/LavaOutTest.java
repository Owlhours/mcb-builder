package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.game.Client;
import mcb.game.Vec3;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** (MCB_LAVAOUT) Lava touches the bot: it goes to the nearest dry floor before anything else. */
class LavaOutTest {
    private static final int STONE = SimplePalette.STONE, LAVA = SimplePalette.LAVA;

    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }
    @BeforeEach void on() { LavaOut.ON = true; }
    @AfterEach void off() { LavaOut.ON = false; }

    /** A stone floor at y = -1 (x -4 .. 11, z -6 .. 6, open up to y = 6), and a player on it who walks, falls, and swims in lava. */
    private static final class World {
        double x = 0.5, y, z = 0.5, vy;
        float yaw;
        boolean forward, up, sneak, ground = true;
        int ticks, runsOn;
        final List<Integer> states = new ArrayList<>();
        final Builder b;

        World(Rules rules) {
            Target t = LeftOutTest.wall(new int[] {STONE});
            char[] now = {0};
            Builder made = LeftOutBuilderTest.builder(LeftOut.of(t, now, i -> false, LeftOutTest.SURVIVAL), now, new long[1]);
            Client still = LeftOutBuilderTest.standing(new long[1]);
            Client c = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] {Client.class}, (p, m, a) -> switch (m.getName()) {
                case "x" -> x;
                case "y" -> y;
                case "z" -> z;
                case "eye" -> new Vec3(x, y + 1.62, z);
                case "onGround" -> ground;
                case "look" -> { yaw = (float) a[0]; yield null; }
                case "keys" -> { forward = (boolean) a[0]; up = (boolean) a[4]; sneak = (boolean) a[5]; yield null; }
                case "releaseKeys" -> { forward = up = sneak = false; yield null; }
                case "tick" -> { move(); yield null; }
                case "blockAt" -> World.this.b.g.get((int) a[0], (int) a[1], (int) a[2]);
                default -> m.invoke(still, a);
            });
            b = new Builder(c, made.g, made.site, new LeftOutBuilderTest.AnyClick(), rules);
            java.util.Arrays.fill(b.g.cur, (char) 0);
            fill(-4, -1, -6, 11, -1, 6, STONE);
        }
        void fill(int x0, int y0, int z0, int x1, int y1, int z1, int s) {
            for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) b.g.cur[b.g.idx(x, y, z)] = (char) s;
        }
        int at(double x, double y, double z) { return b.g.get((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)); }
        boolean solid(double x, double y, double z) {
            for (int k = 0; k < 12; k++) {
                int s = at(x + ((k & 1) == 0 ? -0.3 : 0.3), y + (k >> 2) * 0.85, z + ((k & 2) == 0 ? -0.3 : 0.3));
                if (!StateInfo.lava[s] && !StateInfo.walkThrough[s]) return true;
            }
            return false;
        }
        boolean wet() { return at(x, y + 0.05, z) == LAVA; }
        void move() {
            if (++ticks % 30 == 0 && ticks / 30 <= runsOn) fill(ticks / 30, 0, -6, ticks / 30, 0, 6, LAVA);
            if (b.lavaOut != null) states.add(b.lavaOut.state);
            boolean lava = wet();
            if (forward) {
                double s = lava ? 0.1 : 0.2, r = Math.toRadians(yaw), dx = -Math.sin(r) * s, dz = Math.cos(r) * s;
                if (!solid(x + dx, y, z)) x += dx;
                if (!solid(x, y, z + dz)) z += dz;
            }
            vy = lava ? up ? 0.15 : -0.1 : ground && up ? 0.42 : vy - 0.08;
            ground = false;
            double top = Math.floor(y + 1e-9);   // (scaffolding carries whoever does not sneak)
            if (vy < 0 && !sneak && y + vy < top && at(x, top - 0.5, z) == SimplePalette.SCAFFOLDING) { y = top; vy = 0; ground = true; return; }
            if (vy < 0 && sneak && at(x, y - 0.01, z) == SimplePalette.SCAFFOLDING) vy = -0.15;
            if (!solid(x, y + vy, z)) { y += vy; return; }
            if (vy < 0) { y = Math.ceil(y + vy - 1e-9); ground = true; }
            vy = 0;
        }
        String cell() { return b.cx() + "," + b.cy() + "," + b.cz(); }
    }

    /** MCB_LAVANEAR: a column of lava runs up to the bot; it is gone before it burns, and not into the niche that is nearest, which the lava closes. */
    @Test void stepsAsideBeforeTheLavaIsThere() {
        LavaOut.NEAR = true;
        try {
            final int runs = STONE;   // (comes() asks its state only whether it is a source, and the palette has no other lava)
            World w = new World(Rules.headless());
            w.fill(-4, 0, 1, 11, 2, 6, STONE);
            w.fill(0, 0, 1, 0, 2, 4, 0);         // (a dead end, level)
            w.fill(1, 0, -6, 11, 0, 0, STONE);   // (and open floor one step up)
            w.b.tick();
            assertEquals(0, w.b.lavaHits, "nothing near: nothing to do");
            w.fill(-4, 0, -6, -1, 0, 0, LAVA);
            w.b.lavaOut.comes(-1, 0, 0, LAVA);
            w.b.tick();
            assertEquals(0, w.b.lavaOut.asides, "a source: somebody put it there");
            w.b.lavaOut.comes(-1, 0, 0, runs);
            w.b.tick();
            assertEquals(1, w.b.lavaOut.asides);
            assertFalse(w.b.lavaOut.inLava());
            assertTrue(w.b.cx() >= 1 && w.b.cz() <= 0 && w.b.cy() == 1, w.cell());
            w.b.lavaOut.comes(w.b.cx() + 3, 1, 0, runs);
            int t = w.ticks;
            w.b.tick();
            assertEquals(t + 1, w.ticks, "three cells off: not yet");
        } finally { LavaOut.NEAR = false; }
    }

    @Test void offUnlessAskedFor() {
        LavaOut.ON = false;
        World w = new World(Rules.headless());
        assertNull(w.b.lavaOut);
        w.fill(0, 0, 0, 0, 0, 0, LAVA);
        w.b.tick();
        assertEquals(1, w.ticks, "one tick is one tick");
        assertEquals("0,0,0", w.cell());
    }

    @Test void goesToTheNearestDryFloorAwayFromTheLava() {
        World w = new World(Rules.headless());
        w.fill(-4, 0, -6, 0, 0, 6, LAVA);   // (lava to the west; the first two dry cells to the east have it beside them or one farther)
        w.b.tick();
        assertEquals("3,0,0", w.cell());
        assertTrue(w.ground);
        assertFalse(w.forward || w.up, "the keys are let go");
        assertEquals(1, w.b.lavaOut.outs);
        assertEquals(1, w.b.lavaHits);
        assertEquals(LavaOut.WORKS, w.b.lavaOut.state);
        int t = w.ticks;
        w.b.tick();
        assertEquals(t + 1, w.ticks, "dry: nothing to do");
    }

    @Test void upOntoTheBankAndNotAgainstTheWall() {
        World w = new World(Rules.headless());
        w.fill(-4, 0, -6, 11, 1, 6, STONE);      // (a trough one deep in a floor at y = 1, a wall two high to its east)
        w.fill(-3, 1, 0, 2, 1, 0, LAVA);
        w.fill(3, 2, -6, 3, 3, 6, STONE);
        w.x = 2.5; w.y = 1;
        w.b.tick();
        assertTrue(w.y >= 2 && w.ground && !w.b.lavaOut.inLava(), w.cell());
        assertTrue(w.x < 3, w.cell());
    }

    @Test void whereFallsHurtNotOverALongDrop() {
        for (boolean hurt : new boolean[] {false, true}) {
            World w = new World(hurt ? Rules.client(48) : Rules.headless());
            w.fill(-4, 0, -1, 0, 3, 1, STONE);   // (a ledge four high that ends at x = 0; dry floor on top of it only at its far end)
            w.fill(-2, 4, -1, 0, 4, 1, LAVA);
            w.x = 0.5; w.y = 4;
            w.b.tick();
            assertEquals(!hurt, w.x > 1, "hurt " + hurt + ": " + w.cell());
            assertEquals(hurt ? 4 : 0, w.b.cy());
            assertFalse(w.b.lavaOut.inLava());
        }
    }

    /** Lava ran into the hole from above, and all there is besides is the bot's own column. */
    @Test void downIntoScaffolding() {
        for (Rules r : new Rules[] {Rules.headless(), Rules.client(48)}) {
            World w = new World(r);
            w.fill(-4, 0, -6, 11, 5, 6, STONE);
            w.fill(0, 0, 0, 0, 3, 0, SimplePalette.SCAFFOLDING);
            w.fill(0, 4, 0, 0, 5, 0, LAVA);
            w.y = 4;
            w.b.tick();
            assertFalse(w.b.lavaOut.inLava(), w.cell());
            assertTrue(w.b.cy() < 3 && w.ground, w.cell());
            assertFalse(w.sneak);
        }
    }

    @Test void theClientModPausesWhereTheBotStandsStill() {
        World w = new World(Rules.client(48));
        w.fill(0, 0, 0, 0, 0, 0, LAVA);
        w.b.tick();
        assertEquals(LavaOut.STANDS, w.states.get(w.states.size() - 1));
        assertEquals(1, w.states.stream().filter(s -> s == LavaOut.STANDS).count());
        assertTrue(w.states.stream().filter(s -> s == LavaOut.LEAVES).count() > 3);
    }

    /** Lava runs on: paused two blocks from it the player burned all the same. */
    @Test void theClientModPausesWhenTheLavaHasComeToRest() {
        World w = new World(Rules.client(48));
        w.fill(-4, 0, -6, 0, 0, 6, LAVA);
        w.runsOn = 5;   // (a column every 30 ticks, up to x = 5)
        w.b.tick();
        assertFalse(w.b.lavaOut.inLava());
        assertTrue(w.b.cx() >= 7, w.cell());
        assertTrue(w.ticks > 5 * 30 + LavaOut.REST && w.ticks < LavaOut.LONGEST, "" + w.ticks);
    }

    @Test void shutInWithLavaItGoesOnAndTriesAgainLater() {
        World w = new World(Rules.headless());
        w.fill(-4, 0, -6, 11, 5, 6, STONE);
        w.fill(0, 0, 0, 0, 1, 0, LAVA);
        w.b.tick();
        assertEquals(1, w.b.lavaHits);
        assertEquals(0, w.b.lavaOut.outs);
        for (int i = 0; i < 9; i++) w.b.tick();
        assertEquals(1, w.b.lavaHits);
        w.b.tick();
        assertEquals(2, w.b.lavaHits);
    }

    @Test void theOldRouteIsDropped() {
        World w = new World(Rules.headless());
        w.fill(2, 0, -6, 2, 0, 6, LAVA);   // (came after the way was found)
        int[] way = new int[3 * 7];
        for (int i = 0; i < 7; i++) way[3 * i] = i;
        assertFalse(w.b.follow(way, 1, 7));
        assertEquals(1, w.b.lavaOut.outs);
        assertFalse(w.b.lavaOut.inLava());
        assertFalse(w.forward);
    }
}
