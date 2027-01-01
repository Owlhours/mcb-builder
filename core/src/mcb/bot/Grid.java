package mcb.bot;

import mcb.build.StateInfo;

/**
 * The bot's own picture of the build site: what it believes is in every cell (kept current from the block changes
 * its client is told about) and what the target wants there. World coordinates; arrays cover the target box plus a
 * margin for walking, the supply chests and scaffolding.
 */
public final class Grid {
    public final int x0, y0, z0, nx, ny, nz;       // array origin (world) and size
    public final int ox, oy, oz, sx, sy, sz;       // target box origin (world) and size
    public final char[] cur;                       // believed world state id
    public final char[] tgt;                       // target state id (0 = nothing)
    public final int groundState;

    public Grid(int ox, int oy, int oz, int sx, int sy, int sz, char[] target, int marginX, int marginNorth, int marginSouth, int marginTop, int groundState) {
        this(ox, oy, oz, sx, sy, sz, target, ox - marginX, oz - marginNorth, sx + 2 * marginX, sz + marginNorth + marginSouth, sy + 1 + marginTop, groundState, true);
    }

    /** (MCB client) A grid with explicit bounds (x0 .. x0+nx-1, oy-1 .. oy-2+ny, z0 .. z0+nz-1) that must hold the target box;
     *  {@code flatGround} fills the bottom layer with ground (the headless runs); without it the caller fills {@link #cur}. */
    public Grid(int ox, int oy, int oz, int sx, int sy, int sz, char[] target, int x0, int z0, int nx, int nz, int ny, int groundState, boolean flatGround) {
        this(ox, oy, oz, sx, sy, sz, target, x0, oy - 1, z0, nx, nz, ny, groundState, flatGround);
    }

    /** (survival env) As above, with the bottom layer at y0 (&lt;= oy - 1: natural terrain below the build's floor);
     *  the grid covers y0 .. y0+ny-1. */
    public Grid(int ox, int oy, int oz, int sx, int sy, int sz, char[] target, int x0, int y0, int z0, int nx, int nz, int ny, int groundState, boolean flatGround) {
        this.ox = ox; this.oy = oy; this.oz = oz; this.sx = sx; this.sy = sy; this.sz = sz;
        this.x0 = x0; this.z0 = z0; this.y0 = y0;
        this.nx = nx; this.nz = nz; this.ny = ny;
        if (ox < x0 || oz < z0 || ox + sx > x0 + nx || oz + sz > z0 + nz || y0 > oy - 1 || oy + sy > y0 + ny) throw new IllegalArgumentException("grid does not hold the box");
        long vol = (long) nx * ny * nz;
        if (vol > Integer.MAX_VALUE - 16) throw new IllegalArgumentException("site too large");
        cur = new char[(int) vol];
        tgt = new char[(int) vol];
        this.groundState = groundState;
        if (flatGround) java.util.Arrays.fill(cur, 0, nx * nz, (char) groundState); // the layer under the build is the ground
        for (int y = 0; y < sy; y++) for (int z = 0; z < sz; z++) {
            System.arraycopy(target, (y * sz + z) * sx, tgt, idx(ox, oy + y, oz + z), sx);
        }
    }

    /** (MCB client) What lies outside the grid: the real world as the client knows it (unknown = solid). Null: the
     *  headless assumption (ground below, air beside and above). */
    public interface Outside { int get(int x, int y, int z); }
    public Outside outside;

    public int idx(int x, int y, int z) { return ((y - y0) * nz + (z - z0)) * nx + (x - x0); }
    public boolean in(int x, int y, int z) {
        if (!PF) return inOld(x, y, z);
        int dx = x - x0, dy = y - y0, dz = z - z0;
        boolean r = (dx | dy | dz) >= 0 && dx < nx && dy < ny && dz < nz;
        if (PF_CHECK && r != inOld(x, y, z)) throw new IllegalStateException("MCBX_PFCORE=check: Grid.in");
        return r;
    }
    private boolean inOld(int x, int y, int z) { return x >= x0 && x < x0 + nx && y >= y0 && y < y0 + ny && z >= z0 && z < z0 + nz; }
    /** (MCBX_PFCORE, see Nav.PF) the bounds tests on the offsets from the origin (three subtractions, not three
     *  additions per call), and get() makes the index from those offsets */
    static final boolean PF = PerfSw.PFCORE != PerfSw.OFF, PF_CHECK = PerfSw.PFCORE == PerfSw.CHECK;
    public int xOf(int i) { return x0 + i % nx; }
    public int zOf(int i) { return z0 + (i / nx) % nz; }
    public int yOf(int i) { return y0 + i / (nx * nz); }

