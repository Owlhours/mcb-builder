package mcb.bot;

import mcb.build.StateInfo;

/**
 * Walking in straight lines and at a run (rules found in the simulator, gs-build/src/area.rs): the questions the walk along a route ({@link Body#follow}) asks of the
 * grid. Each behind its own switch and off unless asked for. Where falls hurt ({@link Rules#fallDamage}) none of it comes near an edge a fall from which does harm.
 */
final class Strides {
    private Strides() { }

    // (not final: the unit tests set them)
    /** MCB_STRAIGHT: straight across open floor to the farthest cell of the route that can be walked straight to, sprinting for as long as that is more than 2.5 blocks off. */
    static boolean STRAIGHT = Sw.env("MCB_STRAIGHT") != null;
    /** MCB_RUNJUMP: a jump on the run over long open stretches (with STRAIGHT), and no turning back to the middle of a step on the way down. */
    static boolean RUNJUMP = Sw.env("MCB_RUNJUMP") != null;
    /** MCB_WALKPLACE: blocks put down while walking (LessWalking.walkClick). */
    static boolean WALKPLACE = Sw.env("MCB_WALKPLACE") != null;
    /** MCB_SURESTEP (only where falls hurt): no step down at a run with a harmful drop behind it, and a jump up out of scaffolding with the key held until the feet are out of it. */
    static boolean SURESTEP = Sw.env("MCB_SURESTEP") != null;

    /**
     * MCB_STEPSTUCK: a step of the walk that has not brought the body nearer to its cell for STEP_STUCK ticks fails, and another way is looked for. Before, only the time for the whole route
     * ended it: 004b1beb shook on the spot for 2,090 ticks, head under water, over a cell it could not sink to, and drowned.
     */
    static boolean STEPSTUCK = Sw.env("MCB_STEPSTUCK") != null;
    static final int STEP_STUCK = 60;

    private static int fl(double v) { return (int) Math.floor(v); }

    /** Nothing at the feet that a walk past the route's own cells may not touch: air, grass and the like, layers of snow. */
    private static boolean bare(int w) { return w == 0 || !StateInfo.fluid[w] && (StateInfo.replaceable[w] || "snow".equals(StateInfo.blockName[w])); }
    /** The feet stand in (x,y,z) about as high (h sixteenths) as at the start of the way: half a block more or less is no step to jump. */
    private static boolean floorLike(Grid g, int x, int y, int z, int h) {
        if (!g.in(x, y, z)) return false;
        int s = g.stand16(x, y, z);
        return s >= 0 && Math.abs(s - h) <= 8 && bare(g.get(x, y, z)) && !StateInfo.hot[g.get(x, y - 1, z)];
    }
    /** The body fits through (x,y,z), floor or none. */
    private static boolean roomLike(Grid g, int x, int y, int z) {
        return g.in(x, y, z) && bare(g.get(x, y, z)) && g.passable(x, y, z) && g.passable(x, y + 1, z) && !StateInfo.fluid[g.get(x, y + 1, z)] && g.passable(x, y + 2, z);
    }
    /** (falls that hurt) Off its floor at level y the body falls more than three blocks here, or into lava. A wall is no drop. */
    static boolean harmfulDrop(Grid g, int x, int y, int z) {
        if (g.in(x, y, z) && !g.passable(x, y, z) && !StateInfo.lava[g.get(x, y, z)]) return false;
        for (int k = 0; k <= 3; k++) {
            if (!g.in(x, y - k, z) || StateInfo.lava[g.get(x, y - k, z)]) return true;
            if (g.stand16(x, y - k, z) >= 0) return false;
        }
        return true;
    }
    /** (falls that hurt) A drop that does harm within r blocks of (px,pz), feet at level y. */
    static boolean edgeNear(Grid g, double px, int y, double pz, double r) {
        for (int z = fl(pz - r); z <= fl(pz + r); z++) for (int x = fl(px - r); x <= fl(px + r); x++) if (harmfulDrop(g, x, y, z)) return true;
        return false;
    }

