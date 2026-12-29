package mcb.build;

/**
 * Scores a finished build against its target, section by section (16x16x16 cells from the schematic's origin).
 * In each section: bad = wrong + missing + left-behind (a block where the target has none). Decorative blocks
 * (no collision box) are exempt: their cells are not judged. Leaves count as right if the same kind of leaves is
 * there, whatever their decay state. A section passes with bad <= 3 % of its judged target cells (a section with
 * no target cells passes only if nothing was left in it); the build passes when every section passes.
 */
public final class Judge {
    public static final double LIMIT = 0.03;

    public static final class Result {
        public int sections, failedSections;
        public long targetCells, wrong, missing, leftover, exemptCells;
        /** (owner 2026-12-06) grass cells under a block that kills grass, standing as dirt (counted right). */
        public long grassDirt;
        /** (owner 2026-12-11 Q9) dirt cells the grass spread onto (air above in the world), counted right. */
        public long dirtGrass;
        /** Open grass cells standing as dirt that grass can still spread to, counted right. */
        public long grassLater;
        /** Vines that grew from the vines of the build into cells it leaves empty: right, not left over. */
        public long vineGrown;
        /** Natural growths that came into cells the build leaves empty while it was built: not left over . */
        public long grewIn;
        /** The cells (indices into the target) the three rules above accept: the trace's judged cells follow them. */
        public final java.util.BitSet grassOk = new java.util.BitSet();
        public long strictMismatch;            // judged cells whose exact state (ignoring waterlogging) differs
        public long fluidBad;                  // (MCB_FLUIDJUDGE) source cells without their source, waterlogged blocks dry
        public double worstRatio;              // worst bad/target over sections
        public boolean pass;
        /** Every judged cell right: no wrong, missing or left-behind cell anywhere (the accepted equivalences - grass/dirt,
         *  leaf decay, exempt decoration, impossible cells - still apply). For a caller whose builds are small: the 3 % per
         *  section lets a 64-cell hut pass with a cell missing. */
        public boolean passStrict;
        public Boolean passFull;               // (idea-fluids) pass with the fluid cells counted; null: not judged
        public int failedSectionsByVolume;     // alternative reading: bad <= 3 % of the section's volume
        public boolean passByVolume;
        /** The same build under the wider reading of the exemptions (see {@link StateInfo#decorativeWide}); game-master blocks not counted. */
        public boolean passWide;
        public int failedSectionsWide;
        public double worstRatioWide;
        public String firstBad = "";
        public java.util.List<String> examples = new java.util.ArrayList<>();
        public java.util.TreeMap<String, Integer> badByBlock = new java.util.TreeMap<>();
        /** (for reports, e.g. the mod's /mcb judge; no verdict reads it) every section: {cx, cy, cz, judged cells, bad cells} */
        public java.util.List<int[]> sectionList = new java.util.ArrayList<>();

        @Override public String toString() {
            return String.format("%s sections=%d failed=%d target=%d wrong=%d missing=%d leftover=%d exempt=%d strictDiff=%d worst=%.3f byVolume=%s wide=%s(failed=%d worst=%.3f)%s",
                pass ? "PASS" : "FAIL", sections, failedSections, targetCells, wrong, missing, leftover, exemptCells, strictMismatch, worstRatio,
                passByVolume ? "PASS" : "FAIL", passWide ? "PASS" : "FAIL", failedSectionsWide, worstRatioWide, firstBad.isEmpty() ? "" : " first=" + firstBad);
        }
    }

    /** The judge's "stands right" (the sim's build::right_cell): cellOk, or - the owner's rule of 2026-11-20 - a bamboo
     *  shoot where the target has bamboo (the bamboo item placed on the ground gives bamboo_sapling, which grows into it).
     *  The judge only: the bot's own picture keeps cellOk. */
    public static boolean rightCell(int target, int world) {
        if (cellOk(target, world)) return true;
        return StateInfo.bamboo[target] && StateInfo.bambooShoot[world];
    }

    /** A dirt cell with a grass block in it (grass spread there, or the ground already had it). */
    public static boolean grassOnDirt(int target, int world) {
        return world != 0 && StateInfo.block[target] == StateInfo.block[StateInfo.defaultState("dirt")]
            && StateInfo.block[world] == StateInfo.block[StateInfo.defaultState("grass_block")];
    }

