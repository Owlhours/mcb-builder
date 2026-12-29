package mcb.build;

import mcb.schem.Schem;

/**
 * The thing to build: a schematic turned into the set of cells that count, following GOAL.md:
 * fluids are not part of the target, nor are gravity blocks with nothing under them; waterlogging is dropped.
 * Coordinates are schematic-local; y = 0 is the layer resting on the ground.
 */
public final class Target {
    public final int sx, sy, sz;
    public final char[] ids;          // normalised target state per cell (0 = nothing to build)
    public long fluidCells, floatingGravityCells, technicalCells, blocks;
    /** (idea-fluids) MCB_FLUIDS: the bot pours water and lava source cells (and waterlogs blocks) from a bucket, last. */
    public static final boolean FLUIDS = mcb.bot.Sw.env("MCB_FLUIDS") != null;   // (12-11: a baked-in default, see Sw)
    /** (idea-fluids) MCB_FLUIDJUDGE: the judge counts those cells too (a source cell must hold that source, a waterlogged
     *  block must be waterlogged). Off: the judge of GOAL.md (fluids not part of the target, waterlogging dropped). */
    public static final boolean FLUID_JUDGE = on("MCB_FLUIDJUDGE");
    /** (idea-fluids) MCB_PASSFULL: the judge also reports pass_full (fluid cells counted, as with FLUID_JUDGE) next to
     *  the usual pass; it changes nothing else. On by itself with FLUIDS or FLUID_JUDGE. */
    public static final boolean PASS_FULL = on("MCB_PASSFULL");
    /** (FLUIDS or FLUID_JUDGE) per cell: the source state to pour there (water or lava, level 0), or the waterlogged
     *  state of the block {@link #ids} holds dewatered; 0 = nothing. Null when both switches are off. */
    public final char[] fluid;
    /** (FLUIDS) per cell: 1 = water of any kind in the schematic (source, flowing, water plants, waterlogged), 2 = lava;
     *  where poured fluid may run without flooding anything. */
    public final byte[] wet;
    public long waterSources, lavaSources, waterlogged;
    /** (MCB_DEEPOUT, How many water cells of the schematic are not part of the
     *  build: sources in water deeper than one layer. Blocks that touch them are built dry. {@link #wet} still names the cells. */
    public final int deepWater;
    public static boolean DEEP_OUT = mcb.bot.Sw.env("MCB_DEEPOUT") != null;   // (not final: the test sets it)
    /** (COUNT_DECOR) the schematic's water source cells; null when off. */
    final java.util.BitSet springs;
    /** (MCB_CANEFLOW) per cell: the schematic's flowing water (only where it comes from a source or a waterlogged block in the
     *  schematic: a stream from outside is never poured) and the waterlogged states {@link #ids} holds dewatered, 0 = none;
     *  null when off. For the judge's survival rule. */
    final char[] damp;
    /** (MCB_CANEFLOW) cane beside flowing water or a waterlogged block is no more "cannot stay" to the judge. */
    static boolean CANE_FLOW = !"off".equals(System.getenv("MCB_CANEFLOW"));   // (on; not final: the test sets it)
    public static final int KIND_WATER = 1, KIND_LAVA = 2;
    /** (as mcb.bot.Sw.env, no baked-in default: set and not "off") */
    private static boolean on(String name) { String v = System.getenv(name); return v != null && !"off".equals(v); }