    /** Believed state at a world position; below the site it is ground, elsewhere outside it is air. */
    // (javaspeed) get/in are called per cell from the route searches and must stay small: C2 inlines a hot call only
    // when the callee's bytecode is at most FreqInlineSize (325 bytes), counted before the static-final switches are
    // folded away. The old path, the outside path and the check mode therefore live in their own methods.
    public int get(int x, int y, int z) {
        if (!PF) return getOld(x, y, z);
        int dx = x - x0, dy = y - y0, dz = z - z0;
        if ((dx | dy | dz) >= 0 && dx < nx && dy < ny && dz < nz) {
            int i = (dy * nz + dz) * nx + dx;
            if (REC && recOn) recRead(i);
            int v = cur[i];
            if (PF_CHECK) getCheck(x, y, z, v);
            return v;
        }
        return getOut(x, y, z);
    }
    private int getOld(int x, int y, int z) {
        if (!in(x, y, z)) { if (outside != null) { int v = outsideGet(x, y, z); if (REC && recOn) recOut(x, y, z, v); return v; } return y < y0 ? groundState : 0; }
        if (REC && recOn) recRead(idx(x, y, z));
        return cur[idx(x, y, z)];
    }
    private int getOut(int x, int y, int z) {
        if (PF_CHECK && in(x, y, z)) throw new IllegalStateException("MCBX_PFCORE=check: Grid.get bounds");
        if (outside != null) { int v = outsideGet(x, y, z); if (REC && recOn) recOut(x, y, z, v); return v; }
        return y < y0 ? groundState : 0;
    }
    private void getCheck(int x, int y, int z, int v) {
        if (v != cur[idx(x, y, z)]) throw new IllegalStateException("MCBX_PFCORE=check: Grid.get");
    }

    /** (MCBX_PFDRY, Nav's dry pockets) While recOn: the cells of the grid that get() has read, each once (recList). */
    static final boolean REC = PerfSw.PFDRY != PerfSw.OFF || PerfSw.PFREPLAY != PerfSw.OFF || PerfSw.PFQ2MEMO != PerfSw.OFF;
    boolean recOn;
    long[] recMark;
    int[] recList = new int[0];
    int recN;
    private void recRead(int i) {
        long b = 1L << i;
        int w = i >>> 6;
        if ((recMark[w] & b) != 0) return;
        recMark[w] |= b;
        if (recN == recList.length) recList = java.util.Arrays.copyOf(recList, Math.max(1024, recN * 2));
        recList[recN++] = i;
    }
    /** Starts a list (empty). */
    void recStart() { if (recMark == null) recMark = new long[(cur.length + 63) >>> 6]; recN = 0; recOutN = 0; if (roKey == null) { roKey = new long[1 << 14]; roStamp = new int[1 << 14]; } if (++recOutStamp == 0) { java.util.Arrays.fill(roStamp, 0); recOutStamp = 1; } recOn = true; }
    /** (MCBX_PFDRY with an outside world) the cells outside the grid that get() has read while recOn, with the answers */
    long[] recOutKey = new long[0];
    int[] recOutVal = new int[0];
    int recOutN;
    // (cells outside listed once per recording: a direct-mapped table stamped per recording instead of a hash set; a
    //  slot taken by another key lists the cell again - a repeated entry is harmless, every entry is checked)
    private long[] roKey; private int[] roStamp; private int recOutStamp;
    static long outKey(int x, int y, int z) { return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | (y & 0xFFF); }
    private void recOut(int x, int y, int z, int v) {
        long k = outKey(x, y, z);
        int h = (int) (k ^ (k >>> 29) ^ (k >>> 47)) * 0x9E3779B1, s = (h >>> 18) & ((1 << 14) - 1);
        if (roStamp[s] == recOutStamp && roKey[s] == k) return;
        roStamp[s] = recOutStamp; roKey[s] = k;
        if (recOutN == recOutKey.length) { int n = Math.max(256, recOutN * 2); recOutKey = java.util.Arrays.copyOf(recOutKey, n); recOutVal = java.util.Arrays.copyOf(recOutVal, n); }
        recOutKey[recOutN] = k; recOutVal[recOutN++] = v;
    }
    /** What lies outside the grid at a key of outKey, as get() reads it (through the outside cache: within one
     *  outsideEpoch a cached answer is the answer a fresh read gives, see outsideGet). */
    int outsideAt(long k) {
        int x = (int) (k >> 38), z = (int) (k << 26 >> 38), y = (int) (k << 52 >> 52);
        return outsideGet(x, y, z);
    }
    /** Stops listing and forgets the marks (the list stays until the next recStart). */
    void recStop() { recOn = false; for (int k = 0; k < recN; k++) recMark[recList[k] >>> 6] = 0; }

