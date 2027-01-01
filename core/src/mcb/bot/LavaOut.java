package mcb.bot;

import java.util.Arrays;
import java.util.PriorityQueue;
import mcb.build.StateInfo;

/**
 * MCB_LAVAOUT (found in the simulator, gs-build/src/lava_out.rs): lava touches the body: out of it before anything else, to the nearest dry floor, if there is one with none
 * beside it. Lava ran down the front near the end of 907cf44d, the bot stood in it, and every step it planned failed because the cells round it had become lava.
 */
final class LavaOut {
    // (not final: the unit tests set it)
    static boolean ON = Sw.env("MCB_LAVAOUT") != null;
    /** How far it looks up and down, and how many ticks one attempt may take. */
    private static final int H = 6, TICKS = 160;
    /** In the client mod, which pauses after it: it stays at the keys until no lava has come near for REST ticks (lava runs on, a block in 30 ticks, over whoever stands there paused). */
    static final int REST = 100, LONGEST = 600;
    private static final int HH = 2 * H + 1, NONE = Integer.MAX_VALUE;

    /** What the bot is at, for the client's game thread, which waits for the way out before it pauses ({@link LavaPause}). */
    static final int WORKS = 0, LEAVES = 1, STANDS = 2;

    private final BuildState b;
    /** (MCB_TOWATER, the client mod only; else null) */
    final ToWater water;
    /** How far it looks to the sides. */
    private final int R, W;
    volatile int state = WORKS;
    private long again;
    /** Times it got out of lava. */
    long outs;

    LavaOut(BuildState b) {
        this.b = b;
        water = ToWater.ON && b.rules.fallDamage ? new ToWater(b) : null;
        R = water == null ? 8 : 16;
        W = 2 * R + 1;
        cost = new int[W * W * HH]; came = new int[W * W * HH]; fell = new int[W * W * HH];
    }

    /** Any part of the lower body in lava. */
    boolean inLava() {
        double px = b.c.x(), py = b.c.y(), pz = b.c.z();
        for (int k = 0; k < 4; k++) {
            int x = (int) Math.floor(px + ((k & 1) == 0 ? -0.299 : 0.299)), z = (int) Math.floor(pz + ((k & 2) == 0 ? -0.299 : 0.299));
            if (lava(x, (int) Math.floor(py + 0.05), z) || lava(x, (int) Math.floor(py + 0.9), z)) return true;
        }
        return false;
    }

    /** MCB_LAVANEAR. Lava runs a block in 30 ticks; the bot stood at its work until it was in it, half its health was gone when it was out, and where it had fled to was a corner between the
     *  chests that the lava closed behind it (907cf44d in the simulator, course 204: dead). So: away as soon as it comes near, and not to a place without another way out. */
    // (not final: the unit tests set it)
    static boolean NEAR = Sw.env("MCB_LAVANEAR") != null;
    /** the tick lava last ran into a cell near the bot */
    private long came1 = -1000;
    /** Times it stepped aside. */
    long asides;
    /** Lava ran into a cell that held none: beside the body, over it, or two cells off at its level. (Not a source: that one was put there.) */
    void comes(int x, int y, int z, int s) {
        int d = Math.max(Math.abs(x - b.cx()), Math.abs(z - b.cz())), up = y - b.cy();
        if ((d <= 1 && up >= 0 && up <= 4 || d == 2 && up >= 0 && up <= 1) && !StateInfo.name(s).endsWith("level=0]")) came1 = b.ticks;
    }
    private void stepAside() {
        if (b.ticks - came1 > 10 || !b.c.onGround() || b.g.isTower(b.cx(), b.cy(), b.cz())) return;
        came1 = -1000;
        int[][] way = way(false, true);
        if (way == null || way.length == 0) return;
        state = LEAVES;
        b.lavaHits++;
        asides++;
        try {
            b.c.holdAttack(false);
            b.c.holdUse(false);
            if (b.c.screenOpen()) { b.c.closeScreen(); b.tick(); }
            leave(TICKS, 0, true);
        } finally {
            state = WORKS;
            b.c.releaseKeys();
        }
        b.log("lava comes near: stepped aside, health " + b.c.health());
        if (Trace.sink != null) Trace.sink.event(b.ticks, "lava_near", b.cx(), b.cy(), b.cz(), "");
    }