    /**
     * MCB_STRAIGHT. A route goes from cell to cell along x and z only: across a floor that is twice the turns and up to 1.4 times the way. From (px,pz), feet in (cx,cy,cz) at height feetY, the
     * farthest cell of the route (from step i on, 48 steps at most) that can be walked straight to: all on one level, floor of about the same height under the middle of the body (0.15 to
     * each side) and room for the rest of it (0.32). i itself if there is none.
     */
    static int straightTo(Grid g, double px, double feetY, double pz, int cx, int cy, int cz, int[] path, int i, int n, boolean fallsHurt) {
        int y = path[i * 3 + 1], h = g.stand16(cx, y, cz);
        if (cy != y || h < 0 || Math.abs(feetY - y - h / 16.0) > 1e-3) return i;
        int last = i;
        while (last + 1 < n && last < i + 48 && path[(last + 1) * 3 + 1] == y) last++;
        for (int j = last; j > i; j--) if (straightFree(g, px, pz, path[j * 3] + 0.5, path[j * 3 + 2] + 0.5, y, h, fallsHurt)) return j;
        return i;
    }

    private static final double[] HALVES = {0.15, 0.32, 0.49};
    /** Can the body walk from (px,pz) straight to (tx,tz) on level y, its floor h sixteenths high? Looked at four times a block. Where falls hurt, with no harmful drop within half a block. */
    static boolean straightFree(Grid g, double px, double pz, double tx, double tz, int y, int h, boolean fallsHurt) {
        double dx = tx - px, dz = tz - pz;
        int steps = (int) Math.max(1, Math.ceil(Math.max(Math.abs(dx), Math.abs(dz)) * 4));
        boolean thin = fallsHurt && Body.THIN_WALK;   // (over panes, bars and the like only from cell to cell, along them)
        for (int pass = 0; pass < (fallsHurt ? 3 : 2); pass++) {
            double half = HALVES[pass];
            int l0 = Integer.MIN_VALUE, l1 = 0, l2 = 0, l3 = 0;
            for (int k = 0; k <= steps; k++) {
                double f = (double) k / steps, x = px + dx * f, z = pz + dz * f;
                int x0 = fl(x - half), x1 = fl(x + half), z0 = fl(z - half), z1 = fl(z + half);
                if (x0 == l0 && x1 == l1 && z0 == l2 && z1 == l3) continue;
                l0 = x0; l1 = x1; l2 = z0; l3 = z1;
                for (int cz = z0; cz <= z1; cz++) for (int cx = x0; cx <= x1; cx++)
                    if (thin && Nav.thinFloor(g.get(cx, y - 1, cz)) || (pass == 2 ? harmfulDrop(g, cx, y, cz) : !floorLike(g, cx, y, cz, h) && (pass == 0 || !roomLike(g, cx, y, cz)))) return false;
            }
        }
        return true;
    }

    /** (MCB_RUNJUMP) At a sprint already (velocity vx,vz), and straight for (dx,dz). */
    static boolean runsTowards(double vx, double vz, double dx, double dz) {
        double len = Math.sqrt(dx * dx + dz * dz), sp = Math.sqrt(vx * vx + vz * vz);
        return sp > 0.1 && (vx * dx + vz * dz) / (len * sp) > 0.98;
    }

