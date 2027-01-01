package mcb.bot;

import java.util.Map;
import java.util.PriorityQueue;
import mcb.build.ItemInfo;

/**
 * MCB_LOADSIM. What a load is to hold is found by building on in thought: from the cell the trip is for, the nearest cell first, every column by the rule of Builder.eligible (no column
 * beside it has a cell lower down to come). A cell whose kind has no room left in the bag stays open, and so does all that waits for it: what the load holds can all be built with that
 * load. (By default the load is counted over the next cells of all columns of the build and then some more above them; a kind without room is left out, but not what stands on it: when the
 * bot is back for the next load, half of the last one is still in the bag.) From the simulator, gs-build/src/area.rs load_ahead.
 */
final class LoadAhead {
    private LoadAhead() { }
    static final int NONE = BuildState.NONE;

    /** What is asked of the build. */
    interface Build {
        /** The next cell of column (x,z) from fromY on that is still to do, or NONE. */
        int next(int x, int fromY, int z);
        /** Held back for the lava that goes in first. */
        boolean held(int x, int y, int z);
        /** Cannot go in as things stand. */
        boolean blocked(int x, int y, int z);
        /** What cell (x,y,z) takes: {item, how many, a second item or NONE}. Null: nothing (not to be placed, or not to be had): the column goes on above it. */
        int[] takes(int x, int y, int z);
    }

    static boolean eligible(Build b, int[] next, int ox, int oz, int sx, int sz, int x, int y, int z) {
        if (b.held(x, y, z)) return false;
        for (int nz = Math.max(oz, z - 1); nz <= Math.min(oz + sz - 1, z + 1); nz++) for (int nx = Math.max(ox, x - 1); nx <= Math.min(ox + sx - 1, x + 1); nx++)
            if ((nx != x || nz != z) && next[(nz - oz) * sx + nx - ox] < y) return false;
        return true;
    }

    /**
     * Adds to {@code need} (item -> count) what the load is to hold.
     * @param next the next cell of each column (z * sx + x), or NONE; the building in thought goes on in it
     * @param at where the work goes on: x, y, z
     * @param up what a level up or down counts, in tenths of a block
     * @param must the kind the trip is for (it has a whole stack counted already: that stack is for its cells), or ItemInfo.NONE
     * @param slotsUsed the stacks counted so far, {@code capacity} the stacks there is room for
     */
    static void plan(Build b, int[] next, int ox, int oz, int sx, int sz, int[] at, int up, Map<Integer, Integer> need, int must, int slotsUsed, int capacity) {
        int rx = Math.max(ox, Math.min(ox + sx - 1, at[0])), ry = at[1], rz = Math.max(oz, Math.min(oz + sz - 1, at[2]));
        // what is held in thought, and how many stacks were counted for it
        int[] held = new int[ItemInfo.N], stacks = new int[ItemInfo.N];
        long room = 0;
        for (var e : need.entrySet()) {
            int it = e.getKey(), max = ItemInfo.maxStack(Math.max(it, 0));
            if (it < 0) continue;
            held[it] = e.getValue();
            stacks[it] = (held[it] + max - 1) / max;
        }
        if (must != ItemInfo.NONE && held[must] == ItemInfo.maxStack(must)) held[must] = 0;
        for (int it : need.keySet()) if (it >= 0) room += stacks[it] * ItemInfo.maxStack(it) - held[it];
        PriorityQueue<Long> heap = new PriorityQueue<>();   // key, column z, column x
        boolean[] queued = new boolean[next.length];
        int maxR = Math.max(Math.max(rx - ox, ox + sx - 1 - rx), Math.max(rz - oz, oz + sz - 1 - rz)), r = 0, lastKey = 0;
        while (true) {
            // the columns of ring r come in before anything farther away is looked at
            for (; r <= maxR && (heap.isEmpty() || (int) (heap.peek() >> 32) >= 10 * r); r++) {
                for (int z = Math.max(oz, rz - r); z <= Math.min(oz + sz - 1, rz + r); z++) {
                    int step = Math.abs(z - rz) == r ? 1 : 2 * r;
                    for (int x = rx - r; x <= rx + r; x += step) {
                        if (x < ox || x >= ox + sx) continue;
                        int c = (z - oz) * sx + x - ox, y = next[c];
                        if (y != NONE && !queued[c] && eligible(b, next, ox, oz, sx, sz, x, y, z)) { queued[c] = true; heap.add(key(x, y, z, rx, ry, rz, up, ox, oz)); }
                    }
                }
            }
            if (heap.isEmpty()) break;
            long top = heap.poll();
            int k0 = (int) (top >> 32), z = oz + (int) (top >> 16 & 0xFFFF), x = ox + (int) (top & 0xFFFF);
            // (the bag is full, or nothing more has found room for 16 blocks)
            if (slotsUsed >= capacity && (room <= 0 || k0 > lastKey + 160)) break;
            int c = (z - oz) * sx + x - ox, y = next[c];
            queued[c] = false;
            if (y == NONE || !eligible(b, next, ox, oz, sx, sz, x, y, z) || b.blocked(x, y, z)) continue;
            int[] t = b.takes(x, y, z);
            if (t != null) {
                int more = 0;
                for (int j = 0; j < 2; j++) { int it = j == 0 ? t[0] : t[2], n = j == 0 ? t[1] : 1; if (it != ItemInfo.NONE && it != ItemInfo.AIR && (held[it] + n + ItemInfo.maxStack(it) - 1) / ItemInfo.maxStack(it) > stacks[it]) more++; }
                if (more > 0 && slotsUsed + more > capacity) continue;
                slotsUsed += more;
                for (int j = 0; j < 2; j++) {
                    int it = j == 0 ? t[0] : t[2], n = j == 0 ? t[1] : 1;
                    if (it == ItemInfo.NONE || it == ItemInfo.AIR) continue;
                    int max = ItemInfo.maxStack(it);
                    held[it] += n; room -= n;
                    int s = (held[it] + max - 1) / max;
                    if (s > stacks[it]) { room += (s - stacks[it]) * max; stacks[it] = s; }
                    need.put(it, it == must ? Math.max(held[it], max) : held[it]);
                }
            }
            lastKey = k0;
            next[c] = b.next(x, y + 1, z);
            for (int nz = Math.max(oz, z - 1); nz <= Math.min(oz + sz - 1, z + 1); nz++) for (int nx = Math.max(ox, x - 1); nx <= Math.min(ox + sx - 1, x + 1); nx++) {
                if (Math.max(Math.abs(nx - rx), Math.abs(nz - rz)) >= r) continue;   // (its ring has not come yet)
                int n = (nz - oz) * sx + nx - ox, ny = next[n];
                if (ny != NONE && !queued[n] && eligible(b, next, ox, oz, sx, sz, nx, ny, nz)) { queued[n] = true; heap.add(key(nx, ny, nz, rx, ry, rz, up, ox, oz)); }
            }
        }
    }

    /** Nearest first (10 a block to the side, {@code up} a level), then by z, then by x. */
    private static long key(int x, int y, int z, int rx, int ry, int rz, int up, int ox, int oz) {
        return (long) (10 * Math.max(Math.abs(x - rx), Math.abs(z - rz)) + up * Math.abs(y - ry)) << 32 | (long) (z - oz) << 16 | x - ox;
    }
}