    /** From every tick. */
    void hook() {
        if (state != WORKS || b.ticks < again || b.c.dead()) return;
        boolean lava = inLava();
        if (!lava && (water == null || !b.c.burning())) { if (NEAR) stepAside(); return; }
        if (water != null) water.begin();
        // (on fire, no lava: only if there is something to do about it)
        if (!lava && !water.fire(b.cx(), b.cy(), b.cz()) && !water.canPour() && way(true) == null) { again = b.ticks + 10; return; }
        state = LEAVES;
        b.lavaHits++;
        float hp = b.c.health();
        boolean out = false;
        try {
            b.c.holdAttack(false);
            b.c.holdUse(false);
            if (water != null && b.c.screenOpen()) { b.c.closeScreen(); b.tick(); }   // (no key does anything while one is open)
            out = b.rules.fallDamage ? leave(LONGEST, REST, false) : leave(TICKS, 0, false);
            // (the client mod pauses here, where the bot stands still, and not in the middle of the step it was at)
            if (b.rules.fallDamage) { state = STANDS; b.c.releaseKeys(); b.tick(); }
        } finally {
            state = WORKS;
            b.c.releaseKeys();
        }
        if (out) outs++; else again = b.ticks + 10;
        b.log((lava ? "lava: out of it " : "on fire: away from it ") + out + (water == null ? "" : b.c.burning() ? ", still burning" : ", not burning") + ", health " + hp + " -> " + b.c.health());
        if (Trace.sink != null) Trace.sink.event(b.ticks, "lava_out", b.cx(), b.cy(), b.cz(), out ? "out" : "still in it");
    }

    /** @param rest ticks it stands on its dry floor before it is done; lava that comes near in that time sends it on */
    private boolean leave(int longest, int rest, boolean early) {
        long t0 = b.ticks, asked = 0;
        int rested = 0, soaked = 0;
        boolean wades = false;
        int[][] way = {};
        int fx = Integer.MIN_VALUE, fy = 0, fz = 0;
        while (b.ticks - t0 < longest && !b.c.dead()) {
            int x = b.cx(), y = b.cy(), z = b.cz();
            boolean burns = water != null && b.c.burning();
            if (x != fx || y != fy || z != fz || b.ticks - asked >= 5 || wades && !burns) {
                fx = x; fy = y; fz = z; asked = b.ticks;
                // (MCB_TOWATER: on fire, into water near by, or out of the lava and then the bucket; put out, or with neither, to a dry floor)
                way = burns && soaked < 40 ? way(true) : null;
                wades = way != null;
                if (burns && !wades && !inLava() && b.c.onGround() && water.canPour()) { water.pour(); fx = Integer.MIN_VALUE; continue; }
                if (way == null) way = way(false, early);
                if (water != null && lava(x, y, z) && water.now(way == null)) { water.pour(); fx = Integer.MIN_VALUE; continue; }
                if (way == null) return !inLava();
            }
            if (wades && way.length == 0) soaked++;
            // (at the end of the way, and dry)
            if (way.length == 0) {
                if (inLava() || !b.c.onGround()) rested = 0; else if (++rested > rest) return true;
                steer(x + 0.5 - b.c.x(), z + 0.5 - b.c.z(), false, false);
                continue;
            }
            rested = 0;
            int[] n = way[0];
            boolean up = n[1] > y || b.c.y() < n[1] - 0.01 || !b.c.onGround() && n[1] == y;
            // (down through scaffolding: sneaking, in the middle of it)
            boolean sink = n[1] < y && b.g.isTower(x, y - 1, z) && n[0] == x && n[2] == z;
            steer(n[0] + 0.5 - b.c.x(), n[2] + 0.5 - b.c.z(), up && !sink, sink);
        }
        return !inLava();
    }

    private void steer(double dx, double dz, boolean up, boolean sink) {
        boolean go = dx * dx + dz * dz > 0.01;
        if (go) b.c.look(Body.yawTo(dx, dz), 0);
        b.c.keys(go, false, false, false, up, sink, go && !up && !sink);
        b.tick();
    }