    public Target(Schem s) {
        StateInfo.init();
        sx = s.sx; sy = s.sy; sz = s.sz;
        ids = new char[s.ids.length];
        int layer = sx * sz;
        boolean fl = FLUIDS || FLUID_JUDGE || PASS_FULL;
        fluid = fl ? new char[ids.length] : null;
        wet = fl ? new byte[ids.length] : null;
        java.util.BitSet deep = fl && DEEP_OUT ? deepWater(s) : new java.util.BitSet();
        int out = 0;
        for (int i = deep.nextSetBit(0); i >= 0; i = deep.nextSetBit(i + 1)) if (StateInfo.dewater[s.ids[i]] == s.ids[i]) out++;
        deepWater = out;
        springs = StateInfo.COUNT_DECOR ? new java.util.BitSet() : null;
        if (springs != null) { int w = StateInfo.defaultState("water"); for (int i = 0; i < s.ids.length; i++) if (s.ids[i] == w && !deep.get(i)) springs.set(i); }
        damp = springs != null && CANE_FLOW ? damp(s, deep) : null;
        int water = fl ? StateInfo.defaultState("water") : -1, lava = fl ? StateInfo.defaultState("lava") : -1;
        for (int i = 0; i < ids.length; i++) {
            int id = s.ids[i];
            if (id == 0 || StateInfo.air[id]) continue;
            if (fl) {
                if (StateInfo.lava[id]) wet[i] = KIND_LAVA;
                else if (StateInfo.water[id] || (StateInfo.fluid[id] && !StateInfo.lava[id]) || StateInfo.dewater[id] != id) wet[i] = KIND_WATER;
                if (id == water && !deep.get(i)) { fluid[i] = (char) id; waterSources++; }
                else if (id == lava) { fluid[i] = (char) id; lavaSources++; }
            }
            if (StateInfo.fluid[id]) { fluidCells++; continue; }
            if (StateInfo.technical[id]) { technicalCells++; continue; }
            if (fl && StateInfo.dewater[id] != id && !deep.get(i)) { fluid[i] = (char) id; waterlogged++; }
            id = StateInfo.dewater[id];
            if (StateInfo.gravity[id] && i >= layer) {
                int below = ids[i - layer]; // already normalised (we go bottom-up)
                if (below == 0 || StateInfo.replaceable[below]) { floatingGravityCells++; if (fl && fluid[i] != 0 && StateInfo.dewater[fluid[i]] == id) { fluid[i] = 0; waterlogged--; } continue; }
            }
            ids[i] = (char) id;
            blocks++;
        }
    }

    /** The state the bot is to leave in cell i, waterlogging included (with MCB_FLUIDS off: dewatered, as {@link #ids}); 0 = no block. */
    public int exact(int i) { return exact(i, FLUIDS); }
    int exact(int i, boolean fluids) { return fluids && fluid != null && ids[i] != 0 && fluid[i] != 0 ? fluid[i] : ids[i]; }
    /** The water sources (and the plants that grow in water) of every body of them deeper than one layer, and the waterlogged blocks that touch one. */
    private static java.util.BitSet deepWater(Schem s) {
        final int layer = s.sx * s.sz, source = StateInfo.defaultState("water");
        final java.util.BitSet deep = new java.util.BitSet(), seen = new java.util.BitSet();
        final int[] q = new int[s.ids.length], next = new int[6];
        for (int c = 0; c < s.ids.length; c++) {
            if (seen.get(c) || !standing(s.ids[c], source)) continue;
            int n = 0;
            boolean stacked = false;
            q[n++] = c; seen.set(c);
            for (int head = 0; head < n; head++) {
                beside(s, q[head], next);
                for (int k = 0; k < 6; k++) {
                    int j = next[k];
                    if (j < 0 || !standing(s.ids[j], source)) continue;
                    if (k < 2) stacked = true;
                    if (!seen.get(j)) { seen.set(j); q[n++] = j; }
                }
            }
            if (!stacked) continue;
            for (int h = 0; h < n; h++) {
                deep.set(q[h]);
                beside(s, q[h], next);
                for (int j : next) if (j >= 0 && StateInfo.dewater[s.ids[j]] != s.ids[j]) deep.set(j);
            }
        }
        // what runs into it goes too (it would flood the empty basin): from there up the streams to where they come from
        final java.util.ArrayDeque<Integer> todo = new java.util.ArrayDeque<>();
        for (int i = deep.nextSetBit(0); i >= 0; i = deep.nextSetBit(i + 1)) todo.add(i);
        final java.util.BitSet streams = new java.util.BitSet();
        while (!todo.isEmpty()) {
            int i = todo.poll(), far = streams.get(i) ? run(s.ids[i], source) : 7;
            beside(s, i, next);
            for (int k = 1; k < 6; k++) {
                int j = next[k];
                if (j < 0 || deep.get(j) || streams.get(j)) continue;
                int id = s.ids[j], r = run(id, source);
                if (r < 0 || k > 1 && r >= far) continue;   // (water runs to the side only on to a higher level)
                (r == 0 && (id == source || !"water".equals(StateInfo.blockName[id])) ? deep : streams).set(j);
                todo.add(j);
            }
        }
        return deep;
    }
    /** How far water has run in this state: 0 a source, a plant in one, a waterlogged block or falling water; 1 to 7; -1 no water. */
    private static int run(int id, int source) {
        if (standing(id, source) || id != 0 && StateInfo.dewater[id] != id) return 0;
        if (id == 0 || !"water".equals(StateInfo.blockName[id])) return -1;
        String n = StateInfo.name(id);
        int at = n.indexOf("level="), l = at < 0 ? 0 : Integer.parseInt(n.substring(at + 6).split("[^0-9]")[0]);
        return l >= 8 ? 0 : l;
    }
    /** A water source, or a plant that only grows in one (flowing water is neither). */
    private static boolean standing(int id, int source) {
        return id == source || id != 0 && StateInfo.fluid[id] && !StateInfo.lava[id] && !"water".equals(StateInfo.blockName[id]);
    }
    /** The cells below, above and beside cell i; -1 outside the box. */
    private static void beside(Schem s, int i, int[] next) {
        int layer = s.sx * s.sz, x = i % s.sx, z = i / s.sx % s.sz;
        next[0] = i - layer; next[1] = i + layer < s.ids.length ? i + layer : -1;
        next[2] = x > 0 ? i - 1 : -1; next[3] = x + 1 < s.sx ? i + 1 : -1; next[4] = z > 0 ? i - s.sx : -1; next[5] = z + 1 < s.sz ? i + s.sx : -1;
    }