    public static boolean cellOk(int target, int world) {
        if (target == world) return true;
        return StateInfo.canon[target] == StateInfo.canon[world];
    }

    // The impossible-cell rule (the owner's decision, 2026-11-20; sim `build::impossible_cells`): cells whose target
    // cannot exist in survival count as standing right whatever stands there (in the section's count, never bad; second
    // form of 2026-11-20).

    /** The ground the judged target stands on (the sim's GROUND_TOP: grass, two dirt, bedrock, air below). */
    static final int GROUND_TOP = -61;

    /** The survival rule {@link #judge(Target, char[])} uses (the adapter sets the game's; without one, only the
     *  name-based classes and unsupported gravity blocks make a cell impossible). */
    public static Survival defaultSurvival;

    /** Blocks whose item cannot be had in survival and which nothing in survival makes in place (sim `not_in_survival`). */
    static boolean notInSurvival(String name) {
        switch (name) {
            case "chorus_plant": case "budding_amethyst": case "reinforced_deepslate": case "spawner": case "trial_spawner": case "vault":
            case "frogspawn": case "suspicious_sand": case "suspicious_gravel": case "petrified_oak_slab": case "end_portal_frame":
            case "bedrock": case "barrier": case "light": case "structure_void": return true;
            default: return name.startsWith("infested_");
        }
    }

    /** The state has an item, but no survival player gets it: the kinds above and the operator's blocks. The judge
     *  counts no such cell; a client build without the item leaves them out ({@link LeftOut}). */
    public static boolean noSurvivalItem(int a) { return StateInfo.item[a] != ItemInfo.AIR && (notInSurvival(blockName(a)) || StateInfo.gameMaster(a)); }

    static String blockName(int id) { return StateInfo.blockName[id]; }

    /** (owner 2026-12-06, "accept dirt") Target cell i (layer y) is a grass block that the target's block above kills
     *  (StateInfo.killsGrass), and the world has dirt or grass there. */
    public static boolean grassAsDirt(Target t, int i, int y, int a, int w) {
        if (GRASS < 0) { GRASS = StateInfo.block[StateInfo.defaultState("grass_block")]; DIRT = StateInfo.block[StateInfo.defaultState("dirt")]; }
        if (StateInfo.block[a] != GRASS || (StateInfo.block[w] != GRASS && StateInfo.block[w] != DIRT)) return false;
        if (StateInfo.killsGrass == null) return false;
        if (y + 1 >= t.sy) {
            // (owner 2026-12-11, 95ff4e4f "accept dirt there") the top layer: the WORLD block above the box (terrain outside
            // the build box) kills grass - vanilla turns the grass under a cover to dirt - when the caller gave that layer
            char[] above = ABOVE.get();
            if (above == null) return false;
            int c = above[i % (t.sx * t.sz)];
            return c != 0 && StateInfo.killsGrass[c];
        }
        return StateInfo.killsGrass[t.ids[i + t.sx * t.sz]];
    }
    /** Target cell i (layer y) is dirt and the world has a grass block there: counted right, whether that grass lives (air
     *  above it, a sapling, a torch) or a block stands on it that kills it (it turns to dirt by itself). Not under a fluid.
     *  Above = the world cell one up in the box, or on the top layer the layer above the box when the caller gave it (else no). */
    public static boolean dirtAsGrass(Target t, char[] world, int i, int y, int a, int w) {
        if (GRASS < 0) { GRASS = StateInfo.block[StateInfo.defaultState("grass_block")]; DIRT = StateInfo.block[StateInfo.defaultState("dirt")]; }
        if (StateInfo.block[a] != DIRT || StateInfo.block[w] != GRASS) return false;
        int c;
        if (y + 1 < t.sy) c = world[i + t.sx * t.sz];
        else { char[] above = ABOVE.get(); if (above == null) return false; c = above[i % (t.sx * t.sz)]; }
        return c == 0 || StateInfo.air[c]
            || StateInfo.killsGrass != null && !StateInfo.lava[c];
    }