    /** Outside cache: what lies outside the grid (Grid.outside, the client's real world: a chunk lookup and a
     *  state-to-id lookup each time) is read once per cell between two ticks of the body
     *  (Body.tick moves outsideEpoch on). The planner and the game take turns, so in the headless runs nothing changes
     *  in between; in the client, a change that arrives while the planner thinks is seen from its next tick on. */
    public int outsideEpoch = 1;
    private static final int OC_BITS = 14, OC_MASK = (1 << OC_BITS) - 1;
    private long[] ocKey; private int[] ocVal, ocStamp;
    private int outsideGet(int x, int y, int z) {
        if (OC2) return outsideGet2(x, y, z);
        return outsideGet1(x, y, z);
    }
    /** MCBX_PFOCACHE: the outside cache in one array, key and (epoch << 32 | answer) side by side: one cache line per
     *  lookup instead of three arrays. Same slots, same answers (the same read-through and the same slot replaced).
     *  MCBX_PFOCACHE=check keeps the three-array cache beside it and compares every answer. */
    static final boolean OC2 = PerfSw.PFOCACHE != PerfSw.OFF, OC2_CHECK = PerfSw.PFOCACHE == PerfSw.CHECK;
    private long[] oc2;
    private int outsideGet2(int x, int y, int z) {
        if (oc2 == null) oc2 = new long[2 << OC_BITS];
        long key = ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | (y & 0xFFF);
        int h = (int) (key ^ (key >>> 29) ^ (key >>> 47)) * 0x9E3779B1;
        int slot = ((h >>> (32 - OC_BITS)) & OC_MASK) << 1;
        long sv = oc2[slot + 1];
        int v;
        if ((int) (sv >>> 32) == outsideEpoch && oc2[slot] == key) v = (int) sv;
        else { v = outside.get(x, y, z); oc2[slot] = key; oc2[slot + 1] = (long) outsideEpoch << 32 | (v & 0xFFFFFFFFL); }
        if (OC2_CHECK) outsideCheck(x, y, z, v);
        return v;
    }
    private void outsideCheck(int x, int y, int z, int v) {
        int o = outsideGet1(x, y, z);
        if (o != v) throw new IllegalStateException("MCBX_PFOCACHE=check: outside " + x + "," + y + "," + z + ": " + v + " != " + o);
    }
    private int outsideGet1(int x, int y, int z) {
        if (ocKey == null) { ocKey = new long[1 << OC_BITS]; ocVal = new int[1 << OC_BITS]; ocStamp = new int[1 << OC_BITS]; }
        long key = ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | (y & 0xFFF);
        int h = (int) (key ^ (key >>> 29) ^ (key >>> 47)) * 0x9E3779B1;
        int slot = (h >>> (32 - OC_BITS)) & OC_MASK;
        if (ocStamp[slot] == outsideEpoch && ocKey[slot] == key) return ocVal[slot];
        int v = outside.get(x, y, z);
        ocStamp[slot] = outsideEpoch; ocKey[slot] = key; ocVal[slot] = v;
        return v;
    }

    public int target(int x, int y, int z) { return in(x, y, z) ? tgt[idx(x, y, z)] : 0; }

    public void set(int x, int y, int z, int state) {
        if (!in(x, y, z)) return;
        int i = idx(x, y, z), s = StateInfo.air[state] ? 0 : state;
        if (GREW_IN && tgt[i] == 0 && s != cur[i] && inBox(x, y, z)) grewIn(i, s);
        cur[i] = (char) s;
    }

    /** (MCB_GREWIN, cells of the box the build
     *  leaves empty that were clear in this run and then took a natural growth ({@link mcb.build.Judge#growsIn}): neither left over nor a stray.
     *  What stood there from the start and was never cleared is not among them. */
    public final java.util.BitSet grewIn = new java.util.BitSet();
    static final boolean GREW_IN = Sw.env("MCB_GREWIN") != null;
    /** A cell just emptied that is full again within this many ticks did not grow: the server refused the break and put the block back. */
    static final int GREW_AFTER = 100;
    /** The bot's tick (Body), and when a cell the build leaves empty was last emptied. */
    public long now;
    private final it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap emptied = new it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap();
    /** Is this state one the bot may have just put there itself (the item is in its hand)? Set by Body. */
    public java.util.function.IntPredicate ownPlaced;
    private void grewIn(int i, int s) {
        if (s == 0) { grewIn.clear(i); emptied.put(i, now); return; }
        if (!mcb.build.Judge.growsIn(s)) grewIn.clear(i);
        else if (cur[i] == 0 && !(emptied.containsKey(i) && now - emptied.get(i) < GREW_AFTER) && !(ownPlaced != null && ownPlaced.test(s))) grewIn.set(i);   // (one growth turning into another keeps what it was)
    }
    /** {@link #grewIn} in the layout of the target box, for the judge. */
    public java.util.BitSet grewInBox() {
        java.util.BitSet r = new java.util.BitSet();
        for (int i = grewIn.nextSetBit(0); i >= 0; i = grewIn.nextSetBit(i + 1)) r.set(((yOf(i) - oy) * sz + zOf(i) - oz) * sx + xOf(i) - ox);
        return r;
    }