    private static boolean tramples(int w) { String n = StateInfo.blockName[w]; return "farmland".equals(n) || "turtle_egg".equals(n); }
    /**
     * (MCB_RUNJUMP) The next five blocks from (px,pz) towards (dx,dz), feet at level y: head room for a jump, and no field to trample. And no lava within two blocks of the next six: a jump is not to
     * be steered as finely as a step (ec90a672: into the lava beside the way). Where falls hurt, no harmful drop within 1.3 blocks of the next six either.
     */
    static boolean jumpFloor(Grid g, double px, int y, double pz, double dx, double dz, boolean fallsHurt) {
        double len = Math.sqrt(dx * dx + dz * dz);
        for (int k = 0; k <= 6; k++) {
            int x = fl(px + dx * k / len), z = fl(pz + dz * k / len);
            for (int yy = y - 1; yy <= y + 1; yy++) for (int zz = z - 2; zz <= z + 2; zz++) for (int xx = x - 2; xx <= x + 2; xx++) if (g.in(xx, yy, zz) && StateInfo.lava[g.get(xx, yy, zz)]) return false;
        }
        for (int k = 0; k <= 10; k++) {
            double f = k * 0.5 / len;
            int x = fl(px + dx * f), z = fl(pz + dz * f);
            if (!g.in(x, y, z) || !g.passable(x, y + 2, z) || tramples(g.get(x, y - 1, z)) || tramples(g.get(x, y, z))) return false;
        }
        if (fallsHurt) for (int k = 0; k <= 12; k++) { double f = k * 0.5 / len; if (edgeNear(g, px + dx * f, y, pz + dz * f, 1.3)) return false; }
        return true;
    }

    /** (MCB_RUNJUMP) Step i of the route is one block down and the next one goes on the same way, level or down once more: nothing to wait for there. Where falls hurt, only with no harmful drop
     *  behind that next one: the body comes down at a run. */
    static boolean runsOnDown(Grid g, double feetY, int[] path, int i, boolean fallsHurt) {
        int a = i * 3 - 3, b = i * 3, c = i * 3 + 3, dx = path[b] - path[a], dz = path[b + 2] - path[a + 2];
        // (MCB_HIGHSTEP: a post or a pane, on which it has to come down first, is no step to run over: 5d4aa1cc, 124 down)
        if (fallsHurt && Body.HIGHSTEP && (Nav.thinFloor(g.get(path[b], path[b + 1] - 1, path[b + 2])) || Nav.thinFloor(g.get(path[c], path[c + 1] - 1, path[c + 2])))) return false;
        return path[a + 1] - path[b + 1] == 1 && dx == path[c] - path[b] && dz == path[c + 2] - path[b + 2] && Math.abs(dx) + Math.abs(dz) == 1
            && (path[c + 1] == path[b + 1] || path[c + 1] == path[b + 1] - 1) && feetY >= path[b + 1] - 0.01
            && !(fallsHurt && harmfulDrop(g, path[c] + dx, path[c + 1], path[c + 2] + dz));
    }

    /** (MCB_SURESTEP) Step i of the route goes down, and behind it, the way the step goes, is a harmful drop: too fast, and the body is over it. */
    static boolean ontoLedge(Grid g, int[] path, int i) {
        if (i < 1) return false;
        int a = i * 3 - 3, b = i * 3;
        int x = path[b] + Integer.signum(path[b] - path[a]), z = path[b + 2] + Integer.signum(path[b + 2] - path[a + 2]);
        return path[b + 1] < path[a + 1] && (harmfulDrop(g, x, path[b + 1], z) || harmfulDrop(g, x, path[a + 1], z));   // (past the ledge it falls from where it came)
    }

    static final int FORWARD = 1, BACK = 2, LEFT = 4, RIGHT = 8;
    private static final double EIGHTH = 0.3826834323650898;   // (sin 22.5 degrees)
    /** The keys that carry the body towards (dx,dz) while it looks along yaw, to the nearest eighth of a turn. */
    static int keysFor(float yaw, double dx, double dz) {
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1e-6) return 0;
        double a = Math.toRadians(yaw), s = Math.sin(a), c = Math.cos(a), f = (dz * c - dx * s) / len, l = (dx * c + dz * s) / len;
        return (f > EIGHTH ? FORWARD : 0) | (f < -EIGHTH ? BACK : 0) | (l > EIGHTH ? LEFT : 0) | (l < -EIGHTH ? RIGHT : 0);
    }
}
