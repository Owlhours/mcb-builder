package mcb.b2p;

/**
 * The binary world of SPEC §1 over the working box: each cell is air or solid (terrain, a placed shape cell, a
 * standing lift cell, or a stray durable block of an execution trace). Cells outside the box read as air. Attached
 * and excluded cells are air here; the callers keep their placed-state elsewhere.
 *
 * <p>Holds the model's queries: stance (§1.2), walk-graph edges (§1.3), breadth-first connectivity over the walk
 * graph, the openness flood (§8.4), and the gate box / sky box footprints (§0.4).
 */
public final class World {
    public static final byte AIR = 0, TERRAIN = 1, SHAPE = 2, LIFT = 3, STRAY = 4;
    /** The cardinal directions in the spec's fixed order: +z, +x, -z, -x. */
    public static final int[] DX = {0, 1, 0, -1}, DZ = {1, 0, -1, 0};

    public final int x0, y0, z0, nx, ny, nz;
    final byte[] g;
    /** The x/z rectangle R of the schematic cells (inclusive); rEmpty when there are none. */
    public final int rx0, rz0, rx1, rz1;
    public final boolean rEmpty;
    /** Bumped on every change, for callers that cache. */
    public long version;

    // scratch for searches (stamped, so nothing is cleared between searches)
    private final int[] seen;
    private int stamp;
    private int[] queue = new int[256];

    public World(int[] box, int[] r) {
        x0 = box[0]; y0 = box[1]; z0 = box[2];
        nx = box[3] - box[0] + 1; ny = box[4] - box[1] + 1; nz = box[5] - box[2] + 1;
        if (nx <= 0 || ny <= 0 || nz <= 0) throw new IllegalArgumentException("empty box");
        long n = (long) nx * ny * nz;
        if (n > 200_000_000L) throw new IllegalArgumentException("box too large: " + n + " cells");
        g = new byte[(int) n];
        seen = new int[(int) n];
        if (r == null) { rEmpty = true; rx0 = rz0 = 1; rx1 = rz1 = 0; }
        else { rEmpty = false; rx0 = r[0]; rz0 = r[1]; rx1 = r[2]; rz1 = r[3]; }
    }

    public boolean in(int x, int y, int z) {
        return x >= x0 && y >= y0 && z >= z0 && x < x0 + nx && y < y0 + ny && z < z0 + nz;
    }
    int idx(int x, int y, int z) { return ((y - y0) * nz + (z - z0)) * nx + (x - x0); }
    public byte get(int x, int y, int z) { return in(x, y, z) ? g[idx(x, y, z)] : AIR; }
    public void set(int x, int y, int z, byte v) {
        if (!in(x, y, z)) throw new IllegalArgumentException("outside the box: (" + x + "," + y + "," + z + ")");
        boolean p0 = passable(x, y, z), p1 = passable(x, y - 1, z);
        g[idx(x, y, z)] = v;
        version++;
        if (reachCache.isEmpty()) return;
        boolean q0 = passable(x, y, z), q1 = passable(x, y - 1, z);
        if (p0 != q0) reachChanged(x, y, z, q0);
        if (p1 != q1) reachChanged(x, y - 1, z, q1);
    }
    public boolean solid(int x, int y, int z) { return get(x, y, z) != AIR; }
    /** Solid for the openness flood: lift cells count as air there (§8.4). */
    boolean floodSolid(int x, int y, int z) { byte v = get(x, y, z); return v != AIR && v != LIFT; }

    /** §1.2: F-1 solid, F and F+up air. */
    public boolean stance(int x, int y, int z) { return solid(x, y - 1, z) && !solid(x, y, z) && !solid(x, y + 1, z); }

    public boolean inR(int x, int z) { return !rEmpty && x >= rx0 && x <= rx1 && z >= rz0 && z <= rz1; }

    /** Is there a walk-graph edge between stances a and b (§1.3)? Both must be stances; b one cardinal step away. */
    public boolean edge(int ax, int ay, int az, int bx, int by, int bz) {
        if (Math.abs(ax - bx) + Math.abs(az - bz) != 1 || Math.abs(ay - by) > 1) return false;
        if (!stance(ax, ay, az) || !stance(bx, by, bz)) return false;
        if (by == ay) return true;
        if (by == ay + 1) return !solid(ax, ay + 2, az);   // step up: two above A's feet is air
        return !solid(bx, by + 2, bz);                    // step down: two above B's feet is air
    }