    public boolean inBox(int x, int y, int z) { return x >= ox && x < ox + sx && y >= oy && y < oy + sy && z >= oz && z < oz + sz; }

    // ------------------------------------------------------------------ standing
    /** MCB_HOPPERFLOOR (reach 12-08, on by default; switches had removed it as an untaken candidate, the merge keeps it):
     *  a hopper counts as a full block to stand on. Its top is a rim at 16 around a bowl at 11, and a player walks across a
     *  floor of hoppers like across any other - but as an uneven top it was nowhere to stand, and a bot that came down on
     *  one (it took away the chest it stood on) had no move left. */
    static final boolean HOPPER_FLOOR = Sw.env("MCB_HOPPERFLOOR") != null;
    /** MCB_HOPPERFLOOR=2 (reach experiment): as above, and a bot that has sunk into a hopper's bowl (feet 11/16 up
     *  inside the hopper's own cell: it does when it stops in the middle of the block) counts as standing in the cell
     *  above, on the rim - else it stands in a cell that is "solid" and has no move again. See Body.cy. */
    static final boolean HOPPER_BOWL = "2".equals(Sw.env("MCB_HOPPERFLOOR"));
    static byte[] standCol, standAny;
    private static void standTops() {
        byte[] c = StateInfo.colTop.clone(), a = StateInfo.anyTop.clone();
        if (HOPPER_FLOOR) for (int i = 0; i < c.length; i++) if (StateInfo.hopper[i]) { c[i] = 16; a[i] = 16; }
        standAny = a; standCol = c;
    }
    /** The top of a state's collision shape over its whole column / its highest point, in sixteenths, as the bot's
     *  footing sees them (stand16, and where the route search lands or needs a level floor). */
    static int colTopS(int s) { if (standCol == null) standTops(); return standCol[s]; }
    static int anyTopS(int s) { if (standCol == null) standTops(); return standAny[s]; }

    /** WALK_WAY (revision "walkway", Rust `Grid::hang_floor`): the bottom of a hanging piece of scaffolding counts as a
     *  floor (stand16), as it is one to whoever comes in from the side or from above: from the first walkway piece on
     *  (BuildState.setHangFloor). Rust also forgets its stand16 cache, scan words and dry pockets here; Java has none. */
    public boolean hangFloor;
    /** MCB_HANGTALL: a fence under a hanging piece counts for the height of the feet in it. */
    static final boolean HANG_TALL = Sw.env("MCB_HANGTALL") != null;
    private static boolean[] hangPiece;
    private static byte[] scafDist;
    private static void scafTables() {
        boolean[] h = new boolean[StateInfo.N]; byte[] d = new byte[StateInfo.N];
        for (int s = 0; s < StateInfo.N; s++) {
            if (!StateInfo.scaffolding[s]) continue;
            d[s] = StateInfo.scaffoldDistance[s];
            h[s] = d[s] != 0 && StateInfo.scaffoldBottom[s];
        }
        scafDist = d; hangPiece = h;
    }
    /** WALK_WAY (Rust stand_info bit 18): a piece of scaffolding that hangs on its neighbours (distance != 0, bottom). */
    /** LAVA_HANG (MCB_LAVA_HANG): no scaffolding column is taken down from a piece it may hold up, where that piece hangs over lava. */
    static final boolean LAVA_HANG = Sw.env("MCB_LAVA_HANG") != null;
    /** Would a body with its feet in (x, y, z) come down in lava when the scaffolding column at (px, pz) goes, from py up? True on a piece without a
     *  column of its own down to something solid, within the seven steps scaffolding reaches, with lava as the first thing below that is not air. */
    boolean hangsOverLava(int x, int y, int z, int px, int py, int pz) {
        int fy = in(x, y, z) && StateInfo.scaffolding[get(x, y, z)] ? y : y - 1;
        if (!in(x, fy, z) || !StateInfo.scaffolding[get(x, fy, z)] || fy < py || Math.abs(x - px) + Math.abs(z - pz) > 7) return false;
        int yy = fy;
        while (in(x, yy, z) && StateInfo.scaffolding[get(x, yy, z)]) yy--;
        while (in(x, yy, z) && get(x, yy, z) == 0) yy--;
        return in(x, yy, z) && StateInfo.lava[get(x, yy, z)];
    }

