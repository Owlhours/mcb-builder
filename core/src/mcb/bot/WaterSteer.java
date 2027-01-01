package mcb.bot;

import mcb.build.StateInfo;
import mcb.game.Client;
import mcb.game.Vec3;

/**
 * MCB_WATERMOVE: the keys while any
 * part of the body is in water. Water does three things to a player: it slows him, it carries him along (a push worked out
 * here from the levels round him, as the game does), and it takes the jump off the ground away where it is deeper than 0.4.
 *
 * <p>It sits under every other movement ({@link Body#tick}): the caller asks for keys as on land, and
 * <ul><li>forward along a view: the view is turned so that the push and the drift across the way are taken out;
 * <li>no key at all (placing, breaking, waiting): the body is kept where it was let go of, with the key or pair of keys, as the
 * view stands, that brings it nearest - the view is the click's and is not touched;
 * <li>sneaking has 0.3 of the speed, less than the push: a walk in water does not sneak ({@link Body#follow0}).</ul>
 * One tick in water: moved = v + push + keys, then v = 0.8 * moved.
 */
final class WaterSteer {
    static final boolean ON = Grid.WATERMOVE;
    /** What the push and a key add per tick, and the water's height over the feet up to which a jump off the ground works. */
    static final double PUSH = 0.014, KEY = 0.0196, JUMP_DEPTH = 0.4;

    private static byte[] amount;   // of water in ninths of a block: 0 none, 8 a source, falling water, a waterlogged block
    private static boolean[] falling;

    static void tables() {
        if (amount != null && amount.length == StateInfo.N) return;
        byte[] a = new byte[StateInfo.N];
        boolean[] f = new boolean[StateInfo.N];
        for (int i = 0; i < a.length; i++) {
            if (!StateInfo.water[i]) continue;
            String n = StateInfo.name(i);
            int k = n.indexOf("water[level="), level = 0;
            if (k >= 0) level = Integer.parseInt(n.substring(k + 12, n.indexOf(']', k)));
            a[i] = (byte) (level == 0 || level >= 8 ? 8 : 8 - level);
            f[i] = level >= 8;
        }
        falling = f; amount = a;
    }
    /** (tests) the tables of another palette are wanted next */
    static void forget() { amount = null; }

    /** From a cell with this water no block one up is reached: too deep to jump off the ground, too shallow for the lift at the bank
     *  (the game's own movement: surface levels 0 to 3 get out, and 5 to 7 jump as on land; WaterExitTest). */
    static boolean noStepUp(int s) { tables(); return amount[s] == 4; }

    /** Out of deep water with this surface onto a bank one up: levels 0 to 3 lift the body over, thinner water does not (WaterExitTest). */
    static boolean swimsOut(int s) { tables(); return amount[s] >= 5; }
    /** A source or falling water: only out of that does a body with jump held bob up a whole block over the cell's floor. */
    static boolean full(int s) { tables(); return amount[s] >= 8; }

    private final Client c;
    /** The push of this tick (blocks per tick), and how deep the feet are in water; set by {@link #look}. */
    double px, pz, depth;
    private double ax, az;          // where the body is to stay
    private boolean anchored;
    long wetTicks, heldTicks, walkedTicks;

    WaterSteer(Client c) { this.c = c; }

    /** The height of the water in the cell over the cell's floor. */
    private double height(int s, int x, int y, int z) { return StateInfo.water[c.blockAt(x, y + 1, z)] ? 1 : amount[s] / 9.0; }

    /** Is any part of the body in water? Then the push and the depth are known too (EntityFluidInteraction.update). */
    boolean look() {
        tables();
        px = pz = depth = 0;
        double x = c.x(), y = c.y() + 0.001, z = c.z();
        double r = 0.299, h = c.sneaking() ? 1.5 : 1.8;
        int n = 0;
        for (int by = (int) Math.floor(y); by <= (int) Math.floor(y + h - 0.002); by++)
            for (int bz = (int) Math.floor(z - r); bz <= (int) Math.floor(z + r); bz++)
                for (int bx = (int) Math.floor(x - r); bx <= (int) Math.floor(x + r); bx++) {
                    int s = c.blockAt(bx, by, bz);
                    if (!StateInfo.water[s]) continue;
                    double top = by + height(s, bx, by, bz) - y;
                    if (top < 0) continue;
                    depth = Math.max(depth, top);
                    flow(s, bx, by, bz);
                    double k = depth < 0.4 ? depth : 1;
                    px += fx * k; pz += fz * k; n++;
                }
        if (n == 0) return false;
        px *= PUSH / n; pz *= PUSH / n;
        return true;
    }

