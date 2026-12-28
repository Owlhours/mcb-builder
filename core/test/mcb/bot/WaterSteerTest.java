package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.function.IntUnaryOperator;
import mcb.build.StateInfo;
import mcb.game.Client;
import mcb.game.Vec3;
import org.junit.jupiter.api.Test;

/** (MCB_WATERMOVE) The keys in running water, on the game's own rule for a tick in it (moved = v + push + keys, then v = 0.8 * moved), with
 *  the push of a stream that runs along +x. The block tables are this test's own, so the cases run in a JVM of their own. */
class WaterSteerTest {
    @Test void theCases() throws Exception {
        Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
            System.getProperty("java.class.path") + java.io.File.pathSeparator + where(WaterSteerTest.class) + java.io.File.pathSeparator + where(WaterSteer.class),
            "mcb.bot.WaterSteerTest").redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, p.waitFor(), out);
    }
    private static String where(Class<?> c) throws Exception { return Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI()).toString(); }

    private static final int AIR = 0, STONE = 1, WATER = 2;   // WATER + level

    /** A flat stone floor under y = 0; in it a channel of water of level x (x 0 .. 7) for z 0 (and more, {@code wide}). */
    private static final class World {
        double x, z, vx, vz; float yaw; int keys; int wide; boolean deep;
        World(double x, double z, int wide) { this.x = x; this.z = z; this.wide = wide; }
        int at(int bx, int by, int bz) {
            if (by < 0) return deep && by == -1 ? WATER : STONE;
            if (by > 0) return AIR;
            if (bz < 0 || bz >= wide) return wide > 2 ? AIR : STONE;
            return bx < 0 ? STONE : bx > 7 ? AIR : WATER + bx;
        }
        final Client c = (Client) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[] {Client.class}, (p, m, a) -> switch (m.getName()) {
            case "x" -> x;
            case "y" -> 0.0;
            case "z" -> z;
            case "velocity" -> new Vec3(vx, 0, vz);
            case "yaw" -> yaw;
            case "pitch" -> 0f;
            case "sneaking" -> (keys & 32) != 0;
            case "screenOpen" -> false;
            case "blockAt" -> at((int) a[0], (int) a[1], (int) a[2]);
            case "heldKeys" -> keys;
            case "look" -> { yaw = (float) a[0]; yield null; }
            case "keys" -> { keys = 0; for (int i = 0; i < 7; i++) if ((boolean) a[i]) keys |= 1 << i; yield null; }
            default -> throw new UnsupportedOperationException(m.getName());
        });
        final WaterSteer w = new WaterSteer(c);
        void tick() {
            w.before();
            boolean wet = w.look();
            int f = (keys & 1) - (keys >> 1 & 1), l = (keys >> 2 & 1) - (keys >> 3 & 1);
            double n = f != 0 && l != 0 ? Math.sqrt(0.5) : 1, k = WaterSteer.KEY * n * ((keys & 32) != 0 ? 0.3 : 1), r = Math.toRadians(yaw);
            vx += w.px + k * (l * Math.cos(r) - f * Math.sin(r)); vz += w.pz + k * (f * Math.cos(r) + l * Math.sin(r));
            w.after();
            if (!wet) throw new AssertionError("dry at " + x + " " + z);
            x += vx; z += vz; vx *= 0.8; vz *= 0.8;
        }
    }

    public static void main(String[] a) {
        StateInfo.filler = () -> {
            StateInfo.allocate(WATER + 16);
            StateInfo.name[AIR] = "air"; StateInfo.name[STONE] = "stone";
            StateInfo.air[AIR] = StateInfo.noCollision[AIR] = true; StateInfo.fullCube[STONE] = true;
            for (int k = 0; k < 16; k++) {
                StateInfo.name[WATER + k] = "water[level=" + k + "]";
                StateInfo.water[WATER + k] = StateInfo.fluid[WATER + k] = StateInfo.noCollision[WATER + k] = true;
            }
        };
        StateInfo.init();
        World s = new World(3.5, 0.5, 1);
        assertTrue(s.w.look());
        assertEquals(WaterSteer.PUSH, s.w.px, 1e-9, "a stream along +x pushes along +x");
        assertEquals(0, s.w.pz, 1e-9);
        assertEquals(5 / 9.0, s.w.depth, 0.002);
        // half the body over the bank is pushed as well
        World half = new World(3.5, -0.2, 3);
        assertTrue(half.w.look());
        assertTrue(half.w.px > 0, "a tenth of the body in the water is in the water");
        World dry = new World(3.5, -0.4, 3);
        assertTrue(!dry.w.look());
        // no key asked for, whatever the view: it stays, and the view and the keys are the caller's again
        for (int yaw = -180; yaw < 180; yaw += 15) {
            World h = new World(3.5, 1.5, 3);
            h.yaw = yaw;
            for (int i = 0; i < 200; i++) {
                h.tick();
                assertEquals(yaw, h.yaw, 0f);
                assertEquals(0, h.keys);
            }
            assertTrue(Math.hypot(h.x - 3.5, h.z - 1.5) < 0.15, "held at yaw " + yaw + ": " + h.x + " " + h.z);
        }
        // deep water holds the body at the surface, but not one that is to go down (Body.sinkDown)
        for (int sink = 0; sink < 2; sink++) {
            World d = new World(3.5, 1.5, 3);
            d.deep = true;
            d.w.sink = sink == 1;
            d.w.before();
            assertEquals(sink == 1 ? 0 : 16, d.keys & 16, "jump held at the surface");
            d.w.after();
            assertEquals(0, d.keys);
        }
        // forward against the stream gets on; forward across it goes straight across
        World up = new World(5.5, 1.5, 3);
        up.yaw = 90; up.keys = 1;
        for (int i = 0; i < 60; i++) up.tick();
        assertTrue(up.x < 5.5 - 1 && Math.abs(up.z - 1.5) < 0.1, "upstream: " + up.x + " " + up.z);
        World over = new World(3.5, 0.3, 9);
        over.yaw = 0; over.keys = 1;
        for (int i = 0; i < 60; i++) over.tick();
        assertTrue(over.z > 2.5 && Math.abs(over.x - 3.5) < 0.15, "across: " + over.x + " " + over.z);
        assertEquals(1, over.keys);
        System.exit(0);
    }
}