    static boolean hangPiece(int s) { if (hangPiece == null) scafTables(); return hangPiece[s]; }
    /** The `distance` of a scaffolding state (0 for anything else). */
    static int scafDistance(int s) { if (hangPiece == null) scafTables(); return scafDist[s]; }

    /**
     * Height of the player's feet above the bottom of cell (x,y,z) in 1/16 block when standing centred in that
     * column with the feet inside the cell, or -1 if one cannot stand there.
     */
    // (javaspeed) stand16 / stand16At run per cell in the route search: kept small for C2's inlining (hot calls: at
    // most FreqInlineSize = 325 bytes of bytecode), the footing test on the two states in footH, the check mode out.
    public int stand16(int x, int y, int z) {
        int a = get(x, y, z), b = get(x, y - 1, z);
        if ((StateInfo.hazard[a] || StateInfo.hazard[b])) return -1;   // (a lit campfire, magma, cactus ...: it would hurt)
        if (LAVA_MARGIN && lavaNear(x, y, z)) return -1;
        // (MCB_FLUIDS) no stand in poured water or lava: feet in a fluid float, and the bot cannot step out of it
        if (noWade && (StateInfo.fluid[a] || StateInfo.fluid[get(x, y + 1, z)]) && !wadable(a, get(x, y + 1, z))) return -1;
        if (dryOnly && (wet(a) || wet(get(x, y + 1, z)))) return -1;
        if (dryFar >= 0 && offLimits(x, y, z, a, get(x, y + 1, z))) return -1;
        // (survival) SWIM: no wading along the bottom with the head under water
        if (swimOn && StateInfo.water[a] && StateInfo.water[get(x, y + 1, z)]) return -1;
        int h = footH(a, b);
        if (h < 0) return -1;
        // head room: the body occupies [h, h + 28.8] sixteenths above the cell bottom; anything solid in those cells is in the way
        int top = h + 29;
        int s1 = get(x, y + 1, z);
        if (StateInfo.hazard[s1]) return -1;
        if (!StateInfo.walkThrough[s1] && 16 + StateInfo.anyBottom[s1] < top) return -1;
        if (top > 32) {
            int s2 = get(x, y + 2, z);
            if (!StateInfo.walkThrough[s2] && 32 + StateInfo.anyBottom[s2] < top) return -1;
        }
        return h;
    }

    /** (MCB_CROUCH) The sneaking body is 1.5 high (24 sixteenths, not 29): the height of the feet when a bot that SNEAKS
     *  fits in a cell column that stand16 refuses only for head room, else -1. Not used by any route search. */
    public int stand16Crouch(int x, int y, int z) {
        int a = get(x, y, z), b = get(x, y - 1, z);
        if (StateInfo.hazard[a] || StateInfo.hazard[b]) return -1;
        if (LAVA_MARGIN && lavaNear(x, y, z)) return -1;
        if (StateInfo.fluid[a] || StateInfo.fluid[get(x, y + 1, z)]) return -1;
        int h = footH(a, b);
        if (h < 0) return -1;
        int top = h + 24;
        int s1 = get(x, y + 1, z);
        if (StateInfo.hazard[s1]) return -1;
        if (!StateInfo.walkThrough[s1] && 16 + StateInfo.anyBottom[s1] < top) return -1;
        if (top > 32) {
            int s2 = get(x, y + 2, z);
            if (!StateInfo.walkThrough[s2] && 32 + StateInfo.anyBottom[s2] < top) return -1;
        }
        return h;
    }

    /** stand16's footing from the states of the feet cell (a) and the cell below (b): the height of the feet (>= 0),
     *  or -1 if there is nothing to stand on. */
    private int footH(int a, int b) {
        int h;
        int ta = colTopS(a);
        if (hangFloor && hangPiece(a)) {
            h = 2;                                                  // (WALK_WAY) inside a hanging piece of scaffolding, on its bottom
            // (MCB_HANGTALL: a fence or a wall under the piece reaches up through it, and that is what carries the feet)
            if (HANG_TALL) h = Math.max(h, colTopS(b) - 16);
        } else if (StateInfo.walkThrough[a]) {
            int tb = colTopS(b);
            if (tb < 16 || anyTopS(b) != tb) return -1;   // nothing to stand on, or an uneven top (stairs ...)
            h = tb - 16;
        } else if (ta > 0 && ta < 16 && StateInfo.colBottom[a] == 0 && anyTopS(a) == ta) {
            h = ta;                                                 // a slab, carpet, snow layer ... in the feet cell
            // (a carpet on a fence: the fence reaches up through it, and that is what carries the feet)
            int over = colTopS(b) - 16;
            if (over > h) { if (anyTopS(b) != colTopS(b)) return -1; h = over; }
        } else return -1;
        return h;
    }