    /** As {@link #judge(Target, char[], Survival, char[])}; an open grass cell holding dirt is right too when it is in
     *  {@code grassWill} ({@link GrassSpread#reach}: grass gets there on its own). Null: the judge as before. */
    public static Result judge(Target t, char[] world, Survival survival, char[] above, java.util.BitSet grassWill) {
        WILL.set(grassWill);
        try { return judge(t, world, survival, above); } finally { WILL.remove(); }
    }
    private static final ThreadLocal<java.util.BitSet> WILL = new ThreadLocal<>();

    /** As above; {@code grewIn}: the cells (Target layout) a natural growth came into during the build ({@link mcb.bot.Grid#grewInBox}).
     *  Where the build wants nothing and such a growth stands, nothing is left over . Null: none known. */
    public static Result judge(Target t, char[] world, Survival survival, char[] above, java.util.BitSet grassWill, java.util.BitSet grewIn) {
        GREW.set(grewIn);
        try { return judge(t, world, survival, above, grassWill); } finally { GREW.remove(); }
    }
    private static final ThreadLocal<java.util.BitSet> GREW = new ThreadLocal<>();
    private static final java.util.Set<String> GROWS_IN = java.util.Set.of("vine", "cave_vines", "cave_vines_plant", "weeping_vines", "weeping_vines_plant",
        "twisting_vines", "twisting_vines_plant", "pale_hanging_moss", "glow_lichen", "sculk_vein", "snow", "ice", "brown_mushroom", "red_mushroom",
        "bamboo", "bamboo_sapling", "sugar_cane", "cactus", "cactus_flower", "kelp", "kelp_plant", "pointed_dripstone", "short_grass", "tall_grass", "fern");
    /** What grows, spreads or snows into an empty cell on its own. Not among them: logs and leaves, soil, and blocks that fall. */
    public static boolean growsIn(int s) { return s != 0 && GROWS_IN.contains(name(s)); }

    private static boolean grassLater(Target t, int i, int w) {
        java.util.BitSet will = WILL.get();
        return will != null && w != 0 && will.get(i) && StateInfo.block[w] == StateInfo.block[StateInfo.defaultState("dirt")];
    }

    /** (owner 2026-12-11) The world's layer just above the box (sx*sz, x fastest), for {@link #grassAsDirt} on the top layer. */
    static final ThreadLocal<char[]> ABOVE = new ThreadLocal<>();
    static int GRASS = -1, DIRT = -1;

    /** The cells {@link #grownVine} asks about: the target's and the world's state at a place, 0 outside. */
    public interface Cells { int target(int x, int y, int z); int world(int x, int y, int z); }
    private static final int VINE_REACH = 4096;
    private static boolean vine(int s) { return s != 0 && "vine".equals(name(s)); }
    private static String name(int s) { String n = StateInfo.blockName[s]; return n == null ? "" : n.substring(n.indexOf(':') + 1); }

    /** (as grass that spreads) Is this a vine in a cell the build leaves empty that hangs together, over
     *  other such vines, with a standing vine of the build? The ways are the game's: up, down, to the side and round a corner. */
    public static boolean grownVine(Cells c, int x, int y, int z) {
        if (c.target(x, y, z) != 0 || !vine(c.world(x, y, z))) return false;
        java.util.ArrayDeque<int[]> todo = new java.util.ArrayDeque<>();
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        todo.add(new int[] {x, y, z}); seen.add(key(x, y, z));
        while (!todo.isEmpty()) {
            int[] p = todo.poll();
            for (int k = 0; k < 11; k++) {
                int dx = k < 9 ? k % 3 - 1 : 0, dz = k < 9 ? k / 3 - 1 : 0, dy = k < 9 ? 0 : k == 9 ? 1 : -1;
                int qx = p[0] + dx, qy = p[1] + dy, qz = p[2] + dz;
                if (!vine(c.world(qx, qy, qz)) || !seen.add(key(qx, qy, qz))) continue;
                int t = c.target(qx, qy, qz);
                if (vine(t)) return true;
                if (t == 0 && seen.size() < VINE_REACH) todo.add(new int[] {qx, qy, qz});
            }
        }
        return false;
    }
    private static long key(int x, int y, int z) { return (x & 0x3ffffffL) << 38 | (z & 0x3ffffffL) << 12 | y & 0xfffL; }

