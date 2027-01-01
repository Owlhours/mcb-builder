package mcb.bot;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.StateInfo;

/**
 * Route finding over the cells the player can stand in (A*). Moves: walk to a neighbouring column (stepping up to
 * 0.6), jump up one block, drop any distance, and three moves that involve temporary scaffolding: pillar (jump
 * and put a block under the feet), bridge (put a block beside the one stood on, then step onto it) and dig (break
 * the scaffold block stood on and sink one block - how pillars are taken down).
 */
public final class Nav {
    public static final byte WALK = 0, JUMP = 1, DROP = 2, PILLAR = 3, BRIDGE = 4, DIG = 5, CLEAR = 6, MINE = 7, CLIMB = 8, DESCEND = 9, TOWER = 10, GATE = 11, LADDER = 12;
    /** WALK_WAY (revision "walkway"): from the top of a scaffolding column, a piece of scaffolding put out sideways at the
     *  level of the column's top piece, and a step onto it. (Rust's HOW_BIT table, for dry.rs, has no Java counterpart.) */
    public static final byte WING = 13;
    /** STILT (scaffold experiment): a WING step whose start piece (the one underfoot, at the walkway's limit) first
     *  gets a loose block put under it - clicked on its bottom face - which makes it distance 0: the walkway goes on for
     *  another WING_LEN pieces. */
    public static final byte STILT = 14;
    /** SLIDE (descent experiment): off an edge onto the top of a scaffolding column further down than a
     *  harmless drop, sneak held in the air: the player passes into the column (no collision while descending), a climbable
     *  cell resets the fall distance and holds the speed at 0.15/tick - no fall damage from any height. Ends standing in
     *  the column's top cell; DESCEND moves go on from there. Only where a drop is capped (fall damage on).
     *  No longer planned (MCB_SLIDE removed): the code stays so that the kinds after it keep their numbers. */
    public static final byte SLIDE = 15;
    /** TBRIDGE (bridging experiment): a block of the build itself - its column's next cell, a plain full block - put
     *  beside the one stood on, one level down, and a step onto it: sneak-bridging along the build with target blocks,
     *  no temporary block. No longer planned: the code stays so that the kinds after it keep their numbers. */
    public static final byte TBRIDGE = 16;
    /** STILT: whether stilt steps are offered (set per search by BuildState). */
    public java.util.function.BooleanSupplier stiltGate;
    /** GAP (gaps experiment, {@link Gap}): a jump straight across open columns onto ground at most one block up. */
    public static final byte GAP = 17;
    /** (survival) SWIM (MCB_SWIM, Grid.swimCell): a step through water at its surface, into it (from the bank, or a drop of any
     *  height: water breaks a fall) or out of it onto a bank level with the water. */
    public static final byte SWIM = 18;
    /** (FLOOD_SEAL) Water in the feet cell too deep to jump out of (a source, falling water, flowing levels 1-4: the
     *  game's jump threshold is a fluid height of 0.4; level 5-7 is lower). */
    private static boolean[] wadeDeep;
    static boolean wadeDeep(int s) {
        if (wadeDeep == null) {
            boolean[] d = new boolean[StateInfo.N];
            for (int k = 0; k < StateInfo.N; k++) {
                if (!StateInfo.water[k]) continue;
                String n = StateInfo.name(k);
                d[k] = !(n.contains("level=5") || n.contains("level=6") || n.contains("level=7"));
            }
            wadeDeep = d;
        }
        return wadeDeep[s];
    }

    /** Running water in the cell a body stands in at (x, y, z), at its head, or beside either. */
    static boolean streamBeside(Grid g, int x, int y, int z) {
        for (int dy = 0; dy <= 1; dy++) for (int d = 0; d < 5; d++) {
            int qx = x + (d == 1 ? 1 : d == 2 ? -1 : 0), qz = z + (d == 3 ? 1 : d == 4 ? -1 : 0);
            if (g.in(qx, y + dy, qz) && running(g.get(qx, y + dy, qz))) return true;
        }
        return false;
    }
    /** Running water (it pushes; a still source does not). */
    private static boolean[] running;
    private static boolean running(int s) {
        if (running == null) {
            boolean[] d = new boolean[StateInfo.N];
            for (int k = 0; k < StateInfo.N; k++) {
                if (!StateInfo.water[k]) continue;
                String n = StateInfo.name(k);
                d[k] = n.contains("level=") && !n.contains("level=0");
            }
            running = d;
        }
        return running[s];
    }
    /** Does a body going down the column (x,z) from feet y to feet ty pass running water in a cell beside it. */
    private boolean pastStream(int x, int y, int ty, int z) {
        for (int yy = ty; yy <= y + 1; yy++)
            if (running(g.get(x + 1, yy, z)) || running(g.get(x - 1, yy, z)) || running(g.get(x, yy, z + 1)) || running(g.get(x, yy, z - 1))) return true;
        return false;
    }
    public static final int C_SWIM = 14;
    static final boolean SWIM_UP = Sw.env("MCB_SWIMUP") != null;
    /** MCB_SIDEHEAD (off): a cell broken or cleared into from the side has no head room for a jump or a pillar while the
     *  block two above its floor stands (only feet and head height were opened). Off: taken as open, as after a shaft down. */
    static final boolean SIDE_HEAD = Sw.env("MCB_SIDEHEAD") != null;
    boolean sideHead = SIDE_HEAD;
    /** Out of the water onto a bank one block up (the water jump), per search. */
    public boolean swimUp;
    /** Up a ladder / vine column from the ground at its foot, per search. */
    public boolean climbFromGround;
    /** On from the cell of a closed fence gate (a GATE step into it asks for a full floor), per search; off, such a gate is a dead end. */
    public boolean throughGates;
    /** BUDGET_X (noface probe 12-14, MCB_BUDGETX=k, off = 1): every route search's expansion budget (the callers' caps
     *  and the distance rule alike) times k. */
    static final int BUDGET_X = Integer.parseInt(System.getenv().getOrDefault("MCB_BUDGETX", "1"));
    /** (survival) SNOW (MCB_SNOWDIG): powder snow in the way is dug out with the shovel: into the column beside, its powder
     *  snow at feet and head height broken (floor solid), or broken from the head down to the first solid floor and a drop
     *  in (a pit, at most a harmless drop deep). Over a powder-snow floor a BRIDGE step first breaks the powder snow in the
     *  floor cell, then puts its loose block there. Never a stand in or on powder snow (SNOWGUARD: it is a hazard). */
    public static final byte SNOW = 19;
    public static final boolean SNOW_DIG = Sw.env("MCB_SNOWDIG") != null;
    /** MCB_SNOWDIG=last: snow steps only in a second search, after one without them found no way (Moves.route). */
    public static final boolean SNOW_LAST = "last".equals(Sw.env("MCB_SNOWDIG"));
    /** Whether this search offers snow steps. */
    public boolean snowOn = SNOW_DIG && !SNOW_LAST;
    /** Per powder-snow cell broken (instant with the kit's shovel: aim + a tick); extra for going down into a pit. */
    public static final int C_SNOW = Integer.parseInt(System.getenv().getOrDefault("MCB_SNOWDIG_COST", "6")), C_SNOWPIT = Integer.parseInt(System.getenv().getOrDefault("MCB_SNOWDIG_PIT", "30"));
    /** Whether gap jumps are offered (the builder may switch them off for a search). */
    public boolean gapOn = true;
    /** Asked once per search: whether gap jumps are allowed just now (BuildState: not in the clean-up). */
    public java.util.function.BooleanSupplier gapGate;
    private boolean gapNow;
    /** WALK_WAY: a piece hangs on the column through at most this many others (Rust MCSIM_WALKLEN, 6). */
    static final int WING_LEN = Tune.WING_LEN;
    /** WALK_WAY: whether walkway moves are on for the next search - asked once per search, after the bounds test, only for
     *  a search with a scaffold rule (BuildState: towers on, not cleaning, main pass). */
    public java.util.function.BooleanSupplier wingGate;
    /** Says how long a block takes to break by hand, or -1 if the bot must not break it (see Builder). */
    public interface MineRule { int ticks(int x, int y, int z); }
    /** When set, routes may break through blocks of the build itself (a last resort; they are put back later). */
    public MineRule mine;
    /**
     * More steps that break blocks, offered beside mineThrough's and mineMoves'. Asked only in a search that may break
     * through ({@link #mine} set), at fixed places of it: of two ways into a cell that cost the same, the one offered first stays.
     * What an implementation may use of the search: grid, cameFrom, stepKind, isScaffoldCell, mineTicksAt, offer (below)
     * and the public settings and costs. It is asked for every cell looked at: it must be cheap and must not allocate there.
     */
    interface ExtraSteps {
        /** A search begins at node {@code start}; what was kept of the last one is void. */
        void start(Nav nav, int start);
        /** A step of kind {@code h} from node {@code from} into node {@code i} at (x,y,z) is about to be taken into the search, as
         *  the best way there so far. False refuses it. True: it is taken (the place to note what the new way to i has broken). */
        boolean allows(Nav nav, int from, int i, int x, int y, int z, byte h);
        /** Node {@code i} at height y is a cell the bot has dug or cleared: whether what is over the head there is still in
         *  the way of a step up (false: it counts as open). */
        boolean headShut(Nav nav, int i, int y);
        /** The steps from node {@code i} at (x,y,z), reached at cost c, into the column (nx,nz) beside it: from the ground on a
         *  full floor, where no plain step goes there and mineThrough has been asked, or {@code afloat} from a swim cell (with
         *  {@link #swimUp}), where the bank is no swim cell, not level and not to be jumped onto. Whether one was offered
         *  (then no step off the edge or over it is). */
        boolean side(Nav nav, int i, int x, int y, int z, int nx, int nz, int c, boolean afloat);
    }
    /** More steps for the next searches; null, the default: none. */
    ExtraSteps extra;
    // (for ExtraSteps: the search as it stands)
    Grid grid() { return g; }
    /** The node the way to node i comes from, -1 at the start. */
    int cameFrom(int i) { return parent[i]; }
    /** The kind of step that reaches node i (WALK ...). */
    byte stepKind(int i) { return how[i]; }
    /** Whether cell i holds one of the bot's own temporary blocks. */
    boolean isScaffoldCell(int i) { return scafHas(i); }
    /** The mine rule's answer for the cell, as this search remembers it: ticks to break it, or -1. */
    int mineTicksAt(int x, int y, int z) { return mineAt(x, y, z); }
    /** Offers a step of kind h from node {@code from} into (x,y,z), reached at cost c in all. */
    void offer(int from, int x, int y, int z, int c, byte h) { relax(from, x, y, z, c, h); }
    /** Multiplier on the search effort allowed per route (routes that must break through things need more). */
    public int effort = 1;
    public static final int C_MINE = Tune.C_MINE;
    /** What a cell broken costs on top of its ticks, per search. C_MINE: a block of the build is a last resort. */
    public int mineCost = C_MINE;
    /** What entering a cell (grid index) costs on top of the step, or null: for cells to go round when that is not far. */
    public byte[] cellCost;
    /** Set when a search met such a cell. */
    public boolean cellCostMet;
    /** Cost per scaffold block broken to walk through where it stood. */
    public static final int C_CLEAR = Tune.C_CLEAR;
    /** No limit on planned drops: the headless runs and the singleplayer mod, where fall damage is off. */
    public static final int NO_FALL_LIMIT = 1 << 20;
    /** The furthest planned drop in sixteenths of a block. With fall damage on (the client mod) a drop that does no
     *  harm: damage is floor(fall distance - 3), so the client keeps it a little under 4 blocks (56) for jitter. */
    public int maxFall16 = NO_FALL_LIMIT;
    /** HANGGUARD (microint): no DESCEND into a hanging piece of scaffolding (a walkway piece) with more air
     *  under it than a capped drop - sneaking, the player has no collision with scaffolding and falls through the piece. */
    private boolean hangDeep(int x, int y, int z) {
        if (maxFall16 == NO_FALL_LIMIT || !Grid.hangPiece(g.get(x, y, z))) return false;
        int d = 0;
        while (g.in(x, y - 1 - d, z) && g.passable(x, y - 1 - d, z) && !g.isTower(x, y - 1 - d, z)) { d++; if (d * 16 > maxFall16) return true; }
        return false;
    }
    public static final int C_WALK = Tune.C_WALK, C_JUMP = Tune.C_JUMP, C_DROP = Tune.C_DROP, C_PILLAR = Tune.C_PILLAR, C_BRIDGE = Tune.C_BRIDGE, C_DIG = Tune.C_DIG;
    /** Scaffolding columns: rising inside one, sinking through one, and adding a block to one (then rising). They stay up. */
    public static final int C_CLIMB = Tune.C_CLIMB, C_DESCEND = Tune.C_DESCEND, C_TOWER = Tune.C_TOWER;
    /** Opening a door or gate, walking through and closing it again. */
    public static final int C_GATE = 14;
    /** (MCB_WATERMOVE) a step into water on top of what the step costs: half the speed at best, a quarter of it against the stream. */
    public static final int C_WADE = 12;
    /** Extra cost of walking or jumping off scaffolding that is then left standing (it has to be come back for). */
    public static final int C_ABANDON = Tune.C_ABANDON;
    public static final int C_PIT = Tune.C_PIT;
    /** A step into running water, or a drop past it: the last way there is, for the builder ({@link #streamCost}): the water pushes
     *  the body and it cannot jump out. (150 was too little: in the clean-up one bridge block costs 192.) */
    public static final int C_STREAM = 3000;
    /** What that costs in this planner's searches: C_STREAM for the builder, 0 (as any other floor) for the own walker. */
    public int streamCost = 0;

    public interface CellRule { boolean ok(int x, int y, int z); }

    private final Grid g;
    private final IntOpenHashSet scaffold;
    /** Steps that failed when tried (from-cell, to-cell): not offered again. */
    public final it.unimi.dsi.fastutil.longs.LongOpenHashSet blockedEdges = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
    /** Cells that lava poured by the bot is about to run into ({@link Pour}): no step leads into one, feet or head, while they
     *  are still dry; a body already in one may leave. A dry pocket stays right (a cell more only takes moves away, as blocked edges do);
     *  a kept answer is asked for with the number of cells ({@link #keepOutN}: the set only grows). */
    private IntOpenHashSet keepOut;
    void keepOutOf(IntOpenHashSet cells) { if (keepOut == null) keepOut = new IntOpenHashSet(); keepOut.addAll(cells); }
    int keepOutN() { return keepOut == null ? 0 : keepOut.size(); }
    private boolean keptOut(int i, int x, int y, int z) { return keepOut.contains(i) || g.in(x, y + 1, z) && keepOut.contains(g.idx(x, y + 1, z)); }
    public static long edge(int from, int to) { return ((long) from << 32) | (to & 0xffffffffL); }
    private int[] stamp, cost, parent;
    private byte[] how;

    /** A continued question may expand this share of its budget beyond what the kept search has expanded already. */
    private static final int KEPT_SHARE = Tune.KEPT_SHARE;
    private static final int KEPT_BUCKETS = 8192;
    /** How many of the cells a kept search has expanded rate how well for the present goal: counts by (cost + estimate) / 8. */
    private final int[] keptHist = new int[KEPT_BUCKETS];

    /** A search that is kept alive between questions: its own nodes and heap (swapped in while it runs). */
    static final class Kept {
        int[] stamp, cost, parent; byte[] how; NavQueue heap = new NavQueue(); int epoch;
        boolean live; long key; int expanded; int tx, ty, tz;
        /** the cells expanded so far, in order */
        int[] closed = new int[1024]; int nClosed;
    }
    /** The budget the last kept question had. */
    public int keptBudget;
    final Kept[] keptSearch = { new Kept(), new Kept(), new Kept(), new Kept() };   // (2, 3: those that may break out, Moves.KEPT_OUT)
    private Kept kept;
    private boolean keptResume;
    /** Whether the last kept search was a continued one. */
    public boolean keptWasResumed;
    /** After a continued search that found its goal: about how many cells a search from zero looks at before it takes it (0: not known). */
    public int keptRank;
    /** Cells expanded by the last call alone (a continued search counts in `expanded` from its beginning). */
    public int newExpanded;
    void dropKept() { for (Kept k : keptSearch) k.live = false; }
    private void swapKept(Kept k) {
        int[] a; byte[] b; NavQueue h; int n;
        a = stamp; stamp = k.stamp; k.stamp = a; a = cost; cost = k.cost; k.cost = a; a = parent; parent = k.parent; k.parent = a;
        b = how; how = k.how; k.how = b; h = heap; heap = k.heap; k.heap = h;
        n = epoch; epoch = k.epoch; k.epoch = n;
    }

    /**
     * search() as one of the kept searches. The first question under a new key (the plan, the start cell, the
     * rules; the caller sees to it that the world does not change under a key) starts the search and is answered
     * exactly as search() would. A later question continues that search: the heap's keys are made anew for the new
     * goal, and it goes on until the goal has been reached or a search from zero for that goal would, as far as can
     * be told, be out of budget (see the count in the loop) and a share of the budget has been spent.
     */
    public boolean searchKept(int slot, long key, int sx, int sy, int sz, int gx, int gy, int gz, int maxExpand, CellRule scaffoldOk) {
        Kept k = keptSearch[slot];
        if (k.stamp == null) { int n = g.cur.length; k.stamp = new int[n]; k.cost = new int[n]; k.parent = new int[n]; k.how = new byte[n]; }
        keptResume = k.live && k.key == key;
        k.key = key; k.live = false;
        kept = k;
        swapKept(k);
        try { return search(sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk); }
        finally { swapKept(k); kept = null; keptWasResumed = keptResume; keptResume = false; }
    }
    private int epoch;
    /** The open list (NavQueue: how it is kept does not change what is taken when). */
    private NavQueue heap = new NavQueue();
    public int scaffoldPenalty = Tune.PEN_LOOSE;
    public int towerPenalty = Tune.PEN_TOWER;
    public int perchPenalty = Tune.PEN_PERCH;   // (tried 40: far more scaffolding and time for nothing)
    /** Where a scaffolding column may be put up or extended (null = nowhere). */
    public CellRule towerRule;
    /** Whether scaffolding columns can be put up at all just now (sets what a climb is expected to cost). */
    public boolean towersOn = true;
    /** Added to the search effort allowed for the next route (a tall column to be put up from far below, say). */
    public int extraEffort;
    /** (MCB_LASTLOOK) So many times the steps a search may take otherwise (0: as always). */
    public int far;
    private int farther(int steps) { return far > 1 ? (int) Math.min(Integer.MAX_VALUE, (long) steps * far) : steps; }
    public int expanded;
    /** After a search that found nothing: true if every place that can be reached was looked at (so there is no route). */
    public boolean exhausted;
    /** Cells that end a search as well as the goal does (places from which a way to the goal is already known), or null. */
    public IntOpenHashSet stopAt;
    /** The cell at which the last successful search ended (the goal, or one of stopAt). */
    public int reached = -1;
    public long totalExpanded, searches;
    public boolean virtualStand;
    /** Height of the feet in the start cell (1/16) when the bot is known to be standing there, else -1: the body's
     *  real position overrides what the grid says about the start cell. */
    public int startH = -1;
    /** (Simulator revision `askonce`) The searches of wayOut that are not settled after ASK_FIRST cells go on as the
     *  search that looks at every place once; tunnelTo first asks once for a way to any of the places next to the cell. */
    public static final int ASK_FIRST = Tune.ASK_FIRST;
    /** The search that looks at every place once: places are taken in the order of their distance to the goal alone,
     *  and a place once reached is never taken up again. For questions of "is there a way", not for routes. */
    private boolean once;
    /** When > 0: a search that has expanded this many cells goes on as the search that looks at every place once. */
    private int onceAfter;
    /** Of the last search: whether it went on that way, and the budget it had (after the cut by distance). */
    public boolean wentOnce;
    public int lastBudget;
    /** When not null (and not empty): the search ends at any of these cells instead of the goal cell, and heads for
     *  the nearest of them (tunnelHopeless: "next to the cell"). */
    public int[] goalAny;

    // result
    public int[] path = new int[96];
    public byte[] move = new byte[32];
    public int length;
    public int goalCost;
    /** Number of pillar/bridge moves on the route found. */
    public int scaffoldMoves;
    /** Number of scaffolding blocks the route adds to columns. */
    public int towerMoves;
    /** Number of gap jumps on the route found. */
    public int gapMoves;

    /** A route search over the grid; {@code scaffold} holds the cells (grid indices) of the bot's own temporary blocks. */
    public Nav(Grid g, IntOpenHashSet scaffold) {
        Ray.init();   // (the search tests outline shapes; Body does this too, it is done once)
        this.g = g;
        this.scaffold = scaffold;
        int n = g.cur.length;
        stamp = new int[n]; cost = new int[n]; parent = new int[n]; how = new byte[n];
        foot = new int[n]; landVal = new int[n]; mineVal = new int[n];
        gx0 = g.x0; gy0 = g.y0; gz0 = g.z0; gnx = g.nx; gny = g.ny; gnz = g.nz; gnxz = g.nx * g.nz;
    }

    // ------------------------------------------------------------------ MCBX_PFCORE (mcsim e66bdde, "pfcore")
    /** The search's cell costs, as mcsim's fast search has them, in Java's terms: the open list holds one entry in
     *  front of its heap and pops by sinking the hole (NavQueue); a node's coordinates are worked out once per entry
     *  taken (one pair of divisions, not two triples); `relax` and the footing memo's cell test the grid's bounds and
     *  make the index from copies of the grid's origin and size held here, not through Grid.in / Grid.idx. Exact: the
     *  same answers in the same order. MCBX_PFCORE=check compares each of those answers with the old form. */
    static final boolean PF = PerfSw.PFCORE != PerfSw.OFF, PF_CHECK = PerfSw.PFCORE == PerfSw.CHECK;
    private final int gx0, gy0, gz0, gnx, gny, gnz, gnxz;
    private static IllegalStateException pfDiff(String what) { return new IllegalStateException("MCBX_PFCORE=check: " + what); }

    private void push(long key, int node) { heap.push((key << 32) | (node & 0xffffffffL)); }

    private long pop() { return heap.pop(); }

    private int tx, ty, tz;