    /** MCB_FLUIDS: the bot pours water and lava; it never stands in them. Set by the {@link Builder} of a build that has
     *  something to pour; every other build and walk goes as without the switch. */
    boolean noWade;
    /** MCB_WATERMOVE : the bot walks through shallow water, running or still, with the head dry ({@link WaterSteer}). */
    public static final boolean WATERMOVE = Sw.env("MCB_WATERMOVE") != null;
    static boolean wadable(int feet, int head) { return WATERMOVE && StateInfo.water[feet] && StateInfo.walkThrough[feet] && !StateInfo.fluid[head]; }
    /** The same while a client goes about a target cell that holds water (Builder.doCell0): the mod pauses the
     *  job as soon as the player is in water, so neither the stand for that cell nor the way there is in it. */
    boolean dryOnly;
    /** (MCB_QUARRYHILL) The planner is shown more of the world than this many blocks round the box and one below its floor:
     *  no stand in water out there. A pond at the foot of the slope came into view, the bot waded in, could not climb out
     *  (a 26.2 player does not jump a block up out of water) and drowned. Set once, before the first search; -1: no such rule. */
    int dryFar = -1;
    /** (MCB_QUARRYHILL) On a trip for new temporary blocks the rules for out there hold everywhere (see {@link #dryOnly}, which is set with it). */
    boolean trip;
    /** (MCB_QUARRYHILL) The client mod pauses the job with lava within 4 blocks of the player (Safety, Config.hazardRadius): one more, for a step or a jump. */
    static final int LAVA_KEEP = 5;
    /** (MCB_QUARRYHILL) The cells of the grid within LAVA_KEEP of lava (a cube, as Safety looks); null: none near. */
    private java.util.BitSet byLava;
    /** Turns the rules for the farther part of the world on ({@link #dryFar}); once, before the first search: what lava there is does not change by the bot's doing. */
    void farRules(int margin) {
        dryFar = margin;
        java.util.BitSet near = null;
        int r = LAVA_KEEP;
        for (int y = y0 - r; y < y0 + ny + r; y++) for (int z = z0 - r; z < z0 + nz + r; z++) for (int x = x0 - r; x < x0 + nx + r; x++) {
            if (!StateInfo.lava[get(x, y, z)]) continue;
            if (near == null) near = new java.util.BitSet(cur.length);
            for (int cy = Math.max(y0, y - r); cy <= Math.min(y0 + ny - 1, y + r); cy++) for (int cz = Math.max(z0, z - r); cz <= Math.min(z0 + nz - 1, z + r); cz++)
                for (int cx = Math.max(x0, x - r); cx <= Math.min(x0 + nx - 1, x + r); cx++) near.set(idx(cx, cy, cz));
        }
        byLava = near;
    }
    /** No stand out there (or anywhere, on a trip): in water, or so near lava that the client mod would stop the job. */
    private boolean offLimits(int x, int y, int z, int feet, int head) {
        return (trip || far(x, y, z)) && ((wet(feet) || wet(head)) && !wadable(feet, head) || byLava != null && in(x, y, z) && byLava.get(idx(x, y, z)));
    }
    boolean far(int x, int y, int z) {
        return y < oy - 1 || x < ox - dryFar || x >= ox + sx + dryFar || z < oz - dryFar || z >= oz + sz + dryFar;
    }
    /** A fluid, or a waterlogged block: the feet on a slab in water are in the water too (the game's isInWater). */
    static boolean wet(int s) { return StateInfo.fluid[s] || StateInfo.dewater[s] != s; }
    // ------------------------------------------------------------------ MCBX_PFCELL
    /** MCBX_PFCELL: the route search reads cells of a column it knows to be inside the grid by index (idx = idx(x, y, z)
     *  of that column at level y; colIn: the column is inside), not through get()'s bounds tests and index arithmetic;
     *  stand16 / rung / hang have such forms too. Same answers (MCBX_PFCELL=check compares every one with get()). */
    static final boolean PFC = PerfSw.PFCELL != PerfSw.OFF, PFC_CHECK = PerfSw.PFCELL == PerfSw.CHECK;
    int getAt(boolean colIn, int idx, int x, int y, int z, int dy) {
        int yy = y + dy - y0;
        int v;
        if (colIn && yy >= 0 && yy < ny) { int j = idx + dy * nx * nz; if (REC && recOn) recRead(j); v = cur[j]; }
        else v = get(x, y + dy, z);
        if (PFC_CHECK) getAtCheck(v, x, y + dy, z);
        return v;
    }
    private void getAtCheck(int v, int x, int y, int z) {
        if (v != get(x, y, z)) throw new IllegalStateException("MCBX_PFCELL=check: cell " + x + "," + y + "," + z);
    }
    int stand16At(boolean colIn, int idx, int x, int y, int z) {
        int r = stand16At0(colIn, idx, x, y, z);
        if (PFC_CHECK) stand16AtCheck(r, x, y, z);
        return r;
    }
    private void stand16AtCheck(int r, int x, int y, int z) {
        if (r != stand16(x, y, z)) throw new IllegalStateException("MCBX_PFCELL=check: stand16 " + x + "," + y + "," + z);
    }
    private int stand16At0(boolean colIn, int idx, int x, int y, int z) {
        int a = getAt(colIn, idx, x, y, z, 0), b = getAt(colIn, idx, x, y, z, -1);
        if ((StateInfo.hazard[a] || StateInfo.hazard[b])) return -1;
        if (LAVA_MARGIN && lavaNear(x, y, z)) return -1;
        if (swimOn && StateInfo.water[a] && StateInfo.water[getAt(colIn, idx, x, y, z, 1)]) return -1;
        if (noWade && (StateInfo.fluid[a] || StateInfo.fluid[getAt(colIn, idx, x, y, z, 1)]) && !wadable(a, getAt(colIn, idx, x, y, z, 1))) return -1;   // (idea-fluids)
        if (dryOnly && (wet(a) || wet(getAt(colIn, idx, x, y, z, 1)))) return -1;
        if (dryFar >= 0 && offLimits(x, y, z, a, getAt(colIn, idx, x, y, z, 1))) return -1;
        int h = footH(a, b);
        if (h < 0) return -1;
        int top = h + 29;
        int s1 = getAt(colIn, idx, x, y, z, 1);
        if (StateInfo.hazard[s1]) return -1;
        if (!StateInfo.walkThrough[s1] && 16 + StateInfo.anyBottom[s1] < top) return -1;
        if (top > 32) {
            int s2 = getAt(colIn, idx, x, y, z, 2);
            if (!StateInfo.walkThrough[s2] && 32 + StateInfo.anyBottom[s2] < top) return -1;
        }
        return h;
    }
    int rungAt(boolean colIn, int idx, int x, int y, int z) {
        int s = getAt(colIn, idx, x, y, z, 0), k = StateInfo.rung[s];
        if (k <= 1) return k;
        int b = getAt(colIn, idx, x, y, z, -1);
        return StateInfo.rung[b] == 1 && StateInfo.rungFacing[b] == StateInfo.rungFacing[s] ? k : 0;
    }
    boolean hangAt(boolean colIn, int idx, int x, int y, int z) {
        boolean r;
        if (rungAt(colIn, idx, x, y, z) == 0) r = false;
        else { int s1 = getAt(colIn, idx, x, y, z, 1); r = StateInfo.walkThrough[s1] || StateInfo.rung[s1] != 0; }
        if (PFC_CHECK && r != hang(x, y, z)) throw new IllegalStateException("MCBX_PFCELL=check: hang " + x + "," + y + "," + z);
        return r;
    }

