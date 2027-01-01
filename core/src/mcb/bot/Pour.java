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
    public long pours, poursFailed, refills, refillsFailed, fetches, unsafeCells, unreachedCells, unreachedLava, doneAtStart;   // (unreachedLava: how many of unreachedCells are lava)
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
            for (int i = 0; i < StateInfo.N; i++) { String n = StateInfo.name(i); l[i] = n != null && n.contains("waterlogged=") && !n.contains("type=double"); }   // (a double slab takes no water: SlabBlock.canPlaceLiquid)
            loggable = l;
            boolean[] f = new boolean[StateInfo.N];
            for (int i = 0; i < StateInfo.N; i++) { String n = StateInfo.blockName[i]; f[i] = n != null && n.endsWith("_fence_gate"); }
            gate = f;
        }
    }

    /** A bucket of water goes into this block itself. */
    static boolean holdsWater(int state) { return loggable[state]; }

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

    /** MCB_FLUIDS_WETSIDES: in the flood forecast a waterlogged block over an open cell runs to the sides too, as in the game. Such a
     *  body is left dry (water that runs out at an edge is not poured). On by default. (Not final: for tests.) */
    static boolean WET_SIDES = Sw.env("MCB_FLUIDS_WETSIDES") != null;
    /** Poured, the cell sends its fluid to the sides also where the one below is open: a source, and (WET_SIDES) a waterlogged block, which is one
     *  too. Not one that fills its cell (leaves, a grate): no water comes out of it (FlowingFluid.canPassThroughWall), it is judged as it was. */
    private boolean runsLikeASource(int i) { return isSourceCell(i) || WET_SIDES && t.fluid[i] != 0 && !StateInfo.fullCube[t.fluid[i]]; }

    /** Can fluid run into a cell holding w? Air, a fluid, or a block without collision that flowing fluid washes away
     *  (not one that holds water itself, nor a ladder: those stop it). */
    static boolean enterable(int w) {
        return w == 0 || StateInfo.air[w] || StateInfo.fluid[w] || (StateInfo.noCollision[w] && !loggable[w] && !gate[w] && !StateInfo.climbable[w]);
    }
    /** MCB_FLUIDS_STRICT: poured fluid may run only into cells the schematic shows wet (else also into the build's air). */
    static final boolean STRICT = Sw.env("MCB_FLUIDS_STRICT") != null;
    /** Where the bot has poured lava no way of its leads through the cells the lava will reach, dry as they may still be. */
    static final boolean KEEP_OUT = Sw.env("MCB_FLUIDS_KEEPOUT") != null;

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
            // what falls does not run sideways (FlowingFluid.spread: to the sides goes a source, or what cannot go down): the
            // forecast let a stream coming down spread in the air on every level, and a whole room counted as flooded
            boolean falls = !(inBox(x, y, z) && runsLikeASource(ti(x, y, z))) && y > g.oy && (enterable(g.get(x, y - 1, z)) || inBox(x, y - 1, z) && t.wet[ti(x, y - 1, z)] == kind && t.fluid[ti(x, y - 1, z)] == 0);
            for (int d = 0; d < 6 && why == null; d++) {
                if (d == 1 || falls && d > 1) continue;   // (fluid does not run up)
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

    /** A fence: a click on it does something only with a lead in hand, a bucket goes through to the water. */
    private static boolean lead(int s) { String n = StateInfo.blockName[s]; return n != null && n.endsWith("_fence"); }
    /** A block of the plan that is to hold water, and that the bucket may be used on as it is (a trapdoor would swing: not yet). */
    private static boolean ownUse(int s) { return lead(s); }

    /** MCB_FLUIDS_HATCH: a trapdoor that opens by hand is filled too: opened, the bucket emptied against the block beside or under
     *  it (the water goes into the trapdoor's cell), closed again. Before, it stayed dry, and the cane beside it never stood (d426c142).
     *  (Not final: for tests.) */
    static boolean HATCH = Sw.env("MCB_FLUIDS_HATCH") != null;
    private static final int CLICK = 1, FILL = 2;
    /** What {@link #findAim} looks for while a trapdoor is filled: the trapdoor itself (CLICK), or the face of a neighbour towards its cell (FILL); else 0. */
    private int hatch;

    /** Does cell i hold a trapdoor that is filled by opening it? Not where something stands on it that might lose its hold. */
    private boolean isHatch(int i) {
        if (!HATCH || isSourceCell(i) || kindOf(i) != Target.KIND_WATER || !StateInfo.handTrapdoor[t.ids[i]]) return false;
        int up = g.get(wx(i), wy(i) + 1, wz(i));
        return up == 0 || StateInfo.air[up] || StateInfo.fullCube[up];
    }

    /** Fills the trapdoor in cell i. True if it is wet and stands as the plan has it; whatever happens in between, it is closed again. */
    private boolean pourHatch(int i) {
        int x = wx(i), y = wy(i), z = wz(i);
        int planned = g.get(x, y, z);
        boolean shut = StateInfo.rung[planned] != 2;
        if (shut && !swing(i)) return false;
        try {
            hatch = FILL;
            if (!getInPlace(i, body[i]) || !b.hold(ItemInfo.WATER_BUCKET)) return false;
            var e = b.c.eye();
            if (!findAim(i, e.x, e.y, e.z) || !aimHolds(i)) return false;
            b.c.look(yaw, pitch);
            clickBucket(i, ItemInfo.WATER_BUCKET);
        } finally {
            hatch = 0;
            if (shut && StateInfo.rung[g.get(x, y, z)] == 2 && !swing(i) && b.verbose) b.log("pour: trapdoor at " + b.rel(x, y, z) + " left open");
        }
        if (!done(i)) return false;
        pours++;
        if (b.verbose) b.log("pour water_bucket into " + b.rel(x, y, z) + " -> " + StateInfo.name(g.get(x, y, z)));
        return true;
    }

    /** The client empties the bucket at once, but the water in a block that holds it (SimpleWaterloggedBlock.placeLiquid) comes from
     *  the server only: one tick later the cell looked dry, and the next full bucket went into the same trapdoor (scene cane-beside-wet-trapdoors). */
    private static final int LAND_TICKS = 20;

    /** Empties the bucket in the hand into cell i, aimed at already, and waits for the water if the bucket did go out. */
    private void clickBucket(int i, int item) {
        int had = b.count(item);
        b.c.clickUse();
        b.tick();
        if (isSourceCell(i)) return;   // (the client puts a source there itself)
        for (int k = 0; k < LAND_TICKS && !done(i) && b.count(item) < had; k++) b.tick();
    }

    /** MCB_POURSTAND (off). On its way the bot lets go of the sneak key, and for a tick its eye is still where a crouching player's is. The look worked out from there goes over the edge of a slab
     *  for the player that stands up in the same tick: the water landed on top of the slab, the next bucket filled it, and the first ran over the garden for the rest of the build (5e9c9036). */
    static boolean STAND = Sw.env("MCB_POURSTAND") != null;
    void stand() {
        if (!STAND) return;
        for (int k = 0; k < 5 && (b.c.sneaking() || b.c.eye().y - b.c.y() <= 1.5); k++) { b.c.sneak(false); b.tick(); }
    }

    /** One click on the trapdoor in cell i; true if it swung. */
    private boolean swing(int i) {
        int x = wx(i), y = wy(i), z = wz(i), was = g.get(x, y, z);
        hatch = CLICK;
        try {
            if (!getInPlace(i, body[i])) return false;
            b.c.look(yaw, pitch);
            b.c.clickUse();
            b.tick();
            if (g.get(x, y, z) == was) b.tick();
            return g.get(x, y, z) != was;
        } finally { hatch = 0; }
    }

    /**
     * The bot built the pool from the inside and stands in it, its walls too high to jump: no temporary block may go where the water
     * goes, so no place on the rim was reached and the whole pool stayed dry. It climbs out first, with a block or two, and takes
     * them away again from the rim, by hand and without putting up anything new.
     */
    private void climbOut(IntArrayList cells, int only) {
        if (!b.c.onGround()) b.settle();
        int id = -1;
        for (int k = 0; k < bodyFlood.size() && id < 0; k++) if ((only < 0 ? bodySafe.getBoolean(k) : k == only) && !clearOf(k, b.cx(), b.cy(), b.cz())) id = k;
        if (id < 0) return;
        b.unreachable.clear();   // (what could not be got to under the ban)
        int tried = 0;
        boolean out = false;
        for (int k = cells.size() - 1; k >= 0 && tried < 4 && !out; k--) {   // (the top layer first: seen from the rim)
            int i = cells.getInt(k);
            if (body[i] != id || !isSourceCell(i) && t.fluid[i] == 0) continue;
            tried++;
            out = getInPlace(i, id);
        }
        boolean rope = b.keepRope, nav = b.noScaffoldNav;
        b.rope.clear();
        b.keepRope = true; b.noScaffoldNav = true;
        int left = 0;
        try {
            // from where it stands on the rim, top first; a walk for one would lead back into the pool
            int[] mine = b.scaffold.toIntArray();
            java.util.Arrays.sort(mine);
            for (int pass = 0; pass < 2; pass++) for (int k = mine.length - 1; k >= 0; k--) {
                int c = mine[k];
                if (!bodyFlood.get(id).contains(c) || !b.scaffold.contains(c)) continue;
                b.settle();
                var e = b.c.eye();
                int x = g.xOf(c), y = g.yOf(c), z = g.zOf(c);
                if (b.findBreak(x, y, z, e.x, e.y, e.z, b.click)) b.breakBlock(x, y, z, b.click.ax, b.click.ay, b.click.az, 80);
            }
            for (int c : mine) if (bodyFlood.get(id).contains(c) && b.scaffold.contains(c) && !b.removeScaffold(c)) left++;
        } finally { b.keepRope = rope; b.noScaffoldNav = nav; }
        b.unreachable.clear();
        if (b.verbose) b.log("pour: climbed out of body " + id + ": " + out + ", temporary blocks left in it " + left);
        // (poured round them the water would wash over what still has to go: the body waits for the clean-up. Not in the last pour, which
        // nothing follows: there one dry cell is better than a dry pool)
        if (out && left > 0 && !last) bodySafe.set(id, false);
    }

    // ---- aiming
    float yaw, pitch;

    /** A look from the eye (ex,ey,ez) whose bucket use fills target cell i; sets yaw, pitch. */
    private boolean findAim(int i, double ex, double ey, double ez) {
        int x = wx(i), y = wy(i), z = wz(i);
        boolean src = isSourceCell(i) || hatch == FILL;
        if (hatch != 0 && ey > y + 1 && Math.abs(ex - x - 0.5) < 0.8 && Math.abs(ez - z - 0.5) < 0.8) return false;   // (it stands on the trapdoor)
        for (int d = 0; d < (src ? 6 : 1); d++) {
            // src: the block N beside the cell, clicked on its face towards the cell; else the block itself
            int nx = src ? x + Body.DX[d] : x, ny = src ? y + Body.DY[d] : y, nz = src ? z + Body.DZ[d] : z;
            int ns = g.get(nx, ny, nz);
            if (ns == 0 || StateInfo.air[ns] || !Ray.hasOutline(ns) || (StateInfo.interactive[ns] && !(src ? lead(ns) : ownUse(ns) || hatch == CLICK))) continue;
            // (water would go into a block that can hold it; one that is waterlogged already takes the bucket too, and nothing comes of it)
            if (src && (StateInfo.fluid[ns] || (kindOf(i) == Target.KIND_WATER && loggable[ns] && !sneakAim))) continue;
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
                        if (sneakThere && !aimHolds(i)) continue;   // (thin posts and plates: the game's own ray meets another one)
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
        if (!isSourceCell(i) && hatch != FILL) return h.x == x && h.y == y && h.z == z;
        return h.x + Hit.DX[h.face] == x && h.y + Hit.DY[h.face] == y && h.z + Hit.DZ[h.face] == z;
    }

    /** The way led over a gap (a jump counts as one way only) and the bot saw no way back: once more by a way without a jump. With
     *  MCB_WATERMOVE a channel is jumped that was walked round before, and no tower behind it was climbed any more. */
    private boolean withoutAJump(BuildState.Stance st) {
        boolean jump = false;
        for (int k = 1; k < b.nav.length && !jump; k++) jump = b.nav.move[k] == Nav.GAP;
        if (!jump || !b.nav.gapOn || !b.goToWhy.startsWith("trap")) return false;
        b.nav.gapOn = false;
        try { return b.goTo(st); } finally { b.nav.gapOn = true; }
    }

    /** MCB_POUROUT: see outWithItFull. (Not final: the unit tests set it.) */
    static boolean POUROUT = Sw.env("MCB_POUROUT") != null;
    /** (MCB_POUROUT) A body is poured during the main building: a spot counts only if the bot gets away from it with that body full. What was found for the spots asked about (2 yes, 1 no). */
    private boolean askOut;
    private final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap outOk = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
    /** (MCB_POUROUT) Does the bot get away from this spot with the whole body poured? A pour is a block like any other to a bot in a shaft: with the water in, no column goes up there any more
     *  (ec90a672: it poured beside its head at the bottom of a shaft, and stayed there). Shut in without the water already: then it is not the water that does it. */
    private boolean outWithItFull(int bid, int x, int y, int z) {
        if (!askOut || !g.in(x, y, z)) return true;
        int at = g.idx(x, y, z), known = outOk.get(at);
        if (known > 0) return known == 2;
        int full = bodyKind.getInt(bid) == Target.KIND_LAVA ? lava : water, n = 0;
        int[] cells = bodyCells.get(bid), ci = new int[cells.length];
        char[] was = new char[cells.length];
        boolean usable = b.witnessUsable, learn = b.witnessLearn, ok;
        for (int i : cells) {
            int cx = wx(i), cy = wy(i), cz = wz(i), k = g.idx(cx, cy, cz), w = g.cur[k];
            if (StateInfo.fluid[w] || !(enterable(w) || loggable[w] && g.stand16(cx, cy, cz) >= 0)) continue;
            ci[n] = k; was[n++] = (char) w;
            g.cur[k] = (char) full;
        }
        b.witnessUsable = b.witnessLearn = false;
        try {
            try { ok = b.wayOut(x, y, z); } finally { for (int k = n - 1; k >= 0; k--) g.cur[ci[k]] = was[k]; }
            if (!ok && !b.wayOut(x, y, z)) ok = true;
        } finally { b.witnessUsable = usable; b.witnessLearn = learn; }
        outOk.put(at, ok ? 2 : 1);
        return ok;
    }

    /** Goes where a look fills cell i (if not there already); true if the bot stands there and is aimed. */
    private boolean getInPlace(int i, int bid) {
        stand();
        var e = b.c.eye();
        if (b.c.onGround() && clearOf(bid, b.cx(), b.cy(), b.cz()) && outWithItFull(bid, b.cx(), b.cy(), b.cz()) && findAim(i, e.x, e.y, e.z) && aimHolds(i)) return true;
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
            if (!outWithItFull(bid, cx[k], cy[k], cz[k])) { if (b.verbose) b.log("pour: no way back from " + b.rel(cx[k], cy[k], cz[k])); continue; }
            if (!b.route(cx[k], cy[k], cz[k], 6000)) { if (b.verbose) b.log("pour: no way to " + b.rel(cx[k], cy[k], cz[k])); continue; }
            BuildState.Stance st = new BuildState.Stance(); st.x = cx[k]; st.y = cy[k]; st.z = cz[k];
            if (!b.goTo(st) && !withoutAJump(st)) { if (b.verbose) b.log("pour: did not get to " + b.rel(cx[k], cy[k], cz[k])); continue; }
            if (!b.c.onGround()) b.settle();
            stand();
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
        if (b.count(ItemInfo.BUCKET) == 0 || b.count(ItemInfo.BUCKET) > 1 && b.freeSlots() == 0) return false;   // (a full one needs a slot of its own)
        var e = b.c.eye();
        int ex = (int) Math.floor(e.x), ey = (int) Math.floor(e.y), ez = (int) Math.floor(e.z);
        int best = -1; double bestD = 1e9;
        for (int dy = -5; dy <= 1; dy++) for (int dz = -4; dz <= 4; dz++) for (int dx = -4; dx <= 4; dx++) {
            int x = ex + dx, y = ey + dy, z = ez + dz;
            if (!renewing(x, y, z) || y + 0.9 > e.y) continue;
            double dist = seesSource(e.x, e.y, e.z, x, y, z);
            if (dist < 0 || dist >= bestD) continue;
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

    /** How far off the source at (x,y,z) is for an empty bucket used from the eye, or -1: too far, a block before it, or another
     *  source before it (the bucket takes the first source on the look: aimed at the layer below, it took out what had just
     *  been poured above it, again and again). */
    private double seesSource(double ex, double ey, double ez, int x, int y, int z) {
        double px = x + 0.5 - ex, py = y + 0.5 - ey, pz = z + 0.5 - ez, dist = Math.sqrt(px * px + py * py + pz * pz);
        if (dist > 4.3 || ray.cast(g, ex, ey, ez, x + 0.5, y + 0.5, z + 0.5, dist)) return -1;
        for (double s = 0; s < dist; s += 0.02) {
            double ay = ey + py * s / dist;
            int cx = (int) Math.floor(ex + px * s / dist), cy = (int) Math.floor(ay), cz = (int) Math.floor(ez + pz * s / dist);
            if (cx == x && cy == y && cz == z) return dist;
            if (g.get(cx, cy, cz) == water && ay - cy < 0.9) return -1;
        }
        return dist;
    }

    static final int REFILL_WAIT = 20;
    /** The supply has no more water: with the empty buckets (the clean-up put them back into the chest) to a renewing source of the
     *  build's own, and up to n are filled there. A build with 16 buckets for 158 sources stopped after 22. True with a full one in the bag. */
    private boolean fillTo(int n) {
        if (DRY_STOP && allDry()) return false;
        boolean got = fillWalk(n);
        if (got) forgetDry();
        return got;
    }
    /** A source that gave no water in {@link #REFILL_WAIT} ticks, and a stand no way leads to, are not tried a second time; the next ones are, and with
     *  none left no cell asks any more. All of it is forgotten with every pour, every bucket filled, a new round, and when the plan's pools have more or
     *  fewer sources to take from. 2c92a1eb went to the same place for each of 562 dry cells and pool rows, some 240 ticks each: most of its build time.
     *  MCB_DRYSTOP=off: every cell asks. */
    static final boolean DRY_STOP = Sw.env("MCB_DRYSTOP") != null;
    private final IntOpenHashSet dryAt = new IntOpenHashSet(), noWayTo = new IntOpenHashSet();
    /** Nothing was left to try at the last walk for water. */
    private boolean dry;
    private long dryPours, dryRows;
    private int drySources, noBuckets;
    private void forgetDry() { dryAt.clear(); noWayTo.clear(); dry = false; noBuckets = 0; }
    private boolean allDry() {
        int n = 0;
        for (int i = 0; i < t.wet.length; i++) if (t.wet[i] == Target.KIND_WATER && body[i] >= 0 && renewing(wx(i), wy(i), wz(i))) n++;
        if (n != drySources || pours != dryPours || rowsPoured != dryRows) { forgetDry(); drySources = n; dryPours = pours; dryRows = rowsPoured; }
        return dry;
    }

    private boolean fillWalk(int n) {
        boolean any = false;
        for (int i = 0; i < t.wet.length && !any; i++) any = t.wet[i] == Target.KIND_WATER && body[i] >= 0 && renewing(wx(i), wy(i), wz(i));
        if (!any) return false;
        int full = b.count(ItemInfo.WATER_BUCKET), lack = n - full - b.count(ItemInfo.BUCKET);
        if (lack > 0 && b.inDepot(ItemInfo.BUCKET) + b.inDepot(ItemInfo.WATER_BUCKET) > 0) {
            Map<Integer, Integer> m = new LinkedHashMap<>();
            // (a trip puts back what it was not sent for)
            int more = Math.min(n - full, b.inDepot(ItemInfo.WATER_BUCKET));
            m.put(ItemInfo.WATER_BUCKET, full + more);
            m.put(ItemInfo.BUCKET, n - full - more);
            m.put(b.scaffoldItem, 64);
            fetch(m);
            // (three trips that brought not even an empty one: the next will not either)
            if (b.count(ItemInfo.BUCKET) + b.count(ItemInfo.WATER_BUCKET) > 0) noBuckets = 0; else if (++noBuckets >= 3) dry = true;
        }
        for (int k = 0; k < 3 && b.count(ItemInfo.WATER_BUCKET) < n && refillWalk(n); k++) { }
        return b.count(ItemInfo.WATER_BUCKET) > 0;
    }

    /**
     * MCB_TRIPONCE: a trip to the supply that took no tick and brought nothing (no way to the chests was found) is not tried again for the same things from the same place in the
     * same tick: nothing can have changed. Every dry row and cell asked again otherwise, and each search ran to its end: 1daa8cc1 (client) stood in its own empty pool, and 1,900
     * trips in vain went on for ten minutes without a tick.
     */
    static boolean TRIP_ONCE = Sw.env("MCB_TRIPONCE") != null;
    private long vainTick = -1;
    private int vainAt;
    private java.util.Set<Integer> vainFor;
    /** Trips asked for once more after such a one (with the switch: not made). */
    long sameTrips;

    private void fetch(Map<Integer, Integer> m) {
        int at = java.util.Objects.hash(b.cx(), b.cy(), b.cz());
        if (vainTick == b.ticks && vainAt == at && m.keySet().equals(vainFor)) {
            sameTrips++;
            if (TRIP_ONCE) return;
        }
        fetches++;
        long t0 = b.ticks;
        b.fetchOnly = m;
        boolean was = b.restocking;
        b.restocking = true;
        try { b.restock0(g.oy); } finally { b.fetchOnly = null; b.restocking = was; }
        vainTick = b.ticks == t0 ? t0 : -1;   // (nothing gets into the bag without a tick)
        vainAt = at;
        vainFor = new java.util.HashSet<>(m.keySet());
    }

    /** No renewing source in reach from here: walks to where one is (the build's own water, poured before), and fills buckets there
     *  until n full ones are in the bag; a source taken comes back within some ticks. */
    private boolean refillWalk(int n) {
        if (b.count(ItemInfo.BUCKET) == 0) return false;
        if (DRY_STOP && b.count(ItemInfo.BUCKET) > 1 && b.freeSlots() == 0) return false;   // (no slot for a full one: the source is not to blame)
        java.util.List<int[]> at = new java.util.ArrayList<>();
        for (int i = 0; i < t.wet.length; i++) {
            if (t.wet[i] != Target.KIND_WATER || body[i] < 0 || !renewing(wx(i), wy(i), wz(i))) continue;
            int x = wx(i), y = wy(i), z = wz(i);
            for (int[] o : BuildState.RING) for (int dy : Stances.DYS) {
                int sx = x + o[0], sy = y + dy, sz = z + o[1];
                if (!g.in(sx, sy, sz)) continue;
                int h = g.stand16(sx, sy, sz);
                if (h < 0 || b.badStand.contains(g.idx(sx, sy, sz)) || !clearOf(body[i], sx, sy, sz)) continue;
                int d = Math.abs(sx - b.cx()) + Math.abs(sz - b.cz()) + 3 * Math.abs(sy - b.cy());
                at.add(new int[] {d, sx, sy, sz, x, y, z, h});
            }
        }
        at.sort((p, q) -> Integer.compare(p[0], q[0]));
        int tries = 0;
        for (int[] a : at) {
            int src = g.idx(a[4], a[5], a[6]), at0 = g.idx(a[1], a[2], a[3]);
            if (DRY_STOP && (dryAt.contains(src) || noWayTo.contains(at0))) continue;
            if (seesSource(a[1] + 0.5, a[2] + a[7] / 16.0 + 1.62, a[3] + 0.5, a[4], a[5], a[6]) < 0) continue;
            if (++tries > 4) return false;
            BuildState.Stance st = new BuildState.Stance(); st.x = a[1]; st.y = a[2]; st.z = a[3];
            if (!b.route(st.x, st.y, st.z, 6000) || !b.goTo(st)) { noWayTo.add(at0); continue; }
            if (!b.c.onGround()) b.settle();
            boolean got = false;
            for (int w = 0; w < REFILL_WAIT && b.count(ItemInfo.WATER_BUCKET) < n && b.count(ItemInfo.BUCKET) > 0; ) {
                if (refill()) { got = true; w = 0; } else { b.tick(); w++; }
            }
            if (got) return true;
            dryAt.add(src);
        }
        dry = true;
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
        if (b.inDepot(item) <= 0) return kind == Target.KIND_WATER && fillTo(Math.max(1, Math.min(8, pendingOf(kind))));
        // (not by the free slots: the trip puts back what it does not call for. With a full bag it went for every bucket by itself:
        // one build: 14 trips for 17 sources)
        int want = Math.max(1, Math.min(b.inDepot(item), pendingOf(kind)));
        want = Math.min(want, kind == Target.KIND_LAVA ? 12 : 8);
        Map<Integer, Integer> m = new LinkedHashMap<>();
        m.put(item, want);
        fetch(m);
        return b.count(item) > 0;
    }

    // ---- the phase
    /** Pours everything that can be poured. */
    /** The last {@link #run} left a stream and put up no temporary block for it: nothing of the pour's to clear away, and
     *  any way walked now may lead through the water. */
    boolean leftStream;

    void run() { run(true); }

    /** No other pour follows this one. */
    private boolean last;
    /** last: at the end of the build; else before the clean-up, and what is left dry has another turn. */
    void run(boolean last) {
        this.last = last;
        forgetDry();
        if (t.fluid == null) return;
        leftStream = false;
        findBodies();
        IntArrayList cells = new IntArrayList();
        for (int i = 0; i < t.fluid.length; i++) {
            if (t.fluid[i] == 0) continue;
            if (done(i)) { doneAtStart++; continue; }
            if (body[i] < 0 || !bodySafe.getBoolean(body[i])) { unsafeCells++; continue; }
            if (!last && Fail.LAVALATE && kindOf(i) == Target.KIND_LAVA && openAbove(bodyCells.get(body[i]))) continue;
            cells.add(i);
        }
        if (b.verbose) { int us = 0; for (int k = 0; k < bodySafe.size(); k++) if (!bodySafe.getBoolean(k)) us++; b.log("pour: " + cells.size() + " cells to fill, " + unsafeCells + " left (they could flood), bodies " + bodySafe.size() + " (" + us + " not safe)"); }
        if (cells.isEmpty()) return;
        // what failed in the pour before the clean-up is tried again: the ways and looks are others without the temporary blocks
        if (!fails.isEmpty()) { fails.clear(); b.unreachable.clear(); b.badStand.clear(); }
        climbOut(cells, -1);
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
            // (also with the stream in already: what can be had without a temporary block is, and none has to be taken down beside running water)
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
            pourRows(cells, false);
            long p0 = pours, s0 = b.scaffoldPlaced;
            if (stream) b.tempBan = j -> true;
            // the bridge or pillar it came by stays up from one pouring place to the next: taken down in between (goTo does
            // that once the main build is done) it left the bot below, with no temporary block allowed to get up again
            boolean rope = b.keepRope;
            if (stream) b.keepRope = true;
            try { pourCells(cells, Target.KIND_WATER); } finally { b.keepRope = rope; }
            b.tempBan = some;
            pourRows(cells, true);   // (what the usual way left dry)
            if (stream) { b.towersOff = towers; pourBesideStream(cells); }
            pourCells(cells, Target.KIND_LAVA);
            b.towersOff = towers;
            if (stream && pours > p0) settle();
            if (pours > p0 && b.scaffoldPlaced == s0 && b.scaffold.isEmpty()) for (int k = 0; k < bodyKind.size(); k++) if (bodyKind.getInt(k) == Target.KIND_WATER && runs(bodyCells.get(k))) leftStream = true;
        } finally { b.tempBan = was; }
        for (int k = 0; k < cells.size(); k++) {
            int i = cells.getInt(k);
            if (done(i)) continue;
            unreachedCells++;
            if (kindOf(i) == Target.KIND_LAVA) unreachedLava++;
            if (b.verbose) b.log("pour: not filled: " + (kindOf(i) == Target.KIND_LAVA ? "lava" : "water") + " at " + b.rel(wx(i), wy(i), wz(i)));
        }
        if (b.verbose) b.log("pour: done; pours=" + pours + " failed=" + poursFailed + " refills=" + refills + " fetches=" + fetches + " (the same again: " + sameTrips + ") not filled=" + unreachedCells);
    }

    /** What belongs to no stream and stayed dry while no temporary block was allowed for the stream's sake: once more, with them (a
     *  waterlogged fence four blocks up stayed dry for a cobblestone generator elsewhere in the plan). After the stream, not before it: a pool
     *  filled first may lie across the way to the stream. */
    private void pourBesideStream(IntArrayList cells) {
        IntArrayList rest = new IntArrayList();
        for (int k = 0; k < cells.size(); k++) { int i = cells.getInt(k); if (kindOf(i) == Target.KIND_WATER && !runs(bodyCells.get(body[i])) && !done(i)) rest.add(i); }
        if (rest.isEmpty()) return;
        settle();
        for (int k = 0; k < rest.size(); k++) fails.remove(rest.getInt(k));
        b.unreachable.clear();
        if (b.verbose) b.log("pour: " + rest.size() + " cells beside the stream once more, with temporary blocks");
        pourCells(rest, Target.KIND_WATER);
    }

    /** Rows of a pool over a hollow poured / given up. */
    long rowsPoured, rowsFailed;

    /** A source of the plan with water under it that is no source: nothing to click on below, and it does not renew. */
    private boolean overHollow(int i) {
        if (t.fluid[i] != water || !inBox(wx(i), wy(i) - 1, wz(i))) return false;
        int d = ti(wx(i), wy(i) - 1, wz(i));
        return t.wet[d] == Target.KIND_WATER && t.fluid[d] == 0;
    }

    /**
     * A pool with a hollow under it (one layer of sources, falling water below: one large build): its middle touches no
     * block a bucket could be emptied against. Row by row, as a player does it: temporary blocks from rim to rim, then backwards
     * along them, each one broken and its cell filled against the block stood on, leaning over the edge. The bot stays on
     * top of the row or the rim, never in the pool.
     */
    private void pourRows(IntArrayList cells, boolean anySource) {
        IntOpenHashSet left = new IntOpenHashSet();
        java.util.HashSet<Long> tried = new java.util.HashSet<>();
        for (int k = 0; k < cells.size(); k++) { int i = cells.getInt(k); if ((anySource ? t.fluid[i] == water : overHollow(i)) && !done(i)) left.add(i); }
        if (left.isEmpty()) return;
        int[] order = left.toIntArray();
        java.util.Arrays.sort(order);
        for (int s : order) {
            if (!left.contains(s) || !bodySafe.getBoolean(body[s]) || b.timeShort()) continue;
            boolean ok = false;
            // the shorter way across first, from either end
            int[][] rows = {row(s, 1, 0), row(s, 0, 1)};
            int first = rows[0].length <= rows[1].length ? 0 : 1;
            for (int a = 0; a < 2 && !ok; a++) {
                int[] r = rows[a == 0 ? first : 1 - first];
                for (int e = 0; e < 2 && !ok && bodySafe.getBoolean(body[s]); e++) {
                    if (e == 1) { int[] q = new int[r.length]; for (int k = 0; k < r.length; k++) q[k] = r[r.length - 1 - k]; r = q; }
                    // as far as the last dry cell of the row that can be got to over open cells: each is filled against the block
                    // stood on, the far rim is not needed
                    int last = -1;
                    boolean has = false;
                    for (int k = 0; k < r.length && openRow(r[k]); k++) if (left.contains(r[k])) { last = k; has |= r[k] == s; }
                    if (!has) continue;
                    if (last + 1 < r.length) r = java.util.Arrays.copyOf(r, last + 1);
                    if (r.length < 2 || !tried.add(((long) r[0] << 32) + r[last] * 4L + e)) continue;   // (each row once from each end)
                    ok = pourRow(r, body[s]);
                    if (!ok && !clearOf(body[s], b.cx(), b.cy(), b.cz())) climbOut(cells, body[s]);   // (it fell in)
                }
                for (int i : rows[a == 0 ? first : 1 - first]) if (done(i)) left.remove(i);
            }
            if (ok) rowsPoured++; else { rowsFailed++; left.remove(s); }
        }
        if (b.verbose) b.log("pour: rows over a hollow: " + rowsPoured + " poured, " + rowsFailed + " not");
    }

    /** The unbroken line of sources through cell i, along x or z. */
    private int[] row(int i, int dx, int dz) {
        int x = wx(i), y = wy(i), z = wz(i);
        while (inBox(x - dx, y, z - dz) && t.fluid[ti(x - dx, y, z - dz)] == water) { x -= dx; z -= dz; }
        IntArrayList r = new IntArrayList();
        for (; inBox(x, y, z) && t.fluid[ti(x, y, z)] == water; x += dx, z += dz) r.add(ti(x, y, z));
        return r.toIntArray();
    }

    /** Room for the body over cell i, and nothing standing in it. */
    private boolean openRow(int i) {
        int x = wx(i), y = wy(i), z = wz(i);
        return enterable(g.get(x, y, z)) && g.in(x, y + 2, z) && g.get(x, y + 1, z) == 0 && g.get(x, y + 2, z) == 0;
    }

    /** One row, from the rim before its first cell; false if nothing was done or a cell stayed dry. No temporary block stays. */
    private boolean pourRow(int[] r, int bid) {
        int n = r.length, y = wy(r[0]) + 1;
        int dir = -1;
        int dx = n > 1 ? wx(r[1]) - wx(r[0]) : 0, dz = n > 1 ? wz(r[1]) - wz(r[0]) : 0;
        if (n == 1) return false;   // (one cell across: its rim is all round it, the usual way does it)
        for (int d = 0; d < 4; d++) if (BuildState.DXH[d] == dx && BuildState.DZH[d] == dz) dir = d;
        if (dir < 0) return false;
        int ax = wx(r[0]) - dx, az = wz(r[0]) - dz;
        if (!g.in(ax, y, az) || g.stand16(ax, y, az) != 0 || !clearOf(bid, ax, y, az)) return false;
        if (!supplies(n)) { if (b.verbose) b.log("pour: row of " + n + " at " + b.rel(ax, y, az) + ": buckets " + b.count(ItemInfo.WATER_BUCKET) + " (supply " + b.inDepot(ItemInfo.WATER_BUCKET) + "), loose blocks " + b.count(b.scaffoldItem) + " (supply " + b.inDepot(b.scaffoldItem) + "), free slots " + b.freeSlots()); return false; }
        BuildState.Stance st = new BuildState.Stance(); st.x = ax; st.y = y; st.z = az;
        // (a restock on the way there puts back what it was not sent for: the buckets and blocks of this row go with it)
        b.alsoFetch = Map.of(ItemInfo.WATER_BUCKET, n, b.scaffoldItem, 64);
        boolean there;
        try { there = b.cx() == ax && b.cy() == y && b.cz() == az || b.route(ax, y, az, 20000) && b.goTo(st); } finally { b.alsoFetch = null; }
        if (there && (b.count(ItemInfo.WATER_BUCKET) < n || b.count(b.scaffoldItem) < n - 1)) { if (b.verbose) b.log("pour: row: arrived with " + b.count(ItemInfo.WATER_BUCKET) + " buckets for " + n); return false; }
        if (!there) { if (b.verbose) b.log("pour: no way to the row at " + b.rel(ax, y, az)); return false; }
        if (b.verbose) b.log("pour: row of " + n + " from " + b.rel(ax, y, az));
        int at = 0;   // the bot stands before cell at (0 = on the rim)
        for (; at < n - 1; at++) {
            int i = r[at];
            // (in hand before it leans: opening the bag lets go of the sneak key, and it falls off the edge)
            if (!b.hold(b.scaffoldItem) || !b.lean(ax + dx * at, y, az + dz * at, dir)) { if (b.verbose) b.log("pour: row: no lean at " + b.rel(ax + dx * at, y, az + dz * at)); break; }
            boolean in = laid(wx(i), y - 1, wz(i));
            b.endLean();
            if (!in) { if (b.verbose) b.log("pour: row: no block into " + b.rel(wx(i), y - 1, wz(i))); break; }
            if (!b.centre(wx(i), y, wz(i)) || b.cy() != y) { if (b.verbose) b.log("pour: row: did not get onto " + b.rel(wx(i), y - 1, wz(i))); at++; break; }
        }
        boolean all = at == n - 1;
        for (int k = at; k >= 0; k--) {
            int x = wx(r[k]), z = wz(r[k]), sx = ax + dx * k, sz = az + dz * k;
            if ((b.cx() != sx || b.cz() != sz) && !b.centre(sx, y, sz) || b.cy() != y) { if (b.verbose) b.log("pour: row: fell off at " + b.rel(b.cx(), b.cy(), b.cz())); return false; }
            boolean mine = b.scaffold.contains(g.idx(x, y - 1, z));
            var e = b.c.eye();
            if (mine && b.findBreak(x, y - 1, z, e.x, e.y, e.z, b.click)) b.breakBlock(x, y - 1, z, b.click.ax, b.click.ay, b.click.az, 80);
            if (b.scaffold.contains(g.idx(x, y - 1, z))) { all = false; if (b.verbose) b.log("pour: row: " + b.rel(x, y - 1, z) + " did not break"); continue; }
            if (done(r[k])) continue;
            boolean ok = false;
            if (b.hold(ItemInfo.WATER_BUCKET) && b.lean(sx, y, sz, dir)) {
                for (int tries = 0; tries < 2 && !ok; tries++) {
                    e = b.c.eye();
                    if (!findAim(r[k], e.x, e.y, e.z) || !aimHolds(r[k])) break;
                    b.c.look(yaw, pitch);
                    b.c.clickUse();
                    b.tick();
                    ok = done(r[k]);
                }
            }
            b.endLean();
            if (ok) { pours++; if (b.verbose) b.log("pour water_bucket into " + b.rel(x, y - 1, z) + " (row)"); }
            else { all = false; if (b.verbose) b.log("pour: row: " + b.rel(x, y - 1, z) + " stays dry"); }
        }
        return all;
    }

    /** A temporary block into a cell of the row; water that runs there already gives way to it. */
    private boolean laid(int x, int y, int z) {
        if (!b.hold(b.scaffoldItem, false)) return false;
        var e = b.c.eye();
        if (!b.findClick(x, y, z, b.scaffoldState, null, e.x, e.y, e.z, true, 63, b.click)) return false;
        b.c.look(b.click.yaw, b.click.pitch);
        b.c.clickUse();
        for (int k = 0; k < 3; k++) { b.tick(); int w = g.get(x, y, z); if (w != 0 && !StateInfo.fluid[w] && !StateInfo.air[w]) { b.placed++; b.addScaffold(x, y, z); return true; } }
        return false;
    }

    /** n full water buckets and n - 1 loose blocks in the bag, fetched in one go if need be. */
    private boolean supplies(int n) {
        for (int k = 0; k < 4; k++) {
            int had = b.count(ItemInfo.WATER_BUCKET), loose = b.count(b.scaffoldItem);
            int lack = Math.max(0, n - had), blocks = Math.max(0, n - 1 - loose);
            if (lack == 0 && blocks == 0) return true;
            if (b.inDepot(ItemInfo.WATER_BUCKET) < lack && fillTo(n) && b.count(ItemInfo.WATER_BUCKET) > had) continue;
            if (b.inDepot(ItemInfo.WATER_BUCKET) < lack || b.inDepot(b.scaffoldItem) < blocks || b.freeSlots() < lack + (blocks > 0 ? 1 : 0)) return false;
            Map<Integer, Integer> m = new LinkedHashMap<>();
            // (both, every time: a trip puts back what it was not sent for)
            m.put(ItemInfo.WATER_BUCKET, n);
            m.put(b.scaffoldItem, 64);
            fetch(m);
            if (b.count(ItemInfo.WATER_BUCKET) <= had && b.count(b.scaffoldItem) <= loose) return false;
        }
        return false;
    }

    /** Pours the cells of one kind, bottom up, nearest first, until all are done or have failed MAX_FAILS times. */
    private void pourCells(IntArrayList cells, int kind) {
        scaf0 = b.scaffoldPlaced;
        for (int round = 0; round < 1000 && !b.timeShort(); round++) {
            if (b.scaffoldPlaced - scaf0 > SCAF_MAX) { if (b.verbose) b.log("pour: scaffolding budget spent (" + (b.scaffoldPlaced - scaf0) + " > " + SCAF_MAX + "), the rest stays dry"); break; }
            int pick = -1, py = Integer.MAX_VALUE, pd = Integer.MAX_VALUE, waiting = 0;
            for (int k = 0; k < cells.size(); k++) {
                int i = cells.getInt(k);
                if (kindOf(i) != kind || !bodySafe.getBoolean(body[i]) || fails.get(i) >= MAX_FAILS || done(i)) continue;   // (not safe: since climbOut)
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

    /** MCB_LAVALATE. Lava is poured during the build because later nothing gets to it any more. A pool with nothing over it in the plan (eight up) can wait for the pour after the clean-up:
     *  until then the bot walks about high over it on its own scaffolding, and what falls in there is dead. */
    private boolean openAbove(int[] cells) {
        for (int i : cells) for (int d = 1; d <= 8; d++) {
            if (!inBox(wx(i), wy(i) + d, wz(i))) break;
            int j = ti(wx(i), wy(i) + d, wz(i));
            if (t.ids[j] != 0 && t.wet[j] != Target.KIND_LAVA) return false;
        }
        return true;
    }

    /** Called from the main loop: pours the bodies that are ready (water every 32 blocks placed, lava after every one). */
    void early() { try { early0(); } finally { askOut = false; } }
    private void early0() {
        if (t.fluid == null || b.timeShort()) return;
        boolean waterDue = b.placed - earlyAt >= 32, lavaDue = b.placed != lavaAt;
        if (!waterDue && !lavaDue) return;
        if (waterDue) earlyAt = b.placed;
        lavaAt = b.placed;
        if (body == null) findBodies();
        if (earlyDone == null) earlyDone = new java.util.BitSet();   // (on its own: body may have been found by another caller first)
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
            if (kind == Target.KIND_LAVA && Fail.LAVALATE && openAbove(cells)) { earlyDone.set(id); continue; }
            // water the plan shows running waits for the pour after the clean-up: poured in the middle of the
            // build, the way back led through the stream and the client paused "in water" (an iron farm)
            // but for a run of a few cells: a cobblestone generator's two, held back, got a scaffold of the bot's in the hole the
            // water falls into, and the build took 65 % longer. All streams early: the iron farm paused "in water" again, 3 of 7
            if (kind == Target.KIND_WATER && runLength(cells) > SHORT_RUN) continue;
            if (!blocks) continue;
            IntOpenHashSet flood = new IntOpenHashSet();
            String why = simulate(kind, cells, flood, true);
            if (why != null) continue;
            earlyBodies++;
            bodyFlood.set(id, flood);
            bodySafe.set(id, true);   // (as things stand now; pendingOf counts the buckets of safe bodies only: it went for each of 12 by itself)
            IntArrayList todo = new IntArrayList();
            for (int i : cells) if (t.fluid[i] != 0 && !done(i)) todo.add(i);
            if (b.verbose) b.log("pour early: body " + id + ", " + todo.size() + " cells");
            askOut = POUROUT; outOk.clear();
            if (kind == Target.KIND_WATER) climbOut(todo, id);
            if (!bodySafe.getBoolean(id)) return;   // (a block of its own stayed in there; simulate refuses the body until it is gone)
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
            if (kindOf(i) == Target.KIND_WATER && body[i] >= 0 && bodySafe.getBoolean(body[i]) && runs(bodyCells.get(body[i])) && !done(i)) return getInPlace(i, body[i]);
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

    /** A stream of at most so many flowing cells is poured during the build, as a pool is. */
    static final int SHORT_RUN = 3;

    /** The flowing cells of the body in the plan. */
    private int runLength(int[] cells) {
        int n = 0;
        for (int i : cells) if (t.fluid[i] == 0 && t.ids[i] == 0) n++;
        return n;
    }

    /** Flowing water with two sources beside it and something holding below: it becomes a source by itself. */
    private boolean aboutToRenew(int x, int y, int z) {
        int below = g.get(x, y - 1, z);
        if (below != water && enterable(below)) return false;
        int n = 0;
        for (int d = 0; d < 4; d++) if (g.get(x + BuildState.DXH[d], y, z + BuildState.DZH[d]) == water) n++;
        return n >= 2;
    }

    /** {@link #findAim} may also use the face of a block that can hold water (the bot sneaks for the click). */
    private boolean sneakAim;
    /** ... and the bot is there, the key down: each look is checked with the game's own ray. */
    private boolean sneakThere;
    /** The eye of a sneaking player over its feet. */
    static final double SNEAK_EYE = 1.27;
    /** So long the key is down before the click: the server lowers the eye in its own next tick, and a click that came in with the key
     *  was worked out from the standing eye (3 of 14 went astray after one tick). */
    static final int SNEAK_TICKS = 3, SNEAK_TICKS_SINKING = 5;   // (three put the eye into the top plate of the piece it is in; with two, a server one tick late still worked with the standing eye)
    /** How far a player on or in scaffolding sinks in SNEAK_TICKS_SINKING (measured in the client). */
    static final double SNEAK_SINK = 0.675;
    public long sneakPours;

    /** Is a block that can hold water, dry or waterlogged already, beside the source cell i? */
    private boolean besideLoggable(int i) {
        int x = wx(i), y = wy(i), z = wz(i);
        for (int d = 0; d < 6; d++) {
            int w = g.get(x + Body.DX[d], y + Body.DY[d], z + Body.DZ[d]);
            if (w != 0 && loggable[w]) return true;
        }
        return false;
    }

    /**
     * No ordinary face serves: against a dry block that can hold water (the scaffolding round a guardian farm's lift). A
     * bucket fills such a block itself, but not while the player sneaks: then the water goes into the cell in front of the clicked
     * face (BucketItem.emptyContents). The server goes by its own idea of the sneaking, so the key is down some ticks before the click.
     * On scaffolding a sneaking player sinks: other floors first, and the look is worked out after those ticks, from where the eye is.
     */
    private boolean sneakPour(int i, int bid) {
        if (!isSourceCell(i) || !besideLoggable(i)) return false;
        int x = wx(i), y = wy(i), z = wz(i);
        java.util.List<int[]> at = new java.util.ArrayList<>();
        sneakAim = true;
        try {
            for (int pass = 0; pass < 2 && at.isEmpty(); pass++) for (int[] o : BuildState.RING) for (int dy : Stances.DYS) {
                int sx = x + o[0], sy = y + dy, sz = z + o[1];
                if (!g.in(sx, sy, sz)) continue;
                int h = g.stand16(sx, sy, sz);
                if (pass == 1) {   // (none to stand on: one on temporary blocks, the route puts them up)
                    if (h >= 0 || !g.in(sx, sy + 1, sz) || !StateInfo.air[g.get(sx, sy, sz)] || !StateInfo.air[g.get(sx, sy + 1, sz)] || overFlood(bid, sx, sy, sz)) continue;
                    h = 0;
                }
                if (h < 0 || b.badStand.contains(g.idx(sx, sy, sz)) || !clearOf(bid, sx, sy, sz)) continue;
                boolean sinks = StateInfo.scaffolding[g.get(sx, sy - 1, sz)] || pass == 1;
                if (!findAim(i, sx + 0.5, sy + h / 16.0 + SNEAK_EYE - (sinks ? SNEAK_SINK : 0), sz + 0.5)) continue;
                int d = Math.abs(sx - b.cx()) + Math.abs(sz - b.cz()) + 3 * Math.abs(sy - b.cy());
                if (sinks) d += 8;
                at.add(new int[] {d, sx, sy, sz});
            }
            at.sort((p, q) -> Integer.compare(p[0], q[0]));
            if (b.verbose) b.log("pour: sneaking, " + at.size() + " stances for " + b.rel(x, y, z));
            for (int k = 0; k < at.size() && k < 4; k++) {
                BuildState.Stance st = new BuildState.Stance(); st.x = at.get(k)[1]; st.y = at.get(k)[2]; st.z = at.get(k)[3];
                if (!b.route(st.x, st.y, st.z, 6000) || !b.goTo(st)) { if (b.verbose) b.log("pour: no way to " + b.rel(st.x, st.y, st.z)); continue; }
                if (!b.hold(ItemInfo.WATER_BUCKET)) return false;   // (before the key: opening the bag lets go of it)
                if (!b.c.onGround()) b.settle();
                boolean sinks = StateInfo.scaffolding[g.get(b.cx(), b.cy() - 1, b.cz())];
                // turned before the key goes down: a click with a new look costs a tick for the turn, and the eye would have sunk on
                var e = b.c.eye();
                if (findAim(i, e.x, b.c.y() + SNEAK_EYE - (sinks ? SNEAK_SINK : 0), e.z)) { b.c.look(yaw, pitch); b.tick(); }
                b.c.sneak(true);
                try {
                    for (int w = 0; w < (sinks ? SNEAK_TICKS_SINKING : SNEAK_TICKS); w++) b.tick();
                    sneakThere = true;
                    boolean ready = false;
                    for (int turn = 0; !ready && turn < (sinks ? 1 : 3); turn++) {
                        yaw = b.c.yaw(); pitch = b.c.pitch();
                        ready = clearOf(bid, b.cx(), b.cy(), b.cz()) && aimHolds(i);
                        if (ready || sinks) break;
                        e = b.c.eye();
                        if (!findAim(i, e.x, e.y, e.z)) break;
                        b.c.look(yaw, pitch);
                        b.tick();
                    }
                    if (ready) {
                        b.c.clickUse();
                        b.tick();
                        int w = g.get(x, y, z);
                        if (done(i)) {   // (falling water from the source above is water too, and no source)
                            pours++; sneakPours++;
                            if (b.verbose) b.log("pour water_bucket sneaking into " + b.rel(x, y, z) + " -> " + StateInfo.name(w));
                            return true;
                        }
                    }
                    if (b.verbose) { e = b.c.eye(); b.log(String.format("pour: sneaking at %s (eye %.2f,%.2f,%.2f): %s %s", b.rel(st.x, st.y, st.z), e.x - g.ox, e.y - g.oy, e.z - g.oz, ready ? "no water in" : "no look at", b.rel(x, y, z))); }
                } finally { b.c.sneak(false); sneakThere = false; }
                b.badStand.add(g.idx(st.x, st.y, st.z));
                if (b.count(ItemInfo.WATER_BUCKET) == 0) return false;   // (it went somewhere: the next round fetches one)
            }
            return false;
        } finally { sneakAim = false; }
    }

    private boolean pourOne(int i, int kind) {
        int item = kind == Target.KIND_LAVA ? ItemInfo.LAVA_BUCKET : ItemInfo.WATER_BUCKET;
        if (!bucketFor(kind)) { fails.put(i, MAX_FAILS); if (b.verbose) b.log("pour: no " + ItemInfo.name(item)); return false; }
        // the trip for buckets puts the temporary blocks back, and the climb to the cell then goes for some: that trip put the buckets
        // back, and the bot opened the trapdoor with none (d426c142: seven rounds, three trapdoors dry). What it goes to pour stays with it.
        var was = b.alsoFetch;
        b.alsoFetch = Map.of(item, b.count(item));
        try { return pourWith(i, kind, item); } finally { b.alsoFetch = was; }
    }

    /** {@link #pourOne} with the bucket in the bag. */
    private boolean pourWith(int i, int kind, int item) {
        if (isHatch(i)) return pourHatch(i);
        if (!getInPlace(i, body[i])) {
            int full = b.count(item);
            if (kind == Target.KIND_WATER && sneakPour(i, body[i])) return true;
            // (the last full bucket went astray sneaking: one failure, the caller counts it, and the next round fetches another)
            if (full == 0 || b.count(item) > 0) fails.put(i, MAX_FAILS);
            return false;
        }
        if (!b.hold(item)) return false;
        if (!b.c.onGround()) b.settle();
        stand();
        var e = b.c.eye();
        if (!clearOf(body[i], b.cx(), b.cy(), b.cz()) || !findAim(i, e.x, e.y, e.z) || !aimHolds(i)) return false;
        b.c.look(yaw, pitch);
        clickBucket(i, item);
        int x = wx(i), y = wy(i), z = wz(i);
        int w = g.get(x, y, z);
        boolean ok = done(i);   // (not by any fluid in the cell: what ran in there before is no source, and the same cell was picked again and again)
        // the walk to the next place led through the part of a lava trough that was still dry, and the lava came (507ec583)
        if ((ok || StateInfo.lava[w]) && KEEP_OUT && kind == Target.KIND_LAVA) { b.nav.keepOutOf(bodyFlood.get(body[i])); b.unreachable.clear(); }
        if (ok) { pours++; if (b.verbose) b.log("pour " + ItemInfo.name(item) + " into " + b.rel(x, y, z) + " -> " + StateInfo.name(w)); }
        return ok;
    }

    String stats() { return "pours:" + pours + ",pourFail:" + poursFailed + ",refills:" + refills + ",refillFail:" + refillsFailed + ",bucketTrips:" + fetches + ",fluidUnsafe:" + unsafeCells + ",fluidUnfilled:" + unreachedCells + ",earlyPours:" + earlyPours + ",earlyBodies:" + earlyBodies + ",sneakPours:" + sneakPours; }
}