    /**
     * Estimated remaining cost, deliberately weighted (x2): the search heads for the goal and climbs when it has
     * to instead of flooding every cell it could walk to. Routes are good, not guaranteed shortest.
     */
    private int heuristic(int x, int y, int z) {
        if (goalAny != null) {
            int best = Integer.MAX_VALUE;
            for (int k : goalAny) best = Math.min(best, heuristicTo(x, y, z, g.xOf(k), g.yOf(k), g.zOf(k)));
            return best;
        }
        return heuristicTo(x, y, z, tx, ty, tz);
    }

    /** CLIMB_H (MCB_CLIMBH=1, pillar worker): height still to go is estimated at the cost of climbing a standing column
     *  (C_CLIMB; MCB_CLIMBH=<n>: n a level; 12 measured), not of putting up a new one. With the new-column cost (16 a
     *  level) the estimate at the foot of a
     *  standing column is higher than a whole route with a new column beside it, so a column already there was never
     *  found when the goal was high up (e57e139b: a 90-high new column one block from a 90-high standing one). */
    public static final int CLIMB_H = Sw.env("MCB_CLIMBH") == null ? 0 : "1".equals(Sw.env("MCB_CLIMBH")) ? C_CLIMB : Integer.parseInt(Sw.env("MCB_CLIMBH"));

    /** The CLIMB_H estimate in force for the next searches (Moves: off in the clean-up). */
    public int climbH = CLIMB_H;
    /** Percent of the height in the estimate, in place of H_UP (0: that one). (MCB_CLEANEST, MCB_SCARCE: Fail.navSearch) */
    public int hUp;
    /** MCB_DRYCLIMB, for the builder's own ways only ({@link #intoWater}, fallMoves). */
    public boolean dryClimb;

    private int heuristicTo(int x, int y, int z, int tx, int ty, int tz) {
        int dy = ty - y;
        return (mine != null ? Tune.H_MINE : 1) * (Tune.H_FLAT * (Math.abs(tx - x) + Math.abs(tz - z)) * C_WALK + (dy > 0 ? dy * (climbH > 0 ? climbH : (towersOn ? C_TOWER + towerPenalty : C_PILLAR + scaffoldPenalty) * (hUp > 0 ? hUp : Tune.H_UP) / 100) : -dy * Tune.H_DOWN));
    }

    /** (survival3) MCB_HOTFLOOR: a stand on magma, or with a cactus / fire / lit campfire beside the feet or the head,
     *  costs HOT_COST more (routes go round them when they can; the walk sneaks over magma: Body.follow0). */
    static final boolean HOT_FLOOR = Sw.env("MCB_HOTFLOOR") != null;
    static final int HOT_COST = Sw.envInt("MCB_HOTFLOOR_COST", 12);
    private boolean hotStand(int x, int y, int z) {
        if (StateInfo.hot[g.get(x, y - 1, z)]) return true;
        for (int dy = 0; dy <= 1; dy++)
            for (int d = 0; d < 4; d++) {
                int s = g.get(x + (d == 0 ? 1 : d == 1 ? -1 : 0), y + dy, z + (d == 2 ? 1 : d == 3 ? -1 : 0));
                if (StateInfo.hazard[s] && !StateInfo.lava[s]) return true;
            }
        return false;
    }

    private void relaxCheck(boolean in, int i, int x, int y, int z) {
        if (in != g.in(x, y, z)) throw pfDiff("relax: inside " + in + " for " + x + "," + y + "," + z);
        if (i >= 0 && i != g.idx(x, y, z)) throw pfDiff("relax: index " + i + " for " + x + "," + y + "," + z);
    }
    private void relax(int from, int x, int y, int z, int c, byte h) {
        if (!PF) { relaxOld(from, x, y, z, c, h); return; }
        int dx = x - gx0, dy = y - gy0, dz = z - gz0;
        boolean in = (dx | dy | dz) >= 0 && dx < gnx && dy < gny && dz < gnz;
        if (PF_CHECK) relaxCheck(in, -1, x, y, z);
        if (!in) return;
        if (HOT_FLOOR && hotStand(x, y, z)) c += HOT_COST;
        if (Grid.WATERMOVE && StateInfo.water[g.get(x, y, z)]) c += C_WADE;
        int i = (dy * gnz + dz) * gnx + dx;
        if (PF_CHECK) relaxCheck(true, i, x, y, z);
        relaxAt(from, i, x, y, z, c, h);
    }
    private void relaxOld(int from, int x, int y, int z, int c, byte h) {
        if (!g.in(x, y, z)) return;
        if (HOT_FLOOR && hotStand(x, y, z)) c += HOT_COST;
        if (Grid.WATERMOVE && StateInfo.water[g.get(x, y, z)]) c += C_WADE;
        relaxAt(from, g.idx(x, y, z), x, y, z, c, h);
    }
    private void relaxAt(int from, int i, int x, int y, int z, int c, byte h) {
        if (DRY && dryRec) { if (dryProbe) { dryProbeTarget(i, h); return; } dryTried(i, h); }
        if (cellCost != null && cellCost[i] != 0) { c += cellCost[i]; cellCostMet = true; }
        if (streamCost != 0 && running(gAt(true, i, x, y, z, 0))) c += streamCost;
        if (stamp[i] == epoch && (cost[i] <= c || once)) return;
        if (!blockedEdges.isEmpty() && blockedEdges.contains(edge(from, i))) return;
        if (extra != null && mine != null && !extra.allows(this, from, i, x, y, z, h)) return;
        if (keepOut != null && keptOut(i, x, y, z) && !keptOut(from, g.xOf(from), g.yOf(from), g.zOf(from))) return;
        stamp[i] = epoch; cost[i] = c; parent[i] = from; how[i] = h;
        push((once ? 0 : c) + heuristic(x, y, z), i);
    }

    private boolean atGoalAny(int i) {
        for (int k : goalAny) if (k == i) return true;
        return false;
    }

    /**
     * A search whose caller wants only "is there a way" (and, if so, some way to remember). As search; a search
     * that has not settled the question after ASK_FIRST cells goes on as the search that looks at every
     * place once, under the same budget: the usual search takes cells up again and again as it finds cheaper ways to
     * them, and runs out of its budget in places it could have looked through.
     */
    public boolean ask(int sx, int sy, int sz, int gx, int gy, int gz, int maxExpand, CellRule scaffoldOk) {
        onceAfter = ASK_FIRST;
        try { return search(sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk); } finally { onceAfter = 0; once = false; }
    }

    /**
     * ask for the search whose failure is read as "shut in" (dry) or "unknown" (out of budget). The usual search runs
     * dry within its budget only in a region it can look through with all its taking-up-again; the search that looks
     * at every place once runs dry in any region smaller than the budget. So that "shut in" is said where it was said
     * before: dry after looking at more than a quarter of the budget's worth of places - the usual search decides.
     * (Out of budget with every place looked at once: the usual search cannot have run dry either.)
     */
    public boolean askLast(int sx, int sy, int sz, int gx, int gy, int gz, int maxExpand, CellRule scaffoldOk) {
        boolean r = ask(sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk);
        if (!r && exhausted && wentOnce && expanded > lastBudget / 4) r = search(sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk);
        return r;
    }

    /** From here on every place once: what is waiting is put in the order of its distance to the goal (entries
     *  outdated by a cheaper way to the same cell are dropped), and no cell is taken up again. */
    private void goOnOnce() {
        once = true;
        wentOnce = true;
        long[] old = heap.drain();
        for (long v : old) {
            int n = (int) v;
            int h = heuristic(g.xOf(n), g.yOf(n), g.zOf(n));
            if ((int) (v >>> 32) == cost[n] + h) push(h, n);
        }
    }

    private static final int[] DX = {1, -1, 0, 0}, DZ = {0, 0, 1, -1};

    /**
     * Cheapest route from the start cell to the goal cell. scaffoldOk says where temporary blocks may go (null = no
     * pillar/bridge moves). Gives up after maxExpand cells. The goal need not be standable yet if it can be reached
     * by a scaffolding move.
     */
    public boolean search(int sx, int sy, int sz, int gx, int gy, int gz, int maxExpand, CellRule scaffoldOk) {
        boolean r = NavDiag.ON ? searchDiag(sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk) : searchQ(sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk);
        // (a question that went on looking at every place once took them by their distance to the goal alone: without the water's
        // price it would look at much the same places again, for the same answer)
        if (r || wentOnce || !streamCutOff() || kept != null) return r;
        // (looking for a dry way first used up the budget: once more with running water as any other floor)
        int was = streamCost;
        streamCost = 0;
        try {
            r = NavDiag.ON ? searchDiag(sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk) : searchQ(sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk);
        } finally { streamCost = was; }
        if (r) goalCost += was;
        return r;
    }
    /** After a search that found nothing: it ran out of budget, and the grid holds running water, whose price may be why. */
    boolean streamCutOff() {
        if (streamCost == 0 || exhausted) return false;
        for (char t : g.cur) if (t != 0 && running(t)) return true;
        return false;
    }
    private boolean searchDiag(int sx, int sy, int sz, int gx, int gy, int gz, int maxExpand, CellRule scaffoldOk) {
        long t0 = System.nanoTime();
        boolean r = searchQ(sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk);
        NavDiag.search(this, System.nanoTime() - t0, r);
        return r;
    }
    private boolean searchQ(int sx, int sy, int sz, int gx, int gy, int gz, int maxExpand, CellRule scaffoldOk) {
        // (Grid.dryOnly: no memory is asked or kept: what they hold is for the usual footing)
        if (DRY && dryAsk && !g.dryOnly && scaffoldOk == null && mine == null && goalAny == null && kept == null && !snowOn && (g.outside == null || DRY_OUT) && g.cur.length < (1 << 30)
            && g.in(sx, sy, sz) && g.in(gx, gy, gz)) return drySearch(sx, sy, sz, gx, gy, gz, maxExpand);
        if ((RPL || (QM && q2memo)) && !g.dryOnly && stopAt == null && goalAny == null && mine == null && kept == null && !snowOn && g.cur.length < (1 << 30)
            && g.in(sx, sy, sz) && g.in(gx, gy, gz)) return rplSearch(sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk);
        return search1(sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk);
    }

    private boolean search1(int sx, int sy, int sz, int gx, int gy, int gz, int maxExpand, CellRule scaffoldOk) {
        // the grid does not change while a search runs (a continued search may follow other changes: a new count)
        // (the search's stamp is 16 bits, kept in the top of each memo word: once in 65535 searches the words are cleared)
        if ((++footEpoch & 0xFFFF) == 0) { java.util.Arrays.fill(foot, 0); if (oStamp != null) java.util.Arrays.fill(oStamp, 0); if (clMemo != null) java.util.Arrays.fill(clMemo, 0); footEpoch++; }
        footStamp = (footEpoch & 0xFFFF) << 16;
        footOn = !footMemoOff;
        if (SB) sbEnter();
        int lavaWas = g.lavaStamp;
        if (Grid.LVB) g.lavaStamp = lavaStampNext();
        try {
            if (PFR) return search1r(sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk);
            try { return search0(sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk); } finally { footOn = false; }
        } finally { if (SB) sbLeave(); if (Grid.LVB) g.lavaStamp = lavaWas; }
    }

    // ------------------------------------------------------------------ MCBX_PFRULE
    /** The scaffold rule's and the tower rule's answers remembered per cell and search (BuildState.scaffoldOk / towerOk
     *  read the grid's target and the bot's state, which do not change while a search runs, and have no side effects);
     *  cells outside the grid are asked every time. MCBX_PFRULE=check asks the rule again at every remembered answer. */
    static final boolean PFR = PerfSw.PFRULE != PerfSw.OFF, PFR_CHECK = PerfSw.PFRULE == PerfSw.CHECK;
    private int[] ruleMemo;
    private int ruleEpoch, ruleStamp;
    private static final int R_KS = 1, R_FS = 2, R_KT = 4, R_FT = 8;

    private boolean search1r(int sx, int sy, int sz, int gx, int gy, int gz, int maxExpand, CellRule scaffoldOk) {
        if (ruleMemo == null) ruleMemo = new int[g.cur.length];
        if ((++ruleEpoch & 0xFFFF) == 0) { java.util.Arrays.fill(ruleMemo, 0); ruleEpoch++; }
        ruleStamp = (ruleEpoch & 0xFFFF) << 16;
        final CellRule so = scaffoldOk, to = towerRule;
        CellRule sm = so == null ? null : (x, y, z) -> ruleAsk(so, R_KS, R_FS, x, y, z);
        if (to != null) towerRule = (x, y, z) -> ruleAsk(to, R_KT, R_FT, x, y, z);
        try { return search0(sx, sy, sz, gx, gy, gz, maxExpand, sm); } finally { footOn = false; towerRule = to; }
    }

    private boolean ruleAsk(CellRule r, int known, int yes, int x, int y, int z) {
        int dx = x - gx0, dy = y - gy0, dz = z - gz0;
        if ((dx | dy | dz) < 0 || dx >= gnx || dy >= gny || dz >= gnz) return r.ok(x, y, z);
        int i = (dy * gnz + dz) * gnx + dx;
        int v = ruleMemo[i];
        if ((v & 0xFFFF0000) != ruleStamp) v = ruleStamp;
        if ((v & known) == 0) { v |= known | (r.ok(x, y, z) ? yes : 0); ruleMemo[i] = v; }
        boolean a = (v & yes) != 0;
        if (PFR_CHECK && a != r.ok(x, y, z)) throw new IllegalStateException("MCBX_PFRULE=check: rule answer " + x + "," + y + "," + z);
        return a;
    }

    // ------------------------------------------------------------------ MCBX_PFDRY (mcsim 9fa2369, "pfdry")
    /**
     * Dry pockets. A plain search (no scaffold rule, no mine rule, no tower moves: Moves.plainWayOut and the first
     * question of Moves.wayOut) that runs dry has looked at every state the bot can get to under those rules. While
     * nothing it read has changed, a later plain question that starts in that set, with the goal and the stop cells
     * outside it, can only end without a way - and these callers read nothing but found / not found - so it is
     * answered "no" without a search.
     *
     * A pocket is a set of states (cell, way in): the expansion code (expand) depends on how a cell was entered only
     * through onTower / virtualStand / dug / SNOW, so for the plain rules there are two classes: 0 (walk, jump, drop,
     * climb, descend, gate, ladder, gap, swim) and 1 (dig, clear, mine); any other way in gives no pocket. The set is
     * made CLOSED: every move out of a state of the set leads to a state of the set. The search lists every state it
     * tried to enter (relax, before the cost and blocked-edge tests) and every state it expanded; the tried states it did
     * not expand are expanded afterwards by the same expansion code in probe mode, and so on, until nothing new comes up
     * (or the pocket is given up). A search starting in a closed set never leaves it (blocked edges only take moves
     * away), so it cannot reach a goal or stop cell outside it.
     *
     * What the expansions read: the Java search has no fixed footprint (gap jumps, landing scans, hang checks ...), so
     * instead of mcsim's box around each state (and its notes on every write) every cell the expansions read through
     * Grid.get and every scaffold-set question is listed with its answer while the pocket is made, and a pocket answers
     * only while all those cells still hold what they held (checked at each use: a write in thought that was put back
     * leaves the pocket valid; one that is still there makes it give no answer; pockets go by least recent use). Besides those cells the expansions
     * read: maxFall16, Grid.hangFloor, gapNow and swimUp (kept with the pocket and compared), towerRule (false everywhere:
     * the callers set towersOff), snowOn, mine, scaffoldOk, goalAny, kept (not used: no pocket then), Grid.outside
     * (null only: the headless world outside the grid does not change), static switches and tables.
     *
     * What differs after an answer from a pocket: nav.expanded (the count of the search that made the pocket),
     * exhausted (true), totalExpanded / newExpanded (nothing counted), virtualStand, the open list and the node arrays
     * (stale), the footing memo epoch. The callers read none of these after such a question (wayOut: a second search
     * follows at once when the first finds nothing; plainWayOut restores path / length / costs and returns found);
     * totalExpanded only goes into the navStats text. MCBX_PFDRY=check runs the real search beside every pocket answer:
     * it must find nothing, and every state it tries or expands must be in the pocket.
     */
    static final boolean DRY = PerfSw.PFDRY != PerfSw.OFF, DRY_CHECK = PerfSw.PFDRY == PerfSw.CHECK;
    /** MCBX_PFDRYOUT (with MCBX_PFDRY): pockets also where the grid has an outside world (Grid.outside: the client env).
     *  The cells outside the grid that the expansions read are kept with their answers like those inside, and checked
     *  through Grid.outsideGet at each use (a cached answer of this outsideEpoch is what a fresh read gives: the planner
     *  and the game take turns; a miss reads the world, which only reads loaded chunks: BotClient.loaded first). */
    static final boolean DRY_OUT = DRY && PerfSw.PFDRYOUT != PerfSw.OFF;
    /** Set by the callers that read nothing of the search but found / not found and ask under the plain rules with
     *  towersOff (Moves.plainWayOut, the first question of Moves.wayOut). */
    public boolean dryAsk;
    /** Listing (dryRec) the states the search tries / expands; probe: expanding the listed states not yet expanded. */
    private boolean dryRec, dryProbe, dryFail;
    private int dryRoom;
    private DryPocket dryVerify;
    /** per (cell << 1 | class): tried / expanded marks of the search being listed, and the list of keys marked */
    private long[] dryT, dryE;
    private int[] dryList = new int[0];
    private int dryN;
    private long[] scafMark;
    private int[] scafList = new int[0];
    private int scafN;
    private boolean dryStartSpecial;
    private final DryPocket[] pockets = new DryPocket[16];
    private long dryClock;
    /** (MCBX_STAT, see PerfSw) counts */
    static long dryAsks, dryHits, dryStores, dryGivenUp, dryStale, dryProbes;

    private static final class DryPocket {
        boolean live;
        int[] keys, cells;            // sorted: states (cell << 1 | class), their cells
        int[] reads; char[] vals;     // cells read, and what they held
        int[] scaf; boolean[] scafIn; // scaffold-set questions, and the answers
        long[] outKeys; int[] outVals;   // (DRY_OUT) cells outside the grid read, and what they held
        int maxFall16, start, startH, count, lastBad = -1; boolean hangFloor, gapNow, startSpecial, swimUp;
        long used;
        boolean hasState(int k) { return java.util.Arrays.binarySearch(keys, k) >= 0; }
        boolean hasCell(int c) { return java.util.Arrays.binarySearch(cells, c) >= 0; }
    }

    private static int dryClass(byte h) {
        switch (h) {
            case WALK: case JUMP: case DROP: case CLIMB: case DESCEND: case GATE: case LADDER: case GAP: case SWIM: return 0;
            case DIG: case CLEAR: case MINE: return 1;
            default: return -1;
        }
    }

    /** A question of the scaffold set (listed while a pocket is made). */
    private boolean scafHas(int i) {
        boolean r = scafIn(i);
        if ((DRY && dryRec && dryVerify == null) || ((RPL || QM) && rplRec)) {
            long b = 1L << i; int w = i >>> 6;
            if ((scafMark[w] & b) == 0) {
                scafMark[w] |= b;
                if (scafN == scafList.length) scafList = java.util.Arrays.copyOf(scafList, Math.max(256, scafN * 2));
                scafList[scafN++] = i;
            }
        }
        return r;
    }

    private boolean dryMark(long[] m, int k) {
        long b = 1L << k; int w = k >>> 6;
        if ((m[w] & b) != 0) return false;
        m[w] |= b;
        if (dryN == dryList.length) dryList = java.util.Arrays.copyOf(dryList, Math.max(1024, dryN * 2));
        dryList[dryN++] = k;
        return true;
    }
    private static boolean marked(long[] m, int k) { return (m[k >>> 6] & (1L << k)) != 0; }

    /** relax, listing: the search tries to enter cell i by move h. */
    private void dryTried(int i, byte h) {
        int cls = dryClass(h);
        if (dryVerify != null) {
            if (cls < 0 || !dryVerify.hasState(i << 1 | cls)) throw new IllegalStateException("MCBX_PFDRY=check: the search tried " + g.xOf(i) + "," + g.yOf(i) + "," + g.zOf(i) + " by move " + h + ", outside the pocket");
            return;
        }
        if (cls < 0) { dryFail = true; return; }
        dryMark(dryT, i << 1 | cls);
    }

    /** The search expands node i (entered by move h); special: the start, taken as standing at startH. */
    private void dryExpanded(int i, byte h, boolean special) {
        int cls = dryClass(h);
        if (dryVerify != null) {
            if (special ? !(dryVerify.startSpecial && dryVerify.start == i) : cls < 0 || !dryVerify.hasState(i << 1 | cls))
                throw new IllegalStateException("MCBX_PFDRY=check: the search expanded " + g.xOf(i) + "," + g.yOf(i) + "," + g.zOf(i) + " (move " + h + ", special " + special + "), outside the pocket");
            return;
        }
        if (special) { dryStartSpecial = true; return; }
        if (cls < 0) { dryFail = true; return; }
        dryMark(dryE, i << 1 | cls);
    }

    /** Probe mode, a move into cell i by move h: the state must be in the set, or is added and expanded in its turn. */
    private void dryProbeTarget(int i, byte h) {
        if (dryFail) return;
        int cls = dryClass(h);
        if (cls < 0) { dryFail = true; return; }
        int k = i << 1 | cls;
        if (marked(dryE, k) || marked(dryT, k)) return;
        if (--dryRoom < 0) { dryFail = true; return; }
        dryMark(dryT, k);
        heap.push((long) cls << 32 | (i & 0xffffffffL));
    }