    /**
     * The cells whose target state cannot exist in survival, by class ("no item", "no item in survival", "live coral",
     * "cannot stay"), in the target as judged standing on the ground; "cannot stay" by the game's own canSurvive (and
     * gravity blocks over nothing), applied until nothing changes. Decoration and game-master blocks are left out of
     * the result (they are exempt anyway). Port of the sim's `build::impossible_cells`.
     * @param survival the game's survival rule (null: every block can stay where it is)
     */
    public static String[] impossibleCells(Target t, Survival survival) {
        String[] cls = cannotStand(t, survival, null);
        for (int i = 0; i < cls.length; i++) {
            int a = t.ids[i];
            if (cls[i] != null && (StateInfo.decorative(a) || StateInfo.gameMaster(a))) cls[i] = null;
        }
        return cls;
    }

    /** {@link #impossibleCells} with the decoration and game-master blocks still in it. {@code there} (or null): cells taken
     *  to stand whatever their kind ({@link LeftOut} asks what leans on them). */
    static String[] cannotStand(Target t, Survival survival, java.util.BitSet there) {
        StateInfo.init();
        final int sx = t.sx, sy = t.sy, sz = t.sz;
        final char[] w = t.ids.clone();
        String[] cls = new String[t.ids.length];
        for (int i = 0; i < t.ids.length; i++) {
            int a = t.ids[i];
            if (a == 0 || there != null && there.get(i)) continue;
            String name = blockName(a);
            if (StateInfo.item[a] == ItemInfo.AIR) cls[i] = "no item";
            else if (notInSurvival(name)) cls[i] = "no item in survival";
            else if (name.contains("coral") && !name.startsWith("dead_")) cls[i] = "live coral";
        }
        // (the owner's rule of 2026-11-20, second part: the operator's blocks are exempt and no player puts them up, so they
        // come out of the test world as well, and what hangs from them falls with them; the final filter keeps them out)
        for (int i = 0; i < t.ids.length; i++) { int a = t.ids[i]; if (a != 0 && cls[i] == null && StateInfo.gameMaster(a) && (there == null || !there.get(i))) cls[i] = "game master"; }
        for (int i = 0; i < cls.length; i++) if (cls[i] != null) w[i] = 0;
        if (t.springs != null) for (int i = t.springs.nextSetBit(0); i >= 0; i = t.springs.nextSetBit(i + 1)) if (w[i] == 0) w[i] = (char) StateInfo.defaultState("water");
        if (t.damp != null) for (int i = 0; i < w.length; i++) {
            int d = t.damp[i];   // (flowing water into an empty cell, a waterlogged block's water back into the block)
            if (d != 0 && w[i] == (StateInfo.fluid[d] ? 0 : StateInfo.dewater[d])) w[i] = (char) d;
        }
        BlockView at = onGround(t, w);
        while (true) {
            IntArrayListLite gone = new IntArrayListLite();
            for (int i = 0; i < t.ids.length; i++) {
                int a = t.ids[i];
                if (a == 0 || cls[i] != null || there != null && there.get(i)) continue;
                if (!stays(t, a, i, at, survival)) gone.add(i);
            }
            if (gone.n != 0) { for (int k = 0; k < gone.n; k++) { cls[gone.a[k]] = "cannot stay"; w[gone.a[k]] = 0; } continue; }
            // A chain stays anywhere once placed, but is placed only against a block along its axis: it is possible when,
            // along its axis, it reaches - through chains - a cell that stands (or the ground), or when it hangs over
            // plain air (a temporary block serves). Chains whose only support is exempt cells are impossible.
            int n = t.ids.length, plane = sx * sz;
            boolean[] anchored = new boolean[n];
            IntArrayListLite stack = new IntArrayListLite();
            for (int i = 0; i < n; i++) {
                if (!isChain(t, cls, i)) continue;
                int ax = chainAxis(t.ids[i]), y = i / plane;
                boolean ok = ax == 1 && y == 0;   // (the ground under the build holds an upright chain at the bottom layer)
                for (int qi : chainNbrs(i, ax, sx, sy, sz)) {
                    if (qi < 0) continue;
                    int b = t.ids[qi];
                    if (b != 0 && cls[qi] == null && !isChainBlock(b) && !StateInfo.air[b]) ok = true;
                }
                if (ok) { anchored[i] = true; stack.add(i); }
            }
            while (stack.n > 0) {
                int i = stack.a[--stack.n];
                for (int ax = 0; ax < 3; ax++) for (int qi : chainNbrs(i, ax, sx, sy, sz))
                    if (qi >= 0 && !anchored[qi] && isChain(t, cls, qi) && chainAxis(t.ids[qi]) == ax) { anchored[qi] = true; stack.add(qi); }
            }
            boolean[] doomed = new boolean[n];
            for (int i = 0; i < n; i++) {
                if (!isChain(t, cls, i) || anchored[i]) continue;
                for (int qi : chainNbrs(i, chainAxis(t.ids[i]), sx, sy, sz))
                    if (qi >= 0 && t.ids[qi] != 0 && cls[qi] != null) { doomed[i] = true; stack.add(i); break; }
            }
            while (stack.n > 0) {
                int i = stack.a[--stack.n];
                for (int ax = 0; ax < 3; ax++) for (int qi : chainNbrs(i, ax, sx, sy, sz))
                    if (qi >= 0 && !doomed[qi] && !anchored[qi] && isChain(t, cls, qi) && chainAxis(t.ids[qi]) == ax) { doomed[qi] = true; stack.add(qi); }
            }
            boolean any = false;
            for (int i = 0; i < n; i++) if (doomed[i]) { cls[i] = "hangs from nothing"; w[i] = 0; any = true; }
            if (!any) break;
        }
        return cls;
    }