    /** The up to 4 walk-graph neighbours of stance (x,y,z) as packed indices into out; returns the count. Only
     *  neighbours inside the box (a stance needs a solid cell under it, which only the box has). */
    private int neighbours(int x, int y, int z, int[] out) {
        int n = 0;
        for (int d = 0; d < 4; d++) {
            int bx = x + DX[d], bz = z + DZ[d];
            if (stance(bx, y, bz)) out[n++] = idx(bx, y, bz);
            else if (stance(bx, y + 1, bz) && !solid(x, y + 2, z)) out[n++] = idx(bx, y + 1, bz);
            else if (stance(bx, y - 1, bz) && !solid(bx, y + 1, bz)) out[n++] = idx(bx, y - 1, bz);
        }
        return n;
    }

    /** Walk distance from stance a to stance b, -1 when not connected, -2 when the search gave up after budget
     *  visited stances (budget &lt;= 0: none). */
    public int distance(int ax, int ay, int az, int bx, int by, int bz, int budget) {
        if (!stance(ax, ay, az) || !stance(bx, by, bz) || !in(ax, ay, az) || !in(bx, by, bz)) return -1;
        if (ax == bx && ay == by && az == bz) return 0;
        int target = idx(bx, by, bz);
        int st = ++stamp;
        int head = 0, tail = 0;
        int a = idx(ax, ay, az);
        push(tail++, a); seen[a] = st;
        int levelEnd = tail, dist = 0, visited = 1;
        int[] nb = new int[4];
        while (head < tail) {
            if (head == levelEnd) { dist++; levelEnd = tail; }
            int c = queue[head++];
            int cx = x0 + c % nx, cz = z0 + (c / nx) % nz, cy = y0 + c / (nx * nz);
            int k = neighbours(cx, cy, cz, nb);
            for (int i = 0; i < k; i++) {
                int b = nb[i];
                if (seen[b] == st) continue;
                if (b == target) return dist + 1;
                seen[b] = st;
                push(tail++, b);
                if (budget > 0 && ++visited >= budget) return -2;
            }
        }
        return -1;
    }

    // walk verdicts of one sweep: walkMark[c] == walkStamp means c's component was searched in this sweep, and
    // walkOpen[c] says whether it holds a stance with an open flood
    private int walkStamp;
    private int[] walkMark;
    private boolean[] walkOpen;

    /** Starts a new set of {@link #walkToOpen} questions on the current world (verdicts are shared until then). */
    public void walkBegin() {
        if (walkMark == null) { walkMark = new int[g.length]; walkOpen = new boolean[g.length]; }
        walkStamp++;
    }

    /** Does a walk from one of the given stances (keys) meet a stance whose flood gets out of R? Searches whole
     *  walk components (stopping at the first open stance) and remembers the verdict for every stance it saw until
     *  the next {@link #walkBegin}. */
    public boolean walkToOpen(long[] starts, int n) {
        int[] nb = new int[4];
        for (int i = 0; i < n; i++) {
            int x = B2p.kx(starts[i]), y = B2p.ky(starts[i]), z = B2p.kz(starts[i]);
            if (!in(x, y, z) || !stance(x, y, z)) continue;
            int s0 = idx(x, y, z);
            if (walkMark[s0] == walkStamp) { if (walkOpen[s0]) return true; continue; }
            int head = 0, tail = 0;
            walkMark[s0] = walkStamp; walkOpen[s0] = false; push(tail++, s0);
            boolean open = false;
            while (head < tail && !open) {
                int c = queue[head++];
                int cx = x0 + c % nx, cz = z0 + (c / nx) % nz, cy = y0 + c / (nx * nz);
                if (open(cx, cy, cz)) { open = true; break; }
                int k = neighbours(cx, cy, cz, nb);
                for (int j = 0; j < k; j++) {
                    int b = nb[j];
                    if (walkMark[b] == walkStamp) { if (walkOpen[b]) open = true; continue; }
                    walkMark[b] = walkStamp; walkOpen[b] = false; push(tail++, b);
                }
            }
            for (int j = 0; j < tail; j++) walkOpen[queue[j]] = open;
            if (open) return true;
        }
        return false;
    }