    private static char[] damp(Schem s, java.util.BitSet without) {
        final int water = StateInfo.defaultState("water"), layer = s.sx * s.sz;
        final char[] d = new char[s.ids.length];
        final java.util.ArrayDeque<Integer> todo = new java.util.ArrayDeque<>();
        for (int i = 0; i < d.length; i++) {
            int id = s.ids[i];
            if (id == 0 || without.get(i) || id != water && StateInfo.dewater[id] == id) continue;
            if (id != water) d[i] = (char) id;
            todo.add(i);
        }
        // the streams from there, down and to the sides
        while (!todo.isEmpty()) {
            int i = todo.poll(), x = i % s.sx, z = i / s.sx % s.sz;
            int[] next = {i - layer, x > 0 ? i - 1 : -1, x + 1 < s.sx ? i + 1 : -1, z > 0 ? i - s.sx : -1, z + 1 < s.sz ? i + s.sx : -1};
            for (int k : next) {
                if (k < 0 || d[k] != 0 || s.ids[k] == water || !"water".equals(StateInfo.blockName[s.ids[k]])) continue;
                d[k] = (char) s.ids[k];
                todo.add(k);
            }
        }
        return d;
    }

    /** (E01333) This target with the given cells (indices into {@link #ids}) empty: see {@link LeftOut}. */
    Target without(java.util.BitSet gone) { return new Target(this, gone); }
    private Target(Target t, java.util.BitSet gone) {
        sx = t.sx; sy = t.sy; sz = t.sz;
        ids = t.ids.clone();
        fluid = t.fluid == null ? null : t.fluid.clone();
        wet = t.wet;
        springs = t.springs;
        damp = t.damp;
        fluidCells = t.fluidCells; floatingGravityCells = t.floatingGravityCells; technicalCells = t.technicalCells; blocks = t.blocks;
        deepWater = t.deepWater; waterSources = t.waterSources; lavaSources = t.lavaSources; waterlogged = t.waterlogged;
        for (int i = gone.nextSetBit(0); i >= 0; i = gone.nextSetBit(i + 1)) {
            if (ids[i] != 0) blocks--;
            ids[i] = 0;
            if (fluid != null && fluid[i] != 0) { fluid[i] = 0; waterlogged--; }   // (a cell with a block has only its own waterlogging here)
        }
    }

    /** This target with {@code state} in the given cells (indices into {@link #ids}): dirt for grass, see {@link GrassSpread}. */
    public Target with(java.util.BitSet cells, int state) {
        Target o = new Target(this, new java.util.BitSet());
        for (int i = cells.nextSetBit(0); i >= 0; i = cells.nextSetBit(i + 1)) o.ids[i] = (char) state;
        return o;
    }

    public int index(int x, int y, int z) { return (y * sz + z) * sx + x; }
    public int get(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) return 0;
        return ids[(y * sz + z) * sx + x];
    }
}