    private boolean drySearch(int sx, int sy, int sz, int gx, int gy, int gz, int maxExpand) {
        dryAsks++;
        // (gapGate, as search0 asks it: BuildState's `!cleaning`, no side effects)
        boolean gapNowQ = gapOn && (gapGate == null || gapGate.getAsBoolean());
        DryPocket p = dryLookup(sx, sy, sz, gx, gy, gz, gapNowQ);
        if (p != null) {
            dryHits++;
            if (DRY_CHECK) {
                dryVerify = p; dryRec = true;
                boolean r;
                try { r = search1(sx, sy, sz, gx, gy, gz, maxExpand, null); } finally { dryRec = false; dryVerify = null; }
                if (r) throw new IllegalStateException("MCBX_PFDRY=check: a pocket said no way from " + sx + "," + sy + "," + sz + " to " + gx + "," + gy + "," + gz + ", the search found one (expanded " + expanded + ")");
                return false;
            }
            // what search0 sets for a question that is not a continued one (see the class comment for what differs)
            epoch++; heap.clear(); once = false; newExpanded = 0; length = 0; searches++; reached = -1;
            tx = gx; ty = gy; tz = gz;
            gapNow = gapNowQ;
            maxExpand = farther(Math.min(maxExpand, effort * (Tune.SB_BASE + Tune.SB_STEP * (Math.abs(gx - sx) + Math.abs(gz - sz) + Tune.SB_UP * Math.abs(gy - sy))) + extraEffort)); if (BUDGET_X > 1) maxExpand = (int) Math.min(Integer.MAX_VALUE / 4, (long) maxExpand * BUDGET_X);
            keptBudget = maxExpand; lastBudget = maxExpand;
            scaffoldMoves = 0; towerMoves = 0; gapMoves = 0; wentOnce = false;
            expanded = p.count; exhausted = true;
            return false;
        }
        // a real search, listed
        if (dryT == null) { int w = (2 * g.cur.length + 63) >>> 6; dryT = new long[w]; dryE = new long[w]; scafMark = new long[(g.cur.length + 63) >>> 6]; }
        dryN = 0; scafN = 0; dryFail = false; dryStartSpecial = false;
        g.recStart(); dryRec = true;
        boolean r;
        try {
            r = search1(sx, sy, sz, gx, gy, gz, maxExpand, null);
            if (!r && exhausted && !dryFail) dryStore(sx, sy, sz, gapNowQ);
        } finally {
            dryRec = false; dryProbe = false; g.recStop();
            for (int k = 0; k < dryN; k++) { int w = dryList[k] >>> 6; dryT[w] = 0; dryE[w] = 0; }
            for (int k = 0; k < scafN; k++) scafMark[scafList[k] >>> 6] = 0;
        }
        return r;
    }

    private DryPocket dryLookup(int sx, int sy, int sz, int gx, int gy, int gz, boolean gapNowQ) {
        int s = g.idx(sx, sy, sz), goal = g.idx(gx, gy, gz);
        // (review 12-09) the search answers "found" at once when the start itself is the goal or a stop cell; a pocket
        // of a "special" start (ladder, hanging, swimming, narrow-exposed) does not hold its start cell, so no pocket
        // may answer such a question
        if (s == goal || (stopAt != null && stopAt.contains(s))) return null;
        int h0 = -2;
        for (DryPocket p : pockets) {
            if (p == null || !p.live) continue;
            if (p.maxFall16 != maxFall16 || p.hangFloor != g.hangFloor || p.gapNow != gapNowQ || p.swimUp != swimUp) continue;
            if (h0 == -2) h0 = maxFall16 != NO_FALL_LIMIT && narrowExposed(sx, sy, sz) ? -1 : g.stand16(sx, sy, sz);
            boolean special = h0 < 0 && startH >= 0;
            if (special ? !(p.startSpecial && p.start == s && p.startH == startH) : !p.hasState(s << 1)) continue;
            if (p.hasCell(goal)) continue;
            if (stopAt != null) {
                boolean meet = false;
                if (stopAt.size() < p.cells.length) { for (it.unimi.dsi.fastutil.ints.IntIterator it = stopAt.iterator(); it.hasNext() && !meet; ) meet = p.hasCell(it.nextInt()); }
                else for (int c : p.cells) if (stopAt.contains(c)) { meet = true; break; }
                if (meet) continue;
            }
            char[] cur = g.cur;
            // (the cell that differed last time is looked at first: it mostly still does)
            if (p.lastBad >= 0 && cur[p.reads[p.lastBad]] != p.vals[p.lastBad]) { dryStale++; continue; }
            boolean same = true;
            for (int k = 0; k < p.reads.length && same; k++) if (cur[p.reads[k]] != p.vals[k]) { same = false; p.lastBad = k; }
            for (int k = 0; k < p.scaf.length && same; k++) same = scaffold.contains(p.scaf[k]) == p.scafIn[k];
            if (p.outKeys != null) for (int k = 0; k < p.outKeys.length && same; k++) same = g.outsideAt(p.outKeys[k]) == p.outVals[k];
            if (!same) { dryStale++; continue; }   // (kept: a cell changed in thought may be put back)
            p.used = ++dryClock;
            return p;
        }
        return null;
    }

    /** After a listed search that ran dry: close the set (probe mode) and keep it as a pocket. */
    private void dryStore(int sx, int sy, int sz, boolean gapNowQ) {
        int listed = dryN;
        heap.clear();
        int open = 0;
        for (int k = 0; k < listed; k++) {
            int key = dryList[k];
            if (marked(dryT, key) && !marked(dryE, key)) { heap.push((long) (key & 1) << 32 | ((key >>> 1) & 0xffffffffL)); open++; }
        }
        if (open > 0) {
            dryRoom = 64 + listed / 4;
            dryProbe = true;
            boolean vs = virtualStand;
            if ((++footEpoch & 0xFFFF) == 0) { java.util.Arrays.fill(foot, 0); if (oStamp != null) java.util.Arrays.fill(oStamp, 0); if (clMemo != null) java.util.Arrays.fill(clMemo, 0); footEpoch++; }
            footStamp = (footEpoch & 0xFFFF) << 16;
            footOn = !footMemoOff;
            if (SB) sbEnter();
            try {
                while (heap.size() > 0 && !dryFail) {
                    long t = heap.pop();
                    int i = (int) t, cls = (int) (t >>> 32);
                    how[i] = cls == 0 ? WALK : DIG;
                    dryProbes++;
                    expand(i, g.xOf(i), g.yOf(i), g.zOf(i), 0, -1, false, false, null);
                }
            } finally { footOn = false; dryProbe = false; virtualStand = vs; heap.clear(); if (SB) sbLeave(); }
        }
        if (dryFail || g.recN > (1 << 21)) { dryGivenUp++; return; }
        DryPocket p = new DryPocket();
        int[] keys = new int[dryN];
        int n = 0;
        for (int k = 0; k < dryN; k++) { int key = dryList[k]; keys[n++] = key; }
        java.util.Arrays.sort(keys, 0, n);
        int m = 0;
        for (int k = 0; k < n; k++) if (m == 0 || keys[k] != keys[m - 1]) keys[m++] = keys[k];
        p.keys = java.util.Arrays.copyOf(keys, m);
        int[] cells = new int[m];
        int nc = 0;
        for (int k = 0; k < m; k++) { int c = p.keys[k] >>> 1; if (nc == 0 || cells[nc - 1] != c) cells[nc++] = c; }
        p.cells = java.util.Arrays.copyOf(cells, nc);
        p.reads = java.util.Arrays.copyOf(g.recList, g.recN);
        p.vals = new char[g.recN];
        for (int k = 0; k < g.recN; k++) p.vals[k] = g.cur[p.reads[k]];
        p.scaf = java.util.Arrays.copyOf(scafList, scafN);
        p.scafIn = new boolean[scafN];
        for (int k = 0; k < scafN; k++) p.scafIn[k] = scaffold.contains(p.scaf[k]);
        if (g.outside != null) { p.outKeys = java.util.Arrays.copyOf(g.recOutKey, g.recOutN); p.outVals = java.util.Arrays.copyOf(g.recOutVal, g.recOutN); }
        p.maxFall16 = maxFall16; p.hangFloor = g.hangFloor; p.gapNow = gapNowQ; p.swimUp = swimUp;
        p.start = g.idx(sx, sy, sz); p.startSpecial = dryStartSpecial; p.startH = startH; p.count = expanded;
        p.live = true; p.used = ++dryClock;
        int slot = -1;
        for (int k = 0; k < pockets.length; k++) if (pockets[k] == null || !pockets[k].live) { slot = k; break; }
        if (slot < 0) { slot = 0; for (int k = 1; k < pockets.length; k++) if (pockets[k].used < pockets[slot].used) slot = k; }
        pockets[slot] = p;
        dryStores++;
    }

    // ------------------------------------------------------------------ MCBX_PFREPLAY
    /**
     * A search is a function of what it reads. A question that found nothing is kept with everything it read: its
     * parameters (start, goal, budget and what cuts it, startH, the cost and estimate settings, the switches it asks),
     * every grid cell read through Grid.get (inside and outside the grid) and every scaffold-set question, with the
     * answers; every answer of the scaffold rule and of the tower rule (both read only the bot's state, no side
     * effects; asked again at each use); the blocked edges as a whole; and what the gates said (gapGate, wingGate,
     * stiltGate, asked again as search0 asks them). The same question asked again while all of that still holds gets
     * what the search left: false, and the same expanded / exhausted / newExpanded / wentOnce / lastBudget / keptBudget /
     * totalExpanded step / virtualStand / gapNow. Only questions with no stop cells, no goalAny, no mine rule, not kept
     * (and not snowOn). For Moves.wayOut's second question (scaffold rule, out of budget: 43 % of the client env's
     * main thread). MCBX_PFREPLAY=check runs the real search beside every replay and compares all of it.
     */
    static final boolean RPL = PerfSw.PFREPLAY != PerfSw.OFF, RPL_CHECK = PerfSw.PFREPLAY == PerfSw.CHECK;
    /** MCBX_PFQ2MEMO (design /work/designs/planner4-drymemo.md): PFREPLAY's record / validate / replay, only for the
     *  searches of wayOut's second question (q2memo, set by Moves.wayOut) and only for DRY results (exhausted: never a
     *  found, out-of-budget, PFUNK- or PFFLOOD-cut search). A replay is used only while every cell, outside cell,
     *  scaffold-set question and rule / gate answer the search read is unchanged (re-read and compared). =check runs the
     *  real search on every hit and compares the result and every replayed field. */
    static final boolean QM = PerfSw.PFQ2MEMO != PerfSw.OFF, QM_CHECK = PerfSw.PFQ2MEMO == PerfSw.CHECK;
    /** Set by Moves.wayOut around its second question (MCBX_PFQ2MEMO). */
    public boolean q2memo;
    private boolean rplRec;
    private CellRule rplOrigScaf, rplOrigTower;
    private final it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap rplScafAns = new it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap(), rplTowerAns = new it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap();
    private final Replay[] replays = new Replay[16];
    private final int[] rplCand = new int[16];
    /** validations tried per question (the most recently used replays of the same question first) */
    private static final int RPL_TRIES = 4;
    // rule answers listed per cell and recording (not through a hash map per call): bits as R_KS / R_FS / R_KT / R_FT
    private int[] rrMemo; private int rrEpoch, rrStamp; private int[] rrList = new int[0]; private int rrN;
    private long rplClock;
    static long rplAsks, rplHits, rplStores, rplStale;

    private static final class Replay {
        boolean live; long used;
        // the question
        int sx, sy, sz, gx, gy, gz, maxExpand, effort, extraEffort, far, onceAfter, startH, maxFall16, climbH, hUp, scaffoldPenalty, streamCost, towerPenalty, perchPenalty, keepOut;
        boolean hangFloor, gapOn, towersOn, freeStilts, scafRule, towerRuleSet, gapNow, wingOn, stiltOn, swimUp;
        long[] blocked;
        // what it read
        int[] reads; char[] vals; long[] outKeys; int[] outVals; int[] scaf; boolean[] scafIn;
        long[] scafQ; boolean[] scafQAns; long[] towerQ; boolean[] towerQAns;
        // what it left
        int expanded, newExpanded, lastBudget, keptBudget; long totalStep; boolean exhausted, wentOnce, virtualStand;
        int lastBad = -1;   // (the read that differed at the last failed validation: tried first next time)
    }

    private long[] blockedSorted() { long[] b = blockedEdges.toLongArray(); java.util.Arrays.sort(b); return b; }

    private boolean rplSame(Replay r, int sx, int sy, int sz, int gx, int gy, int gz, int maxExpand, CellRule scaffoldOk) {
        return r.sx == sx && r.sy == sy && r.sz == sz && r.gx == gx && r.gy == gy && r.gz == gz && r.maxExpand == maxExpand && r.effort == effort
            && r.extraEffort == extraEffort && r.far == far && r.onceAfter == onceAfter && r.startH == startH && r.maxFall16 == maxFall16 && r.climbH == climbH && r.hUp == hUp
            && r.scaffoldPenalty == scaffoldPenalty && r.streamCost == streamCost && r.towerPenalty == towerPenalty && r.perchPenalty == perchPenalty && r.keepOut == keepOutN() && r.hangFloor == g.hangFloor
            && r.gapOn == gapOn && r.towersOn == towersOn && r.freeStilts == freeStilts && r.scafRule == (scaffoldOk != null) && r.towerRuleSet == (towerRule != null)
            && r.swimUp == swimUp;
    }

    private static int kx(long k) { return (int) (k >> 38); }
    private static int kz(long k) { return (int) (k << 26 >> 38); }
    private static int ky(long k) { return (int) (k << 52 >> 52); }

    /** Does replay r still hold (everything it read reads the same)? Asks the gates and rules as the search would. */
    private boolean rplValid(Replay r, CellRule scaffoldOk) {
        boolean gn = gapOn && (gapGate == null || gapGate.getAsBoolean());
        if (gn != r.gapNow) return false;
        boolean wo = scaffoldOk != null && wingGate != null && wingGate.getAsBoolean();
        if (wo != r.wingOn) return false;
        boolean so = wo && stiltGate != null && stiltGate.getAsBoolean();
        if (so != r.stiltOn) return false;
        if (!java.util.Arrays.equals(r.blocked, blockedEdges.isEmpty() ? EMPTY_L : blockedSorted())) return false;
        char[] cur = g.cur;
        if (r.lastBad >= 0 && cur[r.reads[r.lastBad]] != r.vals[r.lastBad]) return false;
        for (int k = 0; k < r.reads.length; k++) if (cur[r.reads[k]] != r.vals[k]) { r.lastBad = k; return false; }
        for (int k = 0; k < r.scaf.length; k++) if (scaffold.contains(r.scaf[k]) != r.scafIn[k]) return false;
        if (r.outKeys != null) for (int k = 0; k < r.outKeys.length; k++) if (g.outsideAt(r.outKeys[k]) != r.outVals[k]) return false;
        for (int k = 0; k < r.scafQ.length; k++) { long q = r.scafQ[k]; if (scaffoldOk.ok(kx(q), ky(q), kz(q)) != r.scafQAns[k]) return false; }
        for (int k = 0; k < r.towerQ.length; k++) { long q = r.towerQ[k]; if (towerRule.ok(kx(q), ky(q), kz(q)) != r.towerQAns[k]) return false; }
        return true;
    }
    private static final long[] EMPTY_L = new long[0];

    /** A rule answer while a replay is recorded: cells of the grid listed once per recording in rrMemo (the rule is
     *  asked once per cell: it reads only state that does not change during a search, see PFRULE), other cells in the
     *  hash maps as before. */
    private boolean rplRule(CellRule rule, int known, int yes, int x, int y, int z) {
        int dx = x - gx0, dy = y - gy0, dz = z - gz0;
        if ((dx | dy | dz) < 0 || dx >= gnx || dy >= gny || dz >= gnz) {
            boolean a = rule.ok(x, y, z);
            (known == R_KS ? rplScafAns : rplTowerAns).put(Grid.outKey(x, y, z), a);
            return a;
        }
        int i = (dy * gnz + dz) * gnx + dx;
        int v = rrMemo[i];
        if ((v & 0xFFFF0000) != rrStamp) {
            v = rrStamp;
            if (rrN == rrList.length) rrList = java.util.Arrays.copyOf(rrList, Math.max(1024, rrN * 2));
            rrList[rrN++] = i;
        }
        if ((v & known) == 0) { v |= known | (rule.ok(x, y, z) ? yes : 0); rrMemo[i] = v; }
        return (v & yes) != 0;
    }

    private boolean rplSearch(int sx, int sy, int sz, int gx, int gy, int gz, int maxExpand, CellRule scaffoldOk) {
        rplAsks++;
        // (candidates with the same question, most recently used first; at most RPL_TRIES validated per question)
        int nc = 0;
        for (int k = 0; k < replays.length; k++) {
            Replay c = replays[k];
            if (c == null || !c.live || !rplSame(c, sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk)) continue;
            int j = nc++;
            while (j > 0 && replays[rplCand[j - 1]].used < c.used) { rplCand[j] = rplCand[j - 1]; j--; }
            rplCand[j] = k;
        }
        for (int ci = 0; ci < Math.min(nc, RPL_TRIES); ci++) {
            Replay r = replays[rplCand[ci]];
            if (!rplValid(r, scaffoldOk)) { rplStale++; continue; }
            rplHits++;
            r.used = ++rplClock;
            if (NavDiag.ON) NavDiag.rplHit(r.expanded, r.exhausted, NavDiag.watch != null);
            if (RPL_CHECK || QM_CHECK) {
                long t0 = totalExpanded;
                boolean res = search1(sx, sy, sz, gx, gy, gz, maxExpand, scaffoldOk);
                if (res || expanded != r.expanded || exhausted != r.exhausted || newExpanded != r.newExpanded || wentOnce != r.wentOnce || lastBudget != r.lastBudget
                    || keptBudget != r.keptBudget || totalExpanded - t0 != r.totalStep || virtualStand != r.virtualStand || gapNow != r.gapNow || length != 0 || reached != -1)
                    throw new IllegalStateException("MCBX_PFREPLAY=check: replay of " + sx + "," + sy + "," + sz + " -> " + gx + "," + gy + "," + gz + " differs: found " + res + " expanded " + expanded + "/" + r.expanded + " exhausted " + exhausted + "/" + r.exhausted + " wentOnce " + wentOnce + "/" + r.wentOnce);
                return false;
            }
            // what search0 leaves after such a question (not continued, not found)
            epoch++; heap.clear(); once = false; length = 0; searches++; reached = -1;
            tx = gx; ty = gy; tz = gz; gapNow = r.gapNow;
            scaffoldMoves = 0; towerMoves = 0; gapMoves = 0;
            expanded = r.expanded; newExpanded = r.newExpanded; exhausted = r.exhausted; wentOnce = r.wentOnce; lastBudget = r.lastBudget; keptBudget = r.keptBudget;
            totalExpanded += r.totalStep; virtualStand = r.virtualStand;
            return false;
        }
        // a real search, listed
        if (scafMark == null) scafMark = new long[(g.cur.length + 63) >>> 6];
        scafN = 0; rplScafAns.clear(); rplTowerAns.clear();
        rplOrigScaf = scaffoldOk; rplOrigTower = towerRule;
        if (rrMemo == null) rrMemo = new int[g.cur.length];
        if ((++rrEpoch & 0xFFFF) == 0) { java.util.Arrays.fill(rrMemo, 0); rrEpoch++; }
        rrStamp = (rrEpoch & 0xFFFF) << 16; rrN = 0;
        CellRule rs = scaffoldOk == null ? null : (x, y, z) -> rplRule(rplOrigScaf, R_KS, R_FS, x, y, z);
        if (towerRule != null) towerRule = (x, y, z) -> rplRule(rplOrigTower, R_KT, R_FT, x, y, z);
        long t0 = totalExpanded;
        boolean blockedWas = !blockedEdges.isEmpty();
        long[] blocked = blockedWas ? blockedSorted() : EMPTY_L;
        rplWing = false; rplStilt = false;
        g.recStart(); rplRec = true;
        boolean res;
        try { res = search1(sx, sy, sz, gx, gy, gz, maxExpand, rs); }
        finally {
            rplRec = false; g.recStop(); towerRule = rplOrigTower; rplOrigScaf = null; rplOrigTower = null;
            for (int k = 0; k < scafN; k++) scafMark[scafList[k] >>> 6] = 0;
        }
        if (res || g.recN + g.recOutN > (1 << 21)) return res;
        if (!RPL && !exhausted) return res;   // (MCBX_PFQ2MEMO: dry answers only - never an out-of-budget or cut search)
        Replay r = new Replay();
        r.sx = sx; r.sy = sy; r.sz = sz; r.gx = gx; r.gy = gy; r.gz = gz; r.maxExpand = maxExpand; r.effort = effort; r.extraEffort = extraEffort; r.far = far; r.onceAfter = onceAfter;
        r.startH = startH; r.maxFall16 = maxFall16; r.climbH = climbH; r.hUp = hUp; r.scaffoldPenalty = scaffoldPenalty; r.streamCost = streamCost; r.towerPenalty = towerPenalty; r.perchPenalty = perchPenalty; r.keepOut = keepOutN();
        r.hangFloor = g.hangFloor; r.gapOn = gapOn; r.towersOn = towersOn; r.freeStilts = freeStilts; r.scafRule = scaffoldOk != null; r.towerRuleSet = towerRule != null;
        r.gapNow = gapNow; r.wingOn = rplWing; r.stiltOn = rplStilt; r.swimUp = swimUp;
        r.blocked = blocked;
        r.reads = java.util.Arrays.copyOf(g.recList, g.recN); r.vals = new char[g.recN];
        for (int k = 0; k < g.recN; k++) r.vals[k] = g.cur[r.reads[k]];
        if (g.outside != null) { r.outKeys = java.util.Arrays.copyOf(g.recOutKey, g.recOutN); r.outVals = java.util.Arrays.copyOf(g.recOutVal, g.recOutN); }
        r.scaf = java.util.Arrays.copyOf(scafList, scafN); r.scafIn = new boolean[scafN];
        for (int k = 0; k < scafN; k++) r.scafIn[k] = scaffold.contains(r.scaf[k]);
        for (int k = 0; k < rrN; k++) {   // (the rule answers listed per cell, into the same maps)
            int i = rrList[k], v = rrMemo[i];
            long key = Grid.outKey(g.xOf(i), g.yOf(i), g.zOf(i));
            if ((v & R_KS) != 0) rplScafAns.put(key, (v & R_FS) != 0);
            if ((v & R_KT) != 0) rplTowerAns.put(key, (v & R_FT) != 0);
        }
        r.scafQ = rplScafAns.keySet().toLongArray(); r.scafQAns = new boolean[r.scafQ.length];
        for (int k = 0; k < r.scafQ.length; k++) r.scafQAns[k] = rplScafAns.get(r.scafQ[k]);
        r.towerQ = rplTowerAns.keySet().toLongArray(); r.towerQAns = new boolean[r.towerQ.length];
        for (int k = 0; k < r.towerQ.length; k++) r.towerQAns[k] = rplTowerAns.get(r.towerQ[k]);
        r.expanded = expanded; r.newExpanded = newExpanded; r.exhausted = exhausted; r.wentOnce = wentOnce; r.lastBudget = lastBudget; r.keptBudget = keptBudget;
        r.totalStep = totalExpanded - t0; r.virtualStand = virtualStand;
        r.live = true; r.used = ++rplClock;
        int slot = -1;
        for (int k = 0; k < replays.length; k++) if (replays[k] == null || !replays[k].live) { slot = k; break; }
        if (slot < 0) { slot = 0; for (int k = 1; k < replays.length; k++) if (replays[k].used < replays[slot].used) slot = k; }
        replays[slot] = r;
        rplStores++;
        return false;
    }
    /** (PFREPLAY) what search0 asked the wing and stilt gates in the listed search */
    private boolean rplWing, rplStilt;

