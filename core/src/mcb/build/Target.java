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

    /** This target with the given cells (indices into {@link #ids}) empty: see {@link LeftOut}. */
    Target without(java.util.BitSet gone) { return new Target(this, gone); }
    private Target(Target t, java.util.BitSet gone) {
        sx = t.sx; sy = t.sy; sz = t.sz;
        ids = t.ids.clone();
        fluid = t.fluid == null ? null : t.fluid.clone();
        wet = t.wet;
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

    /** (MCB_GRASSDIRT) This target with dirt for the grass blocks the block above turns to dirt anyway: the judge takes dirt there
     *  ({@link Judge#grassAsDirt}), and grass is had only with silk touch. A cell that has its
     *  grass already ({@code now}: what stands there, null: not known) keeps it. This one if there are none. */
    public Target withDirtForCoveredGrass(char[] now) {
        int dirt = StateInfo.defaultState("dirt");
        java.util.BitSet cells = new java.util.BitSet();
        for (int i = 0; i < ids.length; i++) if (ids[i] != 0 && Judge.grassAsDirt(this, i, i / (sx * sz), ids[i], dirt) && (now == null || StateInfo.block[now[i]] != StateInfo.block[ids[i]])) cells.set(i);
        if (cells.isEmpty()) return this;
        Target t = new Target(this, new java.util.BitSet());
        for (int i = cells.nextSetBit(0); i >= 0; i = cells.nextSetBit(i + 1)) t.ids[i] = (char) dirt;
        return t;
    }

    public int index(int x, int y, int z) { return (y * sz + z) * sx + x; }
    public int get(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) return 0;
        return ids[(y * sz + z) * sx + x];
    }
}
