package mcb.bot;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import mcb.build.ItemInfo;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.game.Hit;

/**
 * (idea-fluids, MCB_FLUIDS) The last part of a build: the schematic's water and lava source cells, and its waterlogged
 * blocks, filled from a bucket, as a survival player does it. A filled bucket is used along the player's own look: the
 * ray (blocks only, fluids passed through) meets a block face, and the fluid goes into the cell in front of that face
 * (or into the block itself when it can hold water: a waterlogged target). So a source cell is poured by looking at a
 * face of a block beside it (the top face of the block below, or any side), a waterlogged block by looking at itself.
 *
 * <p>Only what cannot flood is poured. The cells the schematic shows wet (source, flowing, water plants, waterlogged) of
 * one fluid form bodies (6-connected); a body is poured only if no water of it can run anywhere else: every cell it
 * could run into (down or sideways, through air, fluids, and blocks without collision, which flowing water washes away)
 * is a wet cell of the same body. A body next to the other fluid, or reaching outside the build box, is left alone.
 * Lava is poured only from at least two cells away from where any of its body could run; water not from inside its body.
 * Water buckets come from the supply (the owner's chest; Site.requirements stocks them) and are filled again at a
 * renewing source of the build's own (a source with two source neighbours and something holding below); every lava
 * source needs a lava bucket of its own. No temporary blocks are put up for it: stances are places one can already
 * stand on and reach without them.
 */
final class Pour {
    private final Builder b;
    private final Grid g;
    private final Target t;
    private final int water, lava;
    /** per target cell: body id (-1 none), and per body: kind, safe */
    private int[] body;
    private final IntArrayList bodyKind = new IntArrayList();
    private final it.unimi.dsi.fastutil.booleans.BooleanArrayList bodySafe = new it.unimi.dsi.fastutil.booleans.BooleanArrayList();
    private final IntArrayList bodySize = new IntArrayList();
    private final java.util.List<int[]> bodyCells = new java.util.ArrayList<>();
    /** per body: the cells the poured fluid may be in (where the bot must not be) */
    private final java.util.List<IntOpenHashSet> bodyFlood = new java.util.ArrayList<>();
    private final Ray ray = new Ray();
    public long pours, poursFailed, refills, refillsFailed, fetches, unsafeCells, unreachedCells, doneAtStart;
    private final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap fails = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
    private static boolean[] loggable;
    /** Fence gates: an open one has no collision box and can't be waterlogged, yet the game lets no fluid into it . Signs, which
     *  hold too, are {@link #loggable} already. */
    private static boolean[] gate;
    static final int MAX_FAILS = 3;
    /** MCB_FLUIDS_SCAFMAX (default 32): pouring stops once it has put up more temporary blocks than this (a tower of
     *  seventy for three cells high up was left standing: lgfail c0844480). */
    static final int SCAF_MAX = Integer.parseInt(java.util.Objects.requireNonNullElse(Sw.env("MCB_FLUIDS_SCAFMAX"), "32"));
    /** scaffoldPlaced when the current pass of pourCells began */
    private long scaf0;

    Pour(Builder b) {
        this.b = b; this.g = b.g; this.t = b.site.target;
        water = StateInfo.defaultState("water"); lava = StateInfo.defaultState("lava");
        tables();
    }

    /** What {@link #enterable} needs of the block states (filled once). */
    static void tables() {
        if (loggable == null || loggable.length != StateInfo.N) {
            boolean[] l = new boolean[StateInfo.N];
            for (int i = 0; i < StateInfo.N; i++) { String n = StateInfo.name(i); l[i] = n != null && n.contains("waterlogged="); }
            loggable = l;
            boolean[] f = new boolean[StateInfo.N];
            for (int i = 0; i < StateInfo.N; i++) { String n = StateInfo.blockName[i]; f[i] = n != null && n.endsWith("_fence_gate"); }
            gate = f;
        }
    }

    /** (tests) the tables of another palette are wanted next */
    static void forget() { loggable = null; }

    // ---- target-local cells
    private int ti(int x, int y, int z) { return t.index(x - g.ox, y - g.oy, z - g.oz); }
    private boolean inBox(int x, int y, int z) { return x >= g.ox && y >= g.oy && z >= g.oz && x < g.ox + g.sx && y < g.oy + g.sy && z < g.oz + g.sz; }
    private int wx(int i) { return g.ox + i % t.sx; }
    private int wz(int i) { return g.oz + (i / t.sx) % t.sz; }
    private int wy(int i) { return g.oy + i / (t.sx * t.sz); }
    private int kindOf(int i) { return t.fluid[i] == lava ? Target.KIND_LAVA : Target.KIND_WATER; }
    private boolean isSourceCell(int i) { return t.fluid[i] == water || t.fluid[i] == lava; }

    /** Can fluid run into a cell holding w? Air, a fluid, or a block without collision that flowing fluid washes away
     *  (not one that holds water itself, nor a ladder: those stop it). */
    static boolean enterable(int w) {
        return w == 0 || StateInfo.air[w] || StateInfo.fluid[w] || (StateInfo.noCollision[w] && !loggable[w] && !gate[w] && !StateInfo.climbable[w]);
    }
    /** MCB_FLUIDS_STRICT: poured fluid may run only into cells the schematic shows wet (else also into the build's air). */
    static final boolean STRICT = Sw.env("MCB_FLUIDS_STRICT") != null;