    /** Marks the walk-graph component of stance (fx,fy,fz) (nothing when it is no stance in the box) and returns
     *  the mark for {@link #marked}; valid until the next search. */
    public int component(int fx, int fy, int fz) {
        int st = ++stamp;
        if (!in(fx, fy, fz) || !stance(fx, fy, fz)) return st;
        int head = 0, tail = 0;
        int f = idx(fx, fy, fz);
        seen[f] = st; push(tail++, f);
        int[] nb = new int[4];
        while (head < tail) {
            int c = queue[head++];
            int cx = x0 + c % nx, cz = z0 + (c / nx) % nz, cy = y0 + c / (nx * nz);
            int k = neighbours(cx, cy, cz, nb);
            for (int i = 0; i < k; i++) {
                int b = nb[i];
                if (seen[b] == st) continue;
                seen[b] = st; push(tail++, b);
            }
        }
        return st;
    }
    /** Is (x,y,z) in the component marked by {@link #component} (and still a stance)? */
    public boolean marked(int mark, int x, int y, int z) { return in(x, y, z) && seen[idx(x, y, z)] == mark && stance(x, y, z); }

    private void push(int at, int v) {
        if (at == queue.length) queue = java.util.Arrays.copyOf(queue, queue.length * 2);
        queue[at] = v;
    }

    /** Flood passability (§8.4): the cell and the one above are air or standing lift cells. */
    public boolean passable(int x, int y, int z) { return !floodSolid(x, y, z) && !floodSolid(x, y + 1, z); }

    /** The openness flood of §8.4 from (x,y,z): does a flat flood on level y over passable cells reach a column
     *  outside R? The start cell itself is entered whatever it holds. */
    public boolean open(int x, int y, int z) {
        if (!inR(x, z) || !in(x, y, z)) return true;
        return openBy(reach(y), x, y, z);
    }

