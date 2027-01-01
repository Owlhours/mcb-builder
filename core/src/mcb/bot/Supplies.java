package mcb.bot;

import mcb.build.ItemInfo;
import mcb.game.Stack;
import mcb.game.SlotClick;
import mcb.game.Hit;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.game.Client;
import mcb.game.Oracle;

/** Trips to the supply chests: what to carry for the work ahead, what to put back, in which order to fetch. */
abstract class Supplies extends Scaffolds {
    /** MCB_DOWNNOW: see restock. */
    static final boolean BAN_LIFT = Sw.env("MCB_BANLIFT") != null;
    static final boolean DOWN_NOW = Sw.env("MCB_DOWNNOW") != null;
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet downNowTried = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
    abstract boolean blockDownStrand();
    abstract boolean walkTo(int x, int y, int z, int maxExpand);
    /** (MCB_DOWNNOW) The nearest cell to stand on, over steps of one block at most, with an open side that blockDown can step out to, or null; 4000 cells are looked at. */
    private int[] openEdge() {
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        it.unimi.dsi.fastutil.longs.LongOpenHashSet seen = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        q.add(new int[] {cx(), cy(), cz()}); seen.add(mcb.game.Pos.pack(cx(), cy(), cz()));
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!q.isEmpty()) {
            int[] p = q.poll();
            int x = p[0], y = p[1], z = p[2];
            for (int[] d : dirs) {
                int nx = x + d[0], nz = z + d[1];
                if (StateInfo.fullCube[g.get(x, y - 1, z)] && y > g.oy + 3 && StateInfo.air[g.get(nx, y - 1, nz)] && StateInfo.air[g.get(nx, y - 2, nz)]
                    && StateInfo.walkThrough[g.get(nx, y, nz)] && StateInfo.walkThrough[g.get(nx, y + 1, nz)]) return p;
                for (int ny : new int[] {y, y - 1, y + 1}) {
                    if (seen.size() < 4000 && g.in(nx, ny, nz) && g.stand16(nx, ny, nz) >= 0 && (ny <= y || StateInfo.walkThrough[g.get(x, y + 2, z)])
                        && (ny >= y || StateInfo.walkThrough[g.get(nx, y + 1, nz)]) && seen.add(mcb.game.Pos.pack(nx, ny, nz))) q.add(new int[] {nx, ny, nz});
                }
            }
        }
        return null;
    }
    /** MCB_DOWNNOW: during the build or the clean-up, high up, with loose blocks in the bag: down with them (MCB_BLOCKDOWN), once per cell. True: it stands lower now. */
    @Override boolean downNow() {
        if (!DOWN_NOW || !BLOCK_DOWN || c.dead() || !c.onGround() || cy() <= g.oy + 3 || count(scaffoldItem) < 2) return false;
        int from = cy();
        if (!downNowTried.add(mcb.game.Pos.pack(cx(), cy(), cz()))) return false;
        if (blockDownStrand() && cy() < from) return true;
        // (no open side near here, at this height: the nearest one on the ground it can walk on, over steps up and down)
        int[] e = openEdge();
        if (e == null || e[0] == cx() && e[1] == cy() && e[2] == cz() || !walkTo(e[0], e[1], e[2], 20000)) return false;
        from = cy();
        return blockDownStrand() && cy() < from;
    }
    static final boolean OWN_DROPS = Sw.env("MCB_OWNDROPS") != null;
    /** (FLOOD_SEAL) Builder.unstrand. */
    boolean unstrand() { return false; }
    /** (survival env) Items the bot carries for itself (tools, food, the kit): never put back into a chest to make room. */
    public final java.util.Set<Integer> keep = new java.util.HashSet<>();
    /** (Client) How many of an item were the player's own before the build, beyond what it uses: no put-back goes below that. Empty elsewhere. */
    public final Map<Integer, Integer> theirs = new java.util.HashMap<>();

    /** So much of the dirt carried at the start stays too, though it is a temporary block: bots farm on it on the road. */
    static final int OWN_DIRT = 32;

    /** What is carried now is the player's own but for what the build still needs ({@code uses}) and the temporary blocks (of dirt: all but {@link #OWN_DIRT}). */
    public Map<Integer, Integer> ownNow(Map<Integer, Integer> uses) {
        Map<Integer, Integer> m = new java.util.HashMap<>();
        for (int inv = 0; inv < 36; inv++) { Stack st = c.inventorySlot(inv); if (!st.isEmpty() && (!isLoose(st.getItem()) || isDirt(st.getItem())) && st.getItem() != towerItem) m.merge(st.getItem(), st.getCount(), Integer::sum); }
        m.replaceAll((it, n) -> isLoose(it) ? Math.min(OWN_DIRT, n - uses.getOrDefault(it, 0)) : n - uses.getOrDefault(it, 0));
        m.values().removeIf(n -> n <= 0);
        return m;
    }

    private static boolean isDirt(int it) { return "dirt".equals(ItemInfo.name(it)); }

    /** This stack never goes into a chest: a shulker box, one with a name or contents of its own, or too few of the player's own would be left. */
    private boolean stays(int inv) {
        Stack st = c.inventorySlot(inv);
        int it = st.getItem();
        if (theirs.isEmpty() && keep.isEmpty()) return false;
        return keep.contains(it) || !c.plainInventory(inv) || ItemInfo.name(it).endsWith("shulker_box") || c.count(it) - st.getCount() < theirs.getOrDefault(it, 0);
    }

    /** The slots a build can work with: those that are empty, and those whose stack may be used or put away. */
    public int roomToWork(Map<Integer, Integer> uses) {
        int n = 0;
        Map<Integer, Integer> held = new java.util.HashMap<>();
        for (int inv = 0; inv < 36; inv++) {
            Stack st = c.inventorySlot(inv);
            int it = st.getItem();
            if (st.isEmpty()) { n++; continue; }
            if ((isLoose(it) || it == towerItem) && !theirs.containsKey(it)) { n++; continue; }
            if (c.ownTool(inv) || ownFood(it, uses) || !c.plainInventory(inv) || ItemInfo.name(it).endsWith("shulker_box") || keep.contains(it)) continue;
            int before = theirs.getOrDefault(it, 0), had = held.getOrDefault(it, 0);
            held.put(it, had + st.getCount());
            if (had >= before) n++;
        }
        return n;
    }
    Supplies(Client c, Grid g, Site site, Oracle oracle, Rules rules) { super(c, g, site, oracle, rules); }

    int scaffoldTrips, towerTrips, chestLogs;

    int missingNow(Map<Integer, Integer> need, int it) {
        Integer n = need.get(it);
        return n == null ? 0 : n - count(it);
    }

    /** (Registered containers) How far round the bot dropped temporary blocks are looked for. */
    static final double COLLECT_R = 12;
    /** (hugefix: DROPWATCH widens it for its sweeps) */
    double collectR = COLLECT_R;
    long lastCollect = Long.MIN_VALUE / 2;
    public long collectWalks, collected;
    final it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap collectFailed = new it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap();

    /** Inventory slots that the temporary blocks still to be taken on this trip need (those to be had). */
    int tempSlotsWanted(Map<Integer, Integer> need) {
        int n = 0;
        for (var e : need.entrySet()) {
            int it = e.getKey();
            if (!(isLoose(it) || it == towerItem) || inDepot(it) == 0) continue;
            int m = e.getValue() - count(it);
            if (m > 0) n += (Math.min(m, inDepot(it)) + ItemInfo.maxStack(it) - 1) / ItemInfo.maxStack(it);
        }
        return n;
    }

    public long swapsIn;

    /** (Client) The inventory is full and this chest has no room either (the build material fills it): the temporary
     *  blocks in slot s change places with the carried stack least wanted - one not needed at all first - through the
     *  cursor. The chest's contents are read off the screen afterwards. */
    boolean swapIn(Site.Stock s, Map<Integer, Integer> need) {
        int victim = -1; long worst = Long.MIN_VALUE;
        for (int inv = 0; inv < 36; inv++) {
            Stack st = c.inventorySlot(inv);
            if (st.isEmpty() || isLoose(st.getItem()) || st.getItem() == towerItem || st.getItem() == mustFetch) continue;
            int it = st.getItem();
            if (keepItem(it) || stays(inv) || c.ownTool(inv) || ownFood(it, need)) continue;   // (as in restock0Impl)
            long left = need.containsKey(it) ? Math.max(0, need.get(it) - (count(it) - st.getCount())) : 0;
            // what is carried beyond the need first, then the least needed
            long score = left <= 0 ? 1_000_000L + st.getCount() : -left;
            if (score > worst) { worst = score; victim = inv; }
        }
        if (victim < 0) return false;
        int menuSlot = invSlot(victim);
        if (menuSlot >= c.menuSize()) return false;
        int before = count(s.item);
        c.clickSlot(menuSlot, 0, SlotClick.PICKUP); tick();
        c.clickSlot(s.slot, 0, SlotClick.PICKUP); tick();
        c.clickSlot(menuSlot, 0, SlotClick.PICKUP); tick();
        if (!c.cursor().isEmpty()) { c.clickSlot(s.slot, 0, SlotClick.PICKUP); tick(); }
        if (verbose) log("swapped " + s.item + " in for slot " + victim + ": now " + count(s.item) + " (was " + before + ")");
        return count(s.item) > before;
    }

    boolean isLoose(int it) {
        if (it == scaffoldItem) return true;
        for (int st : looseStates) if (StateInfo.item[st] == it) return true;
        return false;
    }
    /** (the player's own tools) the temporary blocks are worth getting back too */
    @Override protected boolean wantBack(int x, int y, int z, int state) { return super.wantBack(x, y, z, state) || isLoose(StateInfo.item[state]); }

    /** THRIFT (client sites; threshold MCB_THRIFT_MIN, default 160): the loose temporary blocks
     *  the bot still has - carried and in the containers - are fewer than THRIFT_MIN. From then on what its breaking
     *  drops is picked up whenever there is room, not only once it carries fewer than 16: lying about, it vanishes
     *  after five minutes, and on tall builds that was a third of the 320 the bench gives. Builds that never run low
     *  never get here. */
    static final int THRIFT_MIN = Integer.parseInt(System.getenv().getOrDefault("MCB_THRIFT_MIN", "160"));

    /** PICKUP (threshold MCB_PICKUP_MIN, default 1000): the temporary blocks the bot has in all -
     *  loose blocks and scaffolding, carried and in the supplies - are fewer than PICKUP_MIN, so the supply is finite and
     *  what its breaking drops is worth picking up again. A depot whose chests hold only that few (a capped depot: the
     *  stand-in for the client's ~320 temporary blocks) is then treated as the client treats its registered containers:
     *  their real counts are used (looseInStock, thrifty, reclaimLoose, collectDrops) instead of "always plenty". And on
     *  any site, its own drops lying close by are picked up whenever it has room for them (collectDrops), not only once
     *  it runs low (THRIFT: fewer than 160): left lying they despawn after 6000 ticks. A plentiful depot never gets here
     *  (latched once found: a depot is not refilled), so nothing changes there. */
    static final int PICKUP_MIN = Integer.parseInt(System.getenv().getOrDefault("MCB_PICKUP_MIN", "1000"));
    private boolean pickupLatched;
    public long pickupCollects;
    /** (pickup experiment, counts) collectDrops: throttled, on rope, in the air, nothing wanted, none lying, none takeable, done */
    public final long[] pickWhy = new long[7];

    /** Are the temporary blocks to be had few enough to count (see PICKUP)? Client sites: always (as before). */
    static final boolean FULLBAG = Sw.env("MCB_FULLBAG") != null;
    /**
     * MCB_FULLBAG. The bag is full, no stack of this item in it has room, and nothing carried would make way for it: every stack of the list was clicked all the same, a tick each, and all
     * that come after it again for each of them (27 stacks of stone in the bag, 20 chests: 25,600 ticks for one block).
     */
    private boolean noRoomFor(int item, Map<Integer, Integer> need, List<Integer> order) {
        if (!FULLBAG || freeSlots() > 0) return false;
        if (finiteSupply() && (isLoose(item) || item == towerItem)) return false;   // (swapIn)
        int rank = order.indexOf(item);
        for (int inv = 0; inv < 36; inv++) {
            Stack st = c.inventorySlot(inv);
            int it = st.getItem();
            if (it == item) { if (st.getCount() < ItemInfo.maxStack(item)) return false; continue; }
            if (rank >= Tune.URGENT || it == scaffoldItem || it == towerItem || keepItem(it) || stays(inv) || c.ownTool(inv) || ownFood(it, need)) continue;
            int pr = order.indexOf(it);
            if (pr < 0 || pr > rank) return false;
        }
        return true;
    }
    boolean finiteSupply() {
        if (!depot) return true;
        if (pickupLatched) return true;
        long n = looseCarried() + inDepot(scaffoldItem) + count(towerItem) + inDepot(towerItem);
        return pickupLatched = n < PICKUP_MIN;
    }

    /** PICKUP: drops of temporary blocks are picked up whenever there is room (see PICKUP). */
    /** PICKUP: items walked to in one go (was 8: a long way taken in drops more than that) - MCB_PICK_ROUNDS */
    static final int PICK_ROUNDS = Integer.parseInt(System.getenv().getOrDefault("MCB_PICK_ROUNDS", "48"));
    static final int PICK_CLIMB_MIN = Integer.parseInt(System.getenv().getOrDefault("MCB_PICK_CLIMB_MIN", "1"));
    public long pickClimbs;
    /** Own drops (loose blocks, scaffolding) lying within 2 blocks of (x, y, z) at the same level, from a lyingItems list. */
    int lyingAt(int[] li, int x, int y, int z) {
        int n = 0;
        for (int k = 0; k + 4 < li.length; k += 5)
            if ((isLoose(li[k + 3]) || li[k + 3] == towerItem) && li[k + 1] == y && Math.abs(li[k] - x) <= 2 && Math.abs(li[k + 2] - z) <= 2) n += li[k + 4];
        return n;
    }
    static final int PICK_ROOM = Integer.parseInt(System.getenv().getOrDefault("MCB_PICK_ROOM", "4"));

    boolean pickupMode() { return finiteSupply() && freeSlots() > 0; }

    boolean thrifty() {
        if (!finiteSupply()) return false;
        int n = looseCarried();
        if (looseStates.length == 0) n += inDepot(scaffoldItem);
        else for (int k = 0; k < looseStates.length; k++) {
            int it = StateInfo.item[looseStates[k]];
            boolean seen = false;
            for (int j = 0; j < k && !seen; j++) seen = StateInfo.item[looseStates[j]] == it;
            if (!seen) n += inDepot(it);
        }
        return n < THRIFT_MIN;
    }

    int looseCarried() {
        if (looseStates.length == 0) return count(scaffoldItem);
        int n = 0;
        for (int st : looseStates) n += count(StateInfo.item[st]);
        return n;
    }

    /**
     * (Registered containers, on a real server: what the bot breaks drops) Short of temporary blocks: the loose blocks
     * and scaffolding lying round about - its own, broken on the way - are walked over and picked up, nearest first,
     * before they vanish (a route without new temporary blocks or breaking anything). True if it got any.
     */
    boolean looseInStock() {
        if (!finiteSupply() || inDepot(scaffoldItem) > 0) return true;
        for (int st : looseStates) if (inDepot(StateInfo.item[st]) > 0) return true;
        return false;
    }

    /** Client: when the loose blocks run low and the chests have none left, the bot takes back temporary loose blocks
     *  that stand in the build from earlier (pieces of ways it could not take down at the time) - first those within
     *  reach, then the nearest one it can walk to - except a block its way back to the chests needs. What drops is
     *  picked up (collectDrops). */
    long lastReclaim;
    public long reclaimed;

    /** MCB_NSNKEEP: picking up, reclaiming and restocking give {@link #noScaffoldNav} back as they found it. Without it the first drop picked
     *  up in a pass that must not put anything up (the last clean-up and mending, BOUND) allowed new pieces for the rest of that pass. */
    static final boolean NSN_KEEP = Sw.env("MCB_NSNKEEP") != null;
    boolean nsnKeep = NSN_KEEP;

    boolean reclaimLoose() {
        if (!finiteSupply() || ticks - lastReclaim < 200 || !rope.isEmpty() || !c.onGround() || cleaning) return false;
        if (looseCarried() >= 16 || looseInStock()) return false;
        lastReclaim = ticks;
        String old = enter("reclaim");
        int got = 0;
        try {
            boolean open = wayOut(cx(), cy(), cz());
            int x = cx(), y = cy(), z = cz();
            var e = c.eye();
            for (int dy = 5; dy >= -4; dy--) for (int dz = -4; dz <= 4; dz++) for (int dx = -4; dx <= 4; dx++) {
                int tx = x + dx, ty = y + dy, tz = z + dz;
                if (!g.in(tx, ty, tz) || (dx == 0 && dz == 0 && dy <= -1)) continue;
                int si = g.idx(tx, ty, tz);
                if (!scaffold.contains(si) || StateInfo.scaffolding[g.cur[si]] || !isLoose(StateInfo.item[g.cur[si]])) continue;
                if (open && cutsOff(si)) continue;
                if (findBreak(tx, ty, tz, e.x, e.y, e.z, click) && breakBlock(tx, ty, tz, click.ax, click.ay, click.az, Math.max(80, breakTicks(g.get(tx, ty, tz))))) {
                    got++;
                    if (!c.onGround()) settle();
                    e = c.eye();
                }
            }
            if (got == 0) {
                // nothing within reach: the nearest one it can get at (by walking: no new temporary blocks for it)
                int best = -1; long bd = Long.MAX_VALUE;
                for (int i : scaffold) {
                    if (StateInfo.scaffolding[g.cur[i]] || !isLoose(StateInfo.item[g.cur[i]]) || reclaimFailed.contains(i)) continue;
                    long d = Math.abs(g.xOf(i) - x) + Math.abs(g.yOf(i) - y) * 2L + Math.abs(g.zOf(i) - z);
                    if (d < bd && d <= 48) { bd = d; best = i; }
                }
                if (best >= 0) {
                    boolean ok;
                    boolean nsn = nsnKeep && noScaffoldNav;
                    noScaffoldNav = true;
                    try { ok = removeScaffold(best); } finally { noScaffoldNav = nsn; }
                    if (ok) got++; else reclaimFailed.add(best);
                }
            }
        } finally { activity = old; }
        reclaimed += got;
        if (got > 0) { lastCollect = 0; collectDrops(); }
        return got > 0;
    }
    final it.unimi.dsi.fastutil.ints.IntOpenHashSet reclaimFailed = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();

    /** Would the bot, with the block in cell gone, have no way back to the chests from where it stands? */
    boolean cutsOff(int cell) {
        char was = g.cur[cell];
        g.cur[cell] = 0;
        boolean usableWas = witnessUsable, learnWas = witnessLearn;
        witnessUsable = false; witnessLearn = false;
        try { return !wayOut(cx(), cy(), cz()); }
        finally { witnessUsable = usableWas; witnessLearn = learnWas; g.cur[cell] = was; }
    }

    boolean collectDrops() { return collectDrops(ItemInfo.NONE); }

    // ---- MCB_PICKPAYS (see PickPays)
    /** Cells placed, and to be placed in all. */
    abstract long cellsDone();
    abstract long cellsInAll();
    /** Ticks of walks to dropped pieces: before the build stood, after. */
    public final long[] pickTicks = new long[2];
    /** The steps a dropped piece is worth now: {loose blocks, scaffolding}. */
    int[] pickSteps() {
        if (!PickPays.ON) return new int[] {PickPays.ANY, PickPays.ANY};
        long done = cellsDone(), left = cellsInAll() - done, loose = looseCarried(), tower = count(towerItem);
        // (no way to the containers: what is carried is all there is)
        if (!stranded) {
            if (looseStates.length == 0) loose += inDepot(scaffoldItem); else for (int st : looseStates) loose += inDepot(StateInfo.item[st]);
            tower += inDepot(towerItem);
        }
        boolean clean = mainDone || cleaning;
        return new int[] {
            PickPays.stepsFor(loose, PickPays.needFor(scaffoldPlaced - nTowerBlocks, done, left, scaffold.size(), clean)),
            PickPays.stepsFor(tower, PickPays.needFor(nTowerBlocks, done, left, scaffold.size(), clean)) };
    }
    /** Is a dropped piece at (x, y, z) within so many steps? A level counts three: what lies below is climbed back from. */
    private boolean pickNear(int steps, int x, int y, int z) { return steps == PickPays.ANY || Math.abs(x - cx()) + Math.abs(z - cz()) + 3 * Math.abs(y - cy()) <= steps; }
    /** Is the way just found worth it (and for a way that puts pieces up: no more than the lie that lie there)? */
    private boolean pickPays(int steps, int lie) {
        if (!PickPays.ON) return true;
        return nav.scaffoldMoves + nav.towerMoves <= (steps == PickPays.ANY ? lie : 0) && (steps == PickPays.ANY || nav.length - 1 <= 2L * steps);
    }

    /** ... and (want: a build block none of which is carried or in the containers any more) what of it lies about -
     *  build blocks the bot broke (taken up again, or mined through) drop like any other. */
    boolean collectDrops(int want) { return collectDrops(want, false); }

    /** PICKUP: right after the bot took pieces down - what they dropped lies by it now; not held back by the 100-tick pause. */
    void undoPick() {
        long t0 = ticks;
        try { undoPickImpl(); } finally { pickTicks[mainDone ? 1 : 0] += ticks - t0; }
    }
    private void undoPickImpl() {
        if (!finiteSupply() || !c.onGround() || cy() - g.oy < 3) return;
        int before = looseCarried() + count(towerItem);
        String old = enter("collect");
        boolean nsn = noScaffoldNav;
        noScaffoldNav = true;
        int[] worth = pickSteps();
        try {
            for (int round = 0; round < 12; round++) {
                int[] li = c.lyingItems(UNDO_PICK_R);
                int best = -1; double bd = Double.MAX_VALUE;
                for (int k = 0; k + 4 < li.length; k += 5) {
                    int it = li[k + 3];
                    if (!isLoose(it) && it != towerItem) continue;
                    int x = li[k], y = li[k + 1], z = li[k + 2];
                    if (!g.in(x, y, z) || Math.abs(y - cy()) > 2 || (cx() == x && cy() == y && cz() == z)) continue;
                    if (Nav.streamBeside(g, x, y, z)) continue;   // (as in collectDrops: not worth standing beside running water, or going past it)
                    if (ticks - collectFailed.getOrDefault(g.idx(x, y, z), Long.MIN_VALUE / 2) < 1200) continue;
                    if (!pickNear(worth[it == towerItem ? 1 : 0], x, y, z)) continue;
                    double dx = x + 0.5 - c.x(), dz = z + 0.5 - c.z(), d = dx * dx + dz * dz;
                    if (d < bd) { bd = d; best = k; }
                }
                if (best < 0) break;
                int x = li[best], y = li[best + 1], z = li[best + 2];
                int had = looseCarried() + count(towerItem);
                boolean ok = search(x, y, z, 6000) && nav.goalCost < Nav.C_STREAM && pickPays(worth[li[best + 3] == towerItem ? 1 : 0], 0) && travel();
                for (int w = 0; w < 3 || w < c.answerTicks(3) && ok && looseCarried() + count(towerItem) <= had; w++) tick();
                if (!ok || looseCarried() + count(towerItem) <= had) collectFailed.put(g.idx(x, y, z), ticks);
            }
        } finally { noScaffoldNav = nsn; activity = old; }
        int got = looseCarried() + count(towerItem) - before;
        undoPicks++;
        if (got > 0) { undoPickGot += got; collected += got; checkScaffold(); }
    }

    boolean collectFresh() { return pickupMode() && collectDrops(ItemInfo.NONE, true); }

    boolean collectDrops(int want, boolean fresh) {
        boolean pick = pickupMode();
        // PICK_ROPE (with PICKUP): up on its own way too (the rope not yet taken in), for drops on
        // the floor it stands on, close by - most of what is lost lies on the build's upper floors, where the bot was
        boolean onRope = !rope.isEmpty();
        if (!finiteSupply()) return false;
        if (!fresh && ticks - lastCollect < 100) { pickWhy[0]++; return false; }
        if (onRope && !pick) { pickWhy[1]++; return false; }
        if (!c.onGround()) { pickWhy[2]++; return false; }
        boolean wantLoose = (looseCarried() < 16 && !looseInStock()) || (thrifty() && freeSlots() > 0) || pick, wantTower = (count(towerItem) < 8 && inDepot(towerItem) == 0) || pick;
        boolean wantItem = want != ItemInfo.NONE && count(want) == 0 && inDepot(want) == 0;
        if (!wantLoose && !wantTower && !wantItem) { pickWhy[3]++; return false; }
        lastCollect = ticks;
        String old = enter("collect");
        int before = looseCarried() + count(towerItem) + (wantItem ? count(want) : 0);
        long t0 = ticks;
        try {
            // PICKUP: a piece that went a moment ago - what it dropped is still falling (only items on the ground are seen)
            // (MCB_PICKPAYS: not waited for where only what lies a step away is taken)
            int[] worth = pickSteps();
            boolean keep = (nsnKeep || PickPays.ON) && noScaffoldNav;
            if (pick && (worth[0] > 6 || worth[1] > 6)) for (int w = 0; w < 16 && ticks - lastTempGone < 16; w++) tick();
            for (int round = 0; round < (pick ? PICK_ROUNDS : 8); round++) {
                int[] li = c.lyingItems(onRope ? 8 : collectR);
                int best = -1;
                double bd = Double.MAX_VALUE;
                for (int k = 0; k + 4 < li.length; k += 5) {
                    int it = li[k + 3];
                    if (!((wantLoose && isLoose(it)) || (wantTower && it == towerItem) || (wantItem && it == want))) continue;
                    int x = li[k], y = li[k + 1], z = li[k + 2];
                    if (!g.in(x, y, z) || (cx() == x && cy() == y && cz() == z)) continue;
                    if (onRope && Math.abs(y - cy()) > 1) continue;
                    // (MCB_QUARRYHILL) out in the farther part of the world only what it needs: with temporary blocks enough it went 11 blocks
                    // off for one before a build of a single block, and stood behind a brook
                    if (g.dryFar >= 0 && g.far(x, y, z) && !(wantItem && it == want) && looseCarried() >= quarryLow()) continue;
                    // (iron farm) a temporary block is not worth standing beside running water, or going past it (below)
                    if (!(wantItem && it == want) && Nav.streamBeside(g, x, y, z)) continue;
                    int key = g.idx(x, y, z);
                    if (ticks - collectFailed.getOrDefault(key, Long.MIN_VALUE / 2) < 1200) continue;
                    if (!(wantItem && it == want) && !pickNear(worth[it == towerItem ? 1 : 0], x, y, z)) continue;
                    double dx = x + 0.5 - c.x(), dy = y - c.y(), dz = z + 0.5 - c.z();
                    double d = dx * dx + dy * dy * 4 + dz * dz;
                    if (d < bd) { bd = d; best = k; }
                }
                if (best < 0) { pickWhy[round == 0 ? (li.length == 0 ? 4 : 5) : 6]++; break; }
                int x = li[best], y = li[best + 1], z = li[best + 2];
                int had = looseCarried() + count(towerItem) + (wantItem ? count(want) : 0);
                int steps = wantItem && li[best + 3] == want ? PickPays.ANY : worth[li[best + 3] == towerItem ? 1 : 0];
                boolean ok, nsn = keep;
                noScaffoldNav = true;
                try {
                    ok = search(x, y, z, 20000) && (wantItem || nav.goalCost < Nav.C_STREAM);
                    // PICK_CLIMB (with PICKUP): a heap of its own drops up on the build, out of
                    // walking reach - most of what is lost lies on its upper floors - is climbed to with the usual ways,
                    // which it takes in again (and picks up) after; only with loose blocks enough to climb, and not from
                    // its own way up
                    if (ok && !wantItem && !pickPays(steps, 0)) ok = false;
                    if (!ok && !nsn && steps == PickPays.ANY && pick && !onRope && looseCarried() >= 16 && (OWN_DROPS && wantItem || lyingAt(li, x, y, z) >= PICK_CLIMB_MIN)) {   // (wantItem: the build waits for it)
                        noScaffoldNav = false;
                        ok = search(x, y, z, 20000) && (wantItem || nav.goalCost < Nav.C_STREAM);
                        if (ok && !wantItem && !pickPays(steps, lyingAt(li, x, y, z))) ok = false;
                        if (ok) pickClimbs++;
                    }
                    ok = ok && travel();
                } finally { noScaffoldNav = nsn; }
                for (int w = 0; w < 3 || w < c.answerTicks(3) && ok && looseCarried() + count(towerItem) + (wantItem ? count(want) : 0) <= had; w++) tick();
                collectWalks++;
                if (!ok || looseCarried() + count(towerItem) + (wantItem ? count(want) : 0) <= had) collectFailed.put(g.idx(x, y, z), ticks);
                if (wantItem && count(want) > 0) break;
            }
        } finally { activity = old; pickTicks[mainDone ? 1 : 0] += ticks - t0; }
        int got = looseCarried() + count(towerItem) + (wantItem ? count(want) : 0) - before;
        if (got > 0) { collected += got; if (pick) pickupCollects += got; checkScaffold(); }
        return got > 0;
    }

    /** LOOSE_ALL (client sites with several loose kinds): the loose blocks carried are all kinds together (Builder's
     *  "loose blocks low"), and restock keeps the kinds it carries; see restock0Impl. */

    /**
     * (The client mod, after a death) Picks up what lies within r of (x, y, z), where the player died: everything
     * there is its own. Walks to each item it sees, nearest first, without new temporary blocks (it carries none);
     * if it sees none, it first walks to the ground under the spot and looks again. Gives up on an item it cannot
     * get to, and stops after maxTicks. Returns the number of items it picked up.
     */

    public int pickUpAround(int x, int y, int z, double r, long maxTicks) { return pickUpAround(x, y, z, r, maxTicks, false); }

    /** (restock) Fetch just this, not the usual load; null: the usual. */
    Map<Integer, Integer> fetchOnly;
    /** Kinds (how many in all) every restock brings and keeps beside its own list, or null (a row of the pour). */
    Map<Integer, Integer> alsoFetch;

    /**
     * (The client mod, after a death, when what it picked up with {@link #pickUpAround} and what the containers hold
     * is not enough) The rest of what lies within r of (x, y, z) is where the bot cannot walk: on the walls or the
     * roof where it died. A second try that climbs to it: first temporary blocks from the containers (only those) if
     * it carries too few, then each item with the usual ways up, which are all taken down again after (the rope, then
     * a clean-up of whatever else it put up). Call it after
     * {@link #survey}. Returns the number of items it picked up there.
     */
    public int pickUpAroundClimbing(int x, int y, int z, double r, long maxTicks) {
        long start = ticks;
        int before = lyingAround(x, y, z, r);
        if (before == 0) return 0;
        if (looseCarried() < 32 && looseInStock()) {
            fetchOnly = looseLoad(64);
            // (what it picked up on foot stays with it, its food too: this builder was told of none)
            java.util.Set<Integer> mine = new java.util.HashSet<>();
            if (freeSlots() > 1) for (int i = 0; i < 36; i++) { Stack st = c.inventorySlot(i); if (!st.isEmpty() && !isLoose(st.getItem()) && !keep.contains(st.getItem())) mine.add(st.getItem()); }
            keep.addAll(mine);
            restocking = true;   // (else tick() shuts the chest's screen as one it did not open)
            try { restock0(0); } finally { fetchOnly = null; restocking = false; keep.removeAll(mine); }
            checkScaffold();
        }
        boolean towersWas = towersOff;
        towersOff |= count(towerItem) == 0;   // (what the chests hold of it does not help on this climb: up on loose blocks)
        try {
            pickUpAround(x, y, z, r, Math.max(1, maxTicks - (ticks - start)), true);
            if (!rope.isEmpty()) undoRope();
            // (what it put up on the way and could not take down with the rope: the build that follows does not know it)
            if (!scaffold.isEmpty()) cleanup();
        } finally { towersOff = towersWas; }
        return Math.max(0, before - lyingAround(x, y, z, r));
    }

    /** Loose blocks up to n in all, of the kinds the containers hold: the one in use first, then the one they hold most of. */
    private Map<Integer, Integer> looseLoad(int n) {
        List<Integer> kinds = new ArrayList<>();
        for (int st : looseStates) if (!kinds.contains(StateInfo.item[st])) kinds.add(StateInfo.item[st]);
        kinds.remove((Integer) scaffoldItem);
        kinds.sort(java.util.Comparator.comparingInt(it -> -inDepot(it)));
        kinds.add(0, scaffoldItem);
        Map<Integer, Integer> load = new LinkedHashMap<>();
        int left = n - looseCarried();
        for (int it : kinds) {
            int take = Math.min(left, inDepot(it));
            if (count(it) + take > 0) load.put(it, count(it) + take);   // (carried ones too: else they went into the chest)
            left -= take;
        }
        return load;
    }

    /** The items lying within r of (x, y, z). */
    public int lyingAround(int x, int y, int z, double r) {
        int[] li = c.lyingItems(96);
        int n = 0;
        for (int k = 0; k + 4 < li.length; k += 5) {
            double sx = li[k] - x, sy = li[k + 1] - y, sz = li[k + 2] - z;
            if (sx * sx + sy * sy + sz * sz <= r * r) n += li[k + 4];
        }
        return n;
    }

    int pickUpAround(int x, int y, int z, double r, long maxTicks, boolean climb) {
        long start = ticks;
        int before = carriedItems();
        String old = enter("collect");
        boolean nsn = nsnKeep && noScaffoldNav;
        noScaffoldNav = !climb;
        it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap failed = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
        boolean walkedThere = false;
        try {
            for (int round = 0; round < 200 && ticks - start < maxTicks; round++) {
                int[] li = c.lyingItems(96);
                int best = -1;
                double bd = Double.MAX_VALUE;
                for (int k = 0; k + 4 < li.length; k += 5) {
                    int ix = li[k], iy = li[k + 1], iz = li[k + 2];
                    double sx = ix - x, sy = iy - y, sz = iz - z;
                    if (sx * sx + sy * sy + sz * sz > r * r) continue;
                    // (one cell outside the grid: picked up from the edge cell beside it - the reach is a block)
                    int jx = Math.max(g.x0, Math.min(g.x0 + g.nx - 1, ix)), jz = Math.max(g.z0, Math.min(g.z0 + g.nz - 1, iz));
                    if (Math.abs(jx - ix) > 1 || Math.abs(jz - iz) > 1 || !g.in(jx, iy, jz) || failed.get(g.idx(jx, iy, jz)) >= 2) continue;
                    li[k] = jx; li[k + 2] = jz; ix = jx; iz = jz;
                    double dx = ix + 0.5 - c.x(), dy = iy - c.y(), dz = iz + 0.5 - c.z();
                    double d = dx * dx + dy * dy * 4 + dz * dz;
                    if (d < bd) { bd = d; best = k; }
                }
                if (best < 0) {
                    if (walkedThere) break;
                    walkedThere = true;
                    int gy = groundUnder(x, y, z);
                    if (gy != Integer.MIN_VALUE && !(cx() == x && cy() == gy && cz() == z) && search(x, gy, z, 200000)) travel();
                    for (int w = 0; w < 10; w++) tick();
                    continue;
                }
                int ix = li[best], iy = li[best + 1], iz = li[best + 2];
                int had = carriedItems();
                boolean ok = (cx() == ix && cy() == iy && cz() == iz) || (search(ix, iy, iz, 100000) && travel()) || besideEdge(ix, iy, iz);
                for (int w = 0; w < c.answerTicks(12) && ok && carriedItems() <= had; w++) tick();   // (an item can be picked up only after a moment)
                collectWalks++;
                if (!ok || carriedItems() <= had) {
                    failed.addTo(g.idx(ix, iy, iz), ok ? 1 : 2);
                    if (verbose) log("pick up: no item from " + rel(ix, iy, iz) + (ok ? " (got there)" : " (no way there)") + " climb=" + climb + " loose=" + looseCarried() + " cell=" + StateInfo.name(g.get(ix, iy, iz)) + " below=" + StateInfo.name(g.get(ix, iy - 1, iz)));
                }
            }
        } finally { noScaffoldNav = nsn; activity = old; }
        int got = Math.max(0, carriedItems() - before);
        collected += got;
        return got;
    }

    /** An item over nothing lies on the edge of a block beside its cell: to a cell beside it with a floor (the reach is a block). */
    private boolean besideEdge(int x, int y, int z) {
        if (!g.in(x, y - 1, z) || g.get(x, y - 1, z) != 0) return false;
        for (int[] d : new int[][] {{-1, 0}, {1, 0}, {0, -1}, {0, 1}, {-1, -1}, {-1, 1}, {1, -1}, {1, 1}}) {
            int nx = x + d[0], nz = z + d[1];
            if (!g.in(nx, y, nz) || !g.in(nx, y + 1, nz) || g.get(nx, y, nz) != 0 || g.get(nx, y + 1, nz) != 0 || g.get(nx, y - 1, nz) == 0) continue;
            if ((cx() == nx && cy() == y && cz() == nz) || (search(nx, y, nz, 100000) && travel())) return true;
        }
        return false;
    }

    /** The first cell at or below (x, y, z) the bot could stand in: two free cells over a solid one. */
    int groundUnder(int x, int y, int z) {
        for (int yy = Math.min(y, g.y0 + g.ny - 2); yy > g.y0; yy--) {
            if (!g.in(x, yy, z)) return Integer.MIN_VALUE;
            if (g.get(x, yy, z) == 0 && g.get(x, yy + 1, z) == 0 && g.get(x, yy - 1, z) != 0) return yy;
        }
        return Integer.MIN_VALUE;
    }

    int carriedItems() {
        int n = 0;
        for (int i = 0; i < 36; i++) n += c.inventorySlot(i).getCount();
        return n;
    }

    /** Goes to the chests and loads up for the cells still to do, lowest layers first. */
    public long restockGuards;
    // ---- BOUND (huge experiment; armed from a checkpoint's tick): with a finite supply the bot keeps its
    // standing temporary pieces bounded. When more than BOUND_FRAC of all the temporary blocks it has (standing +
    // carried + in the containers, taken at the first check) stand, it takes down its own pieces within BOUND_R
    // blocks of where it is (not the rope in use), nearest first, with nothing new put up, until BOUND_LOW of them
    // stand or none near is left; the drops are picked up as with any take-down. Checked every BOUND_GAP ticks.
    static final double BOUND_FRAC = Double.parseDouble(System.getenv().getOrDefault("MCB_BOUND_FRAC", "0.4"));
    static final double BOUND_LOW = Double.parseDouble(System.getenv().getOrDefault("MCB_BOUND_LOW", "0.2"));
    static final int BOUND_R = Integer.parseInt(System.getenv().getOrDefault("MCB_BOUND_R", "12"));
    static final long BOUND_GAP = Long.parseLong(System.getenv().getOrDefault("MCB_BOUND_GAP", "1500"));
    long boundRuns, boundTicks, boundFreed, lastBound = -1000000, boundTotal = -1;
    /** (BOUND) only pieces that serve no cell still to be built (none within BOUND_IDLE_D across and 8 below to 2
     *  above) are taken down - the others are the ones the next cells need. */
    static final int BOUND_IDLE_D = Integer.parseInt(System.getenv().getOrDefault("MCB_BOUND_IDLE_D", "4"));
    boolean idlePiece(int x, int y, int z) {
        for (int yy = Math.max(g.oy, y - 8); yy <= Math.min(g.oy + g.sy - 1, y + 2); yy++)
            for (int zz = Math.max(g.oz, z - BOUND_IDLE_D); zz <= Math.min(g.oz + g.sz - 1, z + BOUND_IDLE_D); zz++)
                for (int xx = Math.max(g.ox, x - BOUND_IDLE_D); xx <= Math.min(g.ox + g.sx - 1, x + BOUND_IDLE_D); xx++)
                    if (needs(g.idx(xx, yy, zz))) return false;
        return true;
    }
    boolean bounding;

    void boundCheck() {
        if (bounding || cleaning || quarrying || restocking || !finiteSupply() || ticks - lastBound < BOUND_GAP) return;
        lastBound = ticks;
        long carried = looseCarried() + count(towerItem);
        for (int st : looseStates) carried += inDepot(StateInfo.item[st]);
        if (looseStates.length == 0) carried += inDepot(scaffoldItem);
        carried += inDepot(towerItem);
        long total = scaffold.size() + carried;
        if (boundTotal < 0 || total > boundTotal) boundTotal = total;   // (what the bot has had at most: lost pieces still count)
        if (scaffold.size() <= BOUND_FRAC * boundTotal || !c.onGround()) return;
        bounding = true;
        long t0 = ticks; int s0 = scaffold.size();
        String old = enter("bound");
        boolean nsn = noScaffoldNav;
        noScaffoldNav = true;
        try {
            if (!rope.isEmpty()) undoRope();
            it.unimi.dsi.fastutil.ints.IntOpenHashSet tried = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
            for (int k = 0; k < 400 && scaffold.size() > BOUND_LOW * boundTotal; k++) {
                int best = -1; long bestD = Long.MAX_VALUE;
                int bx = cx(), by = cy(), bz = cz();
                for (int i : scaffold) {
                    if (tried.contains(i)) continue;
                    int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
                    int dh = Math.max(Math.abs(x - bx), Math.abs(z - bz));
                    if (dh > BOUND_R) continue;
                    if (!idlePiece(x, y, z)) continue;
                    // highest first within a column (pillars come down from the top), then nearest
                    long d = dh * 1000L - y;
                    if (d < bestD) { bestD = d; best = i; }
                }
                if (best < 0) break;
                tried.add(best);
                removeScaffold(best);
            }
        } finally { noScaffoldNav = nsn; activity = old; bounding = false; }
        boundRuns++; boundTicks += ticks - t0; boundFreed += s0 - scaffold.size();
        if (verbose) log("BOUND: " + s0 + " -> " + scaffold.size() + " standing (of " + boundTotal + ") in " + (ticks - t0) + " ticks");
    }

    // ---- DROPWATCH (huge experiment; armed from a checkpoint's tick): with a finite supply, every
    // DW_GAP ticks (well inside the 6,000-tick despawn time) the bot looks for its own temporary drops within DW_R blocks
    // and, if there are any, goes to collect them (the usual collect, with its climb for heaps up on the build). Most of
    // what was lost lay on the build's upper floors, inside the footprint, where pieces were taken down from beside.
    static final long DW_GAP = Long.parseLong(System.getenv().getOrDefault("MCB_DW_GAP", "2500"));
    static final double DW_R = Double.parseDouble(System.getenv().getOrDefault("MCB_DW_R", "96"));
    long dwRuns, dwGot, lastDw = -1000000;
    boolean dwBusy;
    void dropWatch() {
        if (dwBusy || cleaning || restocking || !finiteSupply() || ticks - lastDw < DW_GAP || !rope.isEmpty() || !c.onGround()) return;
        lastDw = ticks;
        int[] li = c.lyingItems(DW_R);
        int n = 0;
        for (int k = 0; k + 4 < li.length; k += 5) if (isLoose(li[k + 3]) || li[k + 3] == towerItem) n += li[k + 4];
        if (n == 0) return;
        dwBusy = true;
        int before = looseCarried() + count(towerItem);
        collectR = DW_R;
        try { collectDrops(ItemInfo.NONE, true); } finally { collectR = COLLECT_R; dwBusy = false; }
        dwRuns++; dwGot += Math.max(0, looseCarried() + count(towerItem) - before);
    }

    // ---- QUARRY (huge experiment; armed from a checkpoint's tick): the finite supply of temporary blocks is
    // renewed from the ground, as a survival player digs dirt. When the bot is down to fewer than QUARRY_MIN temporary
    // blocks (carried + in the containers), it digs ground blocks (grass, dirt) of the grid's margin - outside the build
    // box and two blocks clear of it and of the containers - standing on each and breaking it underfoot (a 1-block drop;
    // the item lands on the bot and is picked up), up to QUARRY_N blocks a trip. Needs a loose-block kind that the target
    // does not use and that the ground drops (client sites: dirt is one of looseStates). Only those cells become
    // breakable outside the box (Rules.ownBlocksOnly otherwise).
    static final int QUARRY_MIN = Integer.parseInt(System.getenv().getOrDefault("MCB_QUARRY_MIN", "32"));
    static final int QUARRY_N = Integer.parseInt(System.getenv().getOrDefault("MCB_QUARRY_N", "192"));
    static final long QUARRY_GAP = Long.parseLong(System.getenv().getOrDefault("MCB_QUARRY_GAP", "4000"));
    long quarryRuns, quarryDug, quarryTicks, quarryFails, lastQuarry = -1000000;
    boolean quarrying;
    final it.unimi.dsi.fastutil.ints.IntOpenHashSet quarryBad = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();

    int quarryItem() {
        int dirt = StateInfo.defaultState("dirt");
        int it = StateInfo.item[dirt];
        return isLoose(it) ? it : ItemInfo.NONE;
    }

    /** MCB_QUARRYHILL (client sites; off by default): the quarry digs the ground where it lies, the top block of each
     *  column of the grid (Builder.harvest), not only at the height of the box's floor. On a slope or among trees next to
     *  none of it lies at that height, while there the drops of the bot's temporary blocks fall out of its reach (down
     *  the slope, onto the leaves): the blocks it started with ran out and the cells up high were skipped. It is also
     *  asked for once they have run out, before the player is. */
    static final boolean QUARRY_HILL = Sw.env("MCB_QUARRYHILL") != null || Boolean.getBoolean("mcb.quarryHill");   // (the property: a client started with JVM flags)
    boolean quarryHill() { return QUARRY_HILL && !depot; }
    /** (QUARRY_HILL) What a trip brings the blocks carried up to: an eighth of the build's blocks. A small build gets by with what it
     *  carries: a trip before each of them cost more ticks than the build, and led some to lava or water. */
    int quarryUpTo() { return (int) Math.max(16, Math.min(QUARRY_N, cellsInTarget() / 8)); }
    /** (QUARRY_HILL) With fewer than this carried it goes for more. */
    int quarryLow() { return Math.min(QUARRY_MIN, quarryUpTo() / 2); }
    private long targetCells = -1;
    private long cellsInTarget() {
        if (targetCells < 0) { targetCells = 0; for (int t : g.tgt) if (t != 0) targetCells++; }
        return targetCells;
    }

    void quarryCheck() { quarryCheck(0); }

    /** True if it dug (the bot has moved). need: loose blocks the next climb takes. */
    boolean quarryCheck(int need) {
        if (quarrying || cleaning || !finiteSupply() || ticks - lastQuarry < QUARRY_GAP) return false;
        int qi = quarryItem();
        if (qi == ItemInfo.NONE) return false;
        long have = looseCarried() + count(towerItem);
        for (int st : looseStates) have += inDepot(StateInfo.item[st]);
        have += inDepot(scaffoldItem) + inDepot(towerItem);
        if (have >= Math.max(quarryHill() ? quarryLow() : QUARRY_MIN, need) || freeSlots() < 2) return false;
        lastQuarry = ticks;
        quarrying = true;
        long t0 = ticks, d0 = quarryDug;
        String old = enter("quarry");
        try { if (quarryHill()) quarryDug += harvestLoose(qi, Math.max(quarryUpTo(), need) - looseCarried()); else quarry(qi); } finally { activity = old; quarrying = false; quarryAllow = -1; }
        quarryRuns++; quarryTicks += ticks - t0;
        if (verbose) log("QUARRY: dug " + (quarryDug - d0) + " in " + (ticks - t0) + " ticks; carried loose " + looseCarried());
        // go on with the dug kind when it is now the one carried most (several loose kinds: the planner counts only the one in use)
        if (scaffoldItem != qi && count(qi) > count(scaffoldItem)) {
            for (int st : looseStates) if (StateInfo.item[st] == qi) { scaffoldState = st; scaffoldItem = qi; looseSwitches++; unreachable.clear(); break; }
        }
        return quarryDug > d0;
    }

    /** The quarry digs only where a full block lies under the one it takes: over a hollow (the gatherer had
     *  dug the sand out from under the turf beside the box) the bot fell below the bottom of its map, had no way back, and
     *  wrote the whole rest off "no way to place" (3153 of 5009 cells). -Dmcb.quarryFloor=off: as before. */
    static final boolean QUARRY_FLOOR = !"off".equals(System.getProperty("mcb.quarryFloor"));
    static final boolean QUARRY_WALK = !"off".equals(System.getProperty("mcb.quarryWalk"));
    /** Is there ground left to stand on once the block at x,y,z is gone? Sand and the like count only on a full block. */
    static boolean floorUnder(Grid g, int x, int y, int z) {
        int b = g.get(x, y - 1, z);
        return StateInfo.fullCube[b] && (!StateInfo.gravity[b] || StateInfo.fullCube[g.get(x, y - 2, z)]);
    }

    void quarry(int qi) {
        int y = g.oy - 1;
        if (!g.in(g.ox, y, g.oz)) return;
        int grass = StateInfo.block[StateInfo.defaultState("grass_block")], dirtB = StateInfo.block[StateInfo.defaultState("dirt")];
        int bx = cx(), bz = cz();
        long dug0 = quarryDug;
        for (int round = 0; round < QUARRY_N && freeSlots() > 1; round++) {
            // the nearest diggable ground cell
            int best = -1; long bestD = Long.MAX_VALUE;
            for (int z = g.z0 + 1; z < g.z0 + g.nz - 1; z++) for (int x = g.x0 + 1; x < g.x0 + g.nx - 1; x++) {
                if (x >= g.ox - 2 && x < g.ox + g.sx + 2 && z >= g.oz - 2 && z < g.oz + g.sz + 2) continue;   // clear of the box
                int i = g.idx(x, y, z);
                if (quarryBad.contains(i)) continue;
                int w = g.cur[i];
                if (w == 0 || (StateInfo.block[w] != grass && StateInfo.block[w] != dirtB)) continue;
                if (g.cur[g.idx(x, y + 1, z)] != 0 || g.cur[g.idx(x, y + 2, z)] != 0) continue;
                if (QUARRY_FLOOR && !floorUnder(g, x, y, z)) continue;
                boolean nearChest = false;
                for (int dz = -2; dz <= 2 && !nearChest; dz++) for (int dx = -2; dx <= 2 && !nearChest; dx++) for (int dy = 0; dy <= 2 && !nearChest; dy++) nearChest = isSupplyChest(x + dx, y + dy, z + dz);
                if (nearChest) { quarryBad.add(i); continue; }
                long d = (long) Math.abs(x - bx) + Math.abs(z - bz);
                if (d < bestD) { bestD = d; best = i; }
            }
            if (best < 0) return;
            int x = g.xOf(best), z = g.zOf(best);
            boolean ok = false;
            // QUARRYWALK (int2, where falls hurt): route() only plans the way, so the bot walks it (travel) before
            // breaking the cell; before, centre() went straight at the cell from wherever the bot stood and walked
            // off its pillar (a 36-block fall to death, 4517063c client). Depot and capped runs (no fall damage) as before.
            // From the second block on it only walks: with temporary blocks allowed it put about as many down on its way as it
            // took up (seen: 192 dug, 192 pieces of its own way, 52 carried, again and again until the time was up). -Dmcb.quarryWalk=off: as before.
            boolean nsn = noScaffoldNav, there;
            if (QUARRY_WALK && quarryDug > dug0) noScaffoldNav = true;
            try { there = route(x, y + 1, z, 6000) && (!rules.fallDamage || travel()); } finally { noScaffoldNav = nsn; }
            if (there) {
                quarryAllow = best;
                try { ok = breakUnderfoot(x, y + 1, z, x, y, z); } finally { quarryAllow = -1; }
                if (ok) { for (int t = 0; t < 10; t++) tick(); collectFresh(); }
            }
            if (ok) { quarryDug++; bx = x; bz = z; } else { quarryFails++; quarryBad.add(best); }
        }
    }

    /** (hugefix) counters for the row's acts column. */
    String hugeCounters() { return "undoPicks:" + undoPicks + ",undoPickGot:" + undoPickGot + ",quarryRuns:" + quarryRuns + ",quarryDug:" + quarryDug + ",quarryFails:" + quarryFails + ",quarryTicks:" + quarryTicks + ",boundRuns:" + boundRuns + ",boundTicks:" + boundTicks + ",boundFreed:" + boundFreed + ",dwRuns:" + dwRuns + ",dwGot:" + dwGot + ","; }

    // ---- SHULKER (huge round 2; MCB_SHULKER=n, off by default): kind-mixed loads in shulker boxes. A load is counted in
    // kinds (36 slots), and builds with 25-50 kinds per 16x16 area run out of a kind long before they run out of blocks:
    // a round trip to the chests for one kind, cells of other kinds left for later. With n empty boxes from the supply,
    // a visit to the chests packs n loads into boxes (load, place a box, move the build blocks in, break it, pick it up,
    // load again) and keeps the last load loose; in the field a cell whose kind the bot lacks but a box holds is served by
    // unpacking that box beside the bot (place, open, swap stacks, break, pick up: ~80-150 ticks measured) instead of a
    // round trip. Needs block drops on (the box must drop when broken; BuildRun turns them on with MCB_SHULKER).
    static final int SHULKER_N = Sw.env("MCB_SHULKER") == null ? 0 : Integer.parseInt(Sw.env("MCB_SHULKER"));
    static final int BOX_R = Integer.parseInt(System.getenv().getOrDefault("MCB_BOX_R", "10"));
    public long boxPacks, boxUnpacks, boxFails, boxTicks, boxPackTicks, boxLost;
    boolean boxBusy;
    /** (logistics) boxes only pay on big builds with many kinds: MCB_BOX_MIN=blocks,kinds (default 80000,16: the subsets lost passes below 60k and were mixed at 60-80k); smaller
     *  builds run exactly as without MCB_SHULKER (the packing costs an extra round of the chests per box) */
    static final int[] BOX_MIN = java.util.Arrays.stream(System.getenv().getOrDefault("MCB_BOX_MIN", "80000,16").split(",")).mapToInt(Integer::parseInt).toArray();
    int boxGate = -1;
    boolean shulkerOn() {
        if (SHULKER_N <= 0 || ItemInfo.SHULKER_BOX < 0) return false;
        if (boxGate < 0) {
            long blocks = 0; java.util.Set<Integer> kinds = new java.util.HashSet<>();
            boolean hasBox = false;   // (logistics) a build with shulker boxes as blocks: they cannot go into the carriers, do not stack, and a plain one would be the bot's own carrier
            for (int i = 0; i < g.tgt.length; i++) { int t = g.tgt[i]; if (t == 0 || StateInfo.item[t] == ItemInfo.AIR) continue; blocks++; kinds.add(StateInfo.item[t]); if (StateInfo.name(t).contains("shulker_box")) hasBox = true; }
            boxGate = !hasBox && blocks >= BOX_MIN[0] && kinds.size() >= BOX_MIN[1] ? 1 : 0;
        }
        return boxGate == 1;
    }
    int[] boxItems(int slot) { Stack st = c.inventorySlot(slot); if (st.isEmpty() || st.getItem() != ItemInfo.SHULKER_BOX) return null; int[] ci = c.containerItems(slot); return ci == null ? new int[0] : ci; }
    int boxSlotWith(int item) {
        for (int i = 0; i < 36; i++) { int[] ci = boxItems(i); if (ci == null) continue; for (int k = 0; k + 1 < ci.length; k += 2) if (ci[k] == item) return i; }
        return -1;
    }
    int emptyBoxSlot() { int best = -1, bestN = 27 - 6; for (int i = 0; i < 36; i++) { int[] ci = boxItems(i); if (ci != null && ci.length / 2 <= bestN) { best = i; bestN = ci.length / 2; } } return best; }   // the emptiest box with room for 6+ stacks
    long boxCount(int item) {
        if (!shulkerOn()) return 0;
        long n = 0;
        for (int i = 0; i < 36; i++) { int[] ci = boxItems(i); if (ci == null) continue; for (int k = 0; k + 1 < ci.length; k += 2) if (ci[k] == item) n += ci[k + 1]; }
        return n;
    }
    /** "boxes=n stacks=s kinds=k (wanted near=w)" for logs */
    String boxSummary() {
        int n = 0, st = 0; java.util.Set<Integer> kinds = new java.util.HashSet<>();
        for (int i = 0; i < 36; i++) { int[] ci = boxItems(i); if (ci == null) continue; n++; st += ci.length / 2; for (int k = 0; k + 1 < ci.length; k += 2) kinds.add(ci[k]); }
        java.util.Set<Integer> near = kindsNear(); int w = 0; for (int k : kinds) if (near.contains(k)) w++;
        return "[boxes=" + n + " stacks=" + st + " kinds=" + kinds.size() + " wantedNear=" + w + "/" + near.size() + "]";
    }
    void addBoxKinds(java.util.Set<Integer> s) {
        if (!shulkerOn() || boxBlockedHere()) return;
        for (int i = 0; i < 36; i++) { int[] ci = boxItems(i); if (ci == null) continue; for (int k = 0; k + 1 < ci.length; k += 2) s.add(ci[k]); }
    }
    /** the inventory slot into the hand (a main-inventory slot swapped into the least recently used hotbar slot) */
    boolean holdSlot(int slot) {
        if (slot < 9) { c.selectSlot(slot); tick(); return c.inventorySlot(slot).getItem() == ItemInfo.SHULKER_BOX; }
        int best = 8;
        for (int h = 0; h < 9; h++) if (c.inventorySlot(h).isEmpty()) { best = h; break; }
        if (best == 8) for (int h = 8; h >= 0; h--) { int it = c.inventorySlot(h).getItem(); if (it != ItemInfo.SHULKER_BOX && it != pickaxe() && it != scaffoldItem && it != towerItem) { best = h; break; } }
        c.releaseKeys();
        inventoryOpenByMe = true;
        c.openInventory(); tick();
        c.clickSlot(slot, best, SlotClick.SWAP); tick();
        c.closeScreen(); tick();
        inventoryOpenByMe = false;
        c.selectSlot(best); tick();
        return c.inventorySlot(best).getItem() == ItemInfo.SHULKER_BOX;
    }
    // ---- (logistics worker) box handling that does not lose boxes. Probe facts (/work/LOGISTICS.md, LogiProbe): a box
    // opens only if the half cell in front of its lid is free of block shapes (facing = the clicked face); a broken box's
    // drop flies up to ~2 blocks and the bot standing still beside it picks it up only ~2 times in 3 (a box against a
    // pillar's side: 7 in 40, the drop falls). So the box goes on a floor (lid up, the cell above free) in a cell the bot
    // can step into, and after the break the bot steps onto the box cell (the drop is picked up there before it lands
    // anywhere else), then back. A pickaxe breaks the box in 13 ticks (diamond) instead of 61.
    /** (logistics, test switch MCB_BOX_ALL=1) no load stays loose: every build kind comes out of a box (to exercise unpacking on small builds, e.g. for the live Grim test) */
    static final boolean BOX_ALL = System.getenv("MCB_BOX_ALL") != null;
    static final int BOX_RELOAD = Integer.parseInt(System.getenv().getOrDefault("MCB_BOX_RELOAD", "32"));
    static final int BOX_FAR = Integer.parseInt(System.getenv().getOrDefault("MCB_BOX_FAR", "1"));
    static final boolean BOX_WALK = !"0".equals(System.getenv("MCB_BOX_WALK"));
    static final int[] PICK_IDS = new int[6];
    static boolean pickIdsSet;
    final java.util.HashMap<Integer, Integer> boxDefers = new java.util.HashMap<>();
    boolean unpackNoSpot;
    public long boxUnpackRefused, boxAtDepot, boxStandMoves, boxRoomMoves, boxDeferred, boxNoSpot, boxNoOpen, boxBreakRetries, boxWalkPicks, boxSearchPicks, boxToolBreaks;
    /** the best pickaxe carried, or NONE */
    int pickaxe() {
        if (!pickIdsSet) { String[] n = {"netherite_pickaxe", "diamond_pickaxe", "iron_pickaxe", "stone_pickaxe", "golden_pickaxe", "wooden_pickaxe"}; for (int k = 0; k < 6; k++) PICK_IDS[k] = ItemInfo.byName(n[k]); pickIdsSet = true; }
        for (int id : PICK_IDS) if (id >= 0 && count(id) > 0) return id;
        return ItemInfo.NONE;
    }
    /** the owner's tool for boxes (MCB_BOXTOOL in the harness; any pickaxe in the supply): kept like the boxes */
    boolean keepItem(int it) { return shulkerOn() && (it == ItemInfo.SHULKER_BOX || it >= 0 && it == pickaxeIn(it)); }
    int pickaxeIn(int it) { pickaxe(); for (int id : PICK_IDS) if (id == it) return it; return ItemInfo.NONE - 1; }
    /** where a box can go: an air cell beside the bot with a floor under it (a block with a sturdy top, or scaffolding),
     *  the cell above it free (the lid, and head room to step in). Best: the same level, a side neighbour (one step in
     *  and back). {x, y, z, rank} or null. */
    /** a cell where a box can stand: air, the cell above free, a floor (sturdy top or scaffolding) that is no container */
    boolean boxCell(int x, int y, int z) {
        if (!g.in(x, y, z) || !g.in(x, y - 1, z) || !g.in(x, y + 1, z)) return false;
        if (g.get(x, y, z) != 0 || g.get(x, y + 1, z) != 0) return false;
        int fl = g.get(x, y - 1, z);
        return (StateInfo.sturdyTop[fl] || StateInfo.scaffolding[fl]) && !StateInfo.interactive[fl] && !isSupplyChest(x, y - 1, z);
    }
    /** (logistics) no spot for a box where the bot stands: the nearest stand within 6 that has one beside it (a box cell
     *  the bot stands in, with a box cell next to it at the same level), reached by the route search; true if there */
    boolean goToBoxStand() {
        int x0 = cx(), y0 = cy(), z0 = cz();
        java.util.List<int[]> cand = new java.util.ArrayList<>();
        for (int dy = -BOX_STAND_DOWN; dy <= 3; dy++) for (int dz = -BOX_STAND_R; dz <= BOX_STAND_R; dz++) for (int dx = -BOX_STAND_R; dx <= BOX_STAND_R; dx++) {
            int x = x0 + dx, y = y0 + dy, z = z0 + dz;
            if ((dx == 0 && dz == 0 && dy == 0) || !boxCell(x, y, z)) continue;
            boolean nb = false;
            for (int f = 2; f < 6 && !nb; f++) nb = boxCell(x + Hit.DX[f], y, z + Hit.DZ[f]);
            if (nb) cand.add(new int[] {x, y, z, Math.max(Math.abs(dx), Math.abs(dz)) + 2 * Math.abs(dy)});
        }
        cand.sort((p, q) -> p[3] - q[3]);
        for (int k = 0; k < Math.min(10, cand.size()); k++) {
            int[] p = cand.get(k);
            if (search(p[0], p[1], p[2], 6000)) {
                travel();
                settle();
                if (c.onGround() && boxSpot() != null) { boxStandMoves++; return true; }   // (wherever the way ended, if a box fits there)
            }
        }
        return false;
    }
    static final int BOX_STAND_R = Integer.parseInt(System.getenv().getOrDefault("MCB_BOX_STAND_R", "10")), BOX_STAND_DOWN = Integer.parseInt(System.getenv().getOrDefault("MCB_BOX_STAND_DOWN", "10"));
    int noSpotX, noSpotY, noSpotZ; long noSpotTick = -1;
    /** a box could not be placed near here a moment ago: the boxes' kinds do not count as carried near here for a while */
    boolean boxBlockedHere() { return noSpotTick >= 0 && ticks - noSpotTick < 2400 && Math.abs(cx() - noSpotX) <= 4 && Math.abs(cz() - noSpotZ) <= 4 && Math.abs(cy() - noSpotY) <= 3; }
    /** (logistics) the drop of a broken box flies up to ~2 blocks: each side cell of the box at its level has a floor
     *  under it or is filled, so the drop cannot fall off an edge (6 boxes in 9,278 cycles were lost that way, with
     *  their contents) */
    static final boolean BOX_RIM = "1".equals(System.getenv("MCB_BOX_RIM"));   // off by default: it cost more no-spot trips than the lost boxes did (fd0a1cd7 2.1x ticks)
    boolean boxRim(int x, int y, int z) {
        for (int f = 2; f < 6; f++) {   // the four sides (outside the grid: the site's flat ground)
            int nx = x + Hit.DX[f], nz = z + Hit.DZ[f];
            if (!g.in(nx, y, nz) || !g.in(nx, y - 1, nz)) continue;
            if (g.get(nx, y, nz) == 0 && g.get(nx, y - 1, nz) == 0) return false;
        }
        return true;
    }
    /** (MCB_BOXSAFE=1, noshulkerloss) a box diagonal to the bot only where the bot can walk onto its cell after the break: one
     *  of the two corner cells between them is a cell to stand in (boxCell: air, head room, a floor). Measured on the bigdepot
     *  shulk traces (180,239 breaks): the bot beside the box (it steps straight onto the box cell) missed 0 of 174,709 drops;
     *  diagonal with both corners blocked missed 1 in 69 (it cannot reach the box cell, the drop flies off or out of reach), and
     *  those misses are the lost boxes (with their kinds) of 3aeb50f3, 720616c0, fff3a2b3. The walk goes through that corner. */
    static final boolean BOX_SAFE = "1".equals(System.getenv("MCB_BOXSAFE"));
    public long boxSafeSkips, boxSafeCorner, boxSafeRescues;
    /** the corner cell {x, z} the bot can walk through from (bx0, bz0) to the diagonal box cell (x, y, z), or null */
    int[] boxSafeCorner(int bx0, int bz0, int x, int y, int z) {
        if (boxCell(x, y, bz0)) return new int[] {x, bz0};
        if (boxCell(bx0, y, z)) return new int[] {bx0, z};
        return null;
    }
    /** (MCB_BOXSAFE) a piston part within 2 cells: the box cell may be a piston machine's moving space (58318c93 699886: a box placed
     *  where sticky pistons had just pulled their blocks back was crushed 10 ticks later, no drop, with what it held) */
    boolean nearPiston(int x, int y, int z) {
        for (int a = -2; a <= 2; a++) for (int b = -2; b <= 2; b++) for (int d = -2; d <= 2; d++) {
            if (!g.in(x + a, y + b, z + d)) continue;
            int w = g.get(x + a, y + b, z + d);
            if (w != 0 && StateInfo.name(w).contains("piston")) return true;
        }
        return false;
    }
    int[] boxSpot() {
        int x0 = cx(), y0 = cy(), z0 = cz();
        var eye = c.eye();
        int[] best = null; double bd = 1e9;
        for (int dy : new int[] {0, -1, 1}) for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) {
            int x = x0 + dx, y = y0 + dy, z = z0 + dz;
            if ((dx == 0 && dz == 0) || !g.in(x, y, z) || !g.in(x, y - 1, z) || !g.in(x, y + 1, z)) continue;
            if (g.get(x, y, z) != 0 || g.get(x, y + 1, z) != 0) continue;
            int fl = g.get(x, y - 1, z);
            if (!(StateInfo.sturdyTop[fl] || StateInfo.scaffolding[fl]) || StateInfo.interactive[fl] || isSupplyChest(x, y - 1, z) || bodyIn(x, y, z)) continue;
            if (BOX_RIM && !boxRim(x, y, z)) continue;
            if (BOX_SAFE && dy == 0 && Math.abs(dx) == 1 && Math.abs(dz) == 1 && boxSafeCorner(x0, z0, x, y, z) == null) { boxSafeSkips++; continue; }
            if (BOX_SAFE && nearPiston(x, y, z)) { boxSafeSkips++; continue; }
            double ex = x + 0.5 - eye.x, ey = y - eye.y, ez = z + 0.5 - eye.z, d = Math.sqrt(ex * ex + ey * ey + ez * ez);
            if (d > 4.0) continue;
            boolean side = Math.abs(dx) + Math.abs(dz) == 1, near = Math.abs(dx) <= 1 && Math.abs(dz) <= 1;
            int rank = dy == 0 && side ? 0 : dy == 0 && near ? 1 : near ? 2 : 3;
            if (rank > BOX_FAR) continue;   // (a box one level up or down, or two cells away, could not be stepped onto: 12 of 12 lost boxes in a debug run)
            double score = rank * 10 + d;
            if (score < bd) { bd = score; best = new int[] {x, y, z, rank}; }
        }
        return best;
    }
    boolean isBox(int x, int y, int z) { int w = g.get(x, y, z); return w != 0 && StateInfo.name(w).contains("shulker_box"); }
    /** the face of block (x,y,z) that looks towards the bot's eye (horizontal) */
    int faceTowardBot(int x, int y, int z) {
        double ex = c.x() - (x + 0.5), ez = c.z() - (z + 0.5);
        return Math.abs(ex) > Math.abs(ez) ? (ex > 0 ? Hit.EAST : Hit.WEST) : (ez > 0 ? Hit.SOUTH : Hit.NORTH);
    }
    /** place the box from slot beside the bot, open it: the spot, or null */
    int[] placeOpenBox(int slot) {
        int[] sp = boxSpot();
        if (sp == null && !restocking && boxBlockedHere()) return null;
        if (sp == null && !restocking && goToBoxStand()) sp = boxSpot();
        if (sp == null) { boxNoSpot++; if (Trace.sink != null) Trace.sink.event(ticks, "box_no_spot", cx(), cy(), cz(), "no cell for a box here"); noSpotX = cx(); noSpotY = cy(); noSpotZ = cz(); noSpotTick = ticks; if (verbose) log("BOX no spot at " + rel(cx(), cy(), cz())); return null; }
        int x = sp[0], y = sp[1], z = sp[2];
        if (!holdSlot(slot)) { if (verbose) log("BOX hold failed slot=" + slot + " held=" + heldItem()); return null; }
        c.releaseKeys(); settle();
        lookAt(x + 0.5, y, z + 0.5);
        c.forceHit(new Hit(x + 0.5, y, z + 0.5, Hit.UP, x, y - 1, z, false));
        c.clickUse(); tick();
        for (int w = 0; w < 6 && !isBox(x, y, z); w++) tick();
        if (!isBox(x, y, z)) {
            if (verbose) log("BOX not placed at " + rel(x, y, z) + " now " + StateInfo.name(g.get(x, y, z)) + " held=" + heldItem() + " below=" + StateInfo.name(g.get(x, y - 1, z)));
            // (MCB_BOXSAFE) the floor went between the choice and the click (scaffolding giving way: ac76ae5c 126267, 56 oak_fence left
            // standing for 1.8M ticks): the box went into the cell below. Take it back now, with what it holds.
            if (BOX_SAFE) for (int d = 1; d <= 3; d++) if (isBox(x, y - d, z)) {
                boxSafeRescues++;
                if (Trace.sink != null) Trace.sink.event(ticks, "box_rescue", x, y - d, z, "the box went into the cell below; taken back");
                breakPickBox(new int[] {x, y - d, z, 1});
                break;
            }
            return null;
        }
        inventoryOpenByMe = true;   // (the stray-screen guard in BuildState.tick would close the box at once)
        for (int attempt = 0; attempt < 3 && !c.containerOpen(); attempt++) {
            c.sneak(false); c.releaseKeys(); tick();   // (sneaking with something in hand would not open it)
            int f = faceTowardBot(x, y, z);
            double px = x + 0.5 + 0.5 * Hit.DX[f], pz = z + 0.5 + 0.5 * Hit.DZ[f];
            lookAt(px, y + 0.5, pz);
            c.forceHit(new Hit(px, y + 0.5, pz, f, x, y, z, false));
            c.clickUse(); tick();
            for (int w = 0; w < c.answerTicks(12) && !c.containerOpen() && c.waitingForServer(w); w++) tick();
        }
        if (!c.containerOpen()) { boxNoOpen++; if (Trace.sink != null) Trace.sink.event(ticks, "box_no_open", x, y, z, ""); inventoryOpenByMe = false; if (verbose) log("BOX did not open at " + rel(x, y, z) + " above=" + StateInfo.name(c.blockAt(x, y + 1, z)) + " " + c.debugBlock(x, y, z)); breakPickBox(sp); return null; }
        return sp;
    }
    /** close, break the box and pick it up again (step onto its cell, then back) */
    void breakPickBox(int[] sp) {
        if (c.screenOpen()) { c.closeScreen(); tick(); }
        inventoryOpenByMe = false;
        int x = sp[0], y = sp[1], z = sp[2];
        int sx = cx(), sy = cy(), sz = cz();
        int had = c.count(ItemInfo.SHULKER_BOX);
        long tb = ticks;
        int pk = pickaxe();
        if (pk != ItemInfo.NONE) { hold(pk); boxToolBreaks++; }
        else for (int hb = 0; hb < 9; hb++) if (c.inventorySlot(hb).isEmpty()) { c.selectSlot(hb); break; }
        for (int attempt = 0; attempt < 3 && isBox(x, y, z); attempt++) {
            if (attempt > 0) boxBreakRetries++;
            int f = faceTowardBot(x, y, z);
            Hit h = new Hit(x + 0.5 + 0.5 * Hit.DX[f], y + 0.5, z + 0.5 + 0.5 * Hit.DZ[f], f, x, y, z, false);
            c.releaseKeys();
            c.holdAttack(false); tick();   // (a closed screen leaves the attack key blocked until it has been up for a tick: probe E13)
            lookAt(h.px, h.py, h.pz);
            c.forceHit(h); c.clickAttack(); c.holdAttack(true);
            for (int w = 0; w < 100 && isBox(x, y, z); w++) { lookAt(h.px, h.py, h.pz); c.forceHit(h); tick(); }
            c.holdAttack(false);
        }
        boolean br = !isBox(x, y, z);
        if (verbose) log("BOX break " + rel(x, y, z) + " -> " + br + " in " + (ticks - tb) + " tool=" + ItemInfo.name(pk));
        if (!br) return;   // (the box stays where it is; what it holds is still counted nowhere: logged as lost below)
        // the box must have a slot to go back into
        if (freeSlots() == 0) for (int inv = 35; inv >= 9; inv--) { Stack st = c.inventorySlot(inv); if (!st.isEmpty() && !tempItem(st.getItem()) && !keepItem(st.getItem()) && !c.ownTool(inv)) { c.releaseKeys(); inventoryOpenByMe = true; c.openInventory(); tick(); c.clickSlot(inv, 1, SlotClick.THROW); tick(); c.closeScreen(); tick(); inventoryOpenByMe = false; break; } }
        // step onto the box's cell: the drop (up to ~1 block of drift, picked up from 10 ticks on) is in reach there
        boolean walked = false;
        if (BOX_WALK && sp[3] <= 1) {
            walked = true;
            int[] cn = BOX_SAFE && sp[3] == 1 && Math.abs(x - sx) == 1 && Math.abs(z - sz) == 1 && cy() == y ? boxSafeCorner(sx, sz, x, y, z) : null;
            if (cn != null) { boxSafeCorner++; middle(cn[0], cn[1]); }   // (MCB_BOXSAFE) round the corner, not into it
            middle(x, z);
        }
        for (int w = 0; w < c.answerTicks(16) && c.count(ItemInfo.SHULKER_BOX) <= had; w++) tick();
        if (c.count(ItemInfo.SHULKER_BOX) > had && walked) boxWalkPicks++;
        for (int round = 0; round < 6 && c.count(ItemInfo.SHULKER_BOX) <= had; round++) {
            int[] li = c.lyingItems(round < 3 ? 8 : 24);
            int best = -1;
            for (int k = 0; k + 4 < li.length; k += 5) if (li[k + 3] == ItemInfo.SHULKER_BOX) { best = k; break; }
            if (best < 0) { for (int w = 0; w < 5; w++) tick(); continue; }   // (still in the air)
            if (search(li[best], li[best + 1], li[best + 2], round < 3 ? 4000 : 40000)) travel();
            else if (round >= 3 && li[best + 1] == cy() && Math.abs(li[best] - cx()) <= 2 && Math.abs(li[best + 2] - cz()) <= 2) middle(li[best], li[best + 2]);
            for (int w = 0; w < 6; w++) tick();
            if (c.count(ItemInfo.SHULKER_BOX) > had) boxSearchPicks++;
        }
        if (c.count(ItemInfo.SHULKER_BOX) <= had) { boxLost++; if (Trace.sink != null) Trace.sink.event(ticks, "box_lost", x, y, z, "the broken box was not picked up"); if (verbose) log("BOX lost at " + rel(x, y, z) + " rank=" + sp[3] + " bot@" + rel(cx(), cy(), cz()) + " lying24=" + java.util.Arrays.toString(c.lyingItems(24))); }
        // back to where the bot stood (the cell it came to work from)
        if (walked && cy() == sy && (cx() != sx || cz() != sz) && Math.abs(cx() - sx) <= 1 && Math.abs(cz() - sz) <= 1) middle(sx, sz);
    }
    /** kinds of the cells still to build within BOX_R of the bot */
    java.util.Set<Integer> kindsNear() {
        java.util.Set<Integer> s = new java.util.HashSet<>();
        int bx = cx(), by = cy(), bz = cz();
        for (int y = Math.max(g.oy, by - 6); y < Math.min(g.oy + g.sy, by + 8); y++)
            for (int z = Math.max(g.oz, bz - BOX_R); z <= Math.min(g.oz + g.sz - 1, bz + BOX_R); z++)
                for (int x = Math.max(g.ox, bx - BOX_R); x <= Math.min(g.ox + g.sx - 1, bx + BOX_R); x++) {
                    int i = g.idx(x, y, z);
                    if (needs(i)) s.add(StateInfo.item[g.tgt[i]]);
                }
        return s;
    }
    boolean tempItem(int it) { return isLoose(it) || it == towerItem || keepItem(it); }
    /** a cell needs this kind, the bot has none, a box holds it: unpack that box here */
    boolean unpack(int item) {
        unpackNoSpot = false;
        if (!shulkerOn() || boxBusy || restocking) return false;
        int slot = boxSlotWith(item);
        if (slot < 0) return false;
        // (logistics) leaning out over an edge: back onto the stand first (clicks while sneaking are cancelled by Grim
        // MultiActionsC); in the air: land first. Before, either one meant a trip to the chests.
        if (holdSneak) endLean();
        if (!c.onGround()) settle();
        if (!c.onGround() || holdSneak) { unpackNoSpot = true; boxUnpackRefused++; if (verbose) log("BOX unpack refused: ground=" + c.onGround() + " lean=" + holdSneak); return false; }
        boxBusy = true;
        long t0 = ticks;
        String old = enter("box");
        try {
            int[] sp = placeOpenBox(slot);
            if (sp == null) { boxFails++; unpackNoSpot = true; return false; }
            java.util.Set<Integer> near = kindsNear();
            near.add(item);
            int base = c.menuSize() - 36;   // box slots 0..26
            // room first: what is not wanted near here goes into the box
            int boxFree = 0; for (int k = 0; k < base; k++) if (c.menuSlot(k).isEmpty()) boxFree++;
            for (int inv = 0; inv < 36 && boxFree > 0 && freeSlots() < 4; inv++) {
                Stack st = c.inventorySlot(inv);
                if (st.isEmpty() || tempItem(st.getItem()) || near.contains(st.getItem())) continue;
                c.clickSlot(invSlot(inv), 0, SlotClick.QUICK_MOVE); tick(); boxFree--;
            }
            // (logistics) still no room for the kind asked for plus the box itself: kinds wanted near here go in too,
            // the last ones in the inventory first (with a full inventory the box opened and nothing came out: the same
            // box was unpacked again and again at one stand)
            for (int inv = 35; inv >= 0 && boxFree > 0 && freeSlots() < 2; inv--) {
                Stack st = c.inventorySlot(inv);
                if (st.isEmpty() || tempItem(st.getItem()) || st.getItem() == item) continue;
                c.clickSlot(invSlot(inv), 0, SlotClick.QUICK_MOVE); tick(); boxFree--; boxRoomMoves++;
            }
            // then what is wanted: the kind asked for first, then the other kinds wanted near here
            for (int pass = 0; pass < 2; pass++)
                for (int k = 0; k < base && freeSlots() > (pass == 0 ? 1 : 2); k++) {
                    Stack st = c.menuSlot(k);
                    if (st.isEmpty()) continue;
                    if (pass == 0 ? st.getItem() != item : !near.contains(st.getItem())) continue;
                    c.clickSlot(k, 0, SlotClick.QUICK_MOVE); tick();
                }
            breakPickBox(sp);
            boxUnpacks++;
            if (Trace.sink != null) Trace.sink.event(ticks, "box_unpack", sp[0], sp[1], sp[2], "for " + ItemInfo.name(item) + (count(item) > 0 ? "" : " (none came out)"));
            return count(item) > 0;
        } finally { activity = old; boxBusy = false; boxTicks += ticks - t0; }
    }
    /** at the chests, after a load: the load goes into an empty box, and the next load is fetched; n times */
    /** (TOOLWORK) Does any cell still to do need the tool of this kind (StateInfo.tool numbering)? */
    boolean workLeft(int kind) {
        for (int i = 0; i < g.tgt.length; i++) { int t = g.tgt[i]; if (t != 0 && StateInfo.workTool[t] == kind && needs(i)) return true; }
        return false;
    }
    static final int WORK_SPARE_AT = 120;
    /** (TOOLWORK) How many cells still to do need the tool of this kind. */
    int workCellsLeft(int kind) {
        int n = 0;
        for (int i = 0; i < g.tgt.length; i++) { int t = g.tgt[i]; if (t != 0 && StateInfo.workTool[t] == kind && needs(i)) n++; }
        return n;
    }
    long lastToolTrip = Long.MIN_VALUE / 2;
    public long toolTrips;
    /** (TOOLWORK) The bot has no tool of this kind and a cell wants it: a trip to the chests for one (not more often than
     *  every 400 ticks, not while cut off from the chests). True if it carries one afterwards. */
    boolean fetchWorkTool(int kind, int y) {
        if (!TOOLWORK || stranded || ticks - lastToolTrip < 400) return false;
        int it = depotTool(kind);
        if (it == ItemInfo.NONE) return false;
        lastToolTrip = ticks; toolTrips++;
        if (verbose) log("restock wanted: no " + (kind == 4 ? "hoe" : "shovel") + ", fetching " + ItemInfo.name(it));
        mustFetch = it;
        try { restock(y); } finally { mustFetch = ItemInfo.NONE; }
        return workToolItem(kind) != ItemInfo.NONE;
    }
    /** (TOOLWORK) A tool of this kind the chests hold (the sturdiest first), or NONE. */
    int depotTool(int kind) {
        for (String m : new String[] {"netherite", "diamond", "iron", "stone", "copper", "golden", "wooden"}) {
            int it = ItemInfo.byName(m + (kind == 4 ? "_hoe" : "_shovel"));
            if (it != ItemInfo.NONE && inDepot(it) > 0) return it;
        }
        return ItemInfo.NONE;
    }

    /** (logistics) blocks still to place, by item, over the whole build */
    java.util.Map<Integer, Integer> remainingDemand() {
        java.util.Map<Integer, Integer> d = new java.util.HashMap<>();
        for (int i = 0; i < g.tgt.length; i++) if (g.tgt[i] != 0 && needs(i)) d.merge(StateInfo.item[g.tgt[i]], (int) StateInfo.itemCount[g.tgt[i]], Integer::sum);
        return d;
    }
    public long boxFlushes, boxFlushedStacks;
    /** (logistics) at the chests: stacks of kinds the build no longer needs come out of the boxes (the next chest visit
     *  puts them back), so the boxes have room for what is still to come */
    void flushDeadKinds(java.util.Map<Integer, Integer> d) {
        for (int slot = 0; slot < 36; slot++) {
            int[] ci = boxItems(slot);
            if (ci == null) continue;
            int dead = 0;
            for (int k = 0; k + 1 < ci.length; k += 2) if (!d.containsKey(ci[k]) && !tempItem(ci[k])) dead++;
            if (dead == 0 || freeSlots() < dead + 1) continue;
            int[] sp = placeOpenBox(slot);
            if (sp == null) return;
            int base = c.menuSize() - 36;
            for (int k = 0; k < base; k++) { Stack st = c.menuSlot(k); if (!st.isEmpty() && !d.containsKey(st.getItem()) && !tempItem(st.getItem()) && freeSlots() > 1) { c.clickSlot(k, 0, SlotClick.QUICK_MOVE); tick(); boxFlushedStacks++; } }
            breakPickBox(sp);
            boxFlushes++;
            if (Trace.sink != null) Trace.sink.event(ticks, "box_flush", sp[0], sp[1], sp[2], "kinds no longer needed taken out");
        }
    }
    void packBoxes(int fromLayer) {
        if (!shulkerOn() || boxBusy || stranded) return;
        boxBusy = true;
        long t0 = ticks;
        try {
            java.util.Map<Integer, Integer> demand = remainingDemand();
            flushDeadKinds(demand);
            for (int n = 0; n < SHULKER_N; n++) {
                int slot = emptyBoxSlot();
                if (slot < 0) break;
                int build = 0;
                for (int inv = 0; inv < 36; inv++) { Stack st = c.inventorySlot(inv); if (!st.isEmpty() && !tempItem(st.getItem()) && demand.containsKey(st.getItem())) build++; }   // (only stacks that would go in: ans-2 saw empty boxes placed and broken)
                if (build < (BOX_ALL ? 1 : 6)) break;   // too little of a load to be worth a box
                int[] sp = placeOpenBox(slot);
                if (sp == null) { boxFails++; break; }
                int base = c.menuSize() - 36;
                int moved = 0;
                for (int inv = 0; inv < 36 && moved < base; inv++) {
                    Stack st = c.inventorySlot(inv);
                    if (st.isEmpty() || tempItem(st.getItem()) || !demand.containsKey(st.getItem())) continue;
                    c.clickSlot(invSlot(inv), 0, SlotClick.QUICK_MOVE); tick(); moved++;
                }
                breakPickBox(sp);
                boxPacks++;
                if (Trace.sink != null) Trace.sink.event(ticks, "box_pack", sp[0], sp[1], sp[2], moved + " stacks in");
                if (BOX_ALL && (n == SHULKER_N - 1 || emptyBoxSlot() < 0)) break;   // (test switch: the last load is boxed too)
                restock0(fromLayer);   // the next load (kinds already boxed are not fetched again)
            }
        } finally { boxBusy = false; boxPackTicks += ticks - t0; }
    }

    static final int RS_LOOSE = Integer.parseInt(System.getenv().getOrDefault("MCB_RS_LOOSE", "-1")), RS_TOWER = Integer.parseInt(System.getenv().getOrDefault("MCB_RS_TOWER", "-1"));

    int workX = Integer.MIN_VALUE, workZ;
    void restock(int fromLayer) {
        boolean wasRestocking = restocking;   // (inside FillHands: it stays on after this)
        restocking = true;
        if (Trace.sink != null) Trace.sink.event(ticks, "restock_start", Trace.NO, 0, 0, "carried temp " + count(scaffoldItem) + "/" + count(towerItem) + (mustFetch != mcb.build.ItemInfo.NONE ? ", for " + mcb.build.ItemInfo.name(mustFetch) : ""));
        workX = cx(); workZ = cz();
        try {
            restock0(fromLayer);
            // (MCB_CLEANFREE) stranded in the pass over the cells put off: down while there are loose blocks to come down on, as in the clean-up. It went on working up there, laid
            // its last seven for a bridge, and 2,400 cells stayed open (5c7a3939, client)
            if (stranded && !cleaning && keepsLoose()) downFromCleanup();
            if (shulkerOn()) packBoxes(fromLayer);   // (huge round 2: SHULKER)
        } finally {
            restocking = wasRestocking;
        }
        if (Trace.sink != null) Trace.sink.event(ticks, "restock_end", Trace.NO, 0, 0, "carried temp " + count(scaffoldItem) + "/" + count(towerItem) + (stranded ? ", stranded" : ""));
        if (Trace.sink != null && count(scaffoldItem) == 0) Trace.sink.event(ticks, "out_of_temp", Trace.NO, 0, 0, "no loose blocks after restock");
        quarryCheck();
        dropWatch();
        if (verbose) log("after restock: " + inventorySummary());
        if (count(scaffoldItem) == 0) looseOut++;
        if (verbose && count(scaffoldItem) == 0) {
            StringBuilder sb = new StringBuilder("no loose blocks after restock; item=" + scaffoldItem + " depot:");
            int n = 0;
            for (Site.Stock st : stock) if (st.item == scaffoldItem && n++ < 6) sb.append(' ').append(st.count).append('@').append(rel(st.chestX, st.chestY, st.chestZ)).append('/').append(st.slot);
            log(sb.toString());
        }
    }

    void restock0(int fromLayer) {
        String old = enter("restock");
        try { restock0Impl(fromLayer); } finally { activity = old; }
    }

    /** (default3 12-11, owner: hut spare chests) MCB_PUTSPARE: at the start of a restock trip with at most one free inventory
     *  slot, the stacks of kinds that no chest entry holds and the bot does not keep (clearing debris: leaves, logs,
     *  litter ...) go first into the nearest registered containers that still have room (fewer than 50 used slots by the
     *  bot's own record), at most 3 containers per trip; each container is re-read after the deposit. The put-back of
     *  the trip itself only deposits into the chest the bot takes from: with the kit chests packed it moved nothing, and
     *  the take then had no free slot (a2247ce0 salt 4: 108k ticks deadlocked; the hut's empty spare chests never opened).
     *  Off by default. */
    static final boolean PUT_SPARE = Sw.env("MCB_PUTSPARE") != null;
    /** the bot eats this item (Builder.foods) */
    abstract boolean isFood(int it);
    public static long putSpareTrips, putSpareStacks, putSpareFails;
    void putSpare() {
        if (!PUT_SPARE || depot || freeSlots() > 1) return;
        java.util.Set<Integer> held = new java.util.HashSet<>();
        for (Site.Stock s : stock) if (s.count > 0) held.add(s.item);
        // (12-12 fix: a2247ce0 on the null starved, 9 of 15 deaths: the carried food went into the spare chest as debris) never
        // the bot's food, nor anything that stacks to 16 or less (tools, armour, buckets, totems, pearls): only bulk debris
        java.util.function.IntPredicate debris = it -> it != ItemInfo.NONE && it != ItemInfo.AIR && !held.contains(it) && it != scaffoldItem && it != towerItem && !keepItem(it)
            && !isFood(it) && ItemInfo.maxStack(it) > 16;
        int n = 0;
        for (int inv = 0; inv < 36; inv++) { Stack st = c.inventorySlot(inv); if (!st.isEmpty() && debris.test(st.getItem()) && !stays(inv)) n++; }
        if (n == 0) return;
        // the containers by the bot's record: used slots per container, nearest stand first
        java.util.Map<Long, Site.Stock> firstOf = new java.util.LinkedHashMap<>();
        java.util.Map<Long, Integer> used = new java.util.HashMap<>();
        for (Site.Stock s : stock) {
            long key = mcb.game.Pos.pack(s.chestX, s.chestY, s.chestZ);
            firstOf.putIfAbsent(key, s);
            if (s.count > 0) used.merge(key, 1, Integer::sum);
        }
        java.util.List<Site.Stock> cands = new java.util.ArrayList<>();
        for (var e : firstOf.entrySet()) if (used.getOrDefault(e.getKey(), 0) < 50) cands.add(e.getValue());
        cands.sort(java.util.Comparator.comparingDouble(f -> { double dx = standX(f) - cx(), dy = standY(f) - cy(), dz = standZ(f) - cz(); return dx * dx + dy * dy + dz * dz; }));
        putSpareTrips++;
        int visits = 0;
        for (Site.Stock first : cands) {
            if (visits >= 3 || c.dead()) break;
            boolean ok = (cx() == standX(first) && cy() == standY(first) && cz() == standZ(first)) || (search(standX(first), standY(first), standZ(first), 200000) && travel());
            if (!ok) { putSpareFails++; continue; }
            visits++;
            settle();
            aimContainer(first);
            c.clickUse();
            tick();
            for (int w = 0; w < 40 && !c.containerOpen() && c.waitingForServer(w); w++) tick();
            if (!c.containerOpen()) { putSpareFails++; continue; }
            for (int w = 0; w < 5; w++) tick();
            int moved = 0;
            for (int inv = 0; inv < 36; inv++) {
                Stack st = c.inventorySlot(inv);
                if (st.isEmpty() || !debris.test(st.getItem()) || stays(inv)) continue;
                int menuSlot = invSlot(inv);
                if (menuSlot >= c.menuSize()) break;
                int before = st.getCount();
                c.clickSlot(menuSlot, 0, SlotClick.QUICK_MOVE);
                tick();
                if (c.inventorySlot(inv).isEmpty() || c.inventorySlot(inv).getCount() != before) moved++;
            }
            putSpareStacks += moved;
            if (Trace.sink != null) Trace.sink.event(ticks, "put_spare", first.chestX, first.chestY, first.chestZ, moved + " stacks of debris put into a container with room");
            // the container as it is now (the bot's record stays true)
            int nSlots = c.menuSize() - 36;
            stock.removeIf(s -> s.chestX == first.chestX && s.chestY == first.chestY && s.chestZ == first.chestZ);
            boolean any = false;
            for (int slot = 0; slot < nSlots; slot++) {
                Stack st = c.menuSlot(slot);
                if (st.isEmpty()) continue;
                Site.Stock ns = new Site.Stock(st.getItem(), st.getCount(), first.chestX, first.chestY, first.chestZ, slot);
                ns.setAccess(first); stock.add(ns); any = true;
            }
            if (!any) { Site.Stock ns = new Site.Stock(ItemInfo.AIR, 0, first.chestX, first.chestY, first.chestZ, 0); ns.setAccess(first); stock.add(ns); }
            c.closeScreen();
            tick();
            boolean left = false;
            for (int inv = 0; inv < 36 && !left; inv++) { Stack st = c.inventorySlot(inv); left = !st.isEmpty() && debris.test(st.getItem()) && !stays(inv); }
            if (!left || freeSlots() >= 6) break;
        }
    }

    /** What the bot eats and this load does not call for: it stays carried (put in the chest it was never fetched again, and the run
     *  ended hungry). Depot and capped runs register no foods: unchanged. In
     *  survival runs the food was on the keep list already, but {@link #swapIn} did not look at that: there it now stays too. */
    private boolean ownFood(int it, Map<Integer, Integer> need) { return isFood(it) && !need.containsKey(it); }

    void restock0Impl(int fromLayer) {
        putSpare();
        looseFails.clear();
        looseBlocked.clear();
        nav.blockedEdges.clear();   // (steps that failed once: the build has moved on since, let them be tried again)
        endLean();
        if (!rope.isEmpty()) undoRope();
        // (WALK_WAY: Rust takes its walkway down here when wing_recs is not empty - only with `walkdown`, left out)
        trips++;
        Map<Integer, Integer> need = new LinkedHashMap<>();
        int slotsUsed = 0;
        // first what the cell in hand needs, and what the cells put off until later need
        if (mustFetch != ItemInfo.NONE) { need.put(mustFetch, ItemInfo.maxStack(mustFetch)); slotsUsed++; }
        // scaffolding is used up (broken blocks drop nothing): carry more of it the more the build turns out to need
        int wantLoose = Math.min(64 * Tune.LOAD_LOOSE_MAX, Tune.LOAD_LOOSE + Tune.LOAD_LOOSE_STEP * scaffoldTrips), wantTower = Math.min(64 * Tune.LOAD_TOWER_MAX, Tune.LOAD_TOWER + Tune.LOAD_TOWER_STEP * towerTrips);
        // (huge round 2) RS_LOOSE / RS_TOWER (MCB_RS_LOOSE=n, MCB_RS_TOWER=n stacks; armed from a checkpoint's tick): at most
        // n stacks of each kind of temporary block per load - the slots go to build blocks (a load is counted in kinds)
        if (Ckpt.armed(ticks)) { if (RS_LOOSE >= 0) wantLoose = Math.min(wantLoose, 64 * RS_LOOSE); if (RS_TOWER >= 0) wantTower = Math.min(wantTower, 64 * RS_TOWER); }
        need.merge(scaffoldItem, wantLoose, Integer::sum);
        if (count(scaffoldItem) < Tune.RAN_LOW) scaffoldTrips++;
        need.merge(towerItem, wantTower, Integer::sum);
        if (count(towerItem) < Tune.RAN_LOW) towerTrips++;
        int reserved = (wantLoose + 63) / 64 + (wantTower + 63) / 64;
        // (huge round 2: SHULKER) the empty boxes come along on the first trip (one slot each)
        if (shulkerOn() && !boxBusy) { int boxes = count(ItemInfo.SHULKER_BOX); if (boxes < SHULKER_N && inDepot(ItemInfo.SHULKER_BOX) > 0) { need.put(ItemInfo.SHULKER_BOX, SHULKER_N - boxes); reserved += SHULKER_N - boxes; } reserved += boxes; }
        if (shulkerOn() && !boxBusy && pickaxe() == ItemInfo.NONE) for (int id : PICK_IDS) if (id >= 0 && inDepot(id) > 0) { need.put(id, 1); reserved++; break; }   // (logistics: the box tool comes along on the first trip)
        if (shulkerOn() && pickaxe() != ItemInfo.NONE) reserved++;
        java.util.Set<Integer> boxed = new java.util.HashSet<>(); if (shulkerOn()) for (int bi = 0; bi < 36; bi++) { int[] ci = boxItems(bi); if (ci != null) for (int k = 0; k + 1 < ci.length; k += 2) boxed.add(ci[k]); }
        java.util.Map<Integer, Integer> boxLeft = new java.util.HashMap<>();
        if (shulkerOn()) for (int bi = 0; bi < 36; bi++) { int[] ci = boxItems(bi); if (ci == null) continue; for (int k = 0; k + 1 < ci.length; k += 2) boxLeft.merge(ci[k], ci[k + 1], Integer::sum); }
        // (client mod sites) the loose block in use is running out in the containers: take the next kind along
        if (looseStates.length > 1 && count(scaffoldItem) + inDepot(scaffoldItem) < wantLoose) {
            // LOOSE_ALL: the other kinds it carries stay with it (not put back to make room) and count; the next kind
            // is one it carries, if any. (It used to take the first kind in the containers and put back the one it
            // fetched the trip before: a trip to the chests every few blocks, with a full stack of loose blocks on it.)
            int have = count(scaffoldItem) + inDepot(scaffoldItem);
            for (int st : looseStates) {
                int it = StateInfo.item[st];
                if (it == scaffoldItem || count(it) == 0 || need.containsKey(it)) continue;
                need.put(it, count(it));
                reserved += (count(it) + 63) / 64;
                have += count(it);
            }
            if (have < wantLoose)
                for (int pass = 0; pass < 2; pass++) {
                    int pick = ItemInfo.NONE;
                    for (int st : looseStates) {
                        int it = StateInfo.item[st];
                        if (it == scaffoldItem || inDepot(it) == 0 || (pass == 0 && count(it) == 0)) continue;
                        pick = it;
                        break;
                    }
                    if (pick == ItemInfo.NONE) continue;
                    int add = wantLoose - (have - count(pick));
                    int was = need.getOrDefault(pick, 0);
                    need.put(pick, Math.max(was, add));
                    reserved += (Math.max(was, add) + 63) / 64 - (was + 63) / 64;
                    break;
                }
        }
        // (what was put off is fetched when its time comes, at the end; until then it would only fill the inventory)
        for (int cell : deferred) {
            if (!mainDone || !needs(cell) || slotsUsed >= Tune.DEFER_SLOTS) continue;
            if (!lateToo && isLate(cell)) continue;
            int t = g.tgt[cell];
            int it = StateInfo.item[t];
            if (it == ItemInfo.AIR || StateInfo.itemCount[t] == 0) continue;
            int now = need.getOrDefault(it, 0);
            if (now == 0) slotsUsed++;
            need.put(it, now + StateInfo.itemCount[t]);
        }
        slotsUsed = fetchForLastTries(need, slotsUsed);   // (MCB_LOADWAY)
        // (TOOLWORK) a hoe / shovel from the chests while cells to work with it remain and the bot carries none
        if (TOOLWORK) for (int kind = 3; kind <= 4; kind++) {
            if (!workLeft(kind)) continue;
            int have = workToolItem(kind);
            // (a spare while many cells remain: a worn-out tool otherwise leaves them waiting for the next trip)
            int want = workCellsLeft(kind) > WORK_SPARE_AT ? 2 : 1;
            if (have != ItemInfo.NONE) { if (!need.containsKey(have)) { need.put(have, Math.max(want, Math.min(2, count(have)))); reserved += want; } continue; }   // (kept: not put back to make room)
            int it = depotTool(kind);
            if (it != ItemInfo.NONE && !need.containsKey(it)) { need.put(it, want); reserved += want; }
        }
        int capacity = 35 - reserved;
        // then what the bot will be doing next: the cells that may go in now, nearest first; then what follows them
        // in their columns; then the same for columns that have to wait for a neighbour - until the inventory is full
        // (logistics) the loads packed into boxes are planned around where the work was when the trip began, not around
        // the depot where the bot now stands
        boolean ahead = loadAhead(need, slotsUsed, capacity);   // (MCB_LOADSIM: by building on in thought)
        int px = boxBusy && workX != Integer.MIN_VALUE ? workX : cx(), pz = boxBusy && workX != Integer.MIN_VALUE ? workZ : cz();
        int bx = Math.max(g.ox, Math.min(g.ox + g.sx - 1, px)), bz = Math.max(g.oz, Math.min(g.oz + g.sz - 1, pz));
        int maxR = Math.max(g.sx, g.sz);
        long budget = 36L * 64 * Tune.PLAN_LOADS * (boxBusy ? 8 : 1);   // (SHULKER: a load for a box looks further ahead)
        int topY = g.oy + g.sy;
        outer:
        for (int pass = 0; !ahead && pass < (boxBusy ? 5 : 4) && colNext != null; pass++) {
            int from = pass < 2 ? 0 : pass == 2 ? 1 : pass == 3 ? Tune.AHEAD_NEAR : Tune.AHEAD_FAR, to = pass < 2 ? 1 : pass == 2 ? Tune.AHEAD_NEAR : pass == 3 ? Tune.AHEAD_FAR : 80;   // cells above the column's next one (pass 4: SHULKER packing only)
            if (slotsUsed >= capacity && pass >= 2) break;
            for (int r = 0; r <= maxR; r++) {
                for (int dz = -r; dz <= r; dz++) {
                    int z = bz + dz;
                    if (z < g.oz || z >= g.oz + g.sz) continue;
                    int step = (dz == -r || dz == r) ? 1 : 2 * r;
                    for (int dx = -r; dx <= r; dx += Math.max(1, step)) {
                        int x = bx + dx;
                        if (x < g.ox || x >= g.ox + g.sx) continue;
                        int y0 = colNext[col(x, z)];
                        if (y0 == NONE) continue;
                        if (pass == 0 && !eligible(x, z)) continue;
                        if (pass == 1 && eligible(x, z)) continue;
                        for (int y = y0 + from; y < Math.min(y0 + to, topY); y++) {
                            int i = g.idx(x, y, z);
                            if (!needs(i) || deferred.contains(i)) continue;
                            if (blocked.containsKey(i) && blocked.get(i) == surroundings(i)) continue;   // cannot go in as things stand
                            int t = g.tgt[i];
                            int it = StateInfo.item[t];
                            if (it == ItemInfo.AIR || StateInfo.itemCount[t] == 0 || isLate(i) || !spec(t).placeable) continue;
                            // (SHULKER) a kind the boxes hold is not loaded again until they hold less than BOX_RELOAD of it
                            // (logistics: reloading whenever the cells ahead needed more filled the boxes with second stacks
                            // of the big kinds, fewer kinds at hand, and trips went up 60 %)
                            if (boxed.contains(it) && boxLeft.getOrDefault(it, 0) >= BOX_RELOAD) continue;
                            int max = ItemInfo.maxStack(it);
                            int now = need.getOrDefault(it, 0);
                            int add = StateInfo.itemCount[t];
                            if (now == 0 || (now + add - 1) / max != (now - 1) / max) {
                                if (slotsUsed + 1 > capacity) continue;   // no room for another stack: this cell waits for the next trip
                                slotsUsed++;
                            }
                            need.put(it, now + add);
                            int extra = StateInfo.contentItem[t];
                            if (extra != ItemInfo.NONE) { if (!need.containsKey(extra)) slotsUsed++; need.merge(extra, 1, Integer::sum); }
                            // (TOOLWORK) the crop / stem that goes on this farmland comes along: planted right after the
                            // tilling (afterWork), else the farmland dries back to dirt before the crop's own turn
                            if (TOOLWORK && StateInfo.workTool[t] == 4 && y + 1 < g.oy + g.sy) {
                                int ia = g.idx(x, y + 1, z), ta = g.tgt[ia];
                                if (ta != 0 && needs(ia) && StateInfo.decorative(ta) && StateInfo.itemCount[ta] > 0) {
                                    int ca = StateInfo.item[ta];
                                    if (ca != ItemInfo.AIR) { if (!need.containsKey(ca)) slotsUsed++; need.merge(ca, 1, Integer::sum); }
                                }
                            }
                            if (--budget < 0) break outer;
                        }
                    }
                }
            }
        }
        // (multibot) a bot takes no more of a kind than its own share of the build still needs: the chests hold the
        // build's needs plus a small reserve, and a full stack fetched for one cell leaves a partner without
        if (sharedSupply) {
            Map<Integer, Integer> own = new java.util.HashMap<>();
            for (int y = g.oy; y < g.oy + g.sy; y++) for (int z = g.oz; z < g.oz + g.sz; z++) for (int x = g.ox; x < g.ox + g.sx; x++) {
                int i = g.idx(x, y, z);
                if (!needs(i)) continue;
                int t = g.tgt[i];
                own.merge(StateInfo.item[t], Math.max(1, StateInfo.itemCount[t]), Integer::sum);
                int extra = StateInfo.contentItem[t];
                if (extra != ItemInfo.NONE) own.merge(extra, 1, Integer::sum);
            }
            for (var e : need.entrySet()) {
                int it = e.getKey();
                if (it == scaffoldItem || it == towerItem) continue;
                e.setValue(Math.min(e.getValue(), own.getOrDefault(it, 0) + 2));
            }
        }
        if (fetchOnly != null) { need.clear(); need.putAll(fetchOnly); }
        if (alsoFetch != null) for (var e : alsoFetch.entrySet()) need.merge(e.getKey(), e.getValue(), Math::max);
        if (lavaOut != null && lavaOut.water != null && lavaOut.water.wantsBucket()) {   // (MCB_TOWATER: against the fire; the first on the list: a full bag puts back what comes last)
            Map<Integer, Integer> others = new LinkedHashMap<>(need);
            need.clear();
            need.put(ItemInfo.WATER_BUCKET, 1);
            others.forEach((it, n) -> need.merge(it, n, Math::max));
        }
        List<Site.Stock> todo = new ArrayList<>();
        Map<Integer, Integer> missing = new LinkedHashMap<>();
        for (var e : need.entrySet()) { int m = e.getValue() - count(e.getKey()); if (m > 0) missing.put(e.getKey(), m); }
        if (missing.isEmpty()) return;
        for (Site.Stock s : shutLast()) {
            if (s.count <= 0) continue;
            Integer m = missing.get(s.item);
            if (m == null || m <= 0) continue;
            todo.add(s);
            missing.put(s.item, m - s.count);
        }
        if (todo.isEmpty()) return;
        log("restock: " + todo.size() + " stacks");
        // most urgent first (the order in which the needs were collected)
        List<Integer> order = new ArrayList<>(need.keySet());
        todo.sort(java.util.Comparator.comparingInt(st -> order.indexOf(st.item)));
        chestTour(todo);   // (MCB_CHESTTOUR: by the shortest way round)
        boolean tidied = false, lent = false;
        java.util.Set<Long> shut = new java.util.HashSet<>();   // (registered containers this trip found no way to)
        boolean opened = false;
        int k = 0, roundsK = 0, lastK = -1;
        while (k < todo.size()) {
            Site.Stock first = todo.get(k);
            if (first.count <= 0) { k++; continue; }
            // RESTOCK_GUARD (bridging experiment): with a full inventory two wanted stacks of one
            // chest could be swapped for each other for ever (the least urgent one put back to take the other, and back) -
            // after 20 rounds at the same stack the bot goes on with what it has
            if (tidied && noRoomFor(first.item, need, order)) { k++; continue; }   // (MCB_FULLBAG)
            if (k == lastK) { if (++roundsK > 20) { restockGuards++; k++; continue; } } else { lastK = k; roundsK = 0; }
            int ax = standX(first), ay = standY(first), az = standZ(first);
            if (!(cx() == ax && cy() == ay && cz() == az)) {
                boolean ok = false, nsn = nsnKeep && noScaffoldNav;
                for (int attempt = 0; attempt < 2 && !ok; attempt++) {
                    // a route may not need more scaffolding than the bot still carries
                    ok = search(ax, ay, az, 200000);
                    // (MCB_CHESTWAY) The steps a search may take go by the distance, and a chest in the second row is seven blocks away with the whole
                    // first row in between. The next try, with twenty times the steps, may break through the build, and there is none while mending:
                    // the bot passed for cut off, beside its chests, and all the rest was put off.
                    if (!ok && !nav.exhausted && Finish.CHESTWAY) { nav.effort = 20; try { ok = search(ax, ay, az, 200000); } finally { nav.effort = 1; } }
                    if (ok && shortOfScaffold()) { noScaffoldNav = true; ok = search(ax, ay, az, 200000); noScaffoldNav = nsn; }
                    // (MCB_DOWNNOW) a way home that takes many loose blocks bridges through the air: straight down is cheaper (dacf10e4: 64 blocks for half the way, and none left at the end of it)
                    if (ok && nav.scaffoldMoves > 8) {
                        if (downNow()) { ok = false; attempt--; continue; }
                        ok = search(ax, ay, az, 200000);   // (its searches took the way's place)
                        if (ok && shortOfScaffold()) { noScaffoldNav = true; ok = search(ax, ay, az, 200000); noScaffoldNav = nsn; }
                    }
                    ok = ok && travel();
                }
                for (int attempt = 0; attempt < 2 && !ok && !mendOnly; attempt++) {
                    // shut in: break a way out through the build (what is broken is put back at the end)
                    nav.mine = this::mineTicks;
                    nav.effort = Tune.MINE_EFFORT;
                    ok = search(ax, ay, az, 200000);
                    if ((ok && shortOfScaffold()) || (!ok && attempt == 1)) { noScaffoldNav = true; ok = search(ax, ay, az, 400000); noScaffoldNav = nsn; }
                    if (!ok && attempt == 1) {
                        pocket = enclosed(); desperate = true;
                        ok = desperateSearch(ax, ay, az);
                        // (MCB_STANDPAID) the last resort lays blocks too: not along a way the bag cannot pay for
                        // (MCB_CLEANFREE: nor in the clean-up, where the loose blocks are the bot's way down from up high - blockDown takes two: it had 23 for a way of 24,
                        // laid them all, took them up again, each one lost 50 down, and stood there with none; 1a8623b3)
                        if (ok && (STAND_PAID && (!depot || DOWN_NOW) || keepsLoose()) && shortOfScaffold()) { unpaidRefused++; noScaffoldNav = true; try { ok = desperateSearch(ax, ay, az); } finally { noScaffoldNav = nsn; } }
                        desperate = false; if (ok && pocket) pocketWays++; pocket = false;
                    }
                    nav.mine = null;
                    nav.effort = 1;
                    ok = ok && travel();
                }
                // (FLOOD_SEAL) standing in water it cannot climb out of: drain it, then once more
                if (!ok && FLOOD_SEAL && unstrand()) { ok = search(ax, ay, az, 200000) && travel(); }
                // (survmid) MCB_PITESCAPE: shut in below the site's floor: climb out on a pillar first, then the way again
                if (!ok && PIT_ESCAPE && !depot && pitEscape(ax, ay, az)) continue;   // (out of the pit: this container's whole way once more)
                // (survmid) MCB_SUPPLYFIX: the stand registered for this container cannot be reached (the hut burned,
                // the way is blocked, the floor in front of the chest is gone): another stand in reach of it, waiting
                // and trying again; a container that is gone is dropped from the list (its items are drops now)
                if (!ok && SUPPLY_FIX && !depot) {
                    int r = recoverAccess(first, true);
                    if (r == 2) return;   // (containers found elsewhere and read: the next trip plans from the new list)
                    if (r == 0) { k++; continue; }
                    if (r == 1) ok = true;
                }
                // (MCB_LENDBLOCK) before the bot gives the containers up: a way it can pay for with build blocks it carries
                if (!ok && LEND_BLOCK && !depot && !lent && lend(ax, ay, az)) { lent = true; ok = travel(); }   // (the way lend() found, as it found it)
                // (MCB_BANLIFT) cut off while something is being poured: the cells kept free of temporary blocks for that bind it no longer (b0d224b2: through the glass roof into a room two
                // high, and the column out of it would have stood in such a cell: there to the end, 4,232 missing)
                if (!ok && BAN_LIFT && tempBan != null && !tempBan.test(0)) {
                    java.util.function.IntPredicate was = tempBan;
                    tempBan = null;
                    try { ok = search(ax, ay, az, 200000) && !shortOfScaffold() && travel(); } finally { tempBan = was; }
                }
                if (!ok) {
                    lendEnd();
                    if (verbose) {
                        StringBuilder sb2 = new StringBuilder("cannot reach chest; pos=" + String.format("%.2f,%.2f,%.2f", c.x() - g.ox, c.y() - g.oy, c.z() - g.oz) + " ground=" + c.onGround() + " stand=" + g.stand16(cx(), cy(), cz()) + " expanded=" + nav.expanded + " around (y+2..y-1; rows z-1..z+1, cols x-1..x+1):");
                        for (int dy = 2; dy >= -1; dy--) { sb2.append(" | y").append(dy >= 0 ? "+" : "").append(dy).append(':'); for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) sb2.append(' ').append(StateInfo.name(g.get(cx() + dx, cy() + dy, cz() + dz))); }
                        log(sb2.toString());
                        if (System.getenv("MCB_STRANDDIAG") != null) {
                            // (reach experiment, measuring) what the last-resort search may break around the bot, and why not
                            StringBuilder sb3 = new StringBuilder("STRANDDIAG exhausted=" + nav.exhausted + " mine ticks plain/desperate/reckless (y+3..y-2; rows z-2..z+2, cols x-2..x+2):");
                            for (int dy = 3; dy >= -2; dy--) { sb3.append(" | y").append(dy >= 0 ? "+" : "").append(dy).append(':'); for (int dz = -2; dz <= 2; dz++) { sb3.append(" /"); for (int dx = -2; dx <= 2; dx++) {
                                int qx = cx() + dx, qy = cy() + dy, qz = cz() + dz;
                                int a0 = mineTicks(qx, qy, qz);
                                desperate = true; pocket = true; int a1 = mineTicks(qx, qy, qz); reckless = true; int a2 = mineTicks(qx, qy, qz); reckless = false; pocket = false; desperate = false;
                                sb3.append(' ').append(g.get(qx, qy, qz) == 0 ? "." : a0 + "," + a1 + "," + a2 + (g.stand16(qx, qy, qz) >= 0 ? "s" : ""));
                            } } }
                            log(sb3.toString());
                            // (survmid, measuring) the bot's own view round the chest's stand: s = stand16 >= 0 at the stand's
                            // level, h = a hazard at feet/head/floor, d = door, c = container, G = the stand, # = solid, . = air (no floor)
                            StringBuilder sb4 = new StringBuilder("STRANDMAP goal " + rel(ax, ay, az) + " stand16=" + g.stand16(ax, ay, az) + " goalFeet=" + StateInfo.name(g.get(ax, ay, az)) + " goalFloor=" + StateInfo.name(g.get(ax, ay - 1, az)) + ":");
                            for (int dz = -7; dz <= 7; dz++) { sb4.append(" | ").append(az + dz - g.oz).append(' '); for (int dx = -7; dx <= 7; dx++) {
                                int qx = ax + dx, qz = az + dz; int f = g.get(qx, ay, qz), hd = g.get(qx, ay + 1, qz), fl = g.get(qx, ay - 1, qz);
                                char ch = dx == 0 && dz == 0 ? 'G' : StateInfo.chest[f] ? 'c' : StateInfo.doorEdges[f] != 0 ? 'd' : (StateInfo.hazard[f] || StateInfo.hazard[hd] || StateInfo.hazard[fl]) ? 'h' : g.stand16(qx, ay, qz) >= 0 ? 's' : f != 0 ? '#' : '.';
                                sb4.append(ch); } }
                            log(sb4.toString());
                        }
                    }
                    // (registered containers) another one may hold the same, or something else that is wanted
                    if (!depot && !c.dead()) {
                        boolean more = planWithout(first, todo, k, need, order, shut);
                        if (more && shut.size() < SHUT_MAX) { log("restock: no way to the container at " + rel(first.chestX, first.chestY, first.chestZ) + ", going on with " + (todo.size() - k) + " stacks elsewhere"); lastK = -1; continue; }
                        if (!more && opened) break;
                    }
                    // MCB_DOWNNOW: no way to the chests from up here, and loose blocks still in the bag: down with them now, and the way asked once more. (It went on with what it carried, and when
                    // the last loose block was gone there was no way down any more: half of 9a4ffd64 given up.) Once per cell.
                    if (downNow()) { lastK = -1; continue; }
                    stranded = true; strandedTick = ticks; lendRefused = LEND_BLOCK && !depot && !lent; return;
                }
                stranded = false;
            }
            lendEnd();
            // (MCB_SUPPLYFIX) at the stand, and the container is not there any more: dropped, and looked for elsewhere
            if (SUPPLY_FIX && !depot && g.in(first.chestX, first.chestY, first.chestZ) && !isContainerHere(first.chestX, first.chestY, first.chestZ)) {
                if (recoverAccess(first, true) == 2) return;
                k++; continue;
            }
            settle();
            aimContainer(first);
            c.clickUse();
            tick();
            // (registered containers) the screen opens when the server says so: wait for it a while (latency, Timer)
            for (int w = 0; w < 40 && !c.containerOpen() && c.waitingForServer(w); w++) tick();
            if (!c.containerOpen()) { tick(); if (!c.containerOpen()) {
                if (verbose && chestLogs++ < 20) log("chest at " + rel(first.chestX, first.chestY, first.chestZ) + " did not open; hit=" + (c.lastHit() == null ? "none" : rel(c.lastHit().x, c.lastHit().y, c.lastHit().z) + " " + StateInfo.name(g.get(c.lastHit().x, c.lastHit().y, c.lastHit().z))) + " above=" + StateInfo.name(g.get(first.chestX, first.chestY + 1, first.chestZ)) + " pos=" + String.format("%.2f,%.2f,%.2f", c.x() - g.ox, c.y() - g.oy, c.z() - g.oz) + " screen=" + c.screenOpen() + " sneaking=" + c.sneaking());
                k++; continue; } }
            opened = true;
            shutAt.remove(mcb.game.Pos.pack(first.chestX, first.chestY, first.chestZ));
            // make room: put back what this load does not call for, and whole stacks beyond what it calls for
            boolean deposited = false;
            for (int inv = 0; inv < 36 && !tidied; inv++) {
                Stack st = c.inventorySlot(inv);
                if (st.isEmpty()) continue;
                if (keepItem(st.getItem()) || stays(inv) || c.ownTool(inv) || ownFood(st.getItem(), need)) continue;   // (SHULKER: the boxes and the box tool stay with the bot; the player's own tools too)
                Integer want = need.get(st.getItem());
                if (want != null && count(st.getItem()) - st.getCount() < want) continue;
                // (MCB_CATCH, where falls hurt: the catch's reserve stays carried; put back, the next fall had nothing to
                // place - 7f854a1f, ca52dff3 "noitem")
                if (CATCH && rules.fallDamage && st.getItem() == mcb.build.ItemInfo.SCAFFOLDING && c.count(st.getItem()) - st.getCount() < CATCH_RESERVE) { catchKept++; continue; }
                int menuSlot = invSlot(inv);
                if (menuSlot >= c.menuSize()) break;
                int before = st.getCount();
                c.clickSlot(menuSlot, 0, SlotClick.QUICK_MOVE);
                tick();
                if (c.inventorySlot(inv).isEmpty() || c.inventorySlot(inv).getCount() != before) deposited = true;
            }
            // still crowded (the chest took nothing more)? then the tidying goes on at the next chest
            int unneeded = 0;
            for (int inv = 0; inv < 36; inv++) { Stack st = c.inventorySlot(inv); if (!st.isEmpty() && !need.containsKey(st.getItem()) && !keepItem(st.getItem()) && !c.ownTool(inv) && !ownFood(st.getItem(), need) && (theirs.isEmpty() || !stays(inv)) || keep.contains(st.getItem())) unneeded++; }
            tidied = unneeded == 0 || freeSlots() >= Tune.TIDY_FREE;
            // everything on the list that this chest holds
            for (int j = k; j < todo.size(); j++) {
                Site.Stock s = todo.get(j);
                if (s.count <= 0 || s.chestX != first.chestX || s.chestY != first.chestY || s.chestZ != first.chestZ) continue;
                if (j != k && missingNow(need, s.item) <= 0) continue;
                Stack inSlot = c.menuSlot(s.slot);
                if (inSlot.isEmpty() || inSlot.getItem() != s.item) {
                    // not what the list says is here: believe the chest
                    log("chest slot " + s.slot + " at " + rel(s.chestX, s.chestY, s.chestZ) + " holds " + inSlot + ", expected " + s.item + " x" + s.count);
                    s.count = inSlot.isEmpty() || inSlot.getItem() != s.item ? 0 : inSlot.getCount();
                    continue;
                }
                // (registered containers, where the loose blocks may lie in the last container visited) build material
                // does not take the slots still wanted for temporary blocks
                if (finiteSupply() && s.item != mustFetch && !isLoose(s.item) && s.item != towerItem && freeSlots() <= tempSlotsWanted(need)) { if (j == k) s.count = -s.count - 1; continue; }
                // PICK_ROOM (with PICKUP): nor the last PICK_ROOM free slots - the drops it picks up need room
                if (PICK_ROOM > 0 && pickupMode() && s.item != mustFetch && !isLoose(s.item) && s.item != towerItem && freeSlots() <= PICK_ROOM) { if (j == k) s.count = -s.count - 1; continue; }
                if (noRoomFor(s.item, need, order)) { if (j == k) s.count = -s.count - 1; continue; }   // (MCB_FULLBAG)
                int before = count(s.item);
                if (freeSlots() == 0 && order.indexOf(s.item) < Tune.URGENT) {
                    // no room for something urgent: the least urgent stack carried goes back into this chest
                    int victim = -1, worst = order.indexOf(s.item);
                    for (int inv = 0; inv < 36; inv++) {
                        Stack st = c.inventorySlot(inv);
                        if (st.isEmpty() || st.getItem() == scaffoldItem || st.getItem() == towerItem || keepItem(st.getItem()) || stays(inv) || c.ownTool(inv) || ownFood(st.getItem(), need)) continue;
                        int pr = order.indexOf(st.getItem());
                        if (pr < 0) pr = Integer.MAX_VALUE;
                        if (pr > worst) { worst = pr; victim = inv; }
                    }
                    if (victim >= 0) {
                        int menuSlot = invSlot(victim);
                        if (menuSlot < c.menuSize()) { c.clickSlot(menuSlot, 0, SlotClick.QUICK_MOVE); tick(); deposited = true; }
                    }
                }
                if (finiteSupply() && freeSlots() == 0 && (isLoose(s.item) || s.item == towerItem) && swapIn(s, need)) { deposited = true; swapsIn++; continue; }
                c.clickSlot(s.slot, 0, SlotClick.QUICK_MOVE);
                tick();
                if ((sharedSupply || exactStacks.contains(s)) && s.item != scaffoldItem && s.item != towerItem && need.containsKey(s.item)) putBack(s, count(s.item) - need.get(s.item));
                s.count = c.menuSlot(s.slot).getCount();
                if (count(s.item) == before) { if (verbose) log("taking " + s.item + " from slot " + s.slot + " did not arrive; free=" + freeSlots()); if (j == k) s.count = -s.count - 1; }
            }
            // (a stack that would not come - no room - is left for the next trip)
            if (first.count < 0) { first.count = -first.count - 1; k++; }
            if (deposited && c.menuSize() > 36) {
                int nSlots = c.menuSize() - 36;
                // the chest's contents changed in ways the list does not know: read them off the open screen
                for (Site.Stock s : stock) if (s.chestX == first.chestX && s.chestY == first.chestY && s.chestZ == first.chestZ) s.count = 0;
                for (int slot = 0; slot < nSlots; slot++) {
                    Stack st = c.menuSlot(slot);
                    if (st.isEmpty()) continue;
                    Site.Stock found = null;
                    for (Site.Stock s : stock) if (s.chestX == first.chestX && s.chestY == first.chestY && s.chestZ == first.chestZ && s.slot == slot) { found = s; break; }
                    if (found == null) { Site.Stock ns = new Site.Stock(st.getItem(), st.getCount(), first.chestX, first.chestY, first.chestZ, slot); ns.setAccess(first); stock.add(ns); }
                    else { found.item = st.getItem(); found.count = st.getCount(); }
                }
            }
            c.closeScreen();
            tick();
        }
        if (!shut.isEmpty()) {
            // cut off all the same, if the item in hand or the temporary blocks are only where there is no way to
            stranded = true;   // (so that a kind of loose block it carries takes over from one it cannot get)
            switchLoose();
            boolean cut = false;
            for (Site.Stock s : stock) {
                if (s.count <= 0 || missingNow(need, s.item) <= 0 || !shut.contains(mcb.game.Pos.pack(s.chestX, s.chestY, s.chestZ))) continue;
                cut |= s.item == mustFetch && count(s.item) == 0 || isLoose(s.item) && (looseCarried() < 64 || s.item == scaffoldItem && count(s.item) < 64) || s.item == towerItem && count(s.item) < 64;
            }
            stranded = cut;
            if (cut) strandedTick = ticks;
        }
    }

    /** (Registered containers) A trip gives up, cut off, once it found no way to this many: each costs up to ten searches (0.3 s of
     *  the bot's time on a large site), and mostly it is the bot that is shut in. */
    static final int SHUT_MAX = 4;
    /** ... and when a trip last found no way to a container: those are gone to last, the longest ago first, so the next trip tries others. */
    private final Map<Long, Long> shutAt = new java.util.HashMap<>();
    private List<Site.Stock> shutLast() {
        if (shutAt.isEmpty()) return stock;
        List<Site.Stock> l = new ArrayList<>(stock);
        l.sort(java.util.Comparator.comparingLong(s -> shutAt.getOrDefault(mcb.game.Pos.pack(s.chestX, s.chestY, s.chestZ), -1L)));
        return l;
    }

    /** (Registered containers) No way to this one: its stacks leave the trip's list (from entry k on), and what they were to
     *  give is planned from the containers not shut off. False if nothing is left to go for. */
    private boolean planWithout(Site.Stock at, List<Site.Stock> todo, int k, Map<Integer, Integer> need, List<Integer> order, java.util.Set<Long> shut) {
        long key = mcb.game.Pos.pack(at.chestX, at.chestY, at.chestZ);
        shut.add(key);
        shutAt.put(key, ticks);
        List<Site.Stock> rest = todo.subList(k, todo.size());
        java.util.Set<Integer> lost = new java.util.LinkedHashSet<>();
        for (Site.Stock s : rest) if (shut.contains(mcb.game.Pos.pack(s.chestX, s.chestY, s.chestZ))) lost.add(s.item);
        rest.removeIf(s -> s.count <= 0 || shut.contains(mcb.game.Pos.pack(s.chestX, s.chestY, s.chestZ)));
        for (int it : lost) {
            int m = missingNow(need, it);
            for (Site.Stock s : rest) if (s.item == it) m -= s.count;
            for (Site.Stock s : shutLast()) {
                if (m <= 0) break;
                if (s.count <= 0 || s.item != it || rest.contains(s) || shut.contains(mcb.game.Pos.pack(s.chestX, s.chestY, s.chestZ))) continue;
                rest.add(s);
                m -= s.count;
            }
        }
        rest.sort(java.util.Comparator.comparingInt(st -> order.indexOf(st.item)));
        return !rest.isEmpty();
    }

    /** (multibot) A partner draws on the same chests: what was taken beyond what is
     *  wanted goes back, by hand - the stack picked up, then one right click per item either back into the chest slot or
     *  into the inventory slot, whichever is fewer, and the rest put down where it belongs. */
    public long putBackItems, putBackClicks;
    void putBack(Site.Stock s, int over) {
        for (int inv = 35; inv >= 0 && over > 0; inv--) {
            Stack st = c.inventorySlot(inv);
            if (st.isEmpty() || st.getItem() != s.item) continue;
            Stack ch = c.menuSlot(s.slot);
            if (!ch.isEmpty() && ch.getItem() != s.item) return;
            int q = st.getCount(), back = Math.min(over, q), keep = q - back;
            int menuSlot = invSlot(inv);
            if (menuSlot >= c.menuSize()) return;
            c.clickSlot(menuSlot, 0, SlotClick.PICKUP);
            if (back <= keep) {
                for (int r = 0; r < back; r++) c.clickSlot(s.slot, 1, SlotClick.PICKUP);
                c.clickSlot(menuSlot, 0, SlotClick.PICKUP);
            } else {
                for (int r = 0; r < keep; r++) c.clickSlot(menuSlot, 1, SlotClick.PICKUP);
                c.clickSlot(s.slot, 0, SlotClick.PICKUP);
            }
            putBackClicks += Math.min(back, keep) + 2;
            while (c.queuedSlotClicks() > 0) tick();
            tick();
            putBackItems += back;
            over -= back;
        }
    }

    /** The open container screen's slot number of player inventory slot inv (0-8 hotbar, 9-35 main),
     *  for a container of any size (a chest, a double chest, a barrel, a shulker box). */
    int invSlot(int inv) {
        int n = c.menuSize() - 36;
        return inv < 9 ? n + 27 + inv : n + (inv - 9);
    }

    /** (The client mod) Reads every registered container once: walks there, opens it, writes down what is in it. */
    /** (survmid) MCB_SUPPLYFIX (owner 12-09, "make the recovery general"): when the way to a container's registered stand
     *  fails, (1) a container that is no longer there is dropped from the list; (2) another stand is looked for: a cell
     *  the bot can stand in (no hazard at feet, head or floor) from which the container's block is within reach,
     *  nearest the bot first, at most SUPPLY_TRIES routes; the container's entries take the new stand; (3) none: the
     *  bot waits SUPPLY_WAIT ticks where it is (fights and the night hook run) and tries again, at most SUPPLY_WAITS
     *  times, then it is stranded as before. Returns 1 = at a new stand, 0 = container gone, -1 = no way. Containers
     *  that moved: MCB_SUPPLYFIX also re-reads containers it finds in the grid near the old ones (supplyRescan). */
    static final boolean SUPPLY_FIX = Sw.env("MCB_SUPPLYFIX") != null;
    static final int SUPPLY_TRIES = Sw.envInt("MCB_SUPPLYFIX_TRIES", 12), SUPPLY_WAIT = Sw.envInt("MCB_SUPPLYFIX_WAIT", 600), SUPPLY_WAITS = Sw.envInt("MCB_SUPPLYFIX_WAITS", 6);
    public static long supplyNewStands, supplyGone, supplyWaits, supplyFails, supplyRounds;
    /** MCB_SUPPLYFIX_ROUNDS (4): after the repair, rounds of wait + repair again while the build fails (see Builder.run). */
    static final int SUPPLY_ROUNDS = Sw.envInt("MCB_SUPPLYFIX_ROUNDS", 4);
    /** (survmid) MCB_SUPPLYWAITCAP (off; with MCB_SUPPLYFIX): the wait-and-retry of recoverAccess only while waiting can help
     *  (a hostile mob within 16 blocks, or night/thunder), and no waits at all for a container whose recovery already
     *  failed twice (then it is as before SUPPLYFIX: no stand, stranded at once). */
    static final boolean WAIT_CAP = SUPPLY_FIX && Sw.env("MCB_SUPPLYWAITCAP") != null;
    public static long supplyWaitsSkipped;
    final java.util.HashMap<Integer, Integer> supplyFullFails = new java.util.HashMap<>();
    private boolean waitHelps() {
        long t = c.dayTime();
        return c.hostiles(16).length > 0 || (t >= 12542 && t < 23460) || c.thunder();
    }
    /** Ticks of the last full failure (all waits used): another full round only after SUPPLY_WAIT * SUPPLY_WAITS more. */
    long supplyFailTick = -1_000_000;
    /** ... and of each container's own last failure: until then another container is still looked at once, without waits. */
    final java.util.HashMap<Integer, Long> supplyFailAt = new java.util.HashMap<>();

    int recoverAccess(Site.Stock first, boolean mayRescan) {
        int x = first.chestX, y = first.chestY, z = first.chestZ;
        if (g.in(x, y, z) && !isContainerHere(x, y, z)) {
            supplyGone++;
            if (Trace.sink != null) Trace.sink.event(ticks, "supply_gone", x, y, z, "container gone: " + mcb.build.StateInfo.name(g.get(x, y, z)));
            for (Site.Stock s : stock) if (s.chestX == x && s.chestY == y && s.chestZ == z) s.count = 0;
            if (mayRescan && supplyRescan(x, y, z) > 0) return 2;
            return 0;
        }
        int ckey = (x * 31 + y) * 31 + z;
        long again = (long) SUPPLY_WAIT * SUPPLY_WAITS;
        if (ticks - supplyFailAt.getOrDefault(ckey, -1_000_000L) < again) return -1;
        boolean once = ticks - supplyFailTick < again;
        int rounds = once || WAIT_CAP && supplyFullFails.getOrDefault(ckey, 0) >= 2 ? 0 : SUPPLY_WAITS;
        for (int round = 0; round <= rounds && !c.dead(); round++) {
            if (round > 0) {
                // (survmid) MCB_SUPPLYWAITCAP: waiting only helps against what passes (mobs at the way, the night); when the
                // way is blocked by the build itself it never does (3aa40858 client: 336 waits, FAIL; SUPPLYFIX off: PASS)
                if (WAIT_CAP && !waitHelps()) { supplyWaitsSkipped++; break; }
                supplyWaits++;
                if (Trace.sink != null) Trace.sink.event(ticks, "supply_wait", x, y, z, "no stand in reach of the container could be reached; waiting " + SUPPLY_WAIT);
                for (int w = 0; w < SUPPLY_WAIT && !c.dead(); w++) { if (w % 20 == 0) careHook(); tick(); }
                if (!c.onGround()) settle();
            }
            int[] st = newStand(first);
            if (st != null) {
                for (Site.Stock s : stock) if (s.chestX == x && s.chestY == y && s.chestZ == z) { s.ax = st[0]; s.ay = st[1]; s.az = st[2]; }
                supplyNewStands++;
                if (Trace.sink != null) Trace.sink.event(ticks, "supply_stand", st[0], st[1], st[2], "new stand for the container at " + rel(x, y, z));
                return 1;
            }
        }
        supplyFails++; supplyFailAt.put(ckey, ticks);
        if (once) return -1;
        supplyFailTick = ticks;
        if (WAIT_CAP) supplyFullFails.merge(ckey, 1, Integer::sum);
        if (mayRescan && supplyRescan(x, y, z) > 0) return 2;
        return -1;
    }

    /** MCB_LENDBLOCK: a plain way (nothing broken) to the stand at (x, y, z) whose bridge and pillar blocks the loose ones
     *  and one kind of build block in the bag cover: the bot lends that kind until it is at a container. */
    boolean lend(int x, int y, int z) {
        boolean had = haveScaffold;
        haveScaffold = true;
        unreachable.clear();
        int st = 0;
        boolean found = search(x, y, z, 200000);
        int bridges = found ? nav.scaffoldMoves : 0, towers = found ? nav.towerMoves : 0;
        boolean noTowers = false;
        // (towers there is no scaffolding for: a way without any, or the shorter one through them hides it)
        if (found && nav.towerMoves > count(towerItem)) {
            noTowers = true;
            towersOff = true; try { found = search(x, y, z, 200000); } finally { towersOff = false; }
            if (found) { bridges = nav.scaffoldMoves; towers = nav.towerMoves; }
        }
        if (found)
            st = lendState(looseStates, scaffoldItem, this::count, pickaxe() != ItemInfo.NONE, nav.scaffoldMoves);
        if (st == 0) {
            if (Trace.sink != null || verbose) lendNo(x, y, z, found, bridges, towers, noTowers);
            haveScaffold = had; unreachable.clear(); return false;
        }
        lends++;
        log("lending: no way to the container with " + count(scaffoldItem) + " loose; " + nav.scaffoldMoves + " needed, " + count(StateInfo.item[st]) + " " + StateInfo.name(st) + " carried");
        if (Trace.sink != null) Trace.sink.event(ticks, "lend", cx(), cy(), cz(), "bridging home with " + StateInfo.name(st));
        lentState = st;
        lentBack = scaffoldState;
        lendNext();
        return true;
    }

    /** A refused lend(), for the trace ("lendno") and the verbose log. It only reads, so no move changes
     *  (MCB_LENDNO_DEEP searches once more, and nothing walks what it finds). */
    private void lendNo(int x, int y, int z, boolean found, int bridges, int towers, boolean noTowers) {
        boolean pick = pickaxe() != ItemInfo.NONE;
        boolean limit = !found && !nav.exhausted;
        String why = found ? lendWhy(looseStates, scaffoldItem, this::count, pick, bridges)
                : noTowers && towers > 0 ? "no way found without towers it has no scaffolding for"
                : limit ? "search ended at its node limit" : "there is no way";
        if (!lendNoSeen.add(cx() + "," + cy() + "," + cz() + " " + why)) return;
        int plain = plainKind(looseStates, this::count, pick);
        String d = "found=" + (found ? "yes" : "no") + " limit=" + (limit ? "yes" : "no") + " expanded=" + nav.expanded + " budget=" + nav.lastBudget
                + " bridge=" + bridges + " towers=" + towers + " loose=" + count(scaffoldItem) + " scaffolding=" + count(towerItem)
                + " plain=" + (plain == 0 ? "none" : StateInfo.name(plain) + ":" + count(StateInfo.item[plain]))
                + " goal=" + rel(x, y, z) + " why=" + why;
        if (!found && LENDNO_DEEP) d += " | " + lendDeep(x, y, z, noTowers);
        log("lendno: " + d);
        if (Trace.sink != null) Trace.sink.event(ticks, "lendno", cx(), cy(), cz(), d);
    }

    /** MCB_LENDNO_DEEP: lend()'s last search with five times its node limit. The navigator only: no tick, no move. */
    private String lendDeep(int x, int y, int z, boolean noTowers) {
        int limit = 5 * nav.lastBudget, extra = nav.extraEffort;
        boolean thrifty = cleaning && forceMine, on = nav.towersOn, ok;
        String towered = "";
        nav.extraEffort = limit;
        if (noTowers) nav.towersOn = false;
        if (thrifty) { nav.mine = this::mineTicks; nav.towerPenalty = thriftyTower(); nav.scaffoldPenalty = thriftyLoose(); nav.effort = Tune.THR_EFFORT; }
        if (noTowers) towersOff = true;
        try {
            ok = nav.search(cx(), cy(), cz(), x, y, z, limit, this::scaffoldOk);
            // as in lend(): towers there is no scaffolding for hide a way without them
            if (ok && !noTowers && nav.towerMoves > count(towerItem)) {
                towered = " (with towers it lacks: bridge=" + nav.scaffoldMoves + " towers=" + nav.towerMoves + ")";
                towersOff = true; nav.towersOn = false;
                ok = nav.search(cx(), cy(), cz(), x, y, z, limit, this::scaffoldOk);
            }
        } finally {
            if (thrifty) { nav.mine = null; nav.towerPenalty = towerPrice(); nav.scaffoldPenalty = loosePrice(); nav.effort = 1; }
            towersOff = false;
            nav.towersOn = on;
            nav.extraEffort = extra;
        }
        return "deep: found=" + (ok ? "yes bridge=" + nav.scaffoldMoves + " towers=" + nav.towerMoves : "no limit=" + (nav.exhausted ? "no" : "yes"))
                + " expanded=" + nav.expanded + " budget=" + limit + towered;
    }

    /** Containers in the grid within 16 of (x, y, z), outside the build box, that the bot does not know yet (moved or
     *  new supply chests): registered with a stand in reach (one block of a double chest only) and read by a survey.
     *  Returns how many were added. */
    public static long supplyRescans, supplyFound;
    int supplyRescan(int x, int y, int z) {
        java.util.Set<Long> known = new java.util.HashSet<>();
        for (Site.Stock s : stock) known.add(mcb.game.Pos.pack(s.chestX, s.chestY, s.chestZ));
        known.addAll(supplyBlocks);
        int added = 0;
        supplyRescans++;
        for (int qy = y - 4; qy <= y + 4; qy++) for (int qz = z - 16; qz <= z + 16; qz++) for (int qx = x - 16; qx <= x + 16; qx++) {
            if (!g.in(qx, qy, qz) || g.inBox(qx, qy, qz) || !isContainerHere(qx, qy, qz)) continue;
            long key = mcb.game.Pos.pack(qx, qy, qz);
            if (known.contains(key)) continue;
            boolean half = false;
            for (int d = 0; d < 4 && !half; d++) { int nx = qx + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = qz + (d == 2 ? 1 : d == 3 ? -1 : 0); if (known.contains(mcb.game.Pos.pack(nx, qy, nz)) && mcb.build.StateInfo.chest[g.get(nx, qy, nz)] && mcb.build.StateInfo.chest[g.get(qx, qy, qz)]) half = true; }
            known.add(key);
            if (half) continue;
            Site.Stock ns = new Site.Stock(mcb.build.ItemInfo.AIR, 0, qx, qy, qz, 0);
            int[] st = standInReach(qx, qy, qz);
            if (st == null) continue;
            ns.ax = st[0]; ns.ay = st[1]; ns.az = st[2]; ns.px = qx + 0.5; ns.py = qy + 0.45; ns.pz = qz + 0.5;
            stock.add(ns); supplyBlocks.add(key); added++;
            if (Trace.sink != null) Trace.sink.event(ticks, "supply_found", qx, qy, qz, "container not on the list: " + mcb.build.StateInfo.name(g.get(qx, qy, qz)));
        }
        if (added > 0) { supplyFound += added; survey(); }
        return added;
    }

    /** A standable cell (no hazard) from which (x, y, z) is in reach, nearest the bot; no travel. */
    int[] standInReach(int x, int y, int z) {
        int[] best = null; int bd = Integer.MAX_VALUE;
        for (int dy = -3; dy <= 2; dy++) for (int dz = -4; dz <= 4; dz++) for (int dx = -4; dx <= 4; dx++) {
            int sx = x + dx, sy = y + dy, sz = z + dz;
            if (!g.in(sx, sy, sz) || g.stand16(sx, sy, sz) < 0 || (dx == 0 && dz == 0)) continue;
            int f = g.get(sx, sy, sz), h = g.get(sx, sy + 1, sz), fl = g.get(sx, sy - 1, sz);
            if (mcb.build.StateInfo.hazard[f] || mcb.build.StateInfo.hazard[h] || mcb.build.StateInfo.hazard[fl]) continue;
            double ex = sx + 0.5, ey = sy + g.stand16(sx, sy, sz) / 16.0 + 1.62, ez = sz + 0.5;
            double px = Math.max(x, Math.min(x + 1, ex)), py = Math.max(y, Math.min(y + 1, ey)), pz = Math.max(z, Math.min(z + 1, ez));
            if (Math.sqrt((px - ex) * (px - ex) + (py - ey) * (py - ey) + (pz - ez) * (pz - ez)) > 4.2) continue;
            int dd = Math.abs(sx - cx()) + Math.abs(sz - cz()) + 2 * Math.abs(sy - cy());
            if (dd < bd) { bd = dd; best = new int[] {sx, sy, sz}; }
        }
        return best;
    }

    boolean isContainerHere(int x, int y, int z) {
        int w = g.get(x, y, z);
        if (w == 0) return false;
        String n = mcb.build.StateInfo.name(w);
        return mcb.build.StateInfo.chest[w] || n.contains("chest") || n.contains("barrel") || n.contains("shulker_box");
    }

    /** A reachable stand from which the container block is in reach; the bot is there when it returns non-null. */
    int[] newStand(Site.Stock first) {
        int[] unpaid = null;   // (the first stand whose way was refused for want of blocks)
        int x = first.chestX, y = first.chestY, z = first.chestZ;
        java.util.List<int[]> cand = new java.util.ArrayList<>();
        for (int dy = -3; dy <= 2; dy++) for (int dz = -4; dz <= 4; dz++) for (int dx = -4; dx <= 4; dx++) {
            int sx = x + dx, sy = y + dy, sz = z + dz;
            if (!g.in(sx, sy, sz) || g.stand16(sx, sy, sz) < 0) continue;
            int f = g.get(sx, sy, sz), h = g.get(sx, sy + 1, sz), fl = g.get(sx, sy - 1, sz);
            if (mcb.build.StateInfo.hazard[f] || mcb.build.StateInfo.hazard[h] || mcb.build.StateInfo.hazard[fl]) continue;
            // the eye (standing) to the nearest point of the container's block
            double ex = sx + 0.5, ey = sy + g.stand16(sx, sy, sz) / 16.0 + 1.62, ez = sz + 0.5;
            double px = Math.max(x, Math.min(x + 1, ex)), py = Math.max(y, Math.min(y + 1, ey)), pz = Math.max(z, Math.min(z + 1, ez));
            double d = Math.sqrt((px - ex) * (px - ex) + (py - ey) * (py - ey) + (pz - ez) * (pz - ez));
            if (d > 4.2 || (dx == 0 && dz == 0 && dy >= -1 && dy <= 0)) continue;
            double fromBot = Math.abs(sx - cx()) + Math.abs(sz - cz()) + 2 * Math.abs(sy - cy());
            cand.add(new int[] {sx, sy, sz, (int) (fromBot * 4 + d)});
        }
        cand.sort(java.util.Comparator.comparingInt(a -> a[3]));
        int tries = 0;
        for (int[] cd : cand) {
            if (tries++ >= SUPPLY_TRIES) break;
            if (cx() == cd[0] && cy() == cd[1] && cz() == cd[2]) return cd;
            long before = unpaidRefused;
            boolean ok = searchPaid(cd);
            if (!ok) { nav.mine = this::mineTicks; nav.effort = 20; try { ok = searchPaid(cd); } finally { nav.mine = null; nav.effort = 1; } }
            if (!ok && unpaid == null && unpaidRefused > before) unpaid = cd;
            if (ok && travel() && cx() == cd[0] && cy() == cd[1] && cz() == cd[2]) return cd;
        }
        if (unpaid != null) walkFree(unpaid);
        return null;
    }

    /** MCB_STANDPAID: a way to a container is walked only if the temporary blocks in the bag (with what is lent) cover
     *  it. Another stand by a container (and the shut-in bot's last resort) walked whatever the search found, until the
     *  blocks ran out, and left the bot at the end of its own bridge. */
    static final boolean STAND_PAID = Sw.env("MCB_STANDPAID") != null;
    public long unpaidRefused;

    /** A route to the cell; with MCB_STANDPAID one that needs more blocks than are carried is searched again without any. */
    private boolean searchPaid(int[] to) {
        if (!search(to[0], to[1], to[2], 200000)) return false;
        if (!STAND_PAID && !keepsLoose() || !shortOfScaffold()) return true;
        // (towers there is no scaffolding for hide a way over bridges the bag does pay for)
        if (nav.towerMoves > count(towerItem)) { towersOff = true; try { if (search(to[0], to[1], to[2], 200000) && !shortOfScaffold()) return true; } finally { towersOff = false; } }
        unpaidRefused++;
        boolean nsn = noScaffoldNav;
        noScaffoldNav = true;
        try { return search(to[0], to[1], to[2], 200000); } finally { noScaffoldNav = nsn; }
    }

    /** Refused for want of blocks: the part of that way up to the first block it would lay is walked all the same, so the
     *  bot still comes nearer and the next search starts from there. */
    private void walkFree(int[] to) {
        if (!search(to[0], to[1], to[2], 200000)) return;
        int k = 1;
        while (k < nav.length && nav.move[k] != Nav.BRIDGE && nav.move[k] != Nav.PILLAR && nav.move[k] != Nav.STILT && nav.move[k] != Nav.WING && nav.move[k] != Nav.TOWER) k++;
        if (k < 2) return;
        nav.length = k;
        travel();
    }

    private boolean desperateSearch(int x, int y, int z) {
        boolean ok = search(x, y, z, 400000);
        if (!ok && pocket) { reckless = true; try { ok = search(x, y, z, 400000); } finally { reckless = false; } if (ok) recklessWays++; }
        return ok;
    }

    /** (survmid) MCB_CHESTAIM: a container is clicked with a look (or ANYFACE's forced hit) on the container block
     *  itself, not at a fixed point of it. The fixed point (the block's centre, 0.45 up) is seen past the edge of the
     *  block above from a stand close beside it, so with chests two high the click opened the upper chest: in the
     *  survival hut the lower chest on the far wall was read as the spare-kit chest above it, and its 54 stacks never
     *  came out (5022b206: sand out of stock after 770 of 3,002). Falls back to the fixed point if no aim is found. */
    static final boolean CHEST_AIM = Sw.env("MCB_CHESTAIM") != null;
    public static long chestAims, chestAimFallbacks;
    /** (survmid, owner 12-10: "don't cast a ray for the chests ... just send a packet to open the chest") MCB_CHESTDIRECT:
     *  the use-click on a container is made on the intended container's own block position, as a forced hit (ANYFACE's
     *  mechanism): the face toward the player's eye and a point on that face. No look ray, no visibility check, no turn
     *  (the view stays where it is; 9b9t allows a click without looking at the block, owner 12-07). The server's reach is
     *  the only rule. Stands were already chosen by reach alone (no sight), so they are unchanged. Wins over CHESTAIM. */
    static final boolean CHEST_DIRECT = Sw.env("MCB_CHESTDIRECT") != null;
    public static long chestDirects;
    /** The direct hit on block (x,y,z) seen from eye (ex,ey,ez): the face whose normal points most toward the eye
     *  (3D data value: 0 down, 1 up, 2 north, 3 south, 4 west, 5 east) and the eye's nearest point on that face. */
    public static mcb.game.Hit directHit(int x, int y, int z, double ex, double ey, double ez) {
        double dx = ex - (x + 0.5), dy = ey - (y + 0.5), dz = ez - (z + 0.5);
        double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
        double px = Math.max(x + 0.05, Math.min(x + 0.95, ex)), py = Math.max(y + 0.05, Math.min(y + 0.95, ey)), pz = Math.max(z + 0.05, Math.min(z + 0.95, ez));
        int face;
        if (ay >= ax && ay >= az) { face = dy < 0 ? 0 : 1; py = dy < 0 ? y : y + 1; }
        else if (az >= ax) { face = dz < 0 ? 2 : 3; pz = dz < 0 ? z : z + 1; }
        else { face = dx < 0 ? 4 : 5; px = dx < 0 ? x : x + 1; }
        return new mcb.game.Hit(px, py, pz, face, x, y, z, false);
    }
    public void aimContainer(Site.Stock first) {
        if (CHEST_DIRECT && g.get(first.chestX, first.chestY, first.chestZ) != 0) {
            var e = c.eye();
            c.forceHit(directHit(first.chestX, first.chestY, first.chestZ, e.x, e.y, e.z));
            chestDirects++;
            return;
        }
        if (CHEST_AIM && g.get(first.chestX, first.chestY, first.chestZ) != 0 && aimAtBlock(first.chestX, first.chestY, first.chestZ)) { chestAims++; return; }
        if (CHEST_AIM) chestAimFallbacks++;
        lookAt(lookX(first), lookY(first), lookZ(first));
    }

    public void survey() {
        boolean wasRestocking = restocking;
        restocking = true;
        try { surveyImpl(); } finally { restocking = wasRestocking; }
    }
    private void surveyImpl() {
        java.util.List<Site.Stock> keys = new java.util.ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (Site.Stock s : stock) if (seen.add(mcb.game.Pos.pack(s.chestX, s.chestY, s.chestZ))) keys.add(s);
        for (Site.Stock first : keys) {
            // (a build from the inventory alone: the start cell that stands in for the containers - a click there put the item in hand down)
            if (!depot && supplyBlocks.isEmpty() && !isContainerHere(first.chestX, first.chestY, first.chestZ)) continue;
            boolean ok = (cx() == standX(first) && cy() == standY(first) && cz() == standZ(first)) || (search(standX(first), standY(first), standZ(first), 200000) && travel());
            if (!ok && SUPPLY_FIX && !depot) ok = recoverAccess(first, false) == 1;
            if (!ok) { first.unread = true; surveyFailures.add(first.chestX + " " + first.chestY + " " + first.chestZ + ": no way there"); continue; }
            settle();
            aimContainer(first);
            c.clickUse();
            tick();
            for (int w = 0; w < 40 && !c.containerOpen() && c.waitingForServer(w); w++) tick();
            if (!c.containerOpen()) { first.unread = true; surveyFailures.add(first.chestX + " " + first.chestY + " " + first.chestZ + ": did not open"); continue; }
            for (int w = 0; w < 5; w++) tick();   // (the contents come just after the screen)
            int nSlots = c.menuSize() - 36;
            stock.removeIf(s -> s.chestX == first.chestX && s.chestY == first.chestY && s.chestZ == first.chestZ);
            boolean any = false;
            for (int slot = 0; slot < nSlots; slot++) {
                Stack st = c.menuSlot(slot);
                if (st.isEmpty()) continue;
                Site.Stock ns = new Site.Stock(st.getItem(), st.getCount(), first.chestX, first.chestY, first.chestZ, slot);
                ns.setAccess(first);
                stock.add(ns);
                any = true;
            }
            if (!any) { Site.Stock ns = new Site.Stock(ItemInfo.AIR, 0, first.chestX, first.chestY, first.chestZ, 0); ns.setAccess(first); stock.add(ns); }
            c.closeScreen();
            tick();
        }
        // the anchor (stock.get(0)) stays a real container
    }
    public final java.util.List<String> surveyFailures = new java.util.ArrayList<>();
}