    /** (survival) MCB_LAVAGUARD: no stand with lava beside the feet, the head or the floor (a step, a knock-back or a
     *  flow away from burning). */
    static final boolean LAVA_MARGIN = Sw.env("MCB_LAVAGUARD") != null;
    boolean lavaNear(int x, int y, int z) {
        if (LVB && lavaStamp != 0 && !(REC && recOn)) {
            int r = lavaNearBlocks(x, y, z);
            if (r == 0) { if (LVB_CHECK && lavaNearOld(x, y, z)) throw new IllegalStateException("MCBX_PFLAVA=check: lava near " + x + "," + y + "," + z); return false; }
        }
        return lavaNearOld(x, y, z);
    }

    // ------------------------------------------------------------------ MCBX_PFLAVA
    /** MCBX_PFLAVA (design /work/designs/planner5-lava.md): while a search runs (lavaStamp != 0, set by Nav), lavaNear of
     *  a cell whose 3x3x3 neighbourhood lies inside the grid answers "no lava" from per-block (8x8x8, grid-relative)
     *  bits "no lava among the block's grid cells", each computed once per search from cur. A block with lava, a
     *  neighbourhood touching the grid's border, or a recording search (PFDRY / replay lists every read) take the old
     *  path. cur does not change during a search, so a bit computed in the search holds for the whole search. */
    static final boolean LVB = PerfSw.PFLAVA != PerfSw.OFF, LVB_CHECK = PerfSw.PFLAVA == PerfSw.CHECK;
    int lavaStamp;
    private int[] lbStamp; private boolean[] lbLava; private int lbNx, lbNy, lbNz;
    /** 0: no lava within reach (sure); -1: not known this way */
    private int lavaNearBlocks(int x, int y, int z) {
        int dx = x - x0, dy = y - y0, dz = z - z0;
        if (dx < 1 || dy < 1 || dz < 1 || dx + 1 >= nx || dy + 1 >= ny || dz + 1 >= nz) return -1;
        if (lbStamp == null) { lbNx = (nx + 7) >> 3; lbNy = (ny + 7) >> 3; lbNz = (nz + 7) >> 3; lbStamp = new int[lbNx * lbNy * lbNz]; lbLava = new boolean[lbStamp.length]; }
        for (int by = (dy - 1) >> 3; by <= (dy + 1) >> 3; by++)
            for (int bz = (dz - 1) >> 3; bz <= (dz + 1) >> 3; bz++)
                for (int bx = (dx - 1) >> 3; bx <= (dx + 1) >> 3; bx++)
                    if (blockLava(bx, by, bz)) return -1;
        return 0;
    }
    private boolean blockLava(int bx, int by, int bz) {
        int b = (by * lbNz + bz) * lbNx + bx;
        if (lbStamp[b] == lavaStamp) return lbLava[b];
        boolean lava = false;
        int xe = Math.min(nx, (bx + 1) << 3), ye = Math.min(ny, (by + 1) << 3), ze = Math.min(nz, (bz + 1) << 3);
        scan:
        for (int yy = by << 3; yy < ye; yy++)
            for (int zz = bz << 3; zz < ze; zz++) {
                int base = (yy * nz + zz) * nx;
                for (int xx = bx << 3; xx < xe; xx++) if (StateInfo.lava[cur[base + xx]]) { lava = true; break scan; }
            }
        lbStamp[b] = lavaStamp; lbLava[b] = lava;
        return lava;
    }