    // ------------------------------------------------------------------ footing, remembered for one search
    /** The route search asks the same cells' footing (Grid.stand16, Grid.hang) many times over: from every neighbour
     *  and in every drop scan. Within one search the grid stands still, so each answer is worked out once per cell of
     *  the grid and search. MCB_FOOTMEMO_CHECK compares every remembered answer. */
    static final boolean FOOT_CHECK = System.getenv("MCB_FOOTMEMO_CHECK") != null;
    /** (tests) this Nav without the footing memo */
    boolean footMemoOff;
    private boolean footOn;
    private int footEpoch, footStamp;
    /** Per cell, valid while its top 16 bits are this search's stamp (footStamp): what is known (K_*) and the answers
     *  (bits 1-5: stand16 + 1; F_HANG; F_SCAF; F_DOOR), the landing level of the column (landVal) and the mining time
     *  (mineVal). */
    private final int[] foot;
    private int[] landVal, mineVal;
    private static final int K_S16 = 1, K_HANG = 1 << 6, F_HANG = 1 << 7, K_SCAF = 1 << 8, F_SCAF = 1 << 9, K_LAND = 1 << 10, K_MINE = 1 << 11,
        K_DOOR = 1 << 12, F_DOOR = 1 << 13;

    /** The memo cell of (x,y,z) for this search, or -1 (not remembered) outside the grid. Answers for cells at the
     *  grid's edges also read what lies outside it (Grid.outside: the client's real world): the planner and the game
     *  take turns (the client mod's Job, the headless runs), so that does not change during a search either. */
    // (javaspeed) memoCell and relax run per cell: kept under C2's 325-byte limit for inlining hot calls (see Grid.get)
    private int memoCell(int x, int y, int z) {
        if (!PF) return memoCellOld(x, y, z);
        int dx = x - gx0, dy = y - gy0, dz = z - gz0;
        int i = !footOn || (dx | dy | dz) < 0 || dx >= gnx || dy >= gny || dz >= gnz ? -1 : (dy * gnz + dz) * gnx + dx;
        if (PF_CHECK) memoCellCheck(x, y, z, i);
        if (i >= 0 && (foot[i] & 0xFFFF0000) != footStamp) foot[i] = footStamp;
        return i;
    }
    private int memoCellOld(int x, int y, int z) {
        if (!footOn || y < g.y0 || y >= g.y0 + g.ny || x < g.x0 || x >= g.x0 + g.nx || z < g.z0 || z >= g.z0 + g.nz) return -1;
        int i = g.idx(x, y, z);
        if ((foot[i] & 0xFFFF0000) != footStamp) foot[i] = footStamp;
        return i;
    }
    private void memoCellCheck(int x, int y, int z, int i) {
        int o = !footOn || y < g.y0 || y >= g.y0 + g.ny || x < g.x0 || x >= g.x0 + g.nx || z < g.z0 || z >= g.z0 + g.nz ? -1 : g.idx(x, y, z);
        if (o != i) throw pfDiff("memo cell " + i + ", old " + o + " for " + x + "," + y + "," + z);
    }

    /**
     * NARROWGUARD (deaths experiment; only with capped drops, i.e. where falls hurt): no stand on a
     * narrow top (an end rod, chain, lightning rod, fence or pane top: the block's outline is under half a block wide
     * one way) when a side of it drops deeper than a capped drop. The player arrives with momentum, overshoots the
     * post and falls (933080a4: a jump onto an end rod 26 above the ground).
     */
    public static long narrowRefused;
    private static boolean[] NARROW;
    static boolean narrowTop(int s) {
        if (NARROW == null) {
            boolean[] n = new boolean[StateInfo.outline.length];
            for (int k = 0; k < n.length; k++) {
                float[] b = StateInfo.outline[k];
                if (b == null || b.length < 6 || StateInfo.walkThrough[k]) continue;
                float x0 = 1, x1 = 0, z0 = 1, z1 = 0;
                for (int j = 0; j + 5 < b.length; j += 6) { x0 = Math.min(x0, b[j]); z0 = Math.min(z0, b[j + 2]); x1 = Math.max(x1, b[j + 3]); z1 = Math.max(z1, b[j + 5]); }
                n[k] = x1 - x0 < 0.5f || z1 - z0 < 0.5f;
            }
            NARROW = n;
        }
        return s >= 0 && s < NARROW.length && NARROW[s];
    }
    /** MCB_THINWALK=2 ({@link Body#THIN_WALK}): no stand on a thin top beside a drop that hurts, as on a post; and a jump that ends with the head in a cobweb, which leaves the body hanging there
     *  over whatever is beside the step, only where there is hardly another way. */
    static final boolean THIN_GUARD = "2".equals(Sw.env("MCB_THINWALK"));
    private static boolean[] THIN_FLOOR;
    /** (MCB_THINWALK) A floor that covers under seven tenths of its cell, seen from above: panes and bars (also a corner or a cross of them, whose outline is wide), fences, walls, posts. */
    static boolean thinFloor(int s) {
        if (THIN_FLOOR == null) {
            boolean[] t = new boolean[StateInfo.outline.length];
            for (int k = 0; k < t.length; k++) {
                float[] b = StateInfo.outline[k];
                if (b == null || b.length < 6 || StateInfo.walkThrough[k] || StateInfo.scaffolding[k]) continue;
                int n = 0;
                for (int i = 0; i < 256; i++) {
                    float x = i % 16 / 16f + 0.03125f, z = i / 16 / 16f + 0.03125f;
                    for (int j = 0; j + 5 < b.length; j += 6) if (b[j] < x && x < b[j + 3] && b[j + 2] < z && z < b[j + 5]) { n++; break; }
                }
                t[k] = n < 180;
            }
            THIN_FLOOR = t;
        }
        return s >= 0 && s < THIN_FLOOR.length && THIN_FLOOR[s];
    }
    private int webJump(int x, int y, int z, int nx, int nz) {
        return THIN_GUARD && maxFall16 != NO_FALL_LIMIT && (StateInfo.cobweb[g.get(x, y + 2, z)] || StateInfo.cobweb[g.get(nx, y + 1, nz)] || StateInfo.cobweb[g.get(nx, y + 2, nz)]
            // (onto a thin top under a low ceiling: the head meets the ceiling, the jump is two ticks shorter and ends beside the pane. fbaaa74e, 26 blocks)
            || thinFloor(g.get(nx, y, nz)) && (!g.passable(x, y + 3, z) || !g.passable(nx, y + 3, nz))) ? 100 : 0;
    }
    /** MCB_SHAFTSAFE: a free fall down a shaft onto the ladder at its bottom, from a height that would hurt without it, costs SHAFT_DEEP more: it came down on the edge of the ladder's plate now and
     *  then, and that is a fall of 30 blocks. And it aims away from the wall the ladder is on (Moves.ladder). */
    static final boolean SHAFT_SAFE = Sw.env("MCB_SHAFTSAFE") != null;
    private static final int SHAFT_DEEP = 400;