    /** Is the target cell i as it should be? */
    boolean done(int i) {
        int w = g.get(wx(i), wy(i), wz(i));
        int f = t.fluid[i];
        if (w == f) return true;
        if (isSourceCell(i)) return false;
        return StateInfo.dewater[w] != w && StateInfo.canon[StateInfo.dewater[w]] == StateInfo.canon[t.ids[i]];
    }

    /**
     * The bodies of wet cells and whether each may be poured. A body is safe if the fluid poured into it, run as far as
     * the game lets it (a superset: down without end, sideways 7 cells for water and 3 for lava, counted again from
     * every cell it falls into), stays inside the build box, in cells that hold nothing it would wash away, and meets
     * no other fluid. With STRICT only into the body's own cells.
     */
    private void findBodies() {
        bodyKind.clear(); bodySafe.clear(); bodySize.clear(); bodyCells.clear(); bodyFlood.clear();
        body = new int[t.ids.length];
        java.util.Arrays.fill(body, -1);
        int[] q = new int[t.ids.length];
        for (int s = 0; s < t.ids.length; s++) {
            if (t.wet[s] == 0 || body[s] >= 0) continue;
            int id = bodyKind.size(), kind = t.wet[s];
            bodyKind.add(kind);
            int n = 0, head = 0;
            q[n++] = s; body[s] = id;
            while (head < n) {
                int i = q[head++];
                int x = wx(i), y = wy(i), z = wz(i);
                for (int d = 0; d < 6; d++) {
                    int nx = x + Body.DX[d], ny = y + Body.DY[d], nz = z + Body.DZ[d];
                    if (!inBox(nx, ny, nz)) continue;
                    int j = ti(nx, ny, nz);
                    if (t.wet[j] == kind && body[j] < 0) { body[j] = id; q[n++] = j; }
                }
            }
            int[] cells = java.util.Arrays.copyOf(q, n);
            bodyCells.add(cells);
            IntOpenHashSet flood = new IntOpenHashSet();
            String why = simulate(kind, cells, flood, false);
            if (why != null && b.verbose) b.log("pour: body " + id + " (" + n + " cells, " + (kind == Target.KIND_LAVA ? "lava" : "water") + ") not safe: " + why);
            bodySafe.add(why == null);
            bodySize.add(n);
            bodyFlood.add(flood);
        }
    }

    /**
     * The flow of fluid poured into the body's cells (q), run on the world as it stands: the cells it may reach go to
     * flood; returns why it is not safe, or null. bodyOnly: it must stay in the body's own cells (EARLY: the build
     * around it is not done yet).
     */
    private String simulate(int kind, int[] q, IntOpenHashSet flood, boolean bodyOnly) {
        int n = q.length;
        String why = null;
        // the flow: (grid cell, cells run sideways since the last fall)
        it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap dist = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
        dist.defaultReturnValue(Integer.MAX_VALUE);
        IntArrayList fq = new IntArrayList();
        for (int k = 0; k < n; k++) {
            int i = q[k];
            int x = wx(i), y = wy(i), z = wz(i);
            int w = g.get(x, y, z);
            if (b.scaffold.contains(g.idx(x, y, z))) { why = "temporary block at " + b.rel(x, y, z); break; }
            if (!enterable(w) && t.fluid[i] == 0) continue;   // (a block stands in this wet cell: no fluid here)
            if (StateInfo.fluid[w] && (kind == Target.KIND_LAVA ? StateInfo.water[w] : StateInfo.lava[w])) { why = "the other fluid in it"; break; }
            int gi = g.idx(x, y, z);
            dist.put(gi, 0); fq.add(gi);
        }
        int maxSide = kind == Target.KIND_LAVA ? 3 : 7;
        for (int h = 0; h < fq.size() && why == null; h++) {
            if (h > 400000) { why = "too large"; break; }
            int gi = fq.getInt(h);
            int x = g.xOf(gi), y = g.yOf(gi), z = g.zOf(gi), dd = dist.get(gi);
            flood.add(gi);
            for (int d = 0; d < 6 && why == null; d++) {
                if (d == 1) continue;   // (fluid does not run up)
                int nx = x + Body.DX[d], ny = y + Body.DY[d], nz = z + Body.DZ[d];
                int nd = d == 0 ? 0 : dd + 1;
                if (nd > maxSide) continue;
                boolean in = inBox(nx, ny, nz);
                int j = in ? ti(nx, ny, nz) : -1;
                int nw = g.get(nx, ny, nz);
                if (in && t.wet[j] != 0 && t.wet[j] != kind) { why = "the other fluid next to " + b.rel(x, y, z); break; }
                if (StateInfo.fluid[nw] && (kind == Target.KIND_LAVA ? StateInfo.water[nw] : StateInfo.lava[nw])) { why = "the other fluid in the world at " + b.rel(nx, ny, nz); break; }
                if (!enterable(nw)) continue;
                if (!in) { why = "would run out of the box from " + b.rel(x, y, z) + " to " + b.rel(nx, ny, nz); break; }
                if (t.wet[j] == kind) { if (nd < dist.get(g.idx(nx, ny, nz))) { dist.put(g.idx(nx, ny, nz), nd); fq.add(g.idx(nx, ny, nz)); } continue; }
                if (bodyOnly) { why = "would run out of the body into " + b.rel(nx, ny, nz); break; }
                if (STRICT) { why = "would run into " + StateInfo.name(t.ids[j]) + " at " + b.rel(nx, ny, nz); break; }
                if (nw != 0 && !StateInfo.air[nw] && !StateInfo.fluid[nw]) { why = "would wash away " + StateInfo.name(nw) + " at " + b.rel(nx, ny, nz); break; }
                if (b.scaffold.contains(g.idx(nx, ny, nz))) { why = "temporary block at " + b.rel(nx, ny, nz); break; }
                int ng = g.idx(nx, ny, nz);
                if (nd < dist.get(ng)) { dist.put(ng, nd); fq.add(ng); }
            }
        }
        return why;
    }