    private boolean lavaNearOld(int x, int y, int z) {
        for (int dy = -1; dy <= 1; dy++) {
            if (StateInfo.lava[get(x, y + dy, z)]) return true;
            if (StateInfo.lava[get(x + 1, y + dy, z)] || StateInfo.lava[get(x - 1, y + dy, z)] || StateInfo.lava[get(x, y + dy, z + 1)] || StateInfo.lava[get(x, y + dy, z - 1)]) return true;
        }
        return false;
    }

    /** (survival) MCB_SWIM: water is swum through at its surface (Nav.SWIM). */
    public static final boolean SWIM = Sw.env("MCB_SWIM") != null || WATERMOVE;
    /** Whether routes over this grid swim: SWIM unless its owner sets it. */
    public boolean swimOn = SWIM;
    /** (SWIM) A cell to swim in at the surface: water in it, air (no water, nothing solid) above, nowhere to wade. */
    public boolean swimCell(int x, int y, int z) {
        int a = get(x, y, z);
        if (!StateInfo.water[a]) return false;
        int b = get(x, y + 1, z);
        if (StateInfo.water[b] || !StateInfo.walkThrough[b] || StateInfo.lava[b]) return false;
        return stand16(x, y, z) < 0 && !(LAVA_MARGIN && lavaNear(x, y, z));
    }

    /** (MCB_WATERMOVE) Water to stand in with the head in air, whatever the rules of the moment say about standing in it ({@link #stand16}). */
    boolean wadeCell(int x, int y, int z) {
        int a = get(x, y, z), b = get(x, y + 1, z), u = get(x, y - 1, z);
        return wadable(a, b) && StateInfo.walkThrough[b] && !StateInfo.hazard[a] && !StateInfo.hazard[b] && !StateInfo.hazard[u] && footH(a, u) >= 0;
    }

    public boolean passable(int x, int y, int z) { return StateInfo.walkThrough[get(x, y, z)]; }
    /**
     * Climbing: 0 = nothing to climb in this cell; 1 = a ladder; 2 = an open trapdoor that carries on the ladder under
     * it (same facing: the game lets one climb it); 3 = such a trapdoor, closed - to be opened by hand first.
     */
    public int rung(int x, int y, int z) {
        int s = get(x, y, z), k = StateInfo.rung[s];
        if (k <= 1) return k;
        int b = get(x, y - 1, z);
        return StateInfo.rung[b] == 1 && StateInfo.rungFacing[b] == StateInfo.rungFacing[s] ? k : 0;
    }

    /** Can the player be on the ladder in cell (x,y,z), feet at the bottom of the cell, centred: room for the head? */
    public boolean hang(int x, int y, int z) {
        if (rung(x, y, z) == 0) return false;
        int s1 = get(x, y + 1, z);
        return StateInfo.walkThrough[s1] || StateInfo.rung[s1] != 0;
    }

    public boolean isTower(int x, int y, int z) { return StateInfo.scaffolding[get(x, y, z)]; }
    public boolean solidCube(int x, int y, int z) { return StateInfo.fullCube[get(x, y, z)]; }
    public boolean isAir(int x, int y, int z) { return get(x, y, z) == 0; }
}