    /** The box with the states {@code w} (as t.ids; read as it is when asked), standing on the judge's flat ground. */
    static BlockView onGround(Target t, char[] w) {
        final int sx = t.sx, sy = t.sy, sz = t.sz, oy = GROUND_TOP + 1;
        final int air = StateInfo.defaultState("air"), grass = StateInfo.defaultState("grass_block"), dirt = StateInfo.defaultState("dirt"),
            bedrock = StateInfo.defaultState("bedrock");
        return (x, qy, z) -> {
            int y = qy - oy;
            if (x >= 0 && y >= 0 && z >= 0 && x < sx && y < sy && z < sz) return w[(y * sz + z) * sx + x];
            if (qy > GROUND_TOP) return air;
            if (qy == GROUND_TOP) return grass;
            if (qy >= GROUND_TOP - 2) return dirt;
            if (qy == GROUND_TOP - 3) return bedrock;
            return air;
        };
    }

    /** State a can stay in cell i of {@code at} ({@link #onGround}): a falling block on something, any other by the game's rule. */
    static boolean stays(Target t, int a, int i, BlockView at, Survival survival) {
        int x = i % t.sx, y = GROUND_TOP + 1 + i / (t.sx * t.sz), z = (i / t.sx) % t.sz;
        if (StateInfo.gravity[a]) {
            int b = at.stateAt(x, y - 1, z);
            if (b == 0 || StateInfo.air[b] || StateInfo.replaceable[b]) return false;
        }
        if (survival == null) return true;
        try { return survival.canSurvive(a, x, y, z, at); } catch (RuntimeException e) { return true; }
    }

    /** The sim's Kind::ChainBlock: the block class is exactly ChainBlock (the kinds table is by class name). */
    static boolean isChainBlock(int s) { return s != 0 && StateInfo.chain[s]; }
    private static boolean isChain(Target t, String[] cls, int i) { return t.ids[i] != 0 && cls[i] == null && isChainBlock(t.ids[i]); }
    /** 0 = x, 1 = y, 2 = z (the sim reads the state's name: axis=x / axis=z, else y). */
    static int chainAxis(int s) { return StateInfo.axis[s]; }
    /** The two neighbours of cell i along axis ax inside the target box (-1 where there is none). */
    private static int[] chainNbrs(int i, int ax, int sx, int sy, int sz) {
        int x = i % sx, y = i / (sx * sz), z = (i / sx) % sz, plane = sx * sz;
        switch (ax) {
            case 0: return new int[] {x > 0 ? i - 1 : -1, x + 1 < sx ? i + 1 : -1};
            case 2: return new int[] {z > 0 ? i - sx : -1, z + 1 < sz ? i + sx : -1};
            default: return new int[] {y > 0 ? i - plane : -1, y + 1 < sy ? i + plane : -1};
        }
    }

