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
        springs = StateInfo.COUNT_DECOR ? new java.util.BitSet() : null;
        if (springs != null) { int w = StateInfo.defaultState("water"); for (int i = 0; i < s.ids.length; i++) if (s.ids[i] == w) springs.set(i); }
        damp = springs != null && CANE_FLOW ? damp(s) : null;
        int water = fl ? StateInfo.defaultState("water") : -1, lava = fl ? StateInfo.defaultState("lava") : -1;
        for (int i = 0; i < ids.length; i++) {
            int id = s.ids[i];
            if (id == 0 || StateInfo.air[id]) continue;
            if (fl) {
                if (StateInfo.lava[id]) wet[i] = KIND_LAVA;
                else if (StateInfo.water[id] || (StateInfo.fluid[id] && !StateInfo.lava[id]) || StateInfo.dewater[id] != id) wet[i] = KIND_WATER;
                if (id == water) { fluid[i] = (char) id; waterSources++; }
                else if (id == lava) { fluid[i] = (char) id; lavaSources++; }
            }
            if (StateInfo.fluid[id]) { fluidCells++; continue; }
            if (StateInfo.technical[id]) { technicalCells++; continue; }
            if (fl && StateInfo.dewater[id] != id) { fluid[i] = (char) id; waterlogged++; }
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
    private static char[] damp(Schem s) {
        final int water = StateInfo.defaultState("water"), layer = s.sx * s.sz;
        final char[] d = new char[s.ids.length];
        final java.util.ArrayDeque<Integer> todo = new java.util.ArrayDeque<>();
        for (int i = 0; i < d.length; i++) {
            int id = s.ids[i];
            if (id == 0 || id != water && StateInfo.dewater[id] == id) continue;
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
        waterSources = t.waterSources; lavaSources = t.lavaSources; waterlogged = t.waterlogged;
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
