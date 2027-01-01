package mcb.build;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A build site: where the target goes in the world, and where the bot's supplies are. There are two kinds:
 *
 * <ul>
 * <li><b>A depot</b> (the headless runs, the singleplayer mod; {@link #depot} true): the site sets up its own supply
 * chests and fills them ({@link #setUp}). Layout, in world coordinates: the target's cell (0,0,0) is at (ox, oy, oz)
 * with oy the first air layer above the flat ground. Supply chests stand north of the build (smaller z): rows of
 * double chests stacked three high, each row facing south with a two-block aisle in front of it. The chests hold
 * every block item the target needs (plus a small reserve) and the temporary scaffolding blocks.</li>
 * <li><b>Registered containers</b> (the client mod): containers someone else owns and pointed at. Nothing is set up;
 * the caller adds one placeholder {@link Stock} per container with its access point, and what is in them is learnt
 * by opening them ({@code Supplies.survey}).</li>
 * </ul>
 */
public final class Site {
    public static final int ROW_GAP = 5;      // distance from the build to the first chest row
    public static final int ROW_PITCH = 3;
    public static final int STACK_HEIGHT = 3;

    /** True for a depot the site sets up itself; false for registered containers. */
    public final boolean depot;
    public final Target target;
    public final int ox, oy, oz;
    public final int scaffoldItem;
    public final int scaffoldState;
    /** (The client mod) Every loose-block state ({@link #LOOSE}) the target does not use, the chosen one first: when
     *  one kind runs out the bot goes on with the next it can get. Empty for a depot site (one kind only). */
    public int[] looseStates = new int[0];
    /** One entry per chest slot that holds something (registered containers, before the survey: one placeholder per
     *  container). */
    public final List<Stock> stock = new ArrayList<>();
    public int depotRows, depotCols;
    /** Registered containers: every block of every supply container (both halves of a double chest), as BlockPos longs. */
    public final List<Long> containerBlocks = new ArrayList<>();

    public static final class Stock {
        public int item;
        public int count;
        public final int chestX, chestY, chestZ; // the depot: the west block of the double chest (click either half); else the container block the bot clicks
        public final int slot;                   // slot in the container screen (0..53 in a depot chest)
        /** Registered containers: where the bot stands to open it (a stand cell), and the point on the container it
         *  looks at. (A depot chest is opened from the aisle in front of it; see BuildState.standX.) */
        public int ax, ay, az;
        public double px, py, pz;
        /** Registered containers: the last try to read this one failed, what is in it is not known (Supplies.survey; a container that was read has new entries). */
        public boolean unread;
        public Stock(int item, int count, int x, int y, int z, int slot) { this.item = item; this.count = count; chestX = x; chestY = y; chestZ = z; this.slot = slot; }
        public void setAccess(Stock o) { ax = o.ax; ay = o.ay; az = o.az; px = o.px; py = o.py; pz = o.pz; }
    }

    /** A depot site whose first air layer is oy (oy - 1 is the ground); {@code mcb.env.Depot.setUp} sets up and fills
     *  its chests. */
    /** (hugefix quarry) loose material dirt first: set by a runner whose depot holds a finite supply. */
    public static boolean QUARRY_DIRT;

    public Site(Target target, int ox, int oy, int oz) {
        StateInfo.init();
        this.depot = true;
        this.target = target;
        this.ox = ox;
        this.oz = oz;
        this.oy = oy;
        // scaffold material: a quick-to-break full cube that the target itself does not use
        boolean[] used = usedBlocks(target);
        String chosen = DEPOT_LOOSE[0];
        // (hugefix quarry) dirt first, the block the ground gives when the bot digs it for more. Only where the
        // supply is finite (the harness's capped depot sets QUARRY_DIRT); a plentiful depot keeps its loose block
        String[] order = QUARRY_DIRT ? new String[] {"dirt", "moss_block", "pale_moss_block", "dried_kelp_block", "hay_block", "cobblestone"} : DEPOT_LOOSE;
        for (String b : order) {
            if (!used[StateInfo.block[StateInfo.defaultState(b)]]) { chosen = b; break; }
        }
        this.scaffoldState = StateInfo.defaultState(chosen);
        this.scaffoldItem = StateInfo.item[scaffoldState];
    }

    /** The loose-block candidates of a depot (quick to break, full cubes), in order of preference. */
    public static final String[] DEPOT_LOOSE = {"moss_block", "pale_moss_block", "dried_kelp_block", "hay_block", "dirt", "cobblestone"};

    /** Per block (StateInfo.block): does the target use any of its states? */
    private static boolean[] usedBlocks(Target target) {
        int nb = 0;
        for (int i = 0; i < StateInfo.N; i++) nb = Math.max(nb, StateInfo.block[i] + 1);
        boolean[] used = new boolean[nb];
        for (char c : target.ids) {
            used[StateInfo.block[c]] = true;
            // (MCB_TOOLWORK) farmland / dirt paths are built from dirt: dirt is not free to serve as the loose block
            if (StateInfo.workTool != null && StateInfo.workTool[c] != 0) used[StateInfo.block[StateInfo.firstState[c]]] = true;
        }
        return used;
    }

    /** The loose-block candidates for registered containers (quick to break, full cubes), in order of preference. */
    public static final String[] LOOSE = {"moss_block", "pale_moss_block", "dried_kelp_block", "hay_block", "dirt", "coarse_dirt", "netherrack", "cobblestone"};

    /**
     * (The client mod) A site with registered containers, whose first air layer is oy.
     * @param have what the owner has (inventory and containers), item -> count; the loose block is the candidate the
     *             target does not use that the owner has most of (moss if none)
     */
    public Site(Target target, int ox, int oy, int oz, Map<Integer, Integer> have) {
        StateInfo.init();
        this.depot = false;
        this.target = target;
        this.ox = ox; this.oy = oy; this.oz = oz;
        boolean[] used = usedBlocks(target);
        String chosen = null;
        int best = -1;
        for (String b : LOOSE) {
            int def = StateInfo.defaultState(b);
            if (used[StateInfo.block[def]]) continue;
            int n = have == null ? 0 : have.getOrDefault(StateInfo.item[def], 0);
            if (chosen == null || n > best) { chosen = b; best = n; }
        }
        if (chosen == null) chosen = "moss_block";
        this.scaffoldState = StateInfo.defaultState(chosen);
        this.scaffoldItem = StateInfo.item[scaffoldState];
        List<Integer> alt = new ArrayList<>();
        alt.add(scaffoldState);
        for (String b : LOOSE) { int def = StateInfo.defaultState(b); if (!used[StateInfo.block[def]] && def != scaffoldState) alt.add(def); }
        looseStates = alt.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Item requirements of the target: item -> count. */
    public Map<Integer, Integer> requirements() {
        Map<Integer, Integer> need = new LinkedHashMap<>();
        int[] perState = new int[StateInfo.N];
        for (char c : target.ids) perState[c]++;
        for (int id = 1; id < StateInfo.N; id++) {
            if (perState[id] == 0 || StateInfo.itemCount[id] == 0) continue;
            int it = StateInfo.item[id];
            if (it == ItemInfo.AIR) continue;
            need.merge(it, perState[id] * StateInfo.itemCount[id], Integer::sum);
            int extra = StateInfo.contentItem[id];
            if (extra != ItemInfo.NONE) need.merge(extra, perState[id], Integer::sum);
        }
        addFluidBuckets(need);
        addWorkTools(need, perState);
        return need;
    }

    /**
     * (multibot) What {@link #requirements} asks for besides the blocks, dealt out to n bots with chests of their own: the work tools (not the buckets:
     * see {@link #addFluidBuckets}, MCB_MULTIPOUR). Each kind goes by the cells it is for in the bot's own columns ({@code owner}: x + z * sx -> bot), rounded
     * up, the reserve (at least resMin, resFrac of the need) included. So the bots together get at most one more of a kind each than one depot holds.
     */
    public List<Map<Integer, Integer>> sharedWork(int[] owner, int n, int resMin, double resFrac) {
        int layer = target.sx * target.sz;
        int[] all = new int[StateInfo.N];
        int[][] own = new int[n][StateInfo.N];
        for (int i = 0; i < target.ids.length; i++) {
            int k = owner[i % layer];
            all[target.ids[i]]++; own[k][target.ids[i]]++;
        }
        Map<Integer, Integer> need = new LinkedHashMap<>();
        addWorkTools(need, all);
        int hoe = ItemInfo.byName("iron_hoe");
        List<Map<Integer, Integer>> out = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            Map<Integer, Integer> m = new LinkedHashMap<>();
            for (Map.Entry<Integer, Integer> e : need.entrySet()) {
                int it = e.getKey(), c = e.getValue();
                int tool = it == hoe ? 4 : 3;
                long mine = worked(own[k], tool), whole = worked(all, tool);
                if (mine > 0) m.put(it, (int) (((c + Math.max(resMin, (int) (c * resFrac))) * mine + whole - 1) / whole));
            }
            out.add(m);
        }
        return out;
    }
    private static long worked(int[] perState, int tool) {
        long n = 0;
        for (int id = 1; id < StateInfo.N; id++) if (perState[id] != 0 && StateInfo.workTool[id] == tool) n += perState[id];
        return n;
    }

    /** (idea-fluids, MCB_FLUIDS) the buckets for the source cells: one lava bucket per lava source (lava does not
     *  renew); water: see {@link #waterBuckets} */
    public void addFluidBuckets(Map<Integer, Integer> need) {
        if (Target.FLUIDS && target.fluid != null) {
            long l = target.lavaSources;
            int w = waterBuckets(target, i -> true);
            if (w > 0 && ItemInfo.WATER_BUCKET >= 0) need.merge(ItemInfo.WATER_BUCKET, w, Integer::sum);
            if (l > 0 && ItemInfo.LAVA_BUCKET >= 0) need.merge(ItemInfo.LAVA_BUCKET, (int) Math.min(l, FLUID_LAVA_CAP), Integer::sum);
        }
    }

    /**
     * (MCB_FLUIDS) Buckets of water (or lava) a player has to bring for what is still missing: one for each source (for water also each
     * waterlogged) cell that is not so yet, counted as in {@link #requirements}. 0 without the switch.
     */
    public int bucketsNeeded(BlockView world, boolean lava) {
        if (!Target.FLUIDS || target.fluid == null) return 0;
        char[] now = snapshot(world);
        int n = 0;
        java.util.BitSet dry = new java.util.BitSet();
        for (int i = 0; i < target.ids.length; i++) {
            int f = target.fluid[i];
            if (f == 0 || StateInfo.lava[f] != lava || now[i] == f) continue;
            // (as Pour.done: a wet block of the right kind will do, whatever a fence arm or a leaf's distance says)
            if (!StateInfo.fluid[f] && StateInfo.dewater[now[i]] != now[i] && StateInfo.canon[StateInfo.dewater[now[i]]] == StateInfo.canon[target.ids[i]]) continue;
            n++;
            dry.set(i);
        }
        return lava ? Math.min(n, FLUID_LAVA_CAP) : waterBuckets(target, dry::get);
    }

    /**
     *, 27 where there is very much) The water buckets to bring for the
     * cells of {@code t} that {@code dry} names: one for each source and each waterlogged block; 27 at most for a build with more than
     * MANY_SOURCES of them (the bot fills its empty ones again). MCB_FLUIDS_WCAP: never more than that. Water deeper than one layer
     * is not in the target ({@link Target#deepWater}).
     */
    static int waterBuckets(Target t, java.util.function.IntPredicate dry) {
        if (t.fluid == null) return 0;
        int all = 0, n = 0;
        for (int i = 0; i < t.fluid.length; i++) {
            if (t.fluid[i] == 0 || StateInfo.lava[t.fluid[i]]) continue;
            all++;
            if (dry.test(i)) n++;
        }
        return Math.min(all > MANY_SOURCES ? Math.min(n, MANY_BUCKETS) : n, FLUID_WATER_CAP);
    }
    static final int MANY_SOURCES = 1000, MANY_BUCKETS = 27;
    /** What a gather run gets at most when it has to make the buckets itself (3 iron each; the player's answer is about the supply list). */
    public static final int GATHER_WATER_CAP = 16;

    /** (MCB_FLUIDS) how many water buckets the player's supply holds at most (MCB_FLUIDS_WCAP; not set: no cap), lava buckets (MCB_FLUIDS_LCAP). */
    public static final int FLUID_WATER_CAP = Integer.parseInt(System.getenv().getOrDefault("MCB_FLUIDS_WCAP", "" + Integer.MAX_VALUE));
    public static final int FLUID_LAVA_CAP = Integer.parseInt(System.getenv().getOrDefault("MCB_FLUIDS_LCAP", "256"));

    /** (MCB_TOOLWORK) Iron hoes / shovels for the farmland / dirt-path cells: craftable survival tools, one per
     *  {@link StateInfo#WORK_PER_TOOL} cells (the bot's own kit tools, where it has them, are used first). */
    static void addWorkTools(Map<Integer, Integer> need, int[] perState) {
        if (StateInfo.workTool == null) return;
        int hoe = 0, shovel = 0;
        for (int id = 1; id < StateInfo.N; id++) {
            if (perState[id] == 0) continue;
            if (StateInfo.workTool[id] == 4) hoe += perState[id]; else if (StateInfo.workTool[id] == 3) shovel += perState[id];
        }
        if (hoe > 0) { int it = ItemInfo.byName("iron_hoe"); if (it != ItemInfo.NONE) need.merge(it, 2 + hoe / StateInfo.WORK_PER_TOOL, Integer::sum); }
        if (shovel > 0) { int it = ItemInfo.byName("iron_shovel"); if (it != ItemInfo.NONE) need.merge(it, 2 + shovel / StateInfo.WORK_PER_TOOL, Integer::sum); }
    }

    /** (MCB_TOOLWORK) How many cells still want a tool used on them, by {@link StateInfo#workTool}'s kind (3 shovel, 4 hoe). */
    public int[] toolCells(BlockView world) {
        int[] n = new int[5];
        if (StateInfo.workTool == null) return n;
        char[] now = snapshot(world);
        for (int i = 0; i < target.ids.length; i++) { int t = target.ids[i]; if (t != 0 && StateInfo.workTool[t] != 0 && !Judge.rightCell(t, now[i])) n[StateInfo.workTool[t]]++; }
        return n;
    }

    /** The block kinds (StateInfo.block) building this target takes from the player: its own, and what a tool then turns into them. */
    public static boolean uses(Target t, int state) { return usedBlocks(t)[StateInfo.block[state]]; }

    /** Requirements for the cells that are not yet right in the world (what still has to be placed). */
    /** A dirt cell the grass is on already needs no dirt. */
    public boolean grassForDirt;

    public Map<Integer, Integer> stillNeeded(BlockView world) {
        Map<Integer, Integer> need = new LinkedHashMap<>();
        char[] now = snapshot(world);
        for (int i = 0; i < target.ids.length; i++) {
            int t = target.ids[i];
            if (t == 0 || StateInfo.itemCount[t] == 0) continue;
            if (Judge.rightCell(t, now[i])) continue;
            if (grassForDirt && Judge.grassOnDirt(t, now[i])) continue;
            // there, only set otherwise (a door left open, a lever ...): the builder sets it right, no item needed
            if (now[i] != 0 && StateInfo.loose[now[i]] == StateInfo.loose[t]) continue;
            // (MCB_TOOLWORK) dirt where farmland / a path goes: only the tool's use is missing (the tools: requirements)
            if (StateInfo.workTool[t] != 0 && StateInfo.workBase(now[i], StateInfo.workTool[t])) continue;
            int it = StateInfo.item[t];
            if (it == ItemInfo.AIR) continue;
            need.merge(it, (int) StateInfo.itemCount[t], Integer::sum);
            int extra = StateInfo.contentItem[t];
            if (extra != ItemInfo.NONE) need.merge(extra, 1, Integer::sum);
        }
        return need;
    }

    /** The grass cells of the built box that grass still gets to on its own, for the judge
     *  ({@link GrassSpread#reachBuilt}): dirt standing in one of them counts right. {@code now}: {@link #snapshot}. */
    public java.util.BitSet grassReach(char[] now, BlockView world) {
        return GrassSpread.reachBuilt(target, now, (x, y, z) -> {
            int id = world.stateAt(ox + x, oy + y, oz + z);
            return StateInfo.air[id] ? 0 : id;
        });
    }

    /** The world's current content of the target box (for judging), as the given view sees it. */
    /** (owner 2026-12-11) The world's layer just above the box (sx*sz states, x fastest), for the judge's top-layer grass rule. */
    public char[] aboveLayer(BlockView world) {
        char[] out = new char[target.sx * target.sz];
        int i = 0;
        for (int z = 0; z < target.sz; z++) for (int x = 0; x < target.sx; x++, i++) out[i] = (char) world.stateAt(ox + x, oy + target.sy, oz + z);
        return out;
    }

    public char[] snapshot(BlockView world) {
        char[] out = new char[target.ids.length];
        int i = 0;
        for (int y = 0; y < target.sy; y++) for (int z = 0; z < target.sz; z++) for (int x = 0; x < target.sx; x++, i++) {
            out[i] = (char) world.stateAt(ox + x, oy + y, oz + z);
        }
        return out;
    }
}
