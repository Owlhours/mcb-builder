package mcb.bot;

import java.util.Map;
import mcb.build.ItemInfo;

/**
 * MCB_LOADWAY. What a load is to hold is found by building on in thought the way the bot does: the next cell is the one Builder.pickNext would take from the last one (the nearest to it, a
 * level at MCB_PICK_DY, one with nothing to attach to later), until the bag is full. The slots are counted as they will be: with what is in the bag already, and without those that the
 * loading leaves free (MCB_PICK_ROOM). {@link LoadAhead} goes by the distance from the cell the trip is for and counts on 35 slots; three stacks a load did not come, and with the chests in
 * the order of the way (MCB_CHESTTOUR) it was often the kind wanted next that stayed there. From the simulator, gs-build/src/area.rs load_way.
 */
final class LoadWay {
    private LoadWay() { }
    static final int NONE = BuildState.NONE;

    /** What is asked of the build. */
    interface Build extends LoadAhead.Build {
        /** Something stands in the cell. */
        boolean full(int x, int y, int z);
        /** A cell of the box that is not to stay empty. */
        boolean wanted(int x, int y, int z);
        /** How many cells of air are below it. */
        int airBelow(int x, int y, int z);
        /** The slots that kind takes up once the load has brought n of it. */
        int slots(int item, int n);
    }
    /** What a cell costs in pickNext beside the way to the side: a level; nothing to attach to, and for each level up with it; nothing yet, but later, with that much air below or more. */
    record Cost(double level, int unattached, int unattachedUp, int later, int laterAir) { }

    /** Arguments as for {@link LoadAhead#plan}; capacity: the slots that may be taken up, temporary blocks and all. */
    static void plan(Build b, int[] next, int ox, int oz, int sx, int sz, int[] at, Cost cost, Map<Integer, Integer> need, int must, int capacity) {
        int px = Math.max(ox, Math.min(ox + sx - 1, at[0])), py = at[1], pz = Math.max(oz, Math.min(oz + sz - 1, at[2]));
        int tilesX = (sx + 7) >> 3, tilesZ = (sz + 7) >> 3;
        int[] pending = new int[tilesX * tilesZ];
        for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++) if (next[z * sx + x] != NONE) pending[(z >> 3) * tilesX + (x >> 3)]++;
        int[] held = new int[ItemInfo.N], stacks = new int[ItemInfo.N];
        int used = 0;
        for (var e : need.entrySet()) if (e.getKey() >= 0) { int it = e.getKey(); held[it] = e.getValue(); stacks[it] = b.slots(it, held[it]); used += stacks[it]; }
        if (must != ItemInfo.NONE && held[must] == ItemInfo.maxStack(must)) held[must] = 0;   // (a whole stack is counted already: that stack is for its cells)
        boolean[] gone = new boolean[next.length];   // (cells that will not go in with this load: they stay in the way of what waits for them)
        while (used < capacity) {
            int btx = (px - ox) >> 3, btz = (pz - oz) >> 3, bx = 0, by = 0, bz = 0;
            double best = Double.MAX_VALUE;
            boolean found = false;
            for (int r = 0; r <= Math.max(tilesX, tilesZ); r++) {
                if (found && (r - 1) * 8 + 1 > best) break;
                for (int dtz = -r; dtz <= r; dtz++) {
                    int tz = btz + dtz;
                    if (tz < 0 || tz >= tilesZ) continue;
                    for (int dtx = -r; dtx <= r; dtx += dtz == -r || dtz == r ? 1 : 2 * r) {
                        int tx = btx + dtx;
                        if (tx < 0 || tx >= tilesX || pending[tz * tilesX + tx] == 0) continue;
                        int x0 = ox + (tx << 3), z0 = oz + (tz << 3);
                        for (int z = z0; z < Math.min(z0 + 8, oz + sz); z++) for (int x = x0; x < Math.min(x0 + 8, ox + sx); x++) {
                            int c = (z - oz) * sx + x - ox, y = next[c];
                            if (y == NONE || gone[c]) continue;
                            double k = Math.max(Math.abs(x - px), Math.abs(z - pz)) + cost.level * Math.abs(y - py);
                            if (k >= best || !LoadAhead.eligible(b, next, ox, oz, sx, sz, x, y, z)) continue;
                            // (what was built in thought is there to attach to)
                            boolean attached = false, later = false;
                            for (int d = 0; d < 6; d++) {
                                int nx = x + Body.DX[d], ny = y + Body.DY[d], nz = z + Body.DZ[d];
                                if (b.full(nx, ny, nz)) { attached = true; break; }
                                if (!b.wanted(nx, ny, nz)) continue;
                                if (next[(nz - oz) * sx + nx - ox] > ny) { attached = true; break; }
                                later |= Body.DY[d] <= 0;
                            }
                            if (!attached) {
                                k += cost.unattached + cost.unattachedUp * Math.max(0, y - py);
                                if (cost.later > 0 && later && b.airBelow(x, y, z) >= cost.laterAir) k += cost.later;
                            }
                            if (k < best) { best = k; found = true; bx = x; by = y; bz = z; }
                        }
                    }
                }
            }
            if (!found) break;
            int c = (bz - oz) * sx + bx - ox, tile = ((bz - oz) >> 3) * tilesX + ((bx - ox) >> 3);
            if (b.blocked(bx, by, bz)) { gone[c] = true; pending[tile]--; continue; }
            int[] t = b.takes(bx, by, bz);
            if (t != null) for (int j = 0; j < 2; j++) {
                int it = j == 0 ? t[0] : t[2];
                if (it == ItemInfo.NONE || it == ItemInfo.AIR) continue;
                held[it] += j == 0 ? t[1] : 1;
                int n = it == must ? Math.max(held[it], ItemInfo.maxStack(it)) : held[it];
                int s = n > need.getOrDefault(it, 0) ? b.slots(it, n) : stacks[it];
                used += s - stacks[it]; stacks[it] = s;
                need.put(it, n);
            }
            next[c] = b.next(bx, by + 1, bz);
            if (next[c] == NONE) pending[tile]--;
            px = bx; py = by; pz = bz;
        }
    }
}