    /** (MCBX_PFCELL) narrowExposed of a cell inside the grid, by its index: the two cells that settle nearly every call
     *  by index, the rest as narrowExposed */
    private boolean narrowExposedAt(int i, int x, int y, int z) {
        int a = g.getAt(true, i, x, y, z, 0), b = g.getAt(true, i, x, y, z, -1);
        if (!StateInfo.walkThrough[a] || !(narrowTop(b) || THIN_GUARD && thinFloor(b))) return false;
        return narrowExposed(x, y, z);
    }
    private boolean narrowExposed(int x, int y, int z) {
        int a = g.get(x, y, z), b = g.get(x, y - 1, z);
        if (!StateInfo.walkThrough[a] || !(narrowTop(b) || THIN_GUARD && thinFloor(b))) return false;
        int maxDrop = maxFall16 / 16;
        for (int d = 0; d < 4; d++) {
            int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = z + (d == 2 ? 1 : d == 3 ? -1 : 0);
            if (!g.passable(nx, y, nz)) continue;   // (a wall that side)
            boolean foot = false;
            for (int yy = y; yy >= y - maxDrop - 1 && !foot; yy--) {
                if (StateInfo.lava[g.get(nx, yy, nz)]) return true;
                if (g.stand16(nx, yy, nz) >= 0) foot = true;   // (also on a slab or the like that covers the lava below it)
                else if (StateInfo.lava[g.get(nx, yy - 1, nz)]) return true;
                else if (!g.passable(nx, yy - 1, nz) && yy < y) foot = true;
            }
            if (!foot) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ MCBX_PFMEMO
    /** The footing memo read by index: in the expansion's walk to the four sides the memo cells of (nx,y,nz) and
     *  (nx,y+1,nz) are the expanded cell's index +-1 / +-nx (+ nx*nz), with the bounds tested once per side, not in
     *  memoCell at every question; and narrowExposed (fall-limited searches: client, capped) is remembered per cell and
     *  search like stand16 (it reads the grid and maxFall16 only, which do not change in a search; narrowRefused
     *  counts as before). MCBX_PFMEMO=check compares every index with memoCell and every remembered narrowExposed. */
    static final boolean PFM = PerfSw.PFMEMO != PerfSw.OFF, PFM_CHECK = PerfSw.PFMEMO == PerfSw.CHECK;
    private static final int K_NAR = 1 << 14, F_NAR = 1 << 15;
    private static final int[] DI = {1, -1, 0, 0};   // (index step per side: DX; DZ's steps are +-gnx)

    /** memoCell for a cell known to be inside the grid, by its index. */
    private int memoAt(int i) {
        if (!footOn) return -1;
        if ((foot[i] & 0xFFFF0000) != footStamp) foot[i] = footStamp;
        return i;
    }

    /** (MCBX_PFCELL) Grid.get(x, y + dy, z) of a column inside the grid (colIn) by its index idx at level y */
    private int gAt(boolean colIn, int idx, int x, int y, int z, int dy) { return Grid.PFC ? g.getAt(colIn, idx, x, y, z, dy) : g.get(x, y + dy, z); }

    private int s16m(int i, int x, int y, int z) {
        if (OUTM && i < 0 && footOn) return s16Out(x, y, z);
        if (maxFall16 != NO_FALL_LIMIT) {
            boolean nar;
            if (i >= 0) {
                int v = foot[i];
                if ((v & K_NAR) == 0) v = narMiss(i, x, y, z, v);
                nar = (v & F_NAR) != 0;
                if (PFM_CHECK) pfmCheckNar(nar, x, y, z);
            } else nar = narrowExposed(x, y, z);
            if (nar) { narrowRefused++; return -1; }
        }
        if (i < 0) return g.stand16(x, y, z);
        int v = foot[i];
        if ((v & K_S16) == 0) v = s16Miss(i, x, y, z, v);
        int h = ((v >> 1) & 31) - 1;
        if (FOOT_CHECK) footCheckS16(h, x, y, z);
        return h;
    }
    // ------------------------------------------------------------------ MCBX_PFOUTMEMO
    /** MCBX_PFOUTMEMO (design /work/designs/planner4-outmemo.md): the footing memo for cells outside the grid -
     *  narrowExposed and stand16 answered once per cell and search from a direct-mapped table keyed by the cell and
     *  stamped with the search's footStamp (as the in-grid words of foot[]). =check computes both afresh at every hit. */
    static final boolean OUTM = PerfSw.PFOUTMEMO != PerfSw.OFF, OUTM_CHECK = PerfSw.PFOUTMEMO == PerfSw.CHECK;
    private long[] oKey; private int[] oStamp, oVal;
    private int s16Out(int x, int y, int z) {
        if (oKey == null) { oKey = new long[1 << 16]; oStamp = new int[1 << 16]; oVal = new int[1 << 16]; }
        long k = Grid.outKey(x, y, z);
        int s = ((int) (k ^ (k >>> 29) ^ (k >>> 47)) * 0x9E3779B1) >>> 16;
        int v;
        if (oStamp[s] == footStamp && oKey[s] == k) v = oVal[s];
        else { v = 0; oStamp[s] = footStamp; oKey[s] = k; oVal[s] = 0; }
        if (maxFall16 != NO_FALL_LIMIT) {
            if ((v & K_NAR) == 0) { v |= K_NAR | (narrowExposed(x, y, z) ? F_NAR : 0); oVal[s] = v; }
            boolean nar = (v & F_NAR) != 0;
            if (OUTM_CHECK && nar != narrowExposed(x, y, z)) throw new IllegalStateException("MCBX_PFOUTMEMO=check: narrowExposed " + x + "," + y + "," + z);
            if (nar) { narrowRefused++; return -1; }
        }
        if ((v & K_S16) == 0) { v |= K_S16 | (g.stand16(x, y, z) + 1) << 1; oVal[s] = v; }
        int h = ((v >> 1) & 31) - 1;
        if (OUTM_CHECK && h != g.stand16(x, y, z)) throw new IllegalStateException("MCBX_PFOUTMEMO=check: stand16 " + x + "," + y + "," + z);
        return h;
    }

    // (javaspeed) s16m's memo misses (once per cell and search) in their own methods: inlined, they made s16m's machine
    // code "big" (> InlineSmallCode), and C2 then inlined s16m nowhere. At their call sites (a minority of s16m's
    // calls) C2 does not inline them (cold, > MaxInlineSize), so s16m stays small. Same writes in the same order.
    private int narMiss(int i, int x, int y, int z, int v) {
        v |= K_NAR | ((Grid.PFC ? narrowExposedAt(i, x, y, z) : narrowExposed(x, y, z)) ? F_NAR : 0); foot[i] = v;
        return v;
    }
    private int s16Miss(int i, int x, int y, int z, int v) {
        v |= K_S16 | ((Grid.PFC ? g.stand16At(true, i, x, y, z) : g.stand16(x, y, z)) + 1) << 1; foot[i] = v;
        return v;
    }

    /** (check) s16 worked out afresh, without the memo */
    private int pfmFresh(int x, int y, int z) { return maxFall16 != NO_FALL_LIMIT && narrowExposed(x, y, z) ? -1 : g.stand16(x, y, z); }

    private boolean hangsM(int i, int x, int y, int z) {
        if (i < 0) return g.hang(x, y, z);
        int v = foot[i];
        if ((v & K_HANG) == 0) { v |= K_HANG | ((Grid.PFC ? g.hangAt(true, i, x, y, z) : g.hang(x, y, z)) ? F_HANG : 0); foot[i] = v; }
        return (v & F_HANG) != 0;
    }

    private boolean doorFreeM(int i, int x, int y, int z) {
        if (i < 0) return doorFree0(x, y, z);
        int v = foot[i];
        if ((v & K_DOOR) == 0) { v |= K_DOOR | ((Grid.PFC ? doorFree0At(i, x, y, z) : doorFree0(x, y, z)) ? 0 : F_DOOR); foot[i] = v; }
        return (v & F_DOOR) == 0;
    }
    private boolean doorFree0At(int i, int x, int y, int z) {
        int a = g.getAt(true, i, x, y, z, 0), b = g.getAt(true, i, x, y, z, 1);
        return StateInfo.doorEdges[a] == 0 && StateInfo.doorEdges[b] == 0 && !StateInfo.closedGate[a] && !StateInfo.closedGate[b];
    }

    /** doorway with the memo cells of the expanded cell (mOwn) and of the cell beside it (mN) given */
    private int doorwayM(int x, int y, int z, int d, int nx, int nz, int mOwn, int mN) {
        if (footOn && doorFreeM(mOwn, x, y, z) && doorFreeM(mN, nx, y, nz)) return 0;
        return doorway0(x, y, z, d, nx, nz);
    }

    // (javaspeed) s16 and s16m run per cell: the path without MCBX_PFMEMO and the check modes are kept out of them (C2 inlines
    // by bytecode size, counted before the static-final switches are folded)
    private int s16(int x, int y, int z) {
        if (PFM) return s16m(memoCell(x, y, z), x, y, z);
        return s16Old(x, y, z);
    }
    private int s16Old(int x, int y, int z) {
        if (maxFall16 != NO_FALL_LIMIT && narrowExposed(x, y, z)) { narrowRefused++; return -1; }
        int i = memoCell(x, y, z);
        if (i < 0) return g.stand16(x, y, z);
        int v = foot[i];
        if ((v & K_S16) == 0) { v |= K_S16 | (g.stand16(x, y, z) + 1) << 1; foot[i] = v; }
        int h = ((v >> 1) & 31) - 1;
        if (FOOT_CHECK) footCheckS16(h, x, y, z);
        return h;
    }

    private boolean hangs(int x, int y, int z) {
        int i = memoCell(x, y, z);
        if (i < 0) return g.hang(x, y, z);
        int v = foot[i];
        if ((v & K_HANG) == 0) { v |= K_HANG | (g.hang(x, y, z) ? F_HANG : 0); foot[i] = v; }
        boolean r = (v & F_HANG) != 0;
        if (FOOT_CHECK && r != g.hang(x, y, z)) throw footDiff("hang ", x, y, z);
        return r;
    }

    /** One of the bot's own temporary blocks (not a scaffolding column) stands in (x,y,z). */
    private boolean isScaffold(int x, int y, int z) {
        int i = memoCell(x, y, z);
        if (i < 0) return isScaffold0(x, y, z);
        int v = foot[i];
        if ((v & K_SCAF) == 0) { v |= K_SCAF | (isScaffold0(x, y, z) ? F_SCAF : 0); foot[i] = v; }
        boolean r = (v & F_SCAF) != 0;
        if (FOOT_CHECK && r != isScaffold0(x, y, z)) throw footDiff("scaffold ", x, y, z);
        return r;
    }
    private boolean isScaffold0(int x, int y, int z) { return g.in(x, y, z) && scafHas(g.idx(x, y, z)) && !g.isTower(x, y, z); }

    /** Nothing at feet or head height of column (x,z) from level y (cells y, y+1) that doorway() would look at: no
     *  door edges, no closed gate. */
    private boolean doorFree(int x, int y, int z) {
        int i = memoCell(x, y, z);
        if (i < 0) return doorFree0(x, y, z);
        int v = foot[i];
        if ((v & K_DOOR) == 0) { v |= K_DOOR | (doorFree0(x, y, z) ? 0 : F_DOOR); foot[i] = v; }
        return (v & F_DOOR) == 0;
    }
    private boolean doorFree0(int x, int y, int z) {
        int a = g.get(x, y, z), b = g.get(x, y + 1, z);
        return StateInfo.doorEdges[a] == 0 && StateInfo.doorEdges[b] == 0 && !StateInfo.closedGate[a] && !StateInfo.closedGate[b];
    }

    /** The mine rule's time for (x,y,z): the rule is asked once per cell and search (it may not change in a search). */
    private int mineAt(int x, int y, int z) {
        int i = memoCell(x, y, z);
        if (i < 0) return mine.ticks(x, y, z);
        int v = foot[i];
        if ((v & K_MINE) == 0) { mineVal[i] = mine.ticks(x, y, z); foot[i] = v | K_MINE; }
        int t = mineVal[i];
        if (FOOT_CHECK && t != mine.ticks(x, y, z)) throw footDiff("mine ", x, y, z);
        return t;
    }

    /** What the column (x, z) holds from level ty down: (level << 2) | kind, the first level with a floor to stand
     *  on (L_STAND), else a ladder to hang on (L_HANG), else something solid (L_SOLID); L_NONE (level y0 - 1) if
     *  none down to the bottom of the grid. Tested in that order at each level, as the scans in the search do. All
     *  levels above the one found have the same answer: remembered for the search. */
    static final int L_NONE = 0, L_STAND = 1, L_HANG = 2, L_SOLID = 3;

    private int landing(int x, int ty, int z) {
        if (PFL && PFM && footOn) return landingPfl(x, ty, z);
        return landingOld(x, ty, z);
    }

    // ------------------------------------------------------------------ (MCBX_STAT diagnostics) open-air flood
    private long[] dfMark; private int[] dfQ;
    /** At the switch to "every place once": from the open entries that are open-air cells (air, air below, neither the
     *  cell nor the one above in the scaffold set), the closure over PILLAR (always) and BRIDGE (only when no tower
     *  move can exist) with the conditions under which expand surely makes those moves; its size is a lower bound on
     *  the cells the search will expand before it could run dry (design: /work/designs/planner3-budget.md). Counted only. */
    private void diagFlood(CellRule scaffoldOk, int maxExpand, int start) {
        if (scaffoldOk == null || snowOn || mine != null || !blockedEdges.isEmpty()) { NavDiag.floodSkip++; return; }
        boolean towers = NavDiag.towersPossible;   // (BuildState.towerOk is false everywhere unless haveTower && !towersOff && !noScaffoldNav)
        int n = g.cur.length;
        if (dfMark == null || dfMark.length < (n + 63) >>> 6) { dfMark = new long[(n + 63) >>> 6]; dfQ = new int[1024]; }
        java.util.Arrays.fill(dfMark, 0);
        int qh = 0, qt = 0, visits = 0;
        int open = heap.size();
        for (int k = 0; k < open; k++) {
            int c = (int) heap.peekAt(k);
            if (c != start && openAir(c)) { if (qt == dfQ.length) dfQ = java.util.Arrays.copyOf(dfQ, qt * 2); if (dfMarkSet(c)) dfQ[qt++] = c; }
        }
        int seeds = qt;
        long t0 = System.nanoTime();
        char[] cur = g.cur;
        while (qh < qt && qt <= maxExpand + 1) {
            int u = dfQ[qh++]; visits++;
            if (!openAir(u)) continue;
            int ry = u / gnxz, r = u - ry * gnxz, rz = r / gnx, x = gx0 + (r - rz * gnx), y = gy0 + ry, z = gz0 + rz;
            // PILLAR up: own cell air (open-air), the cell above walk-through, head room two up, rule at the own cell
            if (ry + 1 < gny && StateInfo.walkThrough[cur[u + gnxz]] && StateInfo.walkThrough[g.get(x, y + 2, z)] && scaffoldOk.ok(x, y, z)) {
                int v = u + gnxz; if (dfMarkSet(v)) { if (qt == dfQ.length) dfQ = java.util.Arrays.copyOf(dfQ, qt * 2); dfQ[qt++] = v; }
            }
            if (towers) continue;
            if (ry + 1 >= gny || cur[u + gnxz] != 0) continue;   // (doorway reads the own head cell)
            for (int d = 0; d < 4; d++) {
                int nx = x + DX[d], nz = z + DZ[d];
                if (nx < gx0 || nx >= gx0 + gnx || nz < gz0 || nz >= gz0 + gnz || ry < 2) continue;
                int v = u + DI[d] + DZ[d] * gnx;
                if (cur[v] != 0 || cur[v + gnxz] != 0 || cur[v - gnxz] != 0 || cur[v - 2 * gnxz] != 0) continue;
                if (scaffold.contains(v) || scaffold.contains(v + gnxz)) continue;
                if (!scaffoldOk.ok(nx, y - 1, nz)) continue;
                if (dfMarkSet(v)) { if (qt == dfQ.length) dfQ = java.util.Arrays.copyOf(dfQ, qt * 2); dfQ[qt++] = v; }
            }
        }
        NavDiag.flood(seeds, qt, visits, maxExpand, towers, System.nanoTime() - t0);
    }
    private boolean dfMarkSet(int c) { long b = 1L << c; int w = c >>> 6; if ((dfMark[w] & b) != 0) return false; dfMark[w] |= b; return true; }
    /** air, air below (inside the grid), neither it nor the cell above in the scaffold set: entered only by PILLAR,
     *  BRIDGE, TOWER, WING or STILT (every other move needs a floor, a ladder, water or a block to take down) */
    private boolean openAir(int c) {
        if (c < gnxz || g.cur[c] != 0 || g.cur[c - gnxz] != 0) return false;
        return !scafIn(c) && !(c + gnxz < g.cur.length && scafIn(c + gnxz));
    }

    // ------------------------------------------------------------------ MCBX_PFFLOOD
    /** MCBX_PFFLOOD (design and proof: /work/designs/planner3-budget.md): a question with unknownOk, at its switch to
     *  "every place once", floods the open-air cells it must reach (PILLAR always, BRIDGE when no tower move can exist);
     *  if the expansions so far + the open entries + the flooded cells not yet stamped exceed the budget, the search
     *  cannot run dry: it stops as out of budget. MCBX_PFFLOOD=check never stops: it throws if the search then runs dry. */
    static final boolean FLD = PerfSw.PFFLOOD != PerfSw.OFF, FLD_CHECK = PerfSw.PFFLOOD == PerfSw.CHECK;
    /** Set by the caller with unknownOk: BuildState.towerOk is false everywhere in this question (!haveTower ||
     *  towersOff || noScaffoldNav), so no cell is entered by TOWER, WING or STILT. */
    public boolean towersImpossible;
    private boolean fldCut, fldSaid;
    static long fldFloods, fldCuts, fldVisits;
    private long[] fMark; private int[] fQ = new int[0];

    private static boolean fldTopsChecked;
    private boolean floodCut(CellRule scaffoldOk, int maxExpand, int start) {
        if (!fldTopsChecked) fldTopsCheck();
        if (scaffoldOk == null || mine != null || snowOn || !blockedEdges.isEmpty()) return false;
        fldFloods++;
        int need = maxExpand - expanded - heap.size();   // (more new cells than this: the budget runs out first)
        if (need < 0) need = 0;
        boolean r = floodMore(scaffoldOk, need, start);
        if (r) fldCuts++;
        if (FLD_CHECK) { fldSaid = r; return false; }
        return r;
    }

    /** The flood (see FLD): true when more than `need` cells not stamped by this search are reached. Allocation-free
     *  after the first use; the marks are cleared again from the queue. */
    private boolean floodMore(CellRule scaffoldOk, int need, int start) {
        int n = g.cur.length;
        if (fMark == null) fMark = new long[(n + 63) >>> 6];
        if (SB) { if (frMemo == null) frMemo = new int[n]; if ((++frEpoch & 0xFFFF) == 0) { java.util.Arrays.fill(frMemo, 0); frEpoch++; } frStamp = (frEpoch & 0xFFFF) << 16; }
        if (fQ.length < 4096) fQ = new int[4096];
        final char[] cur = g.cur;
        int qt = 0, fresh = 0;
        int open = heap.size();
        for (int k = 0; k < open; k++) {
            int c = (int) heap.peekAt(k);
            if (c != start && openAir(c) && fMarkSet(c)) { if (qt == fQ.length) fQ = java.util.Arrays.copyOf(fQ, qt * 2); fQ[qt++] = c; }
        }
        int qh = 0;
        boolean more = false;
        try {
            while (qh < qt) {
                int u = fQ[qh++];
                fldVisits++;
                if (u == start || !openAir(u)) continue;   // (the start is entered as standing, not virtualStand: no PILLAR / BRIDGE from it is sure)
                int ry = u / gnxz, r = u - ry * gnxz, rz = r / gnx, rx = r - rz * gnx;
                int x = gx0 + rx, y = gy0 + ry, z = gz0 + rz;
                // PILLAR up (upMoves): the cell above walk-through, head room two up (inside the grid), the rule at u
                if (ry + 2 < gny && StateInfo.walkThrough[cur[u + gnxz]] && StateInfo.walkThrough[cur[u + 2 * gnxz]] && floodRule(scaffoldOk, u, x, y, z)) {
                    int v = u + gnxz;
                    if (fMarkSet(v)) {
                        if (qt == fQ.length) fQ = java.util.Arrays.copyOf(fQ, qt * 2);
                        fQ[qt++] = v;
                        if (stamp[v] != epoch && ++fresh > need) { more = true; break; }
                    }
                }
                if (!towersImpossible || ry < 2 || ry + 1 >= gny || cur[u + gnxz] != 0) continue;
                // BRIDGE to the four sides (sideMoves -> edgeMoves), all of whose tests are settled by air cells
                for (int d = 0; d < 4; d++) {
                    int nx = rx + DX[d], nz = rz + DZ[d];
                    if (nx < 0 || nx >= gnx || nz < 0 || nz >= gnz) continue;
                    int v = u + DI[d] + DZ[d] * gnx;
                    if (cur[v] != 0 || cur[v + gnxz] != 0 || cur[v - gnxz] != 0 || cur[v - 2 * gnxz] != 0) continue;
                    if (scafIn(v) || scafIn(v + gnxz)) continue;
                    if (!floodRule(scaffoldOk, v - gnxz, gx0 + nx, y - 1, gz0 + nz)) continue;
                    if (fMarkSet(v)) {
                        if (qt == fQ.length) fQ = java.util.Arrays.copyOf(fQ, qt * 2);
                        fQ[qt++] = v;
                        if (stamp[v] != epoch && ++fresh > need) { more = true; break; }
                    }
                }
                if (more) break;
            }
        } finally {
            for (int k = 0; k < qt; k++) fMark[fQ[k] >>> 6] = 0;
        }
        return more;
    }
    /** The flood's BRIDGE step relies on any floor two levels down being a fall of more than 10/16: 32 - (colTopS - 16)
     *  > 10, i.e. colTopS <= 37 for every state (vanilla: at most 24). Asserted once. */
    private static void fldTopsCheck() {
        for (int s = 0; s < StateInfo.N; s++)
            if (Grid.colTopS(s) > 37) throw new IllegalStateException("MCBX_PFFLOOD: state " + s + " has a stand top of " + Grid.colTopS(s) + " > 37/16");
        fldTopsChecked = true;
    }
    private boolean fMarkSet(int c) { long b = 1L << c; int w = c >>> 6; if ((fMark[w] & b) != 0) return false; fMark[w] |= b; return true; }

    // (MCBX_PFLAVA) a fresh non-zero stamp per search for Grid's lava block bits
    private static int lavaClock;
    private static int lavaStampNext() { if (++lavaClock == 0) lavaClock = 1; return lavaClock; }

    // ------------------------------------------------------------------ MCBX_PFSCAFBITS
    /** MCBX_PFSCAFBITS (design /work/designs/planner4-scafbits.md): (1) while a search (or a dry-pocket probe) runs,
     *  the scaffold set is answered from a bitset over the grid filled from the set when the search starts and cleared
     *  when it ends (the set does not change during a search: it changes only by the bot's real placing / breaking
     *  between searches); (2) in floodMore, the scaffold rule's answer per cell remembered for the flood (the rule is
     *  pure during a search). =check compares every bitset answer with the set and every remembered rule answer with
     *  the rule. */
    static final boolean SB = PerfSw.PFSCAFBITS != PerfSw.OFF, SB_CHECK = PerfSw.PFSCAFBITS == PerfSw.CHECK;
    private long[] sbBits; private int[] sbList = new int[0]; private int sbN; private boolean sbOn;
    private int[] frMemo; private int frEpoch, frStamp;
    static long sbBuilds;
    private int sbDepth;
    private void sbEnter() {
        if (sbDepth++ > 0) return;   // (nested: a search inside a probe keeps the bitset of the same, unchanged set)
        if (sbBits == null) sbBits = new long[(g.cur.length + 63) >>> 6];
        int n = scaffold.size();
        if (sbList.length < n) sbList = new int[Math.max(256, n * 2)];
        sbN = 0;
        it.unimi.dsi.fastutil.ints.IntIterator it = scaffold.iterator();
        while (it.hasNext()) {
            int i = it.nextInt();
            if (i < 0 || i >= g.cur.length) { java.util.Arrays.fill(sbBits, 0); sbN = 0; return; }   // (not a grid index: answer from the set)
            sbBits[i >>> 6] |= 1L << i; sbList[sbN++] = i;
        }
        sbOn = true; sbBuilds++;
    }
    private void sbLeave() {
        if (--sbDepth > 0) return;
        if (!sbOn) return;
        for (int k = 0; k < sbN; k++) sbBits[sbList[k] >>> 6] = 0;
        sbN = 0; sbOn = false;
    }
    /** scaffold.contains(i), from the bitset while a search runs */
    private boolean scafIn(int i) {
        if (!SB || !sbOn) return scaffold.contains(i);
        boolean r = (sbBits[i >>> 6] & (1L << i)) != 0;
        if (SB_CHECK && r != scaffold.contains(i)) throw new IllegalStateException("MCBX_PFSCAFBITS=check: scaffold set " + i);
        return r;
    }
    /** the scaffold rule at grid cell c (= x,y,z) for the flood, remembered per flood */
    private boolean floodRule(CellRule rule, int c, int x, int y, int z) {
        if (!SB) return rule.ok(x, y, z);
        int v = frMemo[c];
        if ((v & 0xFFFF0000) != frStamp) v = frStamp;
        if ((v & 1) == 0) { v |= 1 | (rule.ok(x, y, z) ? 2 : 0); frMemo[c] = v; }
        boolean a = (v & 2) != 0;
        if (SB_CHECK && a != rule.ok(x, y, z)) throw new IllegalStateException("MCBX_PFSCAFBITS=check: flood rule " + x + "," + y + "," + z);
        return a;
    }

    // ------------------------------------------------------------------ MCBX_PFUNK
    /** MCBX_PFUNK: a question whose caller takes "out of budget" like "found" (unknownOk: Moves.wayOut's second question
     *  without breaking: it reads only found || !exhausted) stops as out of budget as soon as it can no longer run dry.
     *  In the search that looks at every place once, every open entry is a distinct cell that will be expanded (no
     *  stale entries: a stamped cell is never pushed again), so the search can only end by finding the goal or by its
     *  budget once expanded + open > budget; either answer is "not shut in" for the caller. What differs then is
     *  internal (expanded, the open list, path / route counters, which wayOut restores or nobody reads; exitUnknown
     *  counts a found way as unknown: metrics only). MCBX_PFUNK=check goes on with the search and throws if it runs dry. */
    static final boolean UNK = PerfSw.PFUNK != PerfSw.OFF, UNK_CHECK = PerfSw.PFUNK == PerfSw.CHECK;
    static {
        // (agy review 12-10) MCBX_PFREPLAY would record a cut question as a replay (the flood reads cells without
        // listing them, and both cuts end with exhausted = false): the two may not run together.
        if ((PerfSw.PFUNK != PerfSw.OFF || PerfSw.PFFLOOD != PerfSw.OFF) && PerfSw.PFREPLAY != PerfSw.OFF)
            throw new IllegalStateException("MCBX_PFUNK / MCBX_PFFLOOD cannot run with MCBX_PFREPLAY");
    }
    /** Set by the caller for the one question (see UNK). */
    public boolean unknownOk;
    private boolean unkWould;
    static long unkStops;
    private boolean unkStop() {
        unkStops++;
        if (UNK_CHECK) { unkWould = true; return false; }
        return true;
    }

    // ------------------------------------------------------------------ MCBX_PFLAND
    /** MCBX_PFLAND (with MCBX_PFMEMO): landing's scan down a column inside the grid by memo index (one index per level,
     *  a step of nx*nz), with s16m / hangsM / the cell read by that index, instead of three memoCell calls per level
     *  (memo test, s16, hangs). Same answers, same memo writes; MCBX_PFLAND=check compares each answer with a scan
     *  that does not use the memo. */
    static final boolean PFL = PerfSw.PFLAND != PerfSw.OFF, PFL_CHECK = PerfSw.PFLAND == PerfSw.CHECK;
    private int landingPfl(int x, int ty, int z) {
        int dx = x - gx0, dz = z - gz0;
        if (dx < 0 || dx >= gnx || dz < 0 || dz >= gnz) return landingOld(x, ty, z);   // (column outside: no memo cell anywhere)
        final int top = ty, col = dz * gnx + dx, y0 = g.y0;
        int res = ((y0 - 1) << 2) | L_NONE;
        for (; ty >= y0; ty--) {
            int dy = ty - gy0;
            if (dy < gny) {
                int i = memoAt(dy * gnxz + col);
                if ((foot[i] & K_LAND) != 0) { res = landVal[i]; break; }
                if (s16m(i, x, ty, z) >= 0) { res = (ty << 2) | L_STAND; break; }
                if (hangsM(i, x, ty, z)) { res = (ty << 2) | L_HANG; break; }
                if (!StateInfo.walkThrough[gAt(true, i, x, ty, z, 0)]) { res = (ty << 2) | L_SOLID; break; }
            } else {
                if (s16(x, ty, z) >= 0) { res = (ty << 2) | L_STAND; break; }
                if (hangs(x, ty, z)) { res = (ty << 2) | L_HANG; break; }
                if (!g.passable(x, ty, z)) { res = (ty << 2) | L_SOLID; break; }
            }
        }
        for (int yy = top, end = Math.max(res >> 2, y0); yy >= end; yy--) {
            int dy = yy - gy0;
            if (dy >= gny) continue;
            int i = memoAt(dy * gnxz + col);
            if ((foot[i] & K_LAND) != 0) break;
            foot[i] |= K_LAND; landVal[i] = res;
        }
        if (PFL_CHECK) landingPflCheck(x, top, z, res);
        return res;
    }
    private void landingPflCheck(int x, int top, int z, int res) {
        int r2 = ((g.y0 - 1) << 2) | L_NONE;
        for (int yy = top; yy >= g.y0; yy--) {
            if (pfmFresh(x, yy, z) >= 0) { r2 = (yy << 2) | L_STAND; break; }
            if (g.hang(x, yy, z)) { r2 = (yy << 2) | L_HANG; break; }
            if (!g.passable(x, yy, z)) { r2 = (yy << 2) | L_SOLID; break; }
        }
        if (r2 != res) throw new IllegalStateException("MCBX_PFLAND=check: landing " + x + "," + top + "," + z + ": " + res + " != " + r2);
    }

    private int landingOld(int x, int ty, int z) {
        final int top = ty;
        boolean memo = footOn;
        int res = ((g.y0 - 1) << 2) | L_NONE;
        for (; ty >= g.y0; ty--) {
            if (memo) {
                int i = memoCell(x, ty, z);
                if (i >= 0 && (foot[i] & K_LAND) != 0) { res = landVal[i]; break; }
            }
            if (s16(x, ty, z) >= 0) { res = (ty << 2) | L_STAND; break; }
            if (hangs(x, ty, z)) { res = (ty << 2) | L_HANG; break; }
            if (!g.passable(x, ty, z)) { res = (ty << 2) | L_SOLID; break; }
        }
        if (memo) for (int yy = top, end = Math.max(res >> 2, g.y0); yy >= end; yy--) {
            int i = memoCell(x, yy, z);
            if (i < 0) continue;
            if ((foot[i] & K_LAND) != 0) break;
            foot[i] |= K_LAND; landVal[i] = res;
        }
        if (FOOT_CHECK) landingCheck(x, top, z, res);
        return res;
    }

    // (check modes: MCB_FOOTMEMO_CHECK, MCBX_PFMEMO=check; out of the per-cell methods' bytecode)
    private static IllegalStateException footDiff(String what, int x, int y, int z) {
        return new IllegalStateException("footing memo: " + what + x + "," + y + "," + z);
    }
    private void footCheckS16(int h, int x, int y, int z) {
        if (h != g.stand16(x, y, z)) throw footDiff("stand16 ", x, y, z);
    }
    private void pfmCheckNar(boolean nar, int x, int y, int z) {
        if (nar != narrowExposed(x, y, z)) throw new IllegalStateException("MCBX_PFMEMO=check: narrowExposed " + x + "," + y + "," + z);
    }
    private void landingCheck(int x, int top, int z, int res) {
        int r2 = ((g.y0 - 1) << 2) | L_NONE;
        for (int yy = top; yy >= g.y0; yy--) {
            if (g.stand16(x, yy, z) >= 0) { r2 = (yy << 2) | L_STAND; break; }
            if (g.hang(x, yy, z)) { r2 = (yy << 2) | L_HANG; break; }
            if (!g.passable(x, yy, z)) { r2 = (yy << 2) | L_SOLID; break; }
        }
        if (r2 != res) throw new IllegalStateException("landing memo " + x + "," + top + "," + z + ": " + res + " != " + r2);
    }

    private boolean search0(int sx, int sy, int sz, int gx, int gy, int gz, int maxExpand, CellRule scaffoldOk) {
        // (a kept search, see searchKept; `resume`: go on where the last question stopped)
        final boolean resume = kept != null && keptResume;
        if (!resume) { epoch++; heap.clear(); }
        once = false;
        expanded = resume ? kept.expanded : 0;
        final int expandedBefore = expanded;
        newExpanded = 0;
        length = 0;
        searches++;
        exhausted = false;
        reached = -1;
        tx = gx; ty = gy; tz = gz;
        if (!g.in(sx, sy, sz) || !g.in(gx, gy, gz)) return false;
        if (UNK_CHECK) unkWould = false;
        fldCut = false; fldSaid = false;
        // WALK_WAY (Rust `wing_on`, nav.rs): in the main pass of a build, from the top of a scaffolding column the bot
        // may put a piece out sideways and step onto it (BuildState.wingGate keeps the Rust order)
        final boolean wingOn = scaffoldOk != null && wingGate != null && wingGate.getAsBoolean();
        final boolean stiltOn = wingOn && stiltGate != null && stiltGate.getAsBoolean();
        if ((RPL || QM) && rplRec) { rplWing = wingOn; rplStilt = stiltOn; }
        gapNow = gapOn && (gapGate == null || gapGate.getAsBoolean());
        if (resume && (kept.tx != gx || kept.ty != gy || kept.tz != gz)) {
            // aim the search at this question's goal: every open cell gets its key for the new goal (entries that
            // are out of date are dropped on the way), and the heap is put in order again
            long[] open = heap.drain();
            for (long v : open) {
                int node = (int) v, x = g.xOf(node), y = g.yOf(node), z = g.zOf(node), c = cost[node];
                tx = kept.tx; ty = kept.ty; tz = kept.tz;
                if ((int) (v >>> 32) != c + heuristic(x, y, z)) continue;
                tx = gx; ty = gy; tz = gz;
                heap.push(((long) (c + heuristic(x, y, z)) << 32) | (node & 0xffffffffL));
            }
            kept.tx = gx; kept.ty = gy; kept.tz = gz;
            tx = gx; ty = gy; tz = gz;
        } else if (resume) { tx = kept.tx; ty = kept.ty; tz = kept.tz; } else if (kept != null) { kept.tx = gx; kept.ty = gy; kept.tz = gz; }
        // effort in proportion to the distance: a hopeless search near by must not cost as much as a long trip
        maxExpand = farther(Math.min(maxExpand, effort * (Tune.SB_BASE + Tune.SB_STEP * (Math.abs(gx - sx) + Math.abs(gz - sz) + Tune.SB_UP * Math.abs(gy - sy))) + extraEffort)); if (BUDGET_X > 1) maxExpand = (int) Math.min(Integer.MAX_VALUE / 4, (long) maxExpand * BUDGET_X);
        keptBudget = maxExpand;
        // a continued question: its budget counts from the search's beginning, but KEPT_SHARE of it is granted anew;
        // and it is not the budget that ends it but the count in the loop (eOld)
        final int shareLimit = resume ? Math.max(maxExpand, expanded + maxExpand / KEPT_SHARE) : maxExpand;
        if (resume) {
            maxExpand = Integer.MAX_VALUE / 2;
            java.util.Arrays.fill(keptHist, 0);
            for (int j = 0; j < kept.nClosed; j++) {
                int i = kept.closed[j];
                int f = cost[i] + heuristic(g.xOf(i), g.yOf(i), g.zOf(i));
                keptHist[Math.min(Math.max(f, 0) >> 3, KEPT_BUCKETS - 1)]++;
            }
        }
        int ePtr = 0, eOld = 0;
        boolean countSpent = false;
        scaffoldMoves = 0;
        towerMoves = 0;
        gapMoves = 0;
        wentOnce = false;
        lastBudget = maxExpand;
        int start = g.idx(sx, sy, sz), goal = g.idx(gx, gy, gz);
        if (kept != null && !resume) kept.nClosed = 0;
        if (!resume) {
            stamp[start] = epoch; cost[start] = 0; parent[start] = -1; how[start] = WALK;
            if (extra != null && mine != null) extra.start(this, start);
            push(heuristic(sx, sy, sz), start);
        }
        boolean found = false;
        // (a continued search: the goal counts as found once it has been reached at all)
        boolean spent = false;
        while (!spent && heap.size() > 0) {
            if (resume && stamp[goal] == epoch) { build(goal); goalCost = cost[goal]; reached = goal; found = true; break; }
            long top = pop();
            if (NavDiag.ON) NavDiag.heapPop(heap.size());
            int i = (int) top;
            int c = cost[i];
            int x, y, z;
            if (PF) {
                // (the node's coordinates once: Grid.xOf / yOf / zOf divide twice each)
                int ry = i / gnxz, r = i - ry * gnxz, rz = r / gnx;
                x = gx0 + (r - rz * gnx); y = gy0 + ry; z = gz0 + rz;
                if (PF_CHECK && (x != g.xOf(i) || y != g.yOf(i) || z != g.zOf(i))) throw pfDiff("coordinates of node " + i + ": " + x + "," + y + "," + z);
                if (!once && (int) (top >>> 32) != c + heuristic(x, y, z)) { if (NavDiag.ON) NavDiag.heapStale++; continue; } // stale entry
            } else {
            if (!once && (int) (top >>> 32) != c + heuristic(g.xOf(i), g.yOf(i), g.zOf(i))) continue; // stale entry
            x = g.xOf(i); y = g.yOf(i); z = g.zOf(i);
            }
            if ((goalAny != null ? atGoalAny(i) : i == goal) || (stopAt != null && stopAt.contains(i))) {
                build(i); goalCost = c; reached = i;
                if (kept != null) { push((int) (top >>> 32), i); found = true; break; }
                totalExpanded += expanded; newExpanded = expanded; return true;
            }
            if (resume) {
                // would a search from zero for this goal be out of budget by now? It takes cells in the order of cost
                // so far plus estimate: counted are the cells expanded before this question that rate better than
                // the one now taken, and the cells expanded for this question. Both must say stop: that, and the share.
                int lb = Math.min(Math.max((int) (top >>> 32), 0) >> 3, KEPT_BUCKETS);
                while (ePtr < lb) eOld += keptHist[ePtr++];
                if (eOld + (expanded - expandedBefore) >= keptBudget && expanded >= shareLimit) { push((int) (top >>> 32), i); spent = true; countSpent = true; break; }
            }
            if (++expanded > maxExpand) { if (kept != null) { push((int) (top >>> 32), i); spent = true; } break; }
            if (kept != null) { if (kept.nClosed == kept.closed.length) kept.closed = java.util.Arrays.copyOf(kept.closed, kept.nClosed * 2); kept.closed[kept.nClosed++] = i; }
            if (expanded == onceAfter && !once) goOnOnce();
            if (NavDiag.ON && NavDiag.watch != null) { NavDiag.seen(i, expanded, once, heap.size(), maxExpand); if (expanded == onceAfter) diagFlood(scaffoldOk, maxExpand, start); }
            if (UNK && unknownOk && once && kept == null && expanded + heap.size() > maxExpand && unkStop()) break;
            if (FLD && unknownOk && once && expanded == onceAfter && kept == null && floodCut(scaffoldOk, maxExpand, start)) { fldCut = true; break; }
            expand(i, x, y, z, c, start, wingOn, stiltOn, scaffoldOk);
        }
        // (nothing left to expand: there is no route. Stopped by the budget: there may be one - the caller must not
        // take that for "no")
        if (kept != null) {
            // (a goal reached by the very last expansion of a continued search)
            if (resume && !found && !spent && stamp[goal] == epoch) { build(goal); goalCost = cost[goal]; reached = goal; found = true; }
            exhausted = !found && heap.size() == 0;
            // (what a search from zero would look at before it takes this goal: the cells that rate better)
            keptRank = 0;
            if (found && resume) {
                int lb = Math.min(Math.max(goalCost, 0) >> 3, KEPT_BUCKETS);
                while (ePtr < lb) eOld += keptHist[ePtr++];
                keptRank = eOld + (expanded - expandedBefore);
            }
            // (what was really expanded: the cell at which the budget ran out went back on the heap)
            int real = countSpent ? expanded : spent ? Math.max(expandedBefore, expanded - 1) : expanded;
            if (countSpent) expanded = keptBudget + 1;
            kept.expanded = real; kept.live = true;
            newExpanded = real - expandedBefore;
            totalExpanded += newExpanded;
            return found;
        }
        exhausted = heap.size() == 0 && expanded <= maxExpand && !fldCut;
        if (FLD_CHECK && fldSaid && exhausted) throw new IllegalStateException("MCBX_PFFLOOD=check: the search ran dry after the open-air flood said it could not (expanded " + expanded + ")");
        if (UNK_CHECK && unkWould && exhausted) throw new IllegalStateException("MCBX_PFUNK=check: the search ran dry after its open list and count had passed the budget (expanded " + expanded + ")");
        totalExpanded += expanded;
        newExpanded = expanded;
        return false;
    }

    /** One expansion of the search: the moves from node i (at x,y,z, reached at cost c). (MCBX_PFDRY: also the dry
     *  pockets' probe, which expands states the search tried but did not expand: the same code.) */
    private void expand(int i, int x, int y, int z, int c, int start, boolean wingOn, boolean stiltOn, CellRule scaffoldOk) {
        boolean onTower = how[i] == TOWER || how[i] == WING || how[i] == STILT;
        virtualStand = how[i] == PILLAR || how[i] == BRIDGE || onTower;
        // a cell entered by digging or clearing holds scaffold now, but will be empty with the bot standing in it
        boolean dug = how[i] == DIG || how[i] == CLEAR || how[i] == MINE || how[i] == SNOW;
        // (where the bot sinks to by digging or mining, it stands on whatever is below: on a post or wall that
        // is half a block up, and the head room is wanted for that - a drop planned from the top of a fence
        // under a ceiling as if from the floor left the bot there for good)
        int h = virtualStand ? 0 : dug && LOW_PILLAR && lowPillar && lowTop(gAt(true, i, x, y, z, 0)) && !scafHas(i) ? 14   // (sunk onto soul sand)
            : dug ? Math.max(0, StateInfo.colTop[gAt(true, i, x, y, z, -1)] - 16) : s16(x, y, z);
        if (DRY && dryRec && !dryProbe) dryExpanded(i, how[i], i == start && h < 0 && startH >= 0);
        if (i == start && h < 0 && startH >= 0) h = startH;
        // (throughGates) in a fence gate opened on the way: the grid still shows it shut, a cell nobody stands in, and the route ended there
        if (throughGates && h < 0 && how[i] == GATE) h = 0;
        if (h < 0 && g.swimOn && !virtualStand && g.swimCell(x, y, z)) { swimMoves(i, x, y, z, c); return; }
        if (h < 0 && hangs(x, y, z)) { ladderMoves(i, x, y, z, c); return; }
        // (climbFromGround) standing at the foot of a ladder / vine column: up onto the rung above (off, only from a rung the bot hangs on)
        if (climbFromGround && h >= 0 && h <= 8 && hangs(x, y + 1, z)) relax(i, x, y + 1, z, c + C_CLIMB, LADDER);
        if (h < 0) { fallMoves(i, x, y, z, c); return; }
        boolean headUp = StateInfo.walkThrough[gAt(true, i, x, y, z, 2)] || (dug && StateInfo.walkThrough[gAt(true, i, x, y, z, 3)] && false);
        // (a cell dug into sideways or stepped up into still has the rock over its head: the own walker's stairs, and with MCB_SIDEHEAD the builder too)
        boolean side = dug && (extra != null && extra.headShut(this, i, y) || sideHead && (how[i] == MINE || how[i] == CLEAR) && parent[i] >= 0 && g.yOf(parent[i]) <= y);
        if (dug && !side) headUp = true;
        // (a dry pocket keeps one mark for a cell dug from above or from the side; here the two differ: no pocket)
        else if (sideHead && side && !headUp && DRY && dryRec && dryVerify == null) dryFail = true;
        // (SNOW: only what is dug is open; powder snow above the head stays)
        if (how[i] == SNOW) headUp = StateInfo.walkThrough[gAt(true, i, x, y, z, 2)];
        // (FLOOD_SEAL) no jump up a block while the feet are in water deeper than a thin film (26.2: the jump in
        // water is a slow rise that ends short of the block's top - the bot waded into dips and stayed there)
        boolean noJump = !virtualStand && !dug && (Grid.WATERMOVE ? WaterSteer.noStepUp(gAt(true, i, x, y, z, 0)) : Body.FLOOD_SEAL && wadeDeep(gAt(true, i, x, y, z, 0)));
        boolean floorTower = onTower || StateInfo.scaffolding[gAt(true, i, x, y, z, -1)];
        boolean onScaffold = !virtualStand && !floorTower && h == 0 && g.in(x, y - 1, z) && scafHas(g.idx(x, y - 1, z));
        int leave = onScaffold ? C_ABANDON : 0;
        final int mOwn = PFM ? memoAt(i) : -1;
        final boolean upIn = y + 1 - gy0 < gny;
        sideMoves(i, x, y, z, c, h, dug, onTower, headUp, noJump, floorTower, leave, mOwn, upIn, wingOn, stiltOn, scaffoldOk);
        upMoves(i, x, y, z, c, h, dug, headUp, floorTower, onScaffold, scaffoldOk);
        if (mine != null) mineMoves(i, x, y, z, c, h, dug, floorTower);
        sinkMoves(i, x, y, z, c, h, dug, onTower, floorTower);
    }

    // (javaspeed) expand's move families, each in its own method: as one method (4,000 bytes of bytecode) it used up
    // C2's inlining budget per compile (DesiredMethodLimit) and left the per-cell reads (gAt, s16, relax ...) as calls.
    // Pure code motion: the same tests in the same order; locals passed as arguments, fields read where they were.

    /** MCB_LAVAWAY: no way through lava, old and still as it may be: not down a column that holds some between here and the floor, and not
     *  across onto a hanging piece of scaffolding from lower than its bottom. 46968c5a dropped through its own lava to a scaffolding below it,
     *  d1fd403a walked from soul sand under the piece beside, into the lava there; both had stood in the plan for thousands of ticks. */
    static final boolean LAVA_WAY = Sw.env("MCB_LAVAWAY") != null;
    /** Is there lava in the column (x, z) from level hi down to level lo? */
    private boolean lavaDown(int x, int hi, int lo, int z) {
        if (LAVA_WAY) for (int yy = hi; yy >= lo; yy--) if (StateInfo.lava[g.get(x, yy, z)]) return true;
        return false;
    }
    /** From a floor h (sixteenths over the bottom of cell y) up into cell (x, y + 1, z): a hanging piece there bears only feet that come in at its
     *  bottom or higher (ScaffoldingBlock.getCollisionShape); from soul sand or farmland the bot walks in under it. */
    private boolean underHang(int x, int y, int z, int h) { return LAVA_WAY && h < 16 && g.hangFloor && Grid.hangPiece(g.get(x, y + 1, z)); }

    /** expand: no footing in the cell (and no ladder): the drop straight down. */
    private void fallMoves(int i, int x, int y, int z, int c) {
        // (MCB_DRYCLIMB: on top of a scaffolding column, but no place to stand - the head is in water that was poured since: nobody falls through the piece underfoot, one sinks into it)
        if (dryClimb && StateInfo.scaffolding[g.get(x, y - 1, z)] && s16(x, y - 1, z) >= 0 && !hangDeep(x, y - 1, z)) { if (!headUnder(x, y, z)) relax(i, x, y - 1, z, c + C_DESCEND, DESCEND); return; }
        for (int ty = y - 1; ty >= g.y0; ty--) {
            if ((y - ty) * 16 > maxFall16 + 16) break;
            if (s16(x, ty, z) >= 0) { if ((y - ty) * 16 - s16(x, ty, z) <= maxFall16 && (StateInfo.lava[g.get(x, y, z)] || !lavaDown(x, y - 1, ty + 1, z))) relax(i, x, ty, z, c + C_DROP, DROP); break; }   // (in lava already: out of it, down too)
            if (!g.passable(x, ty, z)) break;
        }
    }

    /** expand: the moves to the four sides (expand's loop over the sides; the loop stays here, so that the call sites
     *  inside keep their frequency per call of this method for C2's inlining decisions). */
    private void sideMoves(int i, int x, int y, int z, int c, int h, boolean dug, boolean onTower, boolean headUp, boolean noJump,
                           boolean floorTower, int leave, int mOwn, boolean upIn, boolean wingOn, boolean stiltOn, CellRule scaffoldOk) {
        for (int d = 0; d < 4; d++) {
            int nx = x + DX[d], nz = z + DZ[d];
            final boolean sideIn; final int ni;
            if (Grid.PFC) { int ddx = nx - gx0, ddz = nz - gz0; sideIn = ddx >= 0 && ddx < gnx && ddz >= 0 && ddz < gnz; ni = i + DI[d] + DZ[d] * gnx; } else { sideIn = false; ni = 0; }
            int mN = -1, mN1 = -1;
            if (PFM) {
                int ddx = nx - gx0, ddz = nz - gz0;
                if (ddx >= 0 && ddx < gnx && ddz >= 0 && ddz < gnz) {
                    int nj = i + DI[d] + DZ[d] * gnx;
                    mN = memoAt(nj);
                    if (upIn) mN1 = memoAt(nj + gnxz);
                }
                if (PFM_CHECK) pfmCheckIdx(x, y, z, d, nx, nz, mOwn, mN, mN1);
            }
            // doors and gates: closed ones are opened to walk through on the level; nothing else goes through a door leaf
            int door = PFM ? doorwayM(x, y, z, d, nx, nz, mOwn, mN) : doorway(x, y, z, d, nx, nz);
            if (PFM_CHECK) pfmCheckDoor(x, y, z, d, nx, nz, door);
            if (door != 0) {
                if (door > 0 && h <= DOOR_RISE && !virtualStand) {
                    int nb = gAt(sideIn, ni, nx, y, nz, 0);
                    int floor = gAt(sideIn, ni, nx, y, nz, -1);
                    boolean stand = StateInfo.closedGate[nb] ? Grid.colTopS(floor) == 16 && Grid.anyTopS(floor) == 16 && StateInfo.walkThrough[gAt(sideIn, ni, nx, y, nz, 1)] : lowFloor(s16(nx, y, nz));
                    if (stand) relax(i, nx, y, nz, c + C_WALK + C_GATE, GATE);
                }
                continue;
            }
            // ladders: onto one beside the bot ...
            if (h <= 8 && (PFM ? hangsM(mN, nx, y, nz) : hangs(nx, y, nz))) { relax(i, nx, y, nz, c + C_WALK + (g.rung(nx, y, nz) == 3 ? C_GATE : 0), LADDER); continue; }
            int hu = headUp ? (PFM ? s16m(mN1, nx, y + 1, nz) : s16(nx, y + 1, nz)) : -1;
            int hl = PFM ? s16m(mN, nx, y, nz) : s16(nx, y, nz);
            if (PFM_CHECK) pfmCheckFoot(x, y, z, d, nx, nz, headUp, hl, hu);
            // ... or down one through the closed trapdoor in the floor beside the bot
            if (h == 0 && hl == 0 && (Grid.PFC ? g.rungAt(sideIn, ni - gnxz, nx, y - 1, nz) : g.rung(nx, y - 1, nz)) == 3) relax(i, nx, y - 1, nz, c + C_WALK + C_GATE + C_DESCEND, LADDER);
            if (hl >= 0) {
                int rise = hl - h;
                // stepping up needs the head room on this side too
                if (rise <= 9) { if (rise <= 0 ? headClear(nx, y, nz, h) : (hl + 29 <= 32 || headUp)) relax(i, nx, y, nz, c + C_WALK, WALK); else if (MINE_HEAD && mine != null && rise <= 0) mineThrough(i, nx, y, nz, c, h); }
                else if (rise <= 19 && headUp && !noJump) relax(i, nx, y, nz, c + C_JUMP + webJump(x, y, z, nx, nz), JUMP);
            } else if (hu >= 0) {
                int rise = 16 + hu - h;
                if (rise <= 9 && underHang(nx, y, nz, h)) { }   // (it would walk in under the piece)
                else if (rise <= 9) relax(i, nx, y + 1, nz, c + C_WALK, WALK);
                else if (rise <= 19 && !noJump) relax(i, nx, y + 1, nz, c + C_JUMP + webJump(x, y, z, nx, nz), JUMP);
                // MINE_FENCE: what stands there can be stood on but is too high to get onto - a fence, a wall: a
                // search that may break through may break through it. Before, such a block was never offered for
                // breaking, and a bot fenced in stayed fenced in.
                else if (mine != null) mineThrough(i, nx, y, nz, c, h);
            } else if (h == 0 && clearable(nx, y, nz)) {
                // own scaffolding in the way on level ground: take it down and walk on
                int n = (isScaffold(nx, y, nz) ? 1 : 0) + (isScaffold(nx, y + 1, nz) ? 1 : 0);
                relax(i, nx, y, nz, c + C_WALK + n * C_CLEAR, CLEAR);
            } else if (snowOn && h == 0 && snowMoves(i, x, y, z, nx, nz, c, floorTower, scaffoldOk)) {
                // (relaxed inside)
            } else if (mine != null && (mineThrough(i, nx, y, nz, c, h) | (extra != null && h == 0 && extra.side(this, i, x, y, z, nx, nz, c, false)))) {
                // (relaxed inside)
            } else if (StateInfo.walkThrough[gAt(sideIn, ni, nx, y, nz, 0)] && StateInfo.walkThrough[gAt(sideIn, ni, nx, y, nz, 1)] && headClear(nx, y, nz, h)) {
                edgeMoves(i, x, y, z, c, h, dug, onTower, floorTower, leave, sideIn, ni, nx, nz, wingOn, stiltOn, scaffoldOk);
            }
        }
    }

    /** sideMoves: off the edge on side d - the walk or drop down the column beside, into water (SWIM), a bridge
     *  (BRIDGE), a wing (WING / STILT). (Was the last branch of expand's side loop, moved unchanged.) */
    private void edgeMoves(int i, int x, int y, int z, int c, int h, boolean dug, boolean onTower, boolean floorTower, int leave,
                           boolean sideIn, int ni, int nx, int nz, boolean wingOn, boolean stiltOn, CellRule scaffoldOk) {
        boolean stepDown = false;
        // (SWIM) into the water beside or below: the first cell down the column that is not air
        if (g.swimOn && !virtualStand) {
            for (int ty = y; ty >= g.y0 && y - ty <= 40; ty--) {
                if (g.swimCell(nx, ty, nz)) { relax(i, nx, ty, nz, c + C_WALK + C_SWIM + (y - ty) / 2 + leave, SWIM); break; }
                if (!g.isAir(nx, ty, nz)) break;
            }
        }
        // down the column beside: the first level with a floor (stand16 >= 0), a ladder, or something solid
        int land = landing(nx, y - 1, nz), ty = land >> 2;
        // (too deep a drop is no move anyway: the column is not read again for it, landing() has it from its memory)
        if (((land & 3) == L_STAND && (y - ty) * 16 + h - s16(nx, ty, nz) <= maxFall16 || (land & 3) == L_HANG) && lavaDown(nx, y + 1, ty + 1, nz) && !StateInfo.lava[g.get(x, y, z)]) {
            // (through lava: no way)
        } else if ((land & 3) == L_STAND) {
            int hd = s16(nx, ty, nz);
            int fall = (y - ty) * 16 + h - hd;
            if (fall <= maxFall16) {
                // going down onto a slab-like floor can be a one-way trip (no pillaring up from it); past a stream the body slides
                // into it, or stands under its gates with no way up (iron farm: paused "in water", 2 of 6)
                relax(i, nx, ty, nz, c + (fall <= 9 ? C_WALK : C_DROP + (y - ty) / Tune.DROP_DIV + leave + (hd != 0 ? C_PIT : 0) + (streamCost != 0 && !running(g.get(nx, ty, nz)) && pastStream(nx, y, ty, nz) ? streamCost : 0)), fall <= 9 ? WALK : DROP);
                stepDown = fall <= 10;
            }
        } else if ((land & 3) == L_HANG) {
            // (a ladder in the hole: caught by it)
            relax(i, nx, ty, nz, c + C_WALK + C_DESCEND * (y - ty) + (SHAFT_SAFE && (y - ty - 1) * 16 + h > maxFall16 ? SHAFT_DEEP : 0), LADDER);
        }
        // (a sneaking player is not held back at an edge that is only a step down, so no bridging there)
        if (scaffoldOk != null && h == 0 && !stepDown && !floorTower
            && (virtualStand || Ray.fullOutline(gAt(true, i, x, y, z, -1))) && ((gAt(sideIn, ni, nx, y, nz, -1) == 0) || (Body.FLOOD_SEAL && StateInfo.water[gAt(sideIn, ni, nx, y, nz, -1)])) && scaffoldOk.ok(nx, y - 1, nz)
            && StateInfo.anyTop[gAt(sideIn, ni, nx, y, nz, -2)] <= 22   // (a fence or wall two down is half a block below: no hold for a sneaking player, Moves.leanImpl refuses)
            && !StateInfo.fenceGate[gAt(sideIn, ni, nx, y, nz, 1)]) {   // (leaning out, the eye is in that cell: a gate there takes the click, as in towerBase)
            // (FLOOD_SEAL: over water too - the loose block goes into the water cell)
            relax(i, nx, y, nz, c + C_BRIDGE + scaffoldPenalty, BRIDGE);
        }
        // (LOW_STEP) from a low floor (a shut trapdoor, a carpet) no bridge holds; where something stands under the cell beside (an open
        // trapdoor), a loose block goes on top of that, level with the feet, and the bot steps up onto it
        if (LOW_STEP && lowPillar && scaffoldOk != null && h > 0 && h <= 8 && !virtualStand && !dug && !stepDown && StateInfo.walkThrough[gAt(true, i, x, y, z, 2)]
            && gAt(sideIn, ni, nx, y, nz, 0) == 0 && StateInfo.walkThrough[gAt(sideIn, ni, nx, y, nz, 1)] && StateInfo.walkThrough[gAt(sideIn, ni, nx, y, nz, 2)]
            && Ray.hasOutline(gAt(sideIn, ni, nx, y, nz, -1)) && !StateInfo.fluid[gAt(sideIn, ni, nx, y, nz, -1)] && StateInfo.anyTop[gAt(sideIn, ni, nx, y, nz, -1)] == 16
            && !scafHasSafe(nx, y - 1, nz) && scaffoldOk.ok(nx, y, nz)) {
            relax(i, nx, y + 1, nz, c + C_BRIDGE + C_JUMP + scaffoldPenalty, BRIDGE);
        }
        // WALK_WAY: from the top of a scaffolding column, a piece put out sideways beside the one underfoot (the
        // cell beside it and the one above that empty, a column may stand there), at most WING_LEN pieces from a
        // column that stands on something
        if (wingOn && h == 0 && !stepDown && floorTower && !dug && (onTower || !virtualStand) && !StateInfo.scaffolding[gAt(true, i, x, y, z, 0)] && !StateInfo.scaffolding[gAt(true, i, x, y, z, 1)]) {
            if ((gAt(sideIn, ni, nx, y, nz, -1) == 0) && (gAt(sideIn, ni, nx, y, nz, 0) == 0) && towerRule != null && towerRule.ok(nx, y - 1, nz)) {
                if (wingDist(i) < WING_LEN) relax(i, nx, y, nz, c + C_TOWER + towerPenalty, WING);
                else if (stiltOn && (gAt(true, i, x, y, z, -2) == 0) && scaffoldOk.ok(x, y - 2, z))
                    relax(i, nx, y, nz, c + C_TOWER + towerPenalty + C_PILLAR + scaffoldPenalty, STILT);
            }
        }
    }

    // (MCBX_PFMEMO=check: the comparisons of sideMoves, out of its bytecode)
    private void pfmCheckIdx(int x, int y, int z, int d, int nx, int nz, int mOwn, int mN, int mN1) {
        if (mOwn != memoCell(x, y, z) || mN != memoCell(nx, y, nz) || mN1 != memoCell(nx, y + 1, nz))
            throw new IllegalStateException("MCBX_PFMEMO=check: memo index beside " + x + "," + y + "," + z + " side " + d);
    }
    private void pfmCheckDoor(int x, int y, int z, int d, int nx, int nz, int door) {
        if (door != doorway(x, y, z, d, nx, nz)) throw new IllegalStateException("MCBX_PFMEMO=check: doorway " + x + "," + y + "," + z + " side " + d);
    }
    private void pfmCheckFoot(int x, int y, int z, int d, int nx, int nz, boolean headUp, int hl, int hu) {
        if (hl != pfmFresh(nx, y, nz) || hu != (headUp ? pfmFresh(nx, y + 1, nz) : -1)) throw new IllegalStateException("MCBX_PFMEMO=check: footing beside " + x + "," + y + "," + z + " side " + d);
    }

    /** (MCB_AFLOAT) One down from (x,y,z) inside scaffolding the head would be under water: the bot drowned at the bottom of a column of its own. */
    private boolean headUnder(int x, int y, int z) { return BuildState.AFLOAT && holdsWater(g.get(x, y, z)); }

    /** (MCB_DRYCLIMB) One up from (x,y,z) the head would be in water that is over a dry cell, or just under it (jump carries the body a little over the level it climbs to): held up
     *  there by signs or the like, the water lifts the body off what it climbed by, and it floats in that sheet with no way on. */
    private boolean intoWater(int x, int y, int z) {
        return dryClimb && (StateInfo.water[g.get(x, y + 2, z)] || StateInfo.water[g.get(x, y + 3, z)]) && !StateInfo.water[g.get(x, y + 1, z)] && !StateInfo.water[g.get(x, y, z)];
    }

    /** expand: up from the cell - the gap jump, a loose block put under the feet (PILLAR) on a floor or on a post. */
    private void upMoves(int i, int x, int y, int z, int c, int h, boolean dug, boolean headUp, boolean floorTower, boolean onScaffold, CellRule scaffoldOk) {
        // GAP: a jump straight across 1+ open columns onto a floor at most one up (Gap's measured table)
        // (not from the top of a scaffolding column or the bot's own loose blocks - jumping off leaves them standing to
        // be come back for)
        if (gapNow && h == 0 && !dug && headUp && !(Grid.WATERMOVE && StateInfo.water[gAt(true, i, x, y, z, 0)]) && clear(x, y + 2, z) && clear(x, y + 3, z) && Gap.MAX > 0
            && !(floorTower || onScaffold || virtualStand)) gapMoves(i, x, y, z, c);
        // (a loose block may also go on top of a scaffolding column: from it one can bridge out, which scaffolding does not allow)
        if (scaffoldOk != null && h == 0 && headUp && (gAt(true, i, x, y, z, 0) == 0) && StateInfo.walkThrough[gAt(true, i, x, y, z, 1)] && !StateInfo.fenceGate[gAt(true, i, x, y, z, 1)] && !intoWater(x, y, z) && scaffoldOk.ok(x, y, z)   // (a gate at head height takes the click: towerBase)
            && (virtualStand || dug || flatTop(gAt(true, i, x, y, z, -1)) || THIN_UP && lowPillar && thinTop(gAt(true, i, x, y, z, -1)))) {
            relax(i, x, y + 1, z, c + C_PILLAR + scaffoldPenalty, PILLAR);
        }
        // standing on a fence or wall (half a block up in an empty cell): a jump still clears the cell, the block
        // goes onto the post
        if (scaffoldOk != null && h > 0 && h <= 8 && !virtualStand && !dug && headUp && (gAt(true, i, x, y, z, 0) == 0) && StateInfo.walkThrough[gAt(true, i, x, y, z, 1)] && scaffoldOk.ok(x, y, z)
            && StateInfo.colTop[gAt(true, i, x, y, z, -1)] == 16 + h && !StateInfo.interactive[gAt(true, i, x, y, z, -1)]) {
            relax(i, x, y + 1, z, c + C_PILLAR + scaffoldPenalty, PILLAR);
        }
        // (LOW_PILLAR) on soul sand or mud in the own cell: the jump from there carries the feet over y+2, so the block goes on top of it, into
        // y+1, and the bot stands two up. The path holds the cell stood in after it, as always: the block is right under that.
        if (LOW_PILLAR && lowPillar && scaffoldOk != null && h == 14 && !virtualStand && headUp && lowTop(gAt(true, i, x, y, z, 0)) && !scafHas(i)
            && (dug || gAt(true, i, x, y, z, 1) == 0) && StateInfo.walkThrough[gAt(true, i, x, y, z, 3)] && scaffoldOk.ok(x, y + 1, z)) {
            relax(i, x, y + 2, z, c + C_PILLAR + C_JUMP + scaffoldPenalty, PILLAR);
        }
    }

    /** MCB_LOWPILLAR: a column of loose blocks also from soul sand and mud (14/16 high). Before, a bot at the foot of a shaft with such a
     *  floor had no way up at all (8303b52f). */
    static final boolean LOW_PILLAR = Sw.env("MCB_LOWPILLAR") != null;
    /** MCB_LOWSTEP: a loose block beside a low floor, on top of what stands there, to step up onto (09be98d2: on shut trapdoors between a wall
     *  and open trapdoors, no way out). The path has it as a BRIDGE that ends one higher. */
    static final boolean LOW_STEP = Sw.env("MCB_LOWSTEP") != null;
    private boolean scafHasSafe(int x, int y, int z) { return g.in(x, y, z) && scafHas(g.idx(x, y, z)); }
    /** (LOW_PILLAR, LOW_STEP) The walker of this search can do it: the builder's (the client's own walker puts a block only into the cell it stands in). */
    public boolean lowPillar;
    /** (LOW_PILLAR) Soul sand, mud: 14/16 high all over for the feet, a whole block for a click on its top. */
    public static boolean lowTop(int state) {
        if (StateInfo.colTop[state] != 14 || StateInfo.anyTop[state] != 14 || StateInfo.interactive[state] || StateInfo.hazard[state]) return false;
        float[] b = Ray.outline(state);
        return b.length == 6 && b[0] == 0f && b[2] == 0f && b[3] == 1f && b[4] >= 0.875f && b[5] == 1f;
    }

    /** MCB_DIGDRY: not down through the floor where water comes after, as long as there is any other way: a one-wide hole with water in it is no place to build oneself out of.
     *  9bdef81b dug the ice from under itself in a water cell and drowned below, 60a10dbb dug down beside one. */
    static final boolean DIG_DRY = Sw.env("MCB_DIGDRY") != null;
    /** What such a way down costs on top: ten blocks broken through dry are better. Not forbidden: 54de4e52 broke into a niche, water ran in after it,
     *  and down was the only way out (stuck for 3,400,000 ticks). */
    public static final int C_WET_DIG = 4000;
    private static boolean holdsWater(int s) { return StateInfo.water[s] || StateInfo.dewater[s] != s; }
    /** Dry room for the body, feet and head. */
    private boolean openAt(int x, int y, int z) {
        int a = g.get(x, y, z), b = g.get(x, y + 1, z);
        return StateInfo.walkThrough[a] && StateInfo.walkThrough[b] && !StateInfo.water[a] && !StateInfo.water[b];
    }
    /** Would the body be shut in at (x, to, z) with its head under water, once the block under (x, y, z) is gone: water in the own cell, or beside the block and a fall of two or more? */
    private boolean waterFollows(int x, int y, int z, int to) {
        int own = g.get(x, y, z);
        // (a block that holds water leaves a source when it is broken: c5215ade broke a wet rail at its feet, then the floor, and was shut in below for 700,000 ticks)
        if (holdsWater(own) && !running(own)) return true;
        if (openAt(x + 1, to, z) || openAt(x - 1, to, z) || openAt(x, to, z + 1) || openAt(x, to, z - 1)) return false;   // (not shut in below: it walks off)
        if (StateInfo.water[own]) return true;
        return to < y - 1 && (holdsWater(g.get(x + 1, y - 1, z)) || holdsWater(g.get(x - 1, y - 1, z)) || holdsWater(g.get(x, y - 1, z + 1)) || holdsWater(g.get(x, y - 1, z - 1)));
    }

    /** expand, with a mine rule (expand calls it only when mine != null, the first test of each of these): break what
     *  is underfoot and drop. */
    private void mineMoves(int i, int x, int y, int z, int c, int h, boolean dug, boolean floorTower) {
        // last resort: break the block of the build underfoot and drop to whatever is below
        if (mine != null && !virtualStand && !floorTower && h == 0 && g.in(x, y - 1, z) && !scafHas(g.idx(x, y - 1, z))) {
            int t = mineAt(x, y - 1, z);
            if (t > 0) {
                for (int ty = y - 2; ty >= g.y0 - 1; ty--) {
                    int below = g.get(x, ty, z);
                    if (Grid.colTopS(below) >= 16) { if ((y - ty - 1) * 16 + h <= maxFall16 && !lavaDown(x, y - 2, ty + 1, z)) relax(i, x, ty + 1, z, c + C_DROP + t + mineCost + (DIG_DRY && waterFollows(x, y, z, ty + 1) ? C_WET_DIG : 0), MINE); break; }
                    if (Grid.colTopS(below) != 0) break;
                }
            }
        }
        // the same when standing half a block up on a post or wall below (nothing in the own cell): break the post
        if (mine != null && !virtualStand && !dug && h > 0 && StateInfo.walkThrough[gAt(true, i, x, y, z, 0)] && g.in(x, y - 1, z) && !scafHas(g.idx(x, y - 1, z))) {
            int t = mineAt(x, y - 1, z);
            if (t > 0) {
                for (int ty = y - 2; ty >= g.y0 - 1; ty--) {
                    int below = g.get(x, ty, z);
                    if (Grid.colTopS(below) >= 16) { if ((y - ty - 1) * 16 + h <= maxFall16 && !lavaDown(x, y - 2, ty + 1, z)) relax(i, x, ty + 1, z, c + C_DROP + t + mineCost + (DIG_DRY && waterFollows(x, y, z, ty + 1) ? C_WET_DIG : 0), MINE); break; }
                    if (Grid.colTopS(below) != 0) break;
                }
            }
        }
        // the same when standing on something low inside the own cell (a slab ...): break that
        if (mine != null && !virtualStand && h > 0 && h < 16 && g.in(x, y, z)) {
            int t = mineAt(x, y, z);
            if (t > 0) {
                for (int ty = y - 1; ty >= g.y0 - 1; ty--) {
                    int below = g.get(x, ty, z);
                    if (Grid.colTopS(below) >= 16) { if (ty + 1 < y && (y - ty - 1) * 16 + h <= maxFall16 && !lavaDown(x, y - 1, ty + 1, z)) relax(i, x, ty + 1, z, c + C_DROP + t + mineCost, MINE); break; }
                    if (Grid.colTopS(below) != 0) break;
                }
            }
        }
    }

    /** expand: down through the own scaffold block underfoot; scaffolding columns (rise, sink, put up). */
    private void sinkMoves(int i, int x, int y, int z, int c, int h, boolean dug, boolean onTower, boolean floorTower) {
        // take down the scaffold block underfoot and sink
        if (!virtualStand && !floorTower && h == 0 && g.in(x, y - 1, z) && scafHas(g.idx(x, y - 1, z))) {
            for (int ty = y - 1; ty >= g.y0; ty--) {
                if (ty < y - 1 && !g.passable(x, ty, z)) break;
                // (fall damage) no deeper than a drop may be: the bot would not break the block (dangerousBreak)
                if ((y - ty) * 16 > maxFall16) break;
                // the cell we sink into: standable once the block is gone if there is support below it
                int below = g.get(x, ty - 1, z);
                if (Grid.colTopS(below) >= 16) { if (!lavaDown(x, y - 2, ty, z)) relax(i, x, ty, z, c + C_DIG + (y - 1 - ty) / 2, DIG); break; }
                // (LOW_PILLAR) down onto the soul sand such a column stands on: into its own cell
                if (LOW_PILLAR && lowPillar && lowTop(below) && g.in(x, ty - 1, z) && !scafHas(g.idx(x, ty - 1, z))) { if (!lavaDown(x, y - 2, ty, z)) relax(i, x, ty - 1, z, c + C_DIG + (y - ty) / 2, DIG); break; }
                if (Grid.colTopS(below) != 0) break;
            }
        }
        if (HANG_UP && lowPillar && h > 0 && h <= 2 && !virtualStand && !dug && StateInfo.scaffolding[gAt(true, i, x, y, z, 0)] && StateInfo.walkThrough[gAt(true, i, x, y, z, 2)] && !intoWater(x, y, z)
            && !(Fail.LAVAWALL && (StateInfo.lava[g.get(x, y + 1, z)] || StateInfo.lava[g.get(x, y + 2, z)]))) relax(i, x, y + 1, z, c + C_CLIMB, CLIMB);
        // scaffolding columns: rise inside one, sink through one, or put one up / make one taller
        if (h == 0) {
            boolean sHere = !virtualStand && StateInfo.scaffolding[gAt(true, i, x, y, z, 0)];
            boolean head2 = StateInfo.walkThrough[gAt(true, i, x, y, z, 2)] && !intoWater(x, y, z);
            // (MCB_LAVAWALL: no way up a column where the feet or the head come into lava)
            if (Fail.LAVAWALL && head2 && (StateInfo.lava[g.get(x, y + 1, z)] || StateInfo.lava[g.get(x, y + 2, z)])) head2 = false;
            if (sHere && head2) relax(i, x, y + 1, z, c + C_CLIMB, CLIMB);
            if (!virtualStand && !dug && !headUnder(x, y, z) && StateInfo.scaffolding[gAt(true, i, x, y, z, -1)] && s16(x, y - 1, z) >= 0 && !hangDeep(x, y - 1, z)) relax(i, x, y - 1, z, c + C_DESCEND, DESCEND);
            if (towerRule != null && !sHere && !dug && head2 && (gAt(true, i, x, y, z, 0) == 0) && (onTower || towerBase(x, y, z)) && towerRule.ok(x, y, z)) {
                // a new column that starts up on the build (not on the ground, not on another column) is harder to
                // get back to when it has to come down
                boolean perched = !onTower && y > g.oy && !StateInfo.scaffolding[gAt(true, i, x, y, z, -1)];
                relax(i, x, y + 1, z, c + C_TOWER + towerPenalty + (perched ? perchPenalty : 0), TOWER);
            }
        }
    }

    /** (WET_LID) With the block at (x,y,z) broken something would come down on whoever is under it: water or lava over it or beside it (a waterlogged
     *  block too), or a block over it that falls. (The mine rule only asks what would come off, and a fluid does not.) */
    boolean comesDown(int x, int y, int z) {
        int up = g.get(x, y + 1, z);
        if (Grid.wet(up) || StateInfo.gravity[up]) return true;
        for (int d = 0; d < 4; d++) if (Grid.wet(g.get(x + DX[d], y, z + DZ[d]))) return true;
        return false;
    }
    /** MCB_WETLID: afloat under a lid (iron bars, glass) two over the water, beside a bank one up: the lid holds the head down, so the body does
     *  not come out. With a mine rule the lid over the own cell is broken from the water, then out. 8303b52f start 3 floated in a channel under
     *  bars from tick 38,450 to the end. */
    static final boolean WET_LID = Sw.env("MCB_WETLID") != null;
    private boolean wetLid(int i, int x, int y, int z, int nx, int nz, int c) {
        if (g.passable(x, y + 2, z) || !g.in(x, y + 2, z) || !WaterSteer.swimsOut(gAt(true, i, x, y, z, 0)) || s16(nx, y + 1, nz) != 0) return false;
        if (comesDown(x, y + 2, z)) return false;
        int t = mineAt(x, y + 2, z);
        if (t < 0) return false;
        relax(i, nx, y + 1, nz, c + C_SWIM + C_JUMP + t * WET_BREAK + mineCost, MINE);
        return true;
    }
    /** SWIM: from a swim cell: on through the water at the surface, or out onto a bank level with it or one up. */
    private void swimMoves(int i, int x, int y, int z, int c) {
        for (int d = 0; d < 4; d++) {
            int nx = x + DX[d], nz = z + DZ[d];
            if (!g.in(nx, y, nz)) continue;
            if (g.swimCell(nx, y, nz)) { relax(i, nx, y, nz, c + C_SWIM, SWIM); continue; }
            if (s16(nx, y, nz) >= 0 && s16(nx, y, nz) <= 9) { relax(i, nx, y, nz, c + C_SWIM, SWIM); continue; }
            // (out onto a bank one block up only with MCB_SWIMUP or swimUp: a live check saw the jump end 0.1-0.27 short of its top, but
            // 26.2's own player movement makes it from 2-4 deep water with a surface level of 0-3; thin flowing water, 6-7, does not)
            if ((SWIM_UP || swimUp || Grid.WATERMOVE && WaterSteer.swimsOut(gAt(true, i, x, y, z, 0))) && g.passable(x, y + 2, z) && s16(nx, y + 1, nz) == 0) relax(i, nx, y + 1, nz, c + C_SWIM + C_JUMP, SWIM);
            else if (WET_LID && mine != null && wetLid(i, x, y, z, nx, nz, c)) { }
            else if (swimUp && extra != null && mine != null) extra.side(this, i, x, y, z, nx, nz, c, true);
        }
    }

    /** GAP: nothing in the cell that would stop, catch, slow or hurt a player flying through it. */
    private boolean clear(int x, int y, int z) {
        if (PFCL) return clearPfc(x, y, z);
        return clearOld(x, y, z);
    }
    /** MCBX_PFCLEAR: clear with the grid bounds tested once and the scaffold memo read by index (not g.in twice and
     *  memoCell). Same reads in the same order, same memo writes; =check compares with clear worked out without the
     *  memo. */
    static final boolean PFCL = PerfSw.PFCLEAR != PerfSw.OFF, PFCL_CHECK = PerfSw.PFCLEAR == PerfSw.CHECK;
    private boolean clearPfc(int x, int y, int z) {
        int dx = x - gx0, dy = y - gy0, dz = z - gz0;
        boolean in = (dx | dy | dz) >= 0 && dx < gnx && dy < gny && dz < gnz;
        if (CLM && in && footOn) return clearM((dy * gnz + dz) * gnx + dx, x, y, z);
        boolean r;
        if (!in && y >= gy0) r = g.get(x, y, z) == 0;
        else {
            int s = g.get(x, y, z);
            r = StateInfo.walkThrough[s] && !StateInfo.scaffolding[s] && !StateInfo.climbable[s] && !StateInfo.cobweb[s] && !StateInfo.fluid[s]
                && !StateInfo.hazard[s] && StateInfo.doorEdges[s] == 0 && !StateInfo.closedGate[s] && StateInfo.rung[s] == 0;
            if (r && in) r = !(footOn ? scafMemo(memoAt((dy * gnz + dz) * gnx + dx), x, y, z) : isScaffold0(x, y, z));
        }
        if (PFCL_CHECK) clearCheck(x, y, z, r);
        return r;
    }
    // ------------------------------------------------------------------ MCBX_PFCLEARMEMO
    /** MCBX_PFCLEARMEMO (design /work/designs/planner5-clearmemo.md): clear() of a cell inside the grid answered once
     *  per cell and search (clMemo, stamped with footStamp like foot[]), the state test from one table built from the
     *  same nine StateInfo tables. The first ask reads the cell through Grid.get (recorded as before) and the scaffold
     *  memo exactly as clearPfc does. =check compares every answer with clear worked out without any memo. */
    static final boolean CLM = PerfSw.PFCLEARMEMO != PerfSw.OFF, CLM_CHECK = PerfSw.PFCLEARMEMO == PerfSw.CHECK;
    private int[] clMemo;
    private static boolean[] CLEAR_STATE;
    private static boolean[] clearStates() {
        boolean[] t = new boolean[StateInfo.N];
        for (int s = 0; s < t.length; s++)
            t[s] = StateInfo.walkThrough[s] && !StateInfo.scaffolding[s] && !StateInfo.climbable[s] && !StateInfo.cobweb[s] && !StateInfo.fluid[s]
                && !StateInfo.hazard[s] && StateInfo.doorEdges[s] == 0 && !StateInfo.closedGate[s] && StateInfo.rung[s] == 0;
        return CLEAR_STATE = t;
    }
    private boolean clearM(int i, int x, int y, int z) {
        if (clMemo == null) clMemo = new int[g.cur.length];
        int v = clMemo[i];
        boolean r;
        if ((v & 0xFFFF0000) == footStamp) r = (v & 1) != 0;
        else {
            boolean[] t = CLEAR_STATE == null ? clearStates() : CLEAR_STATE;
            int s = g.get(x, y, z);
            r = t[s] && !scafMemo(memoAt(i), x, y, z);
            clMemo[i] = footStamp | (r ? 1 : 0);
        }
        if (CLM_CHECK) clearCheck(x, y, z, r);
        return r;
    }

    /** isScaffold's memo for a memo cell i (>= 0) */
    private boolean scafMemo(int i, int x, int y, int z) {
        int v = foot[i];
        if ((v & K_SCAF) == 0) { v |= K_SCAF | (isScaffold0(x, y, z) ? F_SCAF : 0); foot[i] = v; }
        return (v & F_SCAF) != 0;
    }
    private void clearCheck(int x, int y, int z, boolean r) {
        boolean o;
        if (!g.in(x, y, z) && y >= g.y0) o = g.get(x, y, z) == 0;
        else { int s = g.get(x, y, z);
            o = StateInfo.walkThrough[s] && !StateInfo.scaffolding[s] && !StateInfo.climbable[s] && !StateInfo.cobweb[s] && !StateInfo.fluid[s]
                && !StateInfo.hazard[s] && StateInfo.doorEdges[s] == 0 && !StateInfo.closedGate[s] && StateInfo.rung[s] == 0 && !(g.in(x, y, z) && isScaffold0(x, y, z)); }
        if (o != r) throw new IllegalStateException("MCBX_PFCLEAR=check: clear " + x + "," + y + "," + z);
    }
    private boolean clearOld(int x, int y, int z) {
        if (!g.in(x, y, z) && y >= g.y0) return g.get(x, y, z) == 0;
        int s = g.get(x, y, z);
        return StateInfo.walkThrough[s] && !StateInfo.scaffolding[s] && !StateInfo.climbable[s] && !StateInfo.cobweb[s] && !StateInfo.fluid[s]
            && !StateInfo.hazard[s] && StateInfo.doorEdges[s] == 0 && !StateInfo.closedGate[s] && StateInfo.rung[s] == 0 && !(g.in(x, y, z) && isScaffold(x, y, z));
    }

    /** GAP: a fall down the column (x,z) from level `from` to where landing() ended ({@code land}) goes into lava, or ends on
     *  something that hurts (landing() tells neither: with MCB_LAVAGUARD lava is something solid to it, without it a floor to wade on). */
    private boolean burns(int x, int from, int z, int land) {
        int fy = land >> 2;
        for (int yy = from; yy >= fy; yy--) if (StateInfo.lava[g.get(x, yy, z)]) return true;
        return StateInfo.hazard[g.get(x, fy, z)];
    }

    /** GAP: the jumps from (x,y,z) (standing on a full floor, head room for a jump). For each direction, the columns
     *  beyond are open from the level of the landing (or the take-off, if higher) to three above the take-off; the first
     *  floor in the landing column at most one up and at most MAX_DOWN (and the fall limit) down. */
    private void gapMoves(int i, int x, int y, int z, int c) {
        int floor = g.get(x, y - 1, z);
        if (StateInfo.ice[floor] || StateInfo.machine[floor]) return;   // (slippery or bouncy: another jump)
        if (!virtualStand && !flatTop(floor) && !StateInfo.scaffolding[floor]) return;   // (stairs: the low half drops the bot before the edge)
        int maxDown = Gap.MAX_DOWN;
        if (maxFall16 < NO_FALL_LIMIT) maxDown = Math.min(maxDown, Math.max(0, (maxFall16 - 20) / 16));   // the jump adds 1.25 to the fall
        for (int d = 0; d < 4; d++) {
            int lowest = y - maxDown;   // the lowest level all the columns so far are open down to
            for (int L = 2; L <= Gap.MAX + 1; L++) {
                int jx = x + DX[d] * (L - 1), jz = z + DZ[d] * (L - 1);
                // column L-1 is a gap column: open from y+3 down, and not a floor anywhere from y+1 down to `lowest`
                if (!clear(jx, y + 3, jz) || !clear(jx, y + 2, jz) || !clear(jx, y + 1, jz) || s16(jx, y + 1, jz) >= 0) break;
                int b = y + 1;
                while (b - 1 >= lowest && clear(jx, b - 1, jz) && s16(jx, b - 1, jz) < 0) b--;
                if (b > y) break;     // a floor at the take-off level: not a gap (walking does it)
                // with fall damage on: a missed jump into this column must not hurt (its floor within a harmless fall)
                if (maxFall16 < NO_FALL_LIMIT) {
                    int land = landing(jx, b - 1, jz), fy = land >> 2;
                    if ((land & 3) == L_NONE || (y - fy) * 16 + 20 > maxFall16 || burns(jx, b - 1, jz, land)) break;
                }
                lowest = Math.max(lowest, b);
                // the landing column, L away
                int lx = x + DX[d] * L, lz = z + DZ[d] * L;
                if (!g.in(lx, y, lz) && !g.in(lx, y + 1, lz)) continue;
                if (!clear(lx, y + 3, lz) || !clear(lx, y + 2, lz)) continue;
                int ty = Integer.MIN_VALUE;
                for (int yy = y + 1; yy >= lowest; yy--) {
                    int sh = s16(lx, yy, lz);
                    if (sh == 0) { ty = yy; break; }
                    if (sh > 0 || !clear(lx, yy, lz)) break;
                }
                if (ty == Integer.MIN_VALUE || !g.in(lx, ty, lz) || !clear(lx, ty + 1, lz) || !clear(lx, ty, lz)) continue;
                int dy = ty - y;
                if (L - 1 > Gap.maxGap(dy)) continue;
                // with fall damage on: overshooting the landing block must not hurt either (the column beyond it)
                if (maxFall16 < NO_FALL_LIMIT) {
                    int ox = lx + DX[d], oz = lz + DZ[d];
                    int land = landing(ox, ty + 1, oz), fy = land >> 2;
                    if ((land & 3) == L_NONE || (y - fy) * 16 + 20 > maxFall16 || burns(ox, ty + 1, oz, land)) continue;
                }
                int lf = g.get(lx, ty - 1, lz);
                if (StateInfo.ice[lf] || StateInfo.machine[lf] || StateInfo.hazard[lf] || !(flatTop(lf) || StateInfo.scaffolding[lf])) continue;
                relax(i, lx, ty, lz, c + Gap.cost(L - 1, dy), GAP);
            }
        }
    }

    /**
     * Moves of a player on a ladder, feet at the bottom of ladder cell (x,y,z): up and down the ladder, off it onto a
     * floor beside it (at this level, or one up from the top rung), out of its lower end. A closed trapdoor over a
     * ladder counts as part of it (it is opened in passing and closed again).
     */
    private void ladderMoves(int i, int x, int y, int z, int c) {
        if (hangs(x, y + 1, z)) relax(i, x, y + 1, z, c + C_CLIMB + (g.rung(x, y + 1, z) == 3 ? C_GATE : 0), LADDER);
        boolean out = g.rung(x, y + 1, z) == 0 && g.passable(x, y + 1, z) && g.passable(x, y + 2, z);
        for (int d = 0; d < 4; d++) {
            int nx = x + DX[d], nz = z + DZ[d];
            if (doorway(x, y, z, d, nx, nz) == 0) {
                int hl = s16(nx, y, nz);
                if (hl >= 0 && hl <= 8) relax(i, nx, y, nz, c + C_WALK, LADDER);
            }
            if (out && s16(nx, y + 1, nz) == 0 && doorway(x, y + 1, z, d, nx, nz) == 0) relax(i, nx, y + 1, nz, c + C_CLIMB + C_WALK, LADDER);
        }
        if (g.rung(x, y - 1, z) != 3 && hangs(x, y - 1, z)) { relax(i, x, y - 1, z, c + C_DESCEND, LADDER); return; }
        for (int ty = y - 1; ty >= g.y0; ty--) {
            if (s16(x, ty, z) >= 0) { if ((y - ty) * 16 - s16(x, ty, z) <= maxFall16 && !lavaDown(x, y - 1, ty + 1, z)) relax(i, x, ty, z, c + C_DROP + (y - ty) / 2, LADDER); break; }
            if (g.rung(x, ty, z) != 3 && hangs(x, ty, z)) { if (!lavaDown(x, y - 1, ty + 1, z)) relax(i, x, ty, z, c + C_DESCEND * (y - ty) + (SHAFT_SAFE && (y - ty - 1) * 16 > maxFall16 ? SHAFT_DEEP : 0), LADDER); break; }
            if (!g.passable(x, ty, z)) break;
        }
    }

    /** CARPET_DOOR (MCB_CARPETDOOR, on): a door is walked through from and onto a floor up to 3/16 high too (carpet, a thin layer of snow), as high as a
     *  body still fits under the lintel. With a level floor only, a carpeted room with a closed door had no way out (ea71f9f5: 33,000 missing). */
    static final int DOOR_RISE = "off".equals(System.getenv("MCB_CARPETDOOR")) ? 0 : 3;
    static boolean lowFloor(int h) { return h >= 0 && h <= DOOR_RISE; }

    /**
     * What stands between cell (x,y,z) and its neighbour in direction d for someone walking across on the level:
     * 0 nothing, 1 a door leaf or closed gate that can be opened by hand, -1 one that cannot.
     */
    private int doorway(int x, int y, int z, int d, int nx, int nz) {
        // (the usual case, remembered per cell and search: no door or gate in either column)
        if (footOn && doorFree(x, y, z) && doorFree(nx, y, nz)) {
            if (FOOT_CHECK && doorway0(x, y, z, d, nx, nz) != 0) throw footDiff("doorway ", x, y, z);
            return 0;
        }
        return doorway0(x, y, z, d, nx, nz);
    }

    private int doorway0(int x, int y, int z, int d, int nx, int nz) {
        int r = 0;
        for (int k = 0; k < 4; k++) {
            int s = k < 2 ? g.get(x, y + k, z) : g.get(nx, y + k - 2, nz);
            int bit = k < 2 ? d : d ^ 1;
            boolean blocks = (StateInfo.doorEdges[s] >> bit & 1) != 0 || (k == 2 && StateInfo.closedGate[s]);
            if (!blocks) continue;
            if (!StateInfo.handDoor[s]) return -1;
            r = 1;
        }
        return r;
    }

    /** Room for the head in column (x,z) for a body whose feet are h/16 above the bottom of cell y (it is 1.8 high). */
    private boolean headClear(int x, int y, int z, int h) {
        if (h + 29 <= 32) return true;
        int s2 = g.get(x, y + 2, z);
        return StateInfo.walkThrough[s2] || 32 + StateInfo.anyBottom[s2] >= h + 29;
    }

    /** Can a scaffolding block be put into (x,y,z) by someone standing there: on a column, or on a solid, level floor. */
    private boolean towerBase(int x, int y, int z) {
        int below = g.get(x, y - 1, z);
        if (StateInfo.scaffolding[below]) return true;
        if (!StateInfo.sturdyTop[below]) return false;
        // under a gate, open or shut, no first piece goes in: the eye is inside the gate's cell and the click down hits the
        // gate. (An iron farm: planned again for every piece of the clean-up, 38 scaffolds stayed.)
        if (StateInfo.fenceGate[g.get(x, y + 1, z)]) return false;
        return !(g.in(x, y - 1, z) && scafHas(g.idx(x, y - 1, z)));
    }

    /** A block one can put another block on top of and stand on: full, level top face. */
    public static boolean flatTop(int state) {
        if (StateInfo.fullCube[state]) return true;
        if (StateInfo.colTop[state] != 16 || StateInfo.anyTop[state] != 16 || StateInfo.interactive[state]) return false;
        float[] b = Ray.outline(state);
        for (int k = 0; k < b.length; k += 6) if (b[k + 4] == 1f && b[k] == 0f && b[k + 2] == 0f && b[k + 3] == 1f && b[k + 5] == 1f) return true;
        return false;
    }

    /** MCB_THINUP: a loose block under the own feet from the top of a pane or bars too. Without it a bot on such a top, with nothing to walk or drop to, was shut in
     *  with a full bag (fbaaa74e in the simulator, course 203: there to the end, 3,016 temporary blocks left). */
    static final boolean THIN_UP = Sw.env("MCB_THINUP") != null;
    /** MCB_HANGUP: on the bottom plate of a scaffolding piece that hangs (feet 2/16 up) the bot rises inside it as in any other. Without it there was no move at all from there, and with
     *  the walkway behind it gone it stood in the last piece to the end (0df71629 in the simulator: 7,080 pieces left). */
    static final boolean HANG_UP = Sw.env("MCB_HANGUP") != null;
    private static boolean[] THIN;
    /** (MCB_THINUP, MCB_THINCATCH) A block with a thin top of full height in the middle of its cell, that hangs on nothing: a pane, bars, an upright chain or rod.
     *  It carries a body in the middle of the cell, and a click on its top puts a block there. */
    static boolean thinTop(int s) {
        if (THIN == null) {
            boolean[] n = new boolean[StateInfo.outline.length];
            for (int k = 0; k < n.length; k++) {
                float[] b = StateInfo.outline[k];
                if (b == null || StateInfo.colTop[k] != 16 || StateInfo.anyTop[k] != 16 || StateInfo.interactive[k] || StateInfo.walkThrough[k] || StateInfo.scaffolding[k] || flatTop(k)) continue;
                for (int j = 0; j + 5 < b.length; j += 6) n[k] |= b[j + 4] == 1f && b[j] <= 0.4376f && b[j + 2] <= 0.4376f && b[j + 3] >= 0.5624f && b[j + 5] >= 0.5624f;
            }
            THIN = n;
        }
        return s >= 0 && s < THIN.length && THIN[s];
    }

    /** Break the one or two blocks in the way at feet and head height and walk on, if there is a floor to stand on. */
    /** Breaking while afloat takes 5 times as long. */
    static final int WET_BREAK = 5;

    /** MCB_MINEHEAD: stepping from a floor inside the cell (soul sand, a slab: h/16 up) the head reaches into the third cell beside: that
     *  one is broken too, also when it is the only one in the way. Before, the bot broke the two, stood before the third and had no way. */
    static final boolean MINE_HEAD = Sw.env("MCB_MINEHEAD") != null;
    private boolean mineThrough(int from, int x, int y, int z, int c, int h) {
        if (!g.in(x, y, z)) return false;
        int below = g.get(x, y - 1, z);
        if (StateInfo.colTop[below] != 16 || StateInfo.anyTop[below] != 16) return false;
        int cost = 0;
        for (int yy = y; yy <= y + 1; yy++) {
            if (g.passable(x, yy, z)) continue;
            int t = mineAt(x, yy, z);
            if (t < 0) return false;
            cost += t + mineCost;
        }
        if (MINE_HEAD && !headClear(x, y, z, h)) {
            int t = g.in(x, y + 2, z) ? mineAt(x, y + 2, z) : -1;
            if (t < 0) return false;
            cost += t + mineCost;
        }
        if (cost == 0) return false;
        relax(from, x, y, z, c + C_WALK + cost, MINE);
        return true;
    }


    /** SNOW (MCB_SNOWDIG): steps into column (nx,nz) beside (x,y,z) that break powder snow (see SNOW). True if the column
     *  holds powder snow at feet or head height or in its floor (then nothing else is offered there). */
    private boolean snowMoves(int i, int x, int y, int z, int nx, int nz, int c, boolean floorTower, CellRule scaffoldOk) {
        if (!g.in(nx, y - 1, nz) || !g.in(nx, y + 1, nz)) return false;
        int a = g.get(nx, y, nz), b = g.get(nx, y + 1, nz), fl = g.get(nx, y - 1, nz);
        boolean pa = StateInfo.powder[a], pb = StateInfo.powder[b], pf = StateInfo.powder[fl];
        if (!pa && !pb && !pf) {
            // up one: a solid block in the feet cell beside, powder snow above it (and maybe over the own head) dug out first
            if (g.passable(nx, y, nz) || !g.in(nx, y + 2, nz)) return false;
            int c1 = g.get(nx, y + 2, nz), own = g.get(x, y + 2, z);
            boolean p1 = StateInfo.powder[c1], po = StateInfo.powder[own];
            if (!pb && !p1) return false;
            if (!(pb || (g.passable(nx, y + 1, nz) && !StateInfo.hazard[b])) || !(p1 || (g.passable(nx, y + 2, nz) && !StateInfo.hazard[c1]))) return false;
            if (!(po || g.passable(x, y + 2, z))) return false;
            if (Grid.colTopS(a) != 16 || Grid.anyTopS(a) != 16 || StateInfo.hazard[a] || StateInfo.interactive[a]) return false;
            if ((pb && underBox(nx, y + 1, nz)) || (p1 && underBox(nx, y + 2, nz)) || (po && underBox(x, y + 2, z))) return true;
            if (Grid.LAVA_MARGIN && g.lavaNear(nx, y + 1, nz)) return false;
            relax(i, nx, y + 1, nz, c + C_JUMP + ((pb ? 1 : 0) + (p1 ? 1 : 0) + (po ? 1 : 0)) * C_SNOW, SNOW);
            return true;
        }
        if (!(pa || (g.passable(nx, y, nz) && !StateInfo.hazard[a])) || !(pb || (g.passable(nx, y + 1, nz) && !StateInfo.hazard[b]))) return false;
        if (StateInfo.fluid[a] || StateInfo.fluid[b]) return false;
        // (powder snow under the build's footprint, below its floor, stays: it carries the bottom layer's blocks while
        // they are put on, and a tunnel there leaves holes under the build)
        if ((pa && underBox(nx, y, nz)) || (pb && underBox(nx, y + 1, nz))) return pf || pa || pb;
        int n = (pa ? 1 : 0) + (pb ? 1 : 0);
        if (!pf) {
            // walk in on the solid floor once feet and head are dug free
            if (Grid.colTopS(fl) != 16 || Grid.anyTopS(fl) != 16 || StateInfo.hazard[fl]) return false;
            if (Grid.LAVA_MARGIN && g.lavaNear(nx, y, nz)) return false;
            relax(i, nx, y, nz, c + C_WALK + n * C_SNOW, SNOW);
            return true;
        }
        // over it: the floor cell's powder snow broken and a loose block put there (a bridge step)
        if (underBox(nx, y - 1, nz)) return true;
        if (scaffoldOk != null && !floorTower && (virtualStand || Ray.fullOutline(g.get(x, y - 1, z))) && scaffoldOk.ok(nx, y - 1, nz))
            relax(i, nx, y, nz, c + C_BRIDGE + scaffoldPenalty + (n + 1) * C_SNOW, BRIDGE);
        // into it: dug out from the head down to the first solid floor, and a drop in
        if (!virtualStand) {
            for (int ty = y - 1; ty >= g.y0 && y - ty <= 8; ty--) {
                int s = g.get(nx, ty, nz);
                if (StateInfo.powder[s]) { if (underBox(nx, ty, nz)) break; n++; continue; }
                if (s == 0) continue;
                if (Grid.colTopS(s) != 16 || Grid.anyTopS(s) != 16 || StateInfo.hazard[s] || StateInfo.fluid[s]) break;
                if ((y - ty - 1) * 16 > maxFall16) break;
                if (Grid.LAVA_MARGIN && g.lavaNear(nx, ty + 1, nz)) break;
                relax(i, nx, ty + 1, nz, c + C_DROP + (y - ty) / 2 + n * C_SNOW + C_SNOWPIT, SNOW);
                break;
            }
        }
        return true;
    }

    /** SNOW: a cell under the build box's footprint, below its floor. */
    private boolean underBox(int x, int y, int z) {
        return y < g.oy && x >= g.ox && x < g.ox + g.sx && z >= g.oz && z < g.oz + g.sz;
    }

    /** The two cells of column (x,z) at feet and head height hold nothing but scaffolding (at least one block of it) and there is a floor. */
    private boolean clearable(int x, int y, int z) {
        boolean s0 = isScaffold(x, y, z), s1 = isScaffold(x, y + 1, z);
        if (!s0 && !s1) return false;
        if (!(s0 || g.passable(x, y, z)) || !(s1 || g.passable(x, y + 1, z))) return false;
        int below = g.get(x, y - 1, z);
        return Grid.colTopS(below) == 16 && Grid.anyTopS(below) == 16;
    }

    /** WALK_WAY (Rust `wing_dist`): through how many pieces put out sideways does the piece under search node i hang on a
     *  column that stands on something (the game's `distance` of that piece, real or still to be put)? */
    /** STILT / WINGS: a free stilt - the cell under a walkway piece holds a block with a sturdy top (a block of the build):
     *  that piece is distance 0 (ScaffoldingBlock.getDistance). Only with the stilt switch (else as before). */
    public boolean freeStilts;
    private int wingDist(int i) {
        int d = 0;
        while (true) {
            int par = parent[i], h = how[i];
            if (par >= 0 && (h == WING || h == STILT)) {
                if (freeStilts && StateInfo.sturdyTop[g.get(g.xOf(i), g.yOf(i) - 2, g.zOf(i))]) return d;
                d++;
                if (h == STILT) return d;
                i = par; continue;
            }
            if (par >= 0 && h == TOWER) { i = par; continue; }
            int b = g.get(g.xOf(i), g.yOf(i) - 1, g.zOf(i));
            if (StateInfo.scaffolding[b]) d += Grid.scafDistance(b);
            return d;
        }
    }

    private void build(int goal) {
        int n = 0;
        for (int i = goal; i >= 0; i = parent[i]) n++;
        if (path.length < n * 3) { path = new int[n * 3 + 48]; move = new byte[n + 16]; }
        length = n;
        int k = n - 1;
        for (int i = goal; i >= 0; i = parent[i], k--) {
            path[k * 3] = g.xOf(i); path[k * 3 + 1] = g.yOf(i); path[k * 3 + 2] = g.zOf(i);
            move[k] = how[i];
            if (how[i] == PILLAR || how[i] == BRIDGE) scaffoldMoves++;
            if (how[i] == TOWER || how[i] == WING || how[i] == STILT) towerMoves++;
            if (how[i] == STILT) scaffoldMoves++;
            if (how[i] == GAP) gapMoves++;
        }
    }
}