    /** The same flood as {@link #open}, as a plain search with no cache (for tests). */
    boolean openSlow(int x, int y, int z) {
        if (!inR(x, z) || !in(x, y, z)) return true;
        int st = ++stamp;
        int head = 0, tail = 0;
        int s = idx(x, y, z);
        seen[s] = st; push(tail++, s);
        while (head < tail) {
            int c = queue[head++];
            int cx = x0 + c % nx, cz = z0 + (c / nx) % nz;
            for (int d = 0; d < 4; d++) {
                int bx = cx + DX[d], bz = cz + DZ[d];
                if (!passable(bx, y, bz)) continue;
                if (!inR(bx, bz) || !in(bx, y, bz)) return true;
                int b = idx(bx, y, bz);
                if (seen[b] == st) continue;
                seen[b] = st; push(tail++, b);
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- reach maps, kept up to date
    /** Reach maps of the levels asked for so far (see {@link #outsideReach}), kept exact under {@link #set}. */
    private final java.util.HashMap<Integer, boolean[]> reachCache = new java.util.HashMap<>();
    private int[] localSeen;
    /** the reach-map code's own queue (a walk may ask for a map while it searches) */
    private int[] rqueue = new int[256];
    private void rpush(int at, int v) {
        if (at == rqueue.length) rqueue = java.util.Arrays.copyOf(rqueue, rqueue.length * 2);
        rqueue[at] = v;
    }
    private int localStamp;
    static final int LOCAL_BUDGET = 512;

    /** Per level with a cached map: the cells that left the map since the last {@link #takeShrunk} (each a single
     *  passable cell lost, its neighbours still joined), or FULL when the map was dropped (any cell may have left). */
    private final java.util.HashMap<Integer, java.util.List<Long>> shrunk = new java.util.HashMap<>();
    public static final java.util.List<Long> FULL = java.util.List.of();
    private void dropReach(int y) { reachCache.remove(y); shrunk.put(y, FULL); }

    /** What left level y's reach map since the last call: null (nothing), {@link #FULL} (unknown: the map was
     *  dropped or never made), or the cells that left. */
    public java.util.List<Long> takeShrunk(int y) {
        if (!reachCache.containsKey(y) && !shrunk.containsKey(y)) return FULL;
        return shrunk.remove(y);
    }

    /** The reach map of level y (cached; the caller must not change it). */
    public boolean[] reach(int y) { return reachCache.computeIfAbsent(y, this::outsideReach); }

    /** Cell (x,y,z) changed its flood passability on level y: update that level's cached map, or drop it when the
     *  change may cut a region off and a local search cannot show that it does not. */
    private void reachChanged(int x, int y, int z, boolean nowPassable) {
        boolean[] r = reachCache.get(y);
        if (r == null || rEmpty) return;
        if (!inR(x, z)) {
            // a cell of the ring just outside R is an exit for its neighbours in R
            if (x < rx0 - 1 || x > rx1 + 1 || z < rz0 - 1 || z > rz1 + 1) return;
            if (!nowPassable) { dropReach(y); return; }
            for (int d = 0; d < 4; d++) {
                int bx = x + DX[d], bz = z + DZ[d];
                if (inR(bx, bz) && passable(bx, y, bz)) grow(r, bx, y, bz);
            }
            return;
        }
        int w = rx1 - rx0 + 1, i = (z - rz0) * w + (x - rx0);
        if (nowPassable) {
            boolean join = false;
            for (int d = 0; d < 4 && !join; d++) {
                int bx = x + DX[d], bz = z + DZ[d];
                join = inR(bx, bz) ? r[(bz - rz0) * w + (bx - rx0)] : passable(bx, y, bz);
            }
            if (join) grow(r, x, y, z);
            return;
        }
        if (!r[i]) return;
        r[i] = false;
        if (!stillJoined(x, y, z, r)) dropReach(y);
        else {
            java.util.List<Long> l = shrunk.computeIfAbsent(y, k -> new java.util.ArrayList<>());
            if (l != FULL) l.add(B2p.key(x, y, z));
        }
    }

    /** Passable cell (x,y,z) of R is joined to the outside: add it and what it joins to the map. */
    private void grow(boolean[] r, int x, int y, int z) {
        int w = rx1 - rx0 + 1, i = (z - rz0) * w + (x - rx0);
        if (r[i]) return;
        int head = 0, tail = 0;
        r[i] = true; rpush(tail++, i);
        while (head < tail) {
            int c = rqueue[head++];
            int cx = rx0 + c % w, cz = rz0 + c / w;
            for (int d = 0; d < 4; d++) {
                int bx = cx + DX[d], bz = cz + DZ[d];
                if (!inR(bx, bz)) continue;
                int b = (bz - rz0) * w + (bx - rx0);
                if (r[b] || !passable(bx, y, bz)) continue;
                r[b] = true; rpush(tail++, b);
            }
        }
    }

    /** After cell c of level y stopped being passable: are its passable neighbours in R still joined to the
     *  outside? Shown by one bounded flood (without c) from the first of them: it must meet every other one, and
     *  also get out of R when c touched the outside itself. False when the budget runs out (unknown). */
    private boolean stillJoined(int x, int y, int z, boolean[] r) {
        int w = rx1 - rx0 + 1;
        int[] nb = new int[4];
        int k = 0;
        boolean touchesOutside = false;
        for (int d = 0; d < 4; d++) {
            int bx = x + DX[d], bz = z + DZ[d];
            if (!passable(bx, y, bz)) continue;
            if (!inR(bx, bz)) touchesOutside = true;
            else nb[k++] = (bz - rz0) * w + (bx - rx0);
        }
        if (k == 0) return true;
        if (localSeen == null) localSeen = new int[r.length];
        int st = ++localStamp;
        int[] q = new int[LOCAL_BUDGET + 4];
        int head = 0, tail = 0, found = 1;
        boolean out = false;
        localSeen[nb[0]] = st; q[tail++] = nb[0];
        while (head < tail) {
            int c = q[head++];
            int cx = rx0 + c % w, cz = rz0 + c / w;
            for (int d = 0; d < 4; d++) {
                int bx = cx + DX[d], bz = cz + DZ[d];
                if (!passable(bx, y, bz)) continue;
                if (!inR(bx, bz)) { out = true; continue; }
                int b = (bz - rz0) * w + (bx - rx0);
                if (localSeen[b] == st) continue;
                localSeen[b] = st;
                for (int j = 1; j < k; j++) if (nb[j] == b) found++;
                if (found == k && (out || !touchesOutside)) return true;
                if (tail == LOCAL_BUDGET) return false;
                q[tail++] = b;
            }
            if (found == k && (out || !touchesOutside)) return true;
        }
        return false;
    }

    /** For one level y: which cells of R a flood started outside R reaches (passable cells joined to a passable
     *  cell outside R). Indexed (z - rz0) * w + (x - rx0), w = rx1 - rx0 + 1. Used by the V-L3 sweep. */
    public boolean[] outsideReach(int y) {
        if (rEmpty) return new boolean[0];
        int w = rx1 - rx0 + 1, h = rz1 - rz0 + 1, W = w + 2;
        // passability of R and the ring around it, (z - rz0 + 1) * W + (x - rx0 + 1)
        boolean[] pass = new boolean[W * (h + 2)];
        boolean lowIn = y >= y0 && y < y0 + ny, highIn = y + 1 >= y0 && y + 1 < y0 + ny;
        for (int z = rz0 - 1; z <= rz1 + 1; z++) for (int x = rx0 - 1; x <= rx1 + 1; x++) {
            boolean p;
            if (x < x0 || z < z0 || x >= x0 + nx || z >= z0 + nz) p = true;
            else {
                int col = (z - z0) * nx + (x - x0), layer = nx * nz;
                byte a = lowIn ? g[(y - y0) * layer + col] : AIR, b = highIn ? g[(y + 1 - y0) * layer + col] : AIR;
                p = (a == AIR || a == LIFT) && (b == AIR || b == LIFT);
            }
            pass[(z - rz0 + 1) * W + (x - rx0 + 1)] = p;
        }
        boolean[] r = new boolean[w * h];
        int head = 0, tail = 0;
        for (int z = 0; z < h; z++) for (int x = 0; x < w; x++) {
            int pi = (z + 1) * W + (x + 1);
            if (!pass[pi]) continue;
            boolean edge = (x == 0 && pass[pi - 1]) || (x == w - 1 && pass[pi + 1]) || (z == 0 && pass[pi - W]) || (z == h - 1 && pass[pi + W]);
            if (edge) { r[z * w + x] = true; rpush(tail++, z * w + x); }
        }
        while (head < tail) {
            int c = rqueue[head++];
            int cx = c % w, cz = c / w;
            if (cx > 0 && !r[c - 1] && pass[(cz + 1) * W + cx]) { r[c - 1] = true; rpush(tail++, c - 1); }
            if (cx < w - 1 && !r[c + 1] && pass[(cz + 1) * W + cx + 2]) { r[c + 1] = true; rpush(tail++, c + 1); }
            if (cz > 0 && !r[c - w] && pass[cz * W + cx + 1]) { r[c - w] = true; rpush(tail++, c - w); }
            if (cz < h - 1 && !r[c + w] && pass[(cz + 2) * W + cx + 1]) { r[c + w] = true; rpush(tail++, c + w); }
        }
        return r;
    }

    /** With a reach map from {@link #outsideReach}: would the flood started at (x,y,z) get out? */
    public boolean openBy(boolean[] reach, int x, int y, int z) {
        if (!inR(x, z)) return true;
        int w = rx1 - rx0 + 1;
        if (passable(x, y, z) && reach[(z - rz0) * w + (x - rx0)]) return true;
        for (int d = 0; d < 4; d++) {
            int bx = x + DX[d], bz = z + DZ[d];
            if (!passable(bx, y, bz)) continue;
            if (!inR(bx, bz)) return true;
            if (reach[(bz - rz0) * w + (bx - rx0)]) return true;
        }
        return false;
    }

    /** The 10 cells of the gate box of c (levels y-1 and y-2, plus footprint), as keys. */
    public static long[] gateBox(int x, int y, int z) { return plus(x, y - 1, y - 2, z); }
    /** The 10 cells of the sky box of c (levels y+1 and y+2). */
    public static long[] skyBox(int x, int y, int z) { return plus(x, y + 1, y + 2, z); }
    private static long[] plus(int x, int ya, int yb, int z) {
        long[] r = new long[10];
        int n = 0;
        for (int y : new int[] {ya, yb}) {
            r[n++] = B2p.key(x, y, z);
            for (int d = 0; d < 4; d++) r[n++] = B2p.key(x + DX[d], y, z + DZ[d]);
        }
        return r;
    }
}