    private double fx, fz;
    /** The direction the water in the cell runs in, of length 1, or less where it falls along a wall, or 0 (FlowingFluid.getFlow). */
    private void flow(int s, int x, int y, int z) {
        fx = fz = 0;
        for (int d = 0; d < 4; d++) {
            int nx = x + BuildState.DXH[d], nz = z + BuildState.DZH[d], t = c.blockAt(nx, y, nz);
            if (StateInfo.lava[t]) continue;
            double diff = 0;
            if (amount[t] > 0) diff = (amount[s] - amount[t]) / 9.0;
            else if (StateInfo.noCollision[t]) {
                int u = c.blockAt(nx, y - 1, nz);
                if (amount[u] > 0) diff = amount[s] / 9.0 - (amount[u] / 9.0 - 8 / 9.0);
            }
            fx += BuildState.DXH[d] * diff; fz += BuildState.DZH[d] * diff;
        }
        double l = Math.hypot(fx, fz);
        if (l < 1e-4) { fx = fz = 0; return; }
        fx /= l; fz /= l;
        if (falling[s]) for (int d = 0; d < 4; d++) {
            int nx = x + BuildState.DXH[d], nz = z + BuildState.DZH[d];
            if (StateInfo.fullCube[c.blockAt(nx, y, nz)] || StateInfo.fullCube[c.blockAt(nx, y + 1, nz)]) { fx /= 6.08; fz /= 6.08; break; }
        }
    }

    private int asked;
    private float askedYaw;
    private boolean changed;
    /** The body is to go down to the floor ({@link Body#sinksOut}): not held at the surface. */
    boolean sink;

    /** Before a tick: the caller's keys made over for water. */
    void before() {
        changed = false;
        asked = c.heldKeys();
        if (asked < 0 || c.screenOpen() || !look()) { if (anchored && Math.hypot(c.x() - ax, c.z() - az) > 0.7) anchored = false; if (asked > 0 && (asked & 15) != 0) anchored = false; return; }
        wetTicks++;
        askedYaw = c.yaw();
        boolean f = (asked & 1) != 0, bk = (asked & 2) != 0, l = (asked & 4) != 0, r = (asked & 8) != 0, jump = (asked & 16) != 0, sneak = (asked & 32) != 0;
        Vec3 v = c.velocity();
        double dx = v.x + px, dz = v.z + pz;    // how far this tick would take the body with no key
        double key = sneak ? KEY * 0.3 : KEY;
        if (f && !bk && !l && !r) {
            anchored = false;
            walkedTicks++;
            double a = Math.toRadians(askedYaw), ux = -Math.sin(a), uz = Math.cos(a);
            double across = -(dx * -uz + dz * ux);                  // what has to be added square to the way
            across = Math.max(-key, Math.min(key, across));
            double along = Math.sqrt(Math.max(0, key * key - across * across));
            c.look(Body.yawTo(ux * along - uz * across, uz * along + ux * across), c.pitch());
            c.keys(true, false, false, false, jump, sneak, false);
            changed = true;
            return;
        }
        if (f || bk || l || r) { anchored = false; return; }
        if (!anchored || Math.hypot(c.x() - ax, c.z() - az) > 1.5) { ax = c.x(); az = c.z(); anchored = true; }
        heldTicks++;
        double wantX = clamp((ax - c.x()) * 0.5), wantZ = clamp((az - c.z()) * 0.5);
        double a = Math.toRadians(askedYaw), sin = Math.sin(a), cos = Math.cos(a);
        int bf = 0, bl = 0; double best = Double.MAX_VALUE;
        for (int kf = -1; kf <= 1; kf++) for (int kl = -1; kl <= 1; kl++) {
            double n = kf != 0 && kl != 0 ? Math.sqrt(0.5) : 1;
            double ex = dx + key * n * (kl * cos - kf * sin) - wantX, ez = dz + key * n * (kf * cos + kl * sin) - wantZ;
            double e = ex * ex + ez * ez + (kf == 0 && kl == 0 ? 0 : 1e-7);
            if (e < best) { best = e; bf = kf; bl = kl; }
        }
        // too deep to stand in with the head dry: jump held keeps the body at the surface, else it sinks to the bottom while it works or thinks
        boolean afloat = !sink && (depth > 1.1 || depth > JUMP_DEPTH && StateInfo.water[c.blockAt((int) Math.floor(c.x()), (int) Math.floor(c.y()) - 1, (int) Math.floor(c.z()))]);
        c.keys(bf > 0, bf < 0, bl > 0, bl < 0, jump || afloat, sneak && !afloat, false);
        changed = true;
    }
    private static double clamp(double v) { return Math.max(-0.08, Math.min(0.08, v)); }

    /** Keep the body at this place while no key is asked for (the middle of a cell, not where it drifted to). */
    void anchor(double x, double z) { ax = x; az = z; anchored = true; }

    /** After the tick: the caller finds the keys and the view it asked for. */
    void after() {
        if (!changed) return;
        changed = false;
        c.keys((asked & 1) != 0, (asked & 2) != 0, (asked & 4) != 0, (asked & 8) != 0, (asked & 16) != 0, (asked & 32) != 0, (asked & 64) != 0);
        c.look(askedYaw, c.pitch());
    }
}
