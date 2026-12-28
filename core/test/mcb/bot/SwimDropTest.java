package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

/** Moves.swim into water some way below an edge, on the game's own numbers for walking, falling and swimming: the body comes
 *  down in the water, not on the bank beside it, and gets to the bank from there. */
class SwimDropTest {
    static final int WY = 3;   // the level of the water's surface cell and of the bank's feet cell

    @BeforeAll static void tables() {
        SimplePalette.install();
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);
    }

    /** A player 0.6 wide in the blocks of a grid (full blocks and water only). */
    static final class Swimmer extends OwnToolsTest.Inv {
        Grid g;
        double x, y, z, vx, vy, vz, fall, worst;
        float yaw;
        boolean ground = true, forward, jump;
        int ticks, onBottom;
        @Override public double x() { return x; }
        @Override public double y() { return y; }
        @Override public double z() { return z; }
        @Override public Vec3 eye() { return new Vec3(x, y + 1.62, z); }
        @Override public Vec3 velocity() { return new Vec3(vx, vy, vz); }
        @Override public boolean onGround() { return ground; }
        @Override public float yaw() { return yaw; }
        @Override public int blockAt(int bx, int by, int bz) { return g.get(bx, by, bz); }
        @Override public void look(float yaw, float pitch) { this.yaw = yaw; }
        @Override public void keys(boolean f, boolean b, boolean l, boolean r, boolean j, boolean s, boolean sp) { forward = f; jump = j; }
        boolean hits(double px, double py, double pz) {
            for (int bx = (int) Math.floor(px - 0.3 + 1e-7); bx <= Math.floor(px + 0.3 - 1e-7); bx++)
                for (int by = (int) Math.floor(py + 1e-7); by <= Math.floor(py + 1.8 - 1e-7); by++)
                    for (int bz = (int) Math.floor(pz - 0.3 + 1e-7); bz <= Math.floor(pz + 0.3 - 1e-7); bz++)
                        if (StateInfo.fullCube[g.get(bx, by, bz)]) return true;
            return false;
        }
        /** how deep the feet are in water */
        double depth() {
            double d = 0;
            for (int k = 0; k < 4; k++) {
                int bx = (int) Math.floor(x + ((k & 1) == 0 ? -0.299 : 0.299)), bz = (int) Math.floor(z + ((k & 2) == 0 ? -0.299 : 0.299));
                for (int by = (int) Math.floor(y); by <= (int) Math.floor(y + 1.8); by++)
                    if (StateInfo.water[g.get(bx, by, bz)]) d = Math.max(d, by + (StateInfo.water[g.get(bx, by + 1, bz)] ? 1 : 8 / 9.0) - y);
            }
            return d;
        }
        @Override public void tick() {
            ticks++;
            double d = depth();
            boolean wet = d > 0;
            if (jump) { if (wet && (!ground || d > 0.4)) vy += 0.04; else if (ground) vy = 0.42; }
            double a = !forward ? 0 : 0.98 * (!wet && ground ? 0.1 : 0.02), r = Math.toRadians(yaw), f = wet ? 0.8 : ground ? 0.546 : 0.91;
            vx -= a * Math.sin(r); vz += a * Math.cos(r);
            double to = y + vy;
            boolean land = false;
            if (hits(x, to, z)) { if (vy < 0) { land = true; do to = Math.floor(to) + 1; while (hits(x, to, z)); } else to = y; vy = 0; }
            if (to < y) fall += y - to;
            y = to;
            if (!hits(x + vx, y, z)) x += vx; else vx = 0;
            if (!hits(x, y, z + vz)) z += vz; else vz = 0;
            ground = land;
            if (ground && depth() > 0) onBottom++;
            if (depth() > 0) fall = 0;
            if (land) { worst = Math.max(worst, fall); fall = 0; }
            vx *= f; vz *= f;
            vy = wet ? vy * 0.8 - 0.005 : (vy - 0.08) * 0.98;
        }
    }

    /** From a ledge `high` above the water through `wide` cells of it to the bank beyond, at that speed; what went wrong (a fall of over 3 blocks onto ground, not across), or "". */
    static String fall(int high, int wide, double speed) {
        int sx = 12, sy = 36, sz = 5;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 2, SimplePalette.STONE);
        for (int x = g.x0; x < g.x0 + g.nx; x++) for (int z = g.z0; z < g.z0 + g.nz; z++) {
            int top = x <= 4 ? WY + high - 1 : x <= 4 + wide ? 0 : WY - 1;
            for (int y = 1; y < g.y0 + g.ny; y++) g.set(x, y, z, y <= top ? SimplePalette.STONE : x > 4 && x <= 4 + wide && y <= WY ? SimplePalette.WATER : SimplePalette.AIR);
        }
        Site site = new Site(new Target(new Schem(sx, sy, sz, new char[sx * sy * sz])), 0, 1, 0, Map.of());
        site.stock.add(HomeStandTest.chest(g, -1, 1));
        Swimmer c = new Swimmer();
        c.g = g; c.x = 4.5; c.y = WY + high; c.z = 2.5; c.vx = speed;
        Builder b = new Builder(c, g, site, new HomeStandTest.NoOracle());
        int[] path = new int[(wide + 2) * 3];
        for (int k = 0; k < wide + 2; k++) { path[k * 3] = 4 + k; path[k * 3 + 1] = k == 0 ? WY + high : WY; path[k * 3 + 2] = 2; }
        boolean ok = b.swim(path, 1, wide + 2) && b.cx() == 5 + wide && Math.abs(c.y - WY) < 0.05;
        return ok && c.worst <= 3 ? "" : String.format("%d high, %d wide, at %.2f: fell %.1f, ended at %.2f %.2f after %d%n", high, wide, speed, c.worst, c.x, c.y, c.ticks);
    }

    @Test void downIntoTheWaterNotOntoTheBank() {
        StringBuilder bad = new StringBuilder();
        for (int wide = 1; wide <= 4; wide++) for (int high = 0; high <= 30; high++) {
            bad.append(fall(high, wide, 0));      // from rest
            bad.append(fall(high, wide, 0.15));   // out of a sprint
        }
        assertEquals("", bad.toString());
    }

    /** Through water one deep over a bottom that hurts (swum through, as nothing may stand there) the bot does not walk along that bottom. */
    @Test void notAlongABottomThatHurts() {
        int hot = SimplePalette.DIRT, sx = 14, sy = 6, sz = 5, wide = 6;
        StateInfo.hazard[hot] = true;
        try {
            Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 2, SimplePalette.STONE);
            for (int x = g.x0; x < g.x0 + g.nx; x++) for (int z = g.z0; z < g.z0 + g.nz; z++) {
                boolean pool = x > 4 && x <= 4 + wide;
                for (int y = 1; y < g.y0 + g.ny; y++) g.set(x, y, z, y < WY ? pool ? hot : SimplePalette.STONE : y == WY && pool ? SimplePalette.WATER : SimplePalette.AIR);
            }
            Site site = new Site(new Target(new Schem(sx, sy, sz, new char[sx * sy * sz])), 0, 1, 0, Map.of());
            site.stock.add(HomeStandTest.chest(g, -1, 1));
            Swimmer c = new Swimmer();
            c.g = g; c.x = 4.5; c.y = WY; c.z = 2.5;
            Builder b = new Builder(c, g, site, new HomeStandTest.NoOracle());
            int[] path = new int[(wide + 2) * 3];
            for (int k = 0; k < wide + 2; k++) { path[k * 3] = 4 + k; path[k * 3 + 1] = WY; path[k * 3 + 2] = 2; }
            assertTrue(b.g.swimCell(6, WY, 2));
            assertTrue(b.swim(path, 1, wide + 2));
            assertTrue(c.onBottom <= 5, "ticks on the bottom: " + c.onBottom + " of " + c.ticks);
        } finally { StateInfo.hazard[hot] = false; }
    }
}