    /** The body's fluid lies somewhere under (x,y,z). */
    private boolean overFlood(int bid, int x, int y, int z) {
        for (int dy = 1; dy <= y - g.oy; dy++) if (g.in(x, y - dy, z) && bodyFlood.get(bid).contains(g.idx(x, y - dy, z))) return true;
        return false;
    }

    /** The bot (feet at x,y,z, head above) keeps clear of the body's fluid: not in water, two cells from lava. */
    private boolean clearOf(int bid, int x, int y, int z) {
        IntOpenHashSet f = bodyFlood.get(bid);
        int r = bodyKind.getInt(bid) == Target.KIND_LAVA ? 1 : 0;
        for (int dy = -r; dy <= 1 + r; dy++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            int ax = x + dx, ay = y + dy, az = z + dz;
            if (g.in(ax, ay, az) && f.contains(g.idx(ax, ay, az))) return false;
        }
        return true;
    }

    // ---- aiming
    float yaw, pitch;

    /** A look from the eye (ex,ey,ez) whose bucket use fills target cell i; sets yaw, pitch. */
    private boolean findAim(int i, double ex, double ey, double ez) {
        int x = wx(i), y = wy(i), z = wz(i);
        boolean src = isSourceCell(i);
        for (int d = 0; d < (src ? 6 : 1); d++) {
            // src: the block N beside the cell, clicked on its face towards the cell; else the block itself
            int nx = src ? x + Body.DX[d] : x, ny = src ? y + Body.DY[d] : y, nz = src ? z + Body.DZ[d] : z;
            int ns = g.get(nx, ny, nz);
            if (ns == 0 || StateInfo.air[ns] || !Ray.hasOutline(ns) || StateInfo.interactive[ns]) continue;
            if (src && (StateInfo.fluid[ns] || (kindOf(i) == Target.KIND_WATER && loggable[ns] && StateInfo.dewater[ns] == ns))) continue;   // (water would go into a block that holds it)
            int face = src ? (d ^ 1) : -1;   // the face of N that looks at the cell (Hit numbering: pairs 0/1, 2/3, 4/5)
            float[] bx = Ray.outline(ns);
            for (int k = 0; k < bx.length; k += 6) {
                double x0 = nx + bx[k], y0 = ny + bx[k + 1], z0 = nz + bx[k + 2], x1 = nx + bx[k + 3], y1 = ny + bx[k + 4], z1 = nz + bx[k + 5];
                double mx = (x0 + x1) / 2, my = (y0 + y1) / 2, mz = (z0 + z1) / 2;
                for (int f = src ? face : 0; f < (src ? face + 1 : 6); f++) {
                    double[] c0 = {mx, my, mz};
                    // the face's middle and four points towards its corners
                    switch (f) { case 0 -> c0[1] = y0 + 0.001; case 1 -> c0[1] = y1 - 0.001; case 2 -> c0[2] = z0 + 0.001; case 3 -> c0[2] = z1 - 0.001; case 4 -> c0[0] = x0 + 0.001; default -> c0[0] = x1 - 0.001; }
                    for (int p = 0; p < 5; p++) {
                        double px = c0[0], py = c0[1], pz = c0[2];
                        double ox = p == 1 ? -0.3 : p == 2 ? 0.3 : 0, oo = p == 3 ? -0.3 : p == 4 ? 0.3 : 0;
                        if (f < 2) { px += ox * (x1 - x0); pz += oo * (z1 - z0); } else if (f < 4) { px += ox * (x1 - x0); py += oo * (y1 - y0); } else { pz += ox * (z1 - z0); py += oo * (y1 - y0); }
                        double dx = px - ex, dy = py - ey, dz = pz - ez, dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                        if (dist > 4.4 || dist < 0.3) continue;
                        if (!ray.cast(g, ex, ey, ez, px, py, pz, dist + 0.05)) continue;
                        if (ray.hx != nx || ray.hy != ny || ray.hz != nz || (src && ray.face != face)) continue;
                        double hd = Math.sqrt(dx * dx + dz * dz);
                        yaw = hd < 1e-6 ? b.c.yaw() : Body.yawTo(dx, dz);
                        pitch = (float) -Math.toDegrees(Math.atan2(dy, hd));
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** What the game's own ray says the look (yaw, pitch) from where the bot stands meets: the block and face wanted? */
    private boolean aimHolds(int i) {
        Hit h = b.oracle.pick(b.c, yaw, pitch);
        if (h == null) return false;
        int x = wx(i), y = wy(i), z = wz(i);
        if (!isSourceCell(i)) return h.x == x && h.y == y && h.z == z;
        return h.x + Hit.DX[h.face] == x && h.y + Hit.DY[h.face] == y && h.z + Hit.DZ[h.face] == z;
    }

    /** Goes where a look fills cell i (if not there already); true if the bot stands there and is aimed. */
    private boolean getInPlace(int i, int bid) {
        var e = b.c.eye();
        if (b.c.onGround() && clearOf(bid, b.cx(), b.cy(), b.cz()) && findAim(i, e.x, e.y, e.z) && aimHolds(i)) return true;
        int x = wx(i), y = wy(i), z = wz(i);
        int nc = 0;
        int[] cx = new int[64], cy = new int[64], cz = new int[64], cd = new int[64];
        // lava behind its walls is seen from above them only: where no place to stand serves, one on temporary
        // blocks is tried (the route puts them up)
        boolean lava = bodyKind.getInt(bid) == Target.KIND_LAVA;
        for (int pass = 0; pass < (lava ? 2 : 1) && nc == 0; pass++) for (int[] o : BuildState.RING) {
            for (int dy : Stances.DYS) {
                int sx = x + o[0], sy = y + dy, sz = z + o[1];
                if (!g.in(sx, sy, sz)) continue;
                int h = g.stand16(sx, sy, sz);
                if (pass == 1) {
                    if (h >= 0 || sy <= y || !g.in(sx, sy + 1, sz) || !StateInfo.air[g.get(sx, sy, sz)] || !StateInfo.air[g.get(sx, sy + 1, sz)]) continue;
                    if (overFlood(bid, sx, sy, sz)) continue;
                    h = 0;
                }
                if (h < 0 || b.badStand.contains(g.idx(sx, sy, sz)) || !clearOf(bid, sx, sy, sz)) continue;
                if (!findAim(i, sx + 0.5, sy + h / 16.0 + 1.62, sz + 0.5)) continue;
                if (nc < cx.length) { cx[nc] = sx; cy[nc] = sy; cz[nc] = sz; cd[nc] = Math.abs(sx - b.cx()) + Math.abs(sz - b.cz()) + 3 * Math.abs(sy - b.cy()); nc++; }
            }
        }
        if (b.verbose) b.log("pour: " + nc + " stances for " + b.rel(x, y, z));
        for (int tries = 0; tries < (lava ? 8 : 4); tries++) {
            int k = -1;
            for (int j = 0; j < nc; j++) if (cd[j] >= 0 && (k < 0 || cd[j] < cd[k])) k = j;
            if (k < 0) return false;
            cd[k] = -1;
            if (!b.route(cx[k], cy[k], cz[k], 6000)) { if (b.verbose) b.log("pour: no way to " + b.rel(cx[k], cy[k], cz[k])); continue; }
            BuildState.Stance st = new BuildState.Stance(); st.x = cx[k]; st.y = cy[k]; st.z = cz[k];
            if (!b.goTo(st)) { if (b.verbose) b.log("pour: did not get to " + b.rel(cx[k], cy[k], cz[k])); continue; }
            if (!b.c.onGround()) b.settle();
            e = b.c.eye();
            if (b.cx() == cx[k] && b.cy() == cy[k] && b.cz() == cz[k] && findAim(i, e.x, e.y, e.z) && aimHolds(i)) return true;
            // a look worked out from the middle of the cell, and the walk may stop at its edge: to the middle, once more
            if (lava && b.cx() == cx[k] && b.cy() == cy[k] && b.cz() == cz[k] && b.centre(cx[k], cy[k], cz[k])) {
                b.settle();
                e = b.c.eye();
                if (findAim(i, e.x, e.y, e.z) && aimHolds(i)) return true;
                if (b.verbose) { Hit h = b.oracle.pick(b.c, yaw, pitch);
                    b.log(String.format("pour: eye %.2f,%.2f,%.2f aim=%s hit=%s", e.x - g.ox, e.y - g.oy, e.z - g.oz, findAim(i, e.x, e.y, e.z), h == null ? "none" : b.rel(h.x, h.y, h.z) + " face " + h.face));
                    StringBuilder sb = new StringBuilder("dbg lava " + b.rel(x, y, z));
                    for (int yy = y - 1; yy <= y + 2; yy++) { sb.append(" | y").append(yy - g.oy).append(':'); for (int zz = z - 3; zz <= z + 3; zz++) { sb.append(' '); for (int xx = x - 3; xx <= x + 3; xx++) { int w = g.get(xx, yy, zz); sb.append(StateInfo.air[w] ? "." : StateInfo.name(w).substring(0, 1)); } } }
                    b.log(sb.toString()); }
            }
            if (b.verbose) b.log("pour: at " + b.rel(b.cx(), b.cy(), b.cz()) + " for " + b.rel(cx[k], cy[k], cz[k]) + ": the aim does not hold");
            b.badStand.add(g.idx(cx[k], cy[k], cz[k]));
        }
        return false;
    }

    // ---- buckets
    private int pendingOf(int kind) {
        int n = 0;
        for (int i = 0; i < t.fluid.length; i++) if (t.fluid[i] != 0 && kindOf(i) == kind && body[i] >= 0 && bodySafe.getBoolean(body[i]) && fails.get(i) < MAX_FAILS && !done(i)) n++;
        return n;
    }

    /** A renewing water source of the build's own within reach of a look from here: fills an empty bucket. */
    private boolean refill() {
        if (b.count(ItemInfo.BUCKET) == 0) return false;
        var e = b.c.eye();
        int ex = (int) Math.floor(e.x), ey = (int) Math.floor(e.y), ez = (int) Math.floor(e.z);
        int best = -1; double bestD = 1e9;
        for (int dy = -5; dy <= 1; dy++) for (int dz = -4; dz <= 4; dz++) for (int dx = -4; dx <= 4; dx++) {
            int x = ex + dx, y = ey + dy, z = ez + dz;
            if (!renewing(x, y, z) || y + 0.9 > e.y) continue;
            double px = x + 0.5 - e.x, py = y + 0.5 - e.y, pz = z + 0.5 - e.z, dist = Math.sqrt(px * px + py * py + pz * pz);
            if (dist > 4.3 || dist >= bestD) continue;
            if (ray.cast(g, e.x, e.y, e.z, x + 0.5, y + 0.5, z + 0.5, dist)) continue;   // (a block in the way)
            best = g.idx(x, y, z); bestD = dist;
        }
        if (best < 0) return false;
        int x = g.xOf(best), y = g.yOf(best), z = g.zOf(best);
        double dx = x + 0.5 - e.x, dy = y + 0.5 - e.y, dz = z + 0.5 - e.z, hd = Math.sqrt(dx * dx + dz * dz);
        if (!b.hold(ItemInfo.BUCKET)) return false;
        b.c.look(hd < 1e-6 ? b.c.yaw() : Body.yawTo(dx, dz), (float) -Math.toDegrees(Math.atan2(dy, hd)));
        int had = b.count(ItemInfo.WATER_BUCKET);
        b.c.clickUse();
        b.tick();
        if (b.count(ItemInfo.WATER_BUCKET) > had) { refills++; if (b.verbose) b.log("pour: bucket filled at " + b.rel(x, y, z)); return true; }
        refillsFailed++;
        return false;
    }

    /** A water source with two water sources beside it and something holding below: taken, it comes back. */
    private boolean renewing(int x, int y, int z) {
        if (g.get(x, y, z) != water) return false;
        int below = g.get(x, y - 1, z);
        if (below != water && enterable(below)) return false;
        int n = 0;
        for (int d = 0; d < 4; d++) if (g.get(x + BuildState.DXH[d], y, z + BuildState.DZH[d]) == water) n++;
        return n >= 2;
    }

    /** Gets a filled bucket of the kind into the inventory: from a renewing source near by (water), or from the supply. */
    private boolean bucketFor(int kind) {
        int item = kind == Target.KIND_LAVA ? ItemInfo.LAVA_BUCKET : ItemInfo.WATER_BUCKET;
        if (item < 0) return false;
        if (b.count(item) > 0) return true;
        if (kind == Target.KIND_WATER && refill()) return true;
        if (b.inDepot(item) <= 0) return false;
        int want = Math.max(1, Math.min(Math.min(b.inDepot(item), pendingOf(kind)), Math.max(1, b.freeSlots() - 1)));
        want = Math.min(want, kind == Target.KIND_LAVA ? 12 : 8);
        Map<Integer, Integer> m = new LinkedHashMap<>();
        m.put(item, want);
        fetches++;
        b.fetchOnly = m;
        boolean was = b.restocking;
        b.restocking = true;
        try { b.restock0(g.oy); } finally { b.fetchOnly = null; b.restocking = was; }
        return b.count(item) > 0;
    }

    // ---- the phase
    /** Pours everything that can be poured. */
    /** The last {@link #run} left a stream and put up no temporary block for it: nothing of the pour's to clear away, and
     *  any way walked now may lead through the water. */
    boolean leftStream;

    void run() {
        if (t.fluid == null) return;
        leftStream = false;
        findBodies();
        IntArrayList cells = new IntArrayList();
        for (int i = 0; i < t.fluid.length; i++) {
            if (t.fluid[i] == 0) continue;
            if (done(i)) { doneAtStart++; continue; }
            if (body[i] < 0 || !bodySafe.getBoolean(body[i])) { unsafeCells++; continue; }
            cells.add(i);
        }
        if (b.verbose) { int us = 0; for (int k = 0; k < bodySafe.size(); k++) if (!bodySafe.getBoolean(k)) us++; b.log("pour: " + cells.size() + " cells to fill, " + unsafeCells + " left (they could flood), bodies " + bodySafe.size() + " (" + us + " not safe)"); }
        if (cells.isEmpty()) return;
        // water first (lava last: nothing walks near it after), bottom up, then nearest
        // temporary blocks to get to a stance are allowed (taken down after), never in a cell the fluid may be in
        IntOpenHashSet ban = new IntOpenHashSet();
        for (IntOpenHashSet f : bodyFlood) ban.addAll(f);
        for (int i = 0; i < t.wet.length; i++) if (t.wet[i] != 0) ban.add(g.idx(wx(i), wy(i), wz(i)));
        java.util.function.IntPredicate was = b.tempBan;
        b.tempBan = ban::contains;
        try {
            // a stream goes in from what the build leaves standing: a pillar put up for it has to be taken down
            // afterwards, and that way led through the stream
            boolean stream = false;
            for (int k = 0; k < bodyKind.size(); k++) if (bodyKind.getInt(k) == Target.KIND_WATER && runs(bodyCells.get(k))) stream = true;
            java.util.function.IntPredicate some = b.tempBan;
            // With no temporary block first. Only if that does not get there (the build ends where it ends: an iron farm's
            // villager pen) with them, and they are cleared by the usual clean-up afterwards. Not with scaffolding columns
            // not right above a fence or wall (no bridge can be leaned out over one, "bridge: lean failed")
            // and not right under a block (no pillar goes up under an open gate)
            boolean towers = b.towersOff;
            if (stream) {
                b.tempBan = j -> true;
                if (!walkToStream(cells)) {
                    b.unreachable.clear();   // (the places it could not get to with no block: asked again)
                    b.towersOff = true;
                    b.tempBan = j -> some != null && some.test(j)
                            || g.yOf(j) > g.y0 && StateInfo.anyTop[g.get(g.xOf(j), g.yOf(j) - 1, g.zOf(j))] > 22
                            || g.in(g.xOf(j), g.yOf(j) + 1, g.zOf(j)) && !StateInfo.air[g.get(g.xOf(j), g.yOf(j) + 1, g.zOf(j))];
                    walkToStream(cells);
                }
                b.tempBan = some;
            }
            long p0 = pours, s0 = b.scaffoldPlaced;
            if (stream) b.tempBan = j -> true;
            // the bridge or pillar it came by stays up from one pouring place to the next: taken down in between (goTo does
            // that once the main build is done) it left the bot below, with no temporary block allowed to get up again
            boolean rope = b.keepRope;
            if (stream) b.keepRope = true;
            try { pourCells(cells, Target.KIND_WATER); } finally { b.keepRope = rope; }
            b.tempBan = some;
            pourCells(cells, Target.KIND_LAVA);
            b.towersOff = towers;
            if (stream && pours > p0) settle();
            if (pours > p0 && b.scaffoldPlaced == s0 && b.scaffold.isEmpty()) for (int k = 0; k < bodyKind.size(); k++) if (bodyKind.getInt(k) == Target.KIND_WATER && runs(bodyCells.get(k))) leftStream = true;
        } finally { b.tempBan = was; }
        for (int k = 0; k < cells.size(); k++) if (!done(cells.getInt(k))) unreachedCells++;
        if (b.verbose) b.log("pour: done; pours=" + pours + " failed=" + poursFailed + " refills=" + refills + " fetches=" + fetches + " not filled=" + unreachedCells);
    }

    /** Pours the cells of one kind, bottom up, nearest first, until all are done or have failed MAX_FAILS times. */
    private void pourCells(IntArrayList cells, int kind) {
        scaf0 = b.scaffoldPlaced;
        for (int round = 0; round < 1000 && !b.timeShort(); round++) {
            if (b.scaffoldPlaced - scaf0 > SCAF_MAX) { if (b.verbose) b.log("pour: scaffolding budget spent (" + (b.scaffoldPlaced - scaf0) + " > " + SCAF_MAX + "), the rest stays dry"); break; }
            int pick = -1, py = Integer.MAX_VALUE, pd = Integer.MAX_VALUE, waiting = 0;
            for (int k = 0; k < cells.size(); k++) {
                int i = cells.getInt(k);
                if (kindOf(i) != kind || fails.get(i) >= MAX_FAILS || done(i)) continue;
                int x = wx(i), y = wy(i), z = wz(i);
                int w = g.get(x, y, z);
                if (isSourceCell(i) ? !(enterable(w) && (w == 0 || StateInfo.air[w] || (kind == Target.KIND_WATER ? StateInfo.water[w] : StateInfo.lava[w]))) : !(StateInfo.canon[w] == StateInfo.canon[t.ids[i]])) continue;   // (something else stands there)
                if (kind == Target.KIND_WATER && isSourceCell(i) && StateInfo.water[w] && aboutToRenew(x, y, z)) { waiting++; continue; }
                int d = Math.abs(x - b.cx()) + Math.abs(z - b.cz());
                if (y < py || (y == py && d < pd)) { pick = i; py = y; pd = d; }
            }
            if (pick < 0) {
                if (waiting == 0) break;
                for (int k = 0; k < 10; k++) b.tick();   // (flowing water between sources turns into a source)
                continue;
            }
            if (!pourOne(pick, kind)) { fails.addTo(pick, 1); poursFailed++; }
        }
    }

    /**
     * MCB_FLUIDS_EARLY (with MCB_FLUIDS): water and lava are poured while the build goes up, as soon as a body would stay in its
     * own cells on the world as it stands (its rim and floor are built) and every block that stands in it (waterlogged,
     * plants) is placed - before a roof or wall above shuts it in. Each body gets one try; what is left waits for the
     * pour phase at the end. Lava : looked at after every block placed, so that it goes in while its walls are one
     * layer high and there is still a place to pour from (an iron farm's lava lies under ten blocks of glass at the end);
     * no temporary block goes into its cells for the rest of the build, and the client's lava stop passes over it.
     */
    // (MCB_COUNTDECOR) cane is placed beside water only, and the end game does not come back to it after the last pour
    static final boolean EARLY = Sw.env("MCB_FLUIDS_EARLY") != null || mcb.build.StateInfo.COUNT_DECOR;
    private long earlyAt = Long.MIN_VALUE / 2, lavaAt = -1;
    /** Cells with lava poured early: no temporary block there again (it would take the source away). */
    private final IntOpenHashSet lavaIn = new IntOpenHashSet();
    private java.util.BitSet earlyDone;
    public long earlyPours, earlyBodies;

    /** Lava bodies not yet poured early, as boxes {x0, x1, top y, z0, z1, body}; null until the first {@link #early}. */
    private java.util.List<int[]> lavaBoxes;
    private boolean released;
    /** Cells the last picking passed over because of {@link #holds}. */
    int heldSkips;

    /** A cell that waits: above lava that is still to be poured, within 2 sideways (up there it would shut the pour out: the
     *  lava can only be seen over walls one layer high). */
    boolean holds(int x, int y, int z) {
        if (released || lavaBoxes == null) return false;
        for (int[] l : lavaBoxes)
            if (y > l[2] && x >= l[0] - 2 && x <= l[1] + 2 && z >= l[3] - 2 && z <= l[4] + 2 && !earlyDone.get(l[5])) { heldSkips++; return true; }
        return false;
    }

    /** Nothing but held cells is left: they are built after all, and the pour at the end does what it can. */
    void release() {
        released = true;
        if (b.verbose) b.log("pour: held cells released");
    }

    /** Called from the main loop: pours the bodies that are ready (water every 32 blocks placed, lava after every one). */
    void early() {
        if (t.fluid == null || b.timeShort()) return;
        boolean waterDue = b.placed - earlyAt >= 32, lavaDue = b.placed != lavaAt;
        if (!waterDue && !lavaDue) return;
        if (waterDue) earlyAt = b.placed;
        lavaAt = b.placed;
        if (body == null) { findBodies(); earlyDone = new java.util.BitSet(); }
        if (lavaBoxes == null) {
            lavaBoxes = new java.util.ArrayList<>();
            for (int id = 0; id < bodyKind.size(); id++) {
                if (bodyKind.getInt(id) != Target.KIND_LAVA) continue;
                int[] l = {Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, id};
                for (int i : bodyCells.get(id)) { l[0] = Math.min(l[0], wx(i)); l[1] = Math.max(l[1], wx(i)); l[2] = Math.max(l[2], wy(i)); l[3] = Math.min(l[3], wz(i)); l[4] = Math.max(l[4], wz(i)); }
                lavaBoxes.add(l);
            }
        }
        for (int id = 0; id < bodyKind.size(); id++) {
            int kind = bodyKind.getInt(id);
            if (earlyDone.get(id) || !(kind == Target.KIND_WATER ? waterDue : lavaDue)) continue;
            int[] cells = bodyCells.get(id);
            boolean pending = false, blocks = true;
            for (int i : cells) {
                if (t.fluid[i] != 0 && !done(i)) pending = true;
                if (t.ids[i] != 0 && b.needs(g.idx(wx(i), wy(i), wz(i)))) blocks = false;
            }
            if (!pending) { earlyDone.set(id); continue; }
            // water the plan shows running waits for the pour after the clean-up: poured in the middle of the
            // build, the way back led through the stream and the client paused "in water" (an iron farm)
            if (kind == Target.KIND_WATER && runs(cells)) continue;
            if (!blocks) continue;
            IntOpenHashSet flood = new IntOpenHashSet();
            String why = simulate(kind, cells, flood, true);
            if (why != null) continue;
            earlyBodies++;
            bodyFlood.set(id, flood);
            IntArrayList todo = new IntArrayList();
            for (int i : cells) if (t.fluid[i] != 0 && !done(i)) todo.add(i);
            if (b.verbose) b.log("pour early: body " + id + ", " + todo.size() + " cells");
            IntOpenHashSet ban = new IntOpenHashSet();
            for (int i : cells) ban.add(g.idx(wx(i), wy(i), wz(i)));
            ban.addAll(flood);
            // (no temporary block in the water while it is poured; afterwards the main build is as free as before - a
            // ban kept for the rest of the build left scaffolding it could not take down: dev43 guard 129 -> 119)
            java.util.function.IntPredicate was = b.tempBan;
            b.tempBan = ban::contains;
            long p0 = pours;
            if (Trace.sink != null) Trace.sink.event(b.ticks, "phase", Trace.NO, 0, 0, "pour early");
            try { pourCells(todo, kind); } finally { b.tempBan = was; }
            earlyDone.set(id);   // (only now: the bot places blocks as it walks, and what holds() keeps back must stay back till the fluid is in)
            if (kind == Target.KIND_LAVA) {
                if (lavaIn.isEmpty()) { java.util.function.IntPredicate prev = was; b.tempBan = prev == null ? lavaIn::contains : j -> prev.test(j) || lavaIn.contains(j); }
                lavaIn.addAll(flood);
            }
            earlyPours += pours - p0;
            for (int k = 0; k < todo.size(); k++) fails.remove(todo.getInt(k));   // (the end pass tries again)
            if (Trace.sink != null) Trace.sink.event(b.ticks, "phase", Trace.NO, 0, 0, "main");
            return;   // (one body per call: the main loop gets on in between)
        }
    }

    /** The main building is through: every body that is walled in by now is poured, however few blocks went in since the last
     *  look (a cane row of 34 blocks was looked at once, before its walls stood, and its canes had no water to stand by). */
    void earlyRest() {
        if (t.fluid == null) return;
        for (int n = body == null ? 1 : bodyKind.size(); n >= 0; n--) {
            long had = earlyBodies;
            earlyAt = b.placed - 32;
            early();
            if (earlyBodies == had) return;
        }
    }

    /** Walks to where the first stream can be poured from, without pouring. True if there (or there is no stream). */
    private boolean walkToStream(IntArrayList cells) {
        for (int k = 0; k < cells.size(); k++) {
            int i = cells.getInt(k);
            if (kindOf(i) == Target.KIND_WATER && body[i] >= 0 && runs(bodyCells.get(body[i])) && !done(i)) return getInPlace(i, body[i]);
        }
        return true;
    }

    static final int SETTLE_QUIET = 12, SETTLE_MAX = 160;
    public long settleTicks;
    /** Waits where the bot stands until the poured stream runs no further (a cell every 5 ticks): a way planned before that leads
     *  through cells that are dry now and wet when the bot gets there (an iron farm, 3 of 3: under its gates, "in water"). */
    private void settle() {
        int had = wetCells(), quiet = 0;
        for (int k = 0; k < SETTLE_MAX && quiet < SETTLE_QUIET && !b.c.dead(); k++) {
            b.tick();
            settleTicks++;
            int now = wetCells();
            quiet = now == had ? quiet + 1 : 0;
            had = now;
        }
        if (b.verbose) b.log("pour: waited for the stream; ticks=" + settleTicks + " wet cells=" + had);
    }
    private int wetCells() {
        int n = 0;
        for (char s : g.cur) if (s != 0 && StateInfo.water[s]) n++;
        return n;
    }

    /** The body has flowing cells in the plan: poured, it is a stream, not a pool in its own cells. */
    private boolean runs(int[] cells) {
        for (int i : cells) if (t.fluid[i] == 0 && t.ids[i] == 0) return true;   // (wet, no source and no block: flowing)
        return false;
    }

    /** Flowing water with two sources beside it and something holding below: it becomes a source by itself. */
    private boolean aboutToRenew(int x, int y, int z) {
        int below = g.get(x, y - 1, z);
        if (below != water && enterable(below)) return false;
        int n = 0;
        for (int d = 0; d < 4; d++) if (g.get(x + BuildState.DXH[d], y, z + BuildState.DZH[d]) == water) n++;
        return n >= 2;
    }

    private boolean pourOne(int i, int kind) {
        int item = kind == Target.KIND_LAVA ? ItemInfo.LAVA_BUCKET : ItemInfo.WATER_BUCKET;
        if (!bucketFor(kind)) { fails.put(i, MAX_FAILS); if (b.verbose) b.log("pour: no " + ItemInfo.name(item)); return false; }
        if (!getInPlace(i, body[i])) { fails.put(i, MAX_FAILS); return false; }
        if (!b.hold(item)) return false;
        if (!b.c.onGround()) b.settle();
        var e = b.c.eye();
        if (!clearOf(body[i], b.cx(), b.cy(), b.cz()) || !findAim(i, e.x, e.y, e.z) || !aimHolds(i)) return false;
        b.c.look(yaw, pitch);
        b.c.clickUse();
        b.tick();
        int x = wx(i), y = wy(i), z = wz(i);
        int w = g.get(x, y, z);
        boolean ok = done(i) || (kind == Target.KIND_WATER ? StateInfo.water[w] : StateInfo.lava[w]);
        if (ok) { pours++; if (b.verbose) b.log("pour " + ItemInfo.name(item) + " into " + b.rel(x, y, z) + " -> " + StateInfo.name(w)); }
        return ok;
    }

    String stats() { return "pours:" + pours + ",pourFail:" + poursFailed + ",refills:" + refills + ",refillFail:" + refillsFailed + ",bucketTrips:" + fetches + ",fluidUnsafe:" + unsafeCells + ",fluidUnfilled:" + unreachedCells + ",earlyPours:" + earlyPours + ",earlyBodies:" + earlyBodies; }
}