    private boolean lava(int x, int y, int z) { return StateInfo.lava[b.g.get(x, y, z)]; }
    /** The body may be in this cell: open, or lava, or scaffolding (which lava does not enter). */
    private boolean room(int x, int y, int z) {
        int s = b.g.get(x, y, z);
        return StateInfo.lava[s] || StateInfo.scaffolding[s] || StateInfo.walkThrough[s] && !StateInfo.hazard[s] && !StateInfo.hot[s];
    }

    // ---- the search: cells numbered in a box of W x HH x W round the bot
    private int x0, y0, z0;
    /** (fell: open blocks fallen on the way to a cell, counted only where falls hurt) */
    private final int[] cost, came, fell;
    private final PriorityQueue<Long> open = new PriorityQueue<>();

    /** The cheapest way (feet cells, without the first) to a dry cell with a floor; one with lava beside or above it only if the others are farther. Null: there is none.
     *  Where falls hurt it takes no longer drop than the planner does (the client mod would hold the player back at the edge, in the lava). */
    int[][] dryWay() { return way(false); }
    private int[][] way(boolean wade) { return way(wade, false); }

    /** @param wade (MCB_TOWATER) to water instead, where the head stays out of it and there is a floor in it or beside it; it breaks any fall.
     *  @param early (MCB_LAVANEAR) one that has no way on without lava (under 40 cells, none at the edge of the box) only if there is no other */
    private int[][] way(boolean wade, boolean early) {
        java.util.ArrayList<int[]> dry = early ? new java.util.ArrayList<>() : null;
        int limit = wade ? water.limit() : NONE;
        x0 = b.cx() - R; y0 = b.cy() - H; z0 = b.cz() - R;
        Arrays.fill(cost, NONE);
        open.clear();
        int start = H * W * W + R * W + R, best = -1, bestCost = NONE;
        cost[start] = fell[start] = 0;
        boolean hurts = b.rules.fallDamage;
        open.add((long) start);
        while (!open.isEmpty()) {
            long top = open.poll();
            int c = (int) (top >> 32), i = (int) top;
            if (c > cost[i]) continue;
            if (best >= 0 && c >= bestCost || c > limit || early && c > 300) break;
            int x = x0 + i % W, y = y0 + i / (W * W), z = z0 + i / W % W;
            boolean below = room(x, y - 1, z), onTower = b.g.isTower(x, y - 1, z), floor = !below || onTower, wet = lava(x, y, z);
            boolean swims = water != null && water.water(x, y, z);
            if (wade ? swims && shore(x, y, z) : floor && !wet && !swims && !lava(x, y + 1, z) && (water == null || !water.fire(x, y, z))) {
                int near = 0;
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = 0; dy <= 1; dy++) if (lava(x + dx, y + dy, z + dz)) near++;
                for (int dy = 2; dy <= 4; dy++) if (lava(x, y + dy, z)) near += 2;
                // (it runs on: two blocks off is better than one)
                int far = 0;
                for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) if (Math.max(Math.abs(dx), Math.abs(dz)) == 2 && lava(x + dx, y, z + dz)) far++;
                int all = c + (near > 0 ? 20 + 5 * near : 0) + 3 * far;
                if (early) dry.add(new int[] {all, i}); else if (best < 0 || all < bestCost) { best = i; bestCost = all; }
            }
            boolean falls = hurts && !floor && !wet && !swims && i != start && !b.g.isTower(x, y, z);
            if (!falls) fell[i] = 0;
            if (below && (!falls || fell[i] < b.rules.maxFall16 / 16 || lava(x, y - 1, z) || water != null && overWater(x, y, z))) step(i, x, y - 1, z, onTower ? 10 : 5 + fee(x, y - 1, z) / 2);
            if (falls) continue;   // (straight down)
            if ((wet || swims) && room(x, y + 2, z)) step(i, x, y + 1, z, 40);
            for (int d = 0; d < 4; d++) {
                int a = x + (d == 0 ? 1 : d == 1 ? -1 : 0), e = z + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (room(a, y, e)) { if (room(a, y + 1, e)) step(i, a, y, e, fee(a, y, e)); }
                else if (room(x, y + 2, z) && room(a, y + 1, e) && room(a, y + 2, e) && (floor || wet || swims)) step(i, a, y + 1, e, 10 + fee(a, y + 1, e));
            }
        }
        if (early) best = wayOn(dry);
        if (best < 0) return null;
        int n = 0;
        for (int i = best; i != start; i = came[i]) n++;
        int[][] way = new int[n][];
        for (int i = best; i != start; i = came[i]) way[--n] = new int[] {x0 + i % W, y0 + i / (W * W), z0 + i / W % W};
        return way;
    }

    /** (MCB_LAVANEAR) The cheapest of these dry cells (cost, cell); one of a part (over the level, a step up or down) that is small and does not reach the edge of the box costs 60 more. */
    private int wayOn(java.util.List<int[]> dry) {
        int[] part = new int[W * W * HH];
        java.util.ArrayList<Boolean> on = new java.util.ArrayList<>();
        for (int[] d : dry) part[d[1]] = -1;
        int[] todo = new int[dry.size()];
        for (int[] d : dry) {
            if (part[d[1]] != -1) continue;
            int p = on.size() + 1, n = 0, size = 0;
            boolean edge = false;
            todo[n++] = d[1];
            part[d[1]] = p;
            while (n > 0) {
                int j = todo[--n], x = j % W, z = j / W % W, y = j / (W * W);
                size++;
                edge |= x == 0 || x == W - 1 || z == 0 || z == W - 1;
                for (int e = 0; e < 4; e++) for (int dy = -1; dy <= 1; dy++) {
                    int a = x + (e == 0 ? 1 : e == 1 ? -1 : 0), c = z + (e == 2 ? 1 : e == 3 ? -1 : 0), v = y + dy;
                    if (a < 0 || a >= W || c < 0 || c >= W || v < 0 || v >= HH) continue;
                    int k = v * W * W + c * W + a;
                    if (part[k] == -1) { part[k] = p; todo[n++] = k; }
                }
            }
            on.add(edge || size >= 40);
        }
        int best = -1, bestCost = NONE;
        for (int[] d : dry) { int all = d[0] + (on.get(part[d[1]] - 1) ? 0 : 60); if (all < bestCost) { bestCost = all; best = d[1]; } }
        return best;
    }

    /** (some 25 ticks for a block in lava, 5 in the open) */
    private int fee(int x, int y, int z) { return lava(x, y, z) || water != null && lava(x, y + 1, z) ? 40 : water != null && water.water(x, y, z) ? 20 : 10; }

    private boolean overWater(int x, int y, int z) {
        while (y > y0 && room(x, y - 1, z)) if (water.water(x, --y, z)) return true;
        return false;
    }
    /** Water to stand in, or with a floor to climb out on beside it: the player may be left there paused, with nobody to swim. */
    private boolean shore(int x, int y, int z) {
        if (!room(x, y + 1, z) || lava(x, y + 1, z) || water.water(x, y + 1, z)) return false;
        if (!room(x, y - 1, z)) return true;
        for (int d = 0; d < 4; d++) for (int e = y; e <= y + 1; e++) {
            int a = x + (d == 0 ? 1 : d == 1 ? -1 : 0), c = z + (d == 2 ? 1 : d == 3 ? -1 : 0);
            if (!room(a, e - 1, c) && room(a, e, c) && room(a, e + 1, c) && !lava(a, e, c) && !water.water(a, e, c)) return true;
        }
        return false;
    }

    private void step(int from, int x, int y, int z, int d) {
        if (x < x0 || x - x0 >= W || z < z0 || z - z0 >= W || y - y0 < 1 || y - y0 >= HH - 1) return;
        int k = (y - y0) * W * W + (z - z0) * W + x - x0, c = cost[from] + d;
        if (c >= cost[k]) return;
        cost[k] = c; came[k] = from;
        fell[k] = y < y0 + from / (W * W) ? fell[from] + 1 : 0;
        open.add((long) c << 32 | k);
    }
}
