package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import mcb.game.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** {@link Body#follow}: a bot that fell out of its walk gives the walk up, also when it lies right below the next cell
 *  (it hopped there for 340 ticks below its bridge in the iron farm, until the walk's time was over). */
class FellOutTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    /** A player that walks, jumps and falls among full blocks. */
    static class Walker extends OwnToolsTest.Inv {
        final Grid g;
        double x, y, z, vx, vy, vz; float yaw; boolean ground = true, fwd, jump; int jumps;
        Walker(Grid g, double x, double y, double z) { this.g = g; this.x = x; this.y = y; this.z = z; }
        @Override public double x() { return x; }
        @Override public double y() { return y; }
        @Override public double z() { return z; }
        @Override public Vec3 velocity() { return new Vec3(vx, vy, vz); }
        @Override public Vec3 eye() { return new Vec3(x, y + 1.62, z); }
        @Override public boolean onGround() { return ground; }
        @Override public float yaw() { return yaw; }
        @Override public int blockAt(int bx, int by, int bz) { return g.get(bx, by, bz); }
        @Override public void look(float yaw, float pitch) { this.yaw = yaw; }
        @Override public void keys(boolean f, boolean b, boolean l, boolean r, boolean j, boolean s, boolean sp) { fwd = f; jump = j; }
        boolean hits(double px, double py, double pz) {
            for (int bx = (int) Math.floor(px - 0.3); bx <= (int) Math.floor(px + 0.3); bx++)
                for (int bz = (int) Math.floor(pz - 0.3); bz <= (int) Math.floor(pz + 0.3); bz++)
                    for (int by = (int) Math.floor(py + 1e-7); by <= (int) Math.floor(py + 1.79); by++) if (g.get(bx, by, bz) != 0) return true;
            return false;
        }
        @Override public void tick() {
            if (ground && jump) { vy = 0.42; jumps++; }
            double a = fwd ? ground ? 0.098 : 0.02 : 0, r = Math.toRadians(yaw), f = ground ? 0.546 : 0.91;
            vx -= Math.sin(r) * a; vz += Math.cos(r) * a;
            double ny = y + vy;
            ground = false;
            if (hits(x, ny, z)) { if (vy < 0) { ny = Math.ceil(ny - 1e-7); ground = true; } else ny = y; vy = 0; }
            y = ny;
            if (hits(x + vx, y, z)) vx = 0; else x += vx;
            if (hits(x, y, z + vz)) vz = 0; else z += vz;
            vx *= f; vz *= f; vy = (vy - 0.08) * 0.98;
        }
    }

    /** Ground up to y = 0 and what the test puts on it. */
    static Grid world() {
        int sx = 9, sy = 20, sz = 12;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 2, SimplePalette.STONE);
        for (int x = g.x0; x < g.x0 + g.nx; x++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int y = g.y0; y < g.y0 + g.ny; y++) g.set(x, y, z, y <= 0 ? SimplePalette.STONE : 0);
        return g;
    }
    static final int[] BRIDGE = {4, 17, 8, 4, 17, 7, 4, 17, 6, 4, 17, 5, 4, 17, 4, 4, 17, 3, 4, 17, 2};

    static Body on(Walker w) { Body b = new Body(w, w.g); b.maxTicks = 2000; return b; }

    @Test void belowTheNextCellTheWalkIsGivenUp() {
        Grid g = world();
        for (int z = 2; z <= 7; z++) g.set(4, 16, z, SimplePalette.STONE);   // (the bridge; its piece at z = 8 is gone)
        Walker w = new Walker(g, 4.5, 1, 7.5);
        Body b = on(w);
        assertFalse(b.follow(BRIDGE, 1, 7));
        assertEquals(1, b.failedStep, "the step that is to be avoided");
        assertTrue(b.ticks <= 20, "ticks " + b.ticks + ", jumps " + w.jumps);
    }

    @Test void fallingOnTheWayItIsGivenUpWhereItLands() {
        Grid g = world();
        for (int z = 2; z <= 7; z++) g.set(4, 16, z, SimplePalette.STONE);
        Walker w = new Walker(g, 4.5, 14, 7.5);
        w.ground = false;
        Body b = on(w);
        assertFalse(b.follow(BRIDGE, 1, 7));
        assertTrue(b.ticks <= 50, "ticks " + b.ticks + ", jumps " + w.jumps);
    }

    @Test void aStepUpIsStillWalked() {
        Grid g = world();
        for (int z = 2; z <= 6; z++) g.set(4, 1, z, SimplePalette.STONE);
        for (int z = 2; z <= 4; z++) g.set(4, 2, z, SimplePalette.STONE);
        Walker w = new Walker(g, 4.5, 1, 8.5);
        Body b = on(w);
        assertTrue(b.follow(new int[] {4, 1, 8, 4, 1, 7, 4, 2, 6, 4, 2, 5, 4, 3, 4, 4, 3, 3}, 1, 6), "step " + b.failedStep + " at " + w.y + ", " + w.z);
        assertEquals(3, w.y, 1e-6);
    }

    @Test void aStepUpFromACellOfUnknownHeightIsStillWalked() {
        Grid g = world();
        for (int z = 2; z <= 6; z++) g.set(4, 1, z, SimplePalette.STONE);
        Walker w = new Walker(g, 4.5, 1, 7.5);
        Body b = on(w);
        int[] path = {4, 5, 7, 4, 2, 6, 4, 2, 5};   // (nothing carries at 4,5,7: its height is not known)
        assertTrue(Double.isNaN(b.feetOf(4, 5, 7)));
        assertTrue(b.follow(path, 1, 3), "step " + b.failedStep + " at " + w.y + ", " + w.z);
    }
}