    private static final class IntArrayListLite {
        int[] a = new int[16]; int n;
        void add(int v) { if (n == a.length) a = java.util.Arrays.copyOf(a, n * 2); a[n++] = v; }
    }

    /**
     * The decoration count (report only, no verdict reads it): the decorative cells the judge exempts (no collision box),
     * right or wrong (wrong includes missing), and of the wrong ones those that could stand: the block can stay in the
     * target as judged on the ground ({@link Survival#canSurvive}) and a player can put it there by hand (it has an item:
     * not fire; and {@link Survival#byHand}: not a vine hanging from a vine).
     */
    public static Decoration decoration(Target t, char[] world, Survival survival) {
        StateInfo.init();
        final int sx = t.sx, sy = t.sy, sz = t.sz, oy = GROUND_TOP + 1;
        final int air = StateInfo.defaultState("air"), grass = StateInfo.defaultState("grass_block"), dirt = StateInfo.defaultState("dirt"),
            bedrock = StateInfo.defaultState("bedrock");
        BlockView at = (x, qy, z) -> {
            int y = qy - oy;
            if (x >= 0 && y >= 0 && z >= 0 && x < sx && y < sy && z < sz) return t.ids[(y * sz + z) * sx + x];
            if (qy > GROUND_TOP) return air;
            if (qy == GROUND_TOP) return grass;
            if (qy >= GROUND_TOP - 2) return dirt;
            if (qy == GROUND_TOP - 3) return bedrock;
            return air;
        };
        Decoration d = new Decoration();
        for (int i = 0; i < t.ids.length; i++) {
            int a = t.ids[i];
            if (a == 0 || !StateInfo.decorative(a) || StateInfo.gameMaster(a)) continue;
            int w = world[i];
            if (StateInfo.air[w]) w = 0;
            if (w != 0 && rightCell(a, w)) { d.right++; continue; }
            d.wrong++;
            if (StateInfo.item[a] == ItemInfo.AIR) continue;   // (fire and the like: no item to place it with)
            int x = i % sx, y = i / (sx * sz), z = (i / sx) % sz;
            boolean ok = true;
            if (survival != null) {
                try { ok = survival.canSurvive(a, x, oy + y, z, at); } catch (RuntimeException e) { ok = true; }
                if (ok) try { ok = survival.byHand(a, x, oy + y, z, at); } catch (RuntimeException e) { ok = true; }
            }
            if (!ok) continue;
            d.couldStand++;
            if (d.examples.size() < 8) d.examples.add(StateInfo.name(a) + " <- " + (w == 0 ? "nothing" : StateInfo.name(w)) + " @" + x + "," + y + "," + z);
        }
        return d;
    }

    /** See {@link #decoration}. */
    public static final class Decoration {
        public long right, wrong, couldStand;
        /** Up to 8 wrong cells that could stand. */
        public java.util.List<String> examples = new java.util.ArrayList<>();
        /** The line of the mod's /mcb judge: "decoration: N right / M wrong (K could stand)". */
        @Override public String toString() { return "decoration: " + right + " right / " + wrong + " wrong (" + couldStand + " could stand)"; }
    }

    /** @param world the built region's states, same layout as target.ids */
    public static Result judge(Target t, char[] world) { StateInfo.init(); return judge(t, world, defaultSurvival); }

    /** (owner 2026-12-11, 95ff4e4f) As below, with the world's layer just above the box (Site.aboveLayer): a grass_block target
     *  cell on the top layer that holds dirt counts as right when that world block kills grass (terrain over the box). */
    public static Result judge(Target t, char[] world, Survival survival, char[] above) {
        ABOVE.set(above);
        try { return judge(t, world, survival); } finally { ABOVE.remove(); }
    }

    /** @param survival the game's survival rule for the impossible-cell rule (see {@link #impossibleCells}) */
    public static Result judge(Target t, char[] world, Survival survival) {
        Result r = judge(t, world, survival, Target.FLUID_JUDGE);
        // (idea-fluids) pass_full: the same world judged with the fluid cells counted
        if (t.fluid != null) r.passFull = Target.FLUID_JUDGE ? r.pass : judge(t, world, survival, true).pass;
        return r;
    }

    /** (MCB_FLUIDJUDGE) What the judge finds wrong with cell i for its fluid alone, world state w there: 1 = a source cell without its source
     *  (missing), 2 = the right block, but dry (wrong), 0 = nothing. The trace's judged cells follow it. */
    public static int fluidFault(Target t, int i, int w) {
        int f = t.fluid == null ? 0 : t.fluid[i], a = t.ids[i];
        if (f == 0) return 0;
        if (a == 0) return w != f ? 1 : 0;
        return w != 0 && rightCell(a, w) && StateInfo.dewater[w] == w ? 2 : 0;
    }

    /** @param fluids count the schematic's fluid cells (see {@link Target#FLUID_JUDGE}); needs {@link Target#fluid} */
    public static Result judge(Target t, char[] world, Survival survival, boolean fluids) {
        StateInfo.init();
        Result r = new Result();
        Cells cells = new Cells() {
            public int target(int x, int y, int z) { return inside(x, y, z) ? t.ids[t.index(x, y, z)] : 0; }
            public int world(int x, int y, int z) { return inside(x, y, z) ? world[t.index(x, y, z)] : 0; }
            private boolean inside(int x, int y, int z) { return x >= 0 && y >= 0 && z >= 0 && x < t.sx && y < t.sy && z < t.sz; }
        };
        String[] imp = impossibleCells(t, survival);
        java.util.BitSet grew = GREW.get();
        char[] fj = fluids ? t.fluid : null;
        int nx = (t.sx + 15) >> 4, ny = (t.sy + 15) >> 4, nz = (t.sz + 15) >> 4;
        for (int cy = 0; cy < ny; cy++) for (int cz = 0; cz < nz; cz++) for (int cx = 0; cx < nx; cx++) {
            int tgt = 0, bad = 0, vol = 0, tgtW = 0, badW = 0;
            int x1 = Math.min(t.sx, (cx + 1) << 4), y1 = Math.min(t.sy, (cy + 1) << 4), z1 = Math.min(t.sz, (cz + 1) << 4);
            for (int y = cy << 4; y < y1; y++) for (int z = cz << 4; z < z1; z++) {
                int i = (y * t.sz + z) * t.sx + (cx << 4);
                for (int x = cx << 4; x < x1; x++, i++) {
                    vol++;
                    int a = t.ids[i], w = world[i];
                    if (StateInfo.air[w]) w = 0;
                    if (a == 0 && (fj == null || fj[i] == 0) && vine(w) && grownVine(cells, x, y, z)) { r.vineGrown++; r.grassOk.set(i); continue; }
                    if (a == 0 && grew != null && (fj == null || fj[i] == 0) && grew.get(i) && growsIn(w)) { r.grewIn++; r.grassOk.set(i); continue; }
                    // the wider reading, counted alongside
                    if (a == 0) { if (w != 0 && !StateInfo.fluid[w] && !StateInfo.technical[w] && !StateInfo.secondary[w]) badW++; }
                    else if (!StateInfo.gameMaster(a)) {
                        // ("3 % of all blocks in a section": exempt decoration cannot be bad, but it is among the blocks)
                        tgtW++;
                        if (!StateInfo.decorativeWide(a) && (w == 0 || !(rightCell(a, w) || grassAsDirt(t, i, y, a, w) || dirtAsGrass(t, world, i, y, a, w) || grassLater(t, i, w)))) badW++;
                    }
                    // (exempt: decoration, and - from 2026-11-14, the owner's decision - the blocks only an operator in
                    // creative mode can place: command blocks, structure block, jigsaw, test blocks. Their cells are
                    // neither missing nor part of what the 3 % is taken of.)
                    if (a != 0 && (StateInfo.decorative(a) || StateInfo.gameMaster(a))) { r.exemptCells++; continue; }
                    // (impossible cells, the owner's decision of 2026-11-20, second form: counted as standing right
                    // whatever stands there - part of the section's count, never bad - so the rule can only help)
                    if (a != 0 && imp != null && imp[i] != null) { r.exemptCells++; tgt++; continue; }
                    // (idea-fluids, MCB_FLUIDJUDGE) a water or lava source cell of the schematic must hold that source
                    if (a == 0 && fj != null && fj[i] != 0) {
                        tgt++;
                        if (world[i] != fj[i]) { bad++; r.missing++; r.fluidBad++; note(r, "missing " + StateInfo.name(fj[i]), x, y, z); }
                        continue;
                    }
                    if (a == 0) {
                        // (a piston's head where the target shows the piston drawn in is part of that piston, not a block left behind)
                        // (nor the upper half of a door or the head of a bed where the target only has the other part)
                        if (w != 0 && !StateInfo.fluid[w] && !StateInfo.technical[w] && !StateInfo.secondary[w]) { bad++; r.leftover++; note(r, "leftover " + StateInfo.name(w), x, y, z); }
                        continue;
                    }
                    tgt++;
                    // (the owner's decision of 2026-12-06, "accept dirt": a grass block whose block above in the target
                    // keeps it from staying alive - it turns to dirt on a random tick - is satisfied by dirt as by grass)
                    if (w != 0 && grassAsDirt(t, i, y, a, w)) { if (StateInfo.block[w] != StateInfo.block[a]) r.grassDirt++; r.grassOk.set(i); continue; }
                    // (owner 2026-12-11 Q9, symmetric) a dirt cell the grass has spread onto (air above) is right as well
                    if (w != 0 && dirtAsGrass(t, world, i, y, a, w)) { r.dirtGrass++; r.grassOk.set(i); continue; }
                    if (grassLater(t, i, w)) { r.grassLater++; r.grassOk.set(i); continue; }
                    if (w == 0) { bad++; r.missing++; note(r, "missing " + StateInfo.name(a), x, y, z); }
                    else if (!rightCell(a, w)) { bad++; r.wrong++; note(r, "wrong " + StateInfo.name(a) + " <- " + StateInfo.name(w), x, y, z); }
                    else if (fj != null && fj[i] != 0 && StateInfo.dewater[w] == w) { bad++; r.wrong++; r.fluidBad++; note(r, "dry " + StateInfo.name(fj[i]), x, y, z); }
                    else if (StateInfo.dewater[w] != a) r.strictMismatch++;
                }
            }
            r.sections++;
            r.sectionList.add(new int[] {cx, cy, cz, tgt, bad});
            r.targetCells += tgt;
            double ratio = tgt == 0 ? (bad == 0 ? 0 : 1) : (double) bad / tgt;
            if (ratio > r.worstRatio) r.worstRatio = ratio;
            if (ratio > LIMIT) r.failedSections++;
            double ratioW = tgtW == 0 ? (badW == 0 ? 0 : 1) : (double) badW / tgtW;
            if (ratioW > r.worstRatioWide) r.worstRatioWide = ratioW;
            if (ratioW > LIMIT) r.failedSectionsWide++;
            if ((double) bad / vol > LIMIT) r.failedSectionsByVolume++;
        }
        r.pass = r.failedSections == 0;
        r.passStrict = r.wrong + r.missing + r.leftover == 0;
        r.passByVolume = r.failedSectionsByVolume == 0;
        r.passWide = r.failedSectionsWide == 0;
        return r;
    }

    private static void note(Result r, String what, int x, int y, int z) {
        if (r.firstBad.isEmpty()) r.firstBad = what + " @" + x + "," + y + "," + z;
        if (r.examples.size() < 400) r.examples.add(what + " @" + x + "," + y + "," + z);
        String k = what.replaceAll("\\[.*?\\]", "");
        if (r.badByBlock.size() < 400 || r.badByBlock.containsKey(k)) r.badByBlock.merge(k, 1, Integer::sum);
    }
}
