package mcb.bot;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import mcb.build.ItemInfo;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.game.Client;
import mcb.game.Hit;
import mcb.game.Oracle;
import mcb.game.Stack;

/**
 * Less walking in a large build: rules found in the simulator (gs-build/src/area.rs) on builds of 100,000 blocks and more, each behind its own switch and off unless asked
 * for (the set to try: docs/SWITCHES.md). What a load holds ({@link LoadAhead}), the chests of a trip in the shortest order, blocks put down while walking; the walk itself is in
 * {@link Strides} and {@link Body#follow}.
 */
abstract class LessWalking extends Finish {
    LessWalking(Client c, Grid g, Site site, Oracle oracle, Rules rules) { super(c, g, site, oracle, rules); }

    // (not final: the unit tests set them)
    /** MCB_LOADSIM (n: what a level up counts, in tenths of a block; 1 = 10; 0: off). */
    static int LOADSIM = Sw.env("MCB_LOADSIM") == null ? 0 : Sw.envInt("MCB_LOADSIM", 1);
    static boolean CHESTTOUR = Sw.env("MCB_CHESTTOUR") != null;
    /** MCB_LOADWAY: a load is planned along the bot's own way, with the slots as they will be ({@link LoadWay}; before MCB_LOADSIM), and the cells put aside that are tried once more have their kinds brought in one trip. */
    static boolean LOADWAY = Sw.env("MCB_LOADWAY") != null;

    /** Held back by the pour that comes first (Builder.pour). */
    abstract boolean heldByPour(int x, int y, int z);

    // ---- MCB_LOADSIM
    private long loadTick = -1;
    private int loadCell, loadMust;
    private Map<Integer, Integer> loadWas;

    @Override boolean loadAhead(Map<Integer, Integer> need, int slotsUsed, int capacity) {
        // (with boxes a load is packed by other rules; the put-off cells of the end are fetched as they come)
        if (LOADSIM == 0 && !LOADWAY || mainDone || colNext == null || shulkerOn()) return false;
        // (asked again within the tick: the same answer)
        if (loadTick == ticks && loadCell == fetchCell && loadMust == mustFetch) { need.putAll(loadWas); return true; }
        int[] at = fetchCell >= 0 ? new int[] {g.xOf(fetchCell), g.yOf(fetchCell), g.zOf(fetchCell)} : new int[] {cx(), cy(), cz()};
        int[] depotHas = new int[ItemInfo.N];
        for (Site.Stock s : stock) if (s.item >= 0 && s.count > 0) depotHas[s.item] += s.count;
        int[] next = new int[g.sx * g.sz];
        for (int z = 0; z < g.sz; z++) System.arraycopy(colNext, col(g.ox, g.oz + z), next, z * g.sx, g.sx);
        LoadWay.Build build = new LoadWay.Build() {
            /** scanColumn without its notes: nothing is put off in thought. */
            @Override public int next(int x, int fromY, int z) {
                for (int y = Math.max(fromY, g.oy); y < g.oy + g.sy; y++) {
                    int i = g.idx(x, y, z);
                    if (g.tgt[i] != 0 && needs(i) && !deferred.contains(i) && !isLate(i) && !waitsForDoor(i)) return y;
                }
                return NONE;
            }
            @Override public boolean held(int x, int y, int z) { return heldByPour(x, y, z); }
            @Override public boolean blocked(int x, int y, int z) { return stillBlocked(g.idx(x, y, z)); }
            @Override public int[] takes(int x, int y, int z) {
                int t = g.tgt[g.idx(x, y, z)], it = StateInfo.item[t], n = StateInfo.itemCount[t];
                return it != ItemInfo.AIR && n > 0 && spec(t).placeable && count(it) + depotHas[it] > 0 ? new int[] {it, n, StateInfo.contentItem[t]} : null;
            }
            @Override public boolean full(int x, int y, int z) { return g.get(x, y, z) != 0; }
            @Override public boolean wanted(int x, int y, int z) { return g.inBox(x, y, z) && g.tgt[g.idx(x, y, z)] != 0; }
            @Override public int airBelow(int x, int y, int z) { return LessWalking.this.airBelow(x, y, z); }
            @Override public int slots(int item, int n) { return slotsWith(item, n); }
        };
        // (loading leaves the last MCB_PICK_ROOM slots free for what is picked up)
        if (LOADWAY) LoadWay.plan(build, next, g.ox, g.oz, g.sx, g.sz, at, new LoadWay.Cost(Builder.PICK_DY, Tune.PICK_UNATT, Tune.PICK_UNATT_UP, Builder.ATTACH_FIRST ? Builder.ATTACH_PEN : 0, Builder.ATTACH_MINH),
            need, mustFetch, PICK_ROOM > 0 && finiteSupply() ? 36 - PICK_ROOM : 35);
        else LoadAhead.plan(build, next, g.ox, g.oz, g.sx, g.sz, at, LOADSIM == 1 ? 10 : LOADSIM, need, mustFetch, slotsUsed, capacity);
        loadTick = ticks; loadCell = fetchCell; loadMust = mustFetch;
        loadWas = new java.util.LinkedHashMap<>(need);
        return true;
    }

    // ---- MCB_LOADWAY
    /** The slots that kind takes up once the load has brought n of it: what is carried keeps its own (whole stacks beyond n go back, the way restock0Impl puts them back), and what is fetched
     *  comes in whole stacks on top of it. */
    int slotsWith(int item, int n) {
        int have = 0, slots = 0, max = ItemInfo.maxStack(item);
        for (int k = 0; k < 36; k++) { Stack st = c.inventorySlot(k); if (!st.isEmpty() && st.getItem() == item) { have += st.getCount(); slots++; } }
        if (n > have) return slots + (n - have + max - 1) / max;
        for (int k = 0; k < 36; k++) { Stack st = c.inventorySlot(k); if (!st.isEmpty() && st.getItem() == item && have - st.getCount() >= n) { have -= st.getCount(); slots--; } }
        return slots;
    }
    /** The cells put aside that are still to have their last try in the main part (Builder.mainLoop), one after the other. */
    private int[] lastTries = {};
    private int lastTry;
    @Override void lastTries(int[] cells, int k) { lastTries = cells; lastTry = k; }
    /** Their kinds come with this trip, not with one each. The slots counted then. */
    @Override int fetchForLastTries(Map<Integer, Integer> need, int slotsUsed) {
        if (!LOADWAY || !helperChainNow || mainDone) return slotsUsed;
        for (int k = lastTry + 1; k < lastTries.length; k++) {
            if (!needs(lastTries[k]) || slotsUsed >= Tune.DEFER_SLOTS) continue;
            int t = g.tgt[lastTries[k]], it = StateInfo.item[t];
            if (it == ItemInfo.AIR || StateInfo.itemCount[t] == 0 || it == mustFetch) continue;
            int now = need.getOrDefault(it, 0);
            if (now == 0) slotsUsed++;
            need.put(it, now + StateInfo.itemCount[t]);
        }
        return slotsUsed;
    }

    /** The cell was put off because it cannot go in, and nothing has changed round it since. */
    boolean stillBlocked(int i) { return blocked.containsKey(i) && blocked.get(i) == surroundings(i); }

    // ---- MCB_CHESTTOUR
    /** The chests of a trip one after the other by the shortest way round, not in the order in which their kinds are wanted (what is wanted fits in the bag all together). */
    @Override void chestTour(List<Site.Stock> todo) {
        if (!CHESTTOUR) return;
        int[] at = {cx(), cy(), cz()}, end = fetchCell >= 0 ? new int[] {g.xOf(fetchCell), at[1], g.zOf(fetchCell)} : at;
        List<int[]> stops = new ArrayList<>();   // the stands, each once
        for (Site.Stock s : todo) { int[] p = {standX(s), standY(s), standZ(s)}; if (stops.stream().noneMatch(q -> Arrays.equals(p, q))) stops.add(p); }
        if (stops.size() < 2) return;
        List<int[]> tour = tour(at, stops, end);
        todo.sort(java.util.Comparator.comparingInt(s -> { int k = 0; int[] p = {standX(s), standY(s), standZ(s)}; while (!Arrays.equals(p, tour.get(k))) k++; return k; }));
    }

    /** Another row of chests counts four times its distance: the row between is a wall. */
    private static int far(int[] a, int[] b) { return Math.abs(a[0] - b[0]) + 4 * Math.abs(a[2] - b[2]) + 2 * Math.abs(a[1] - b[1]); }
    /** The stops in the order of a short way round from at to end: the nearest next one first, then stretches of the tour turned round for as long as that makes it shorter. */
    static List<int[]> tour(int[] at, List<int[]> stops, int[] end) {
        List<int[]> left = new ArrayList<>(stops), t = new ArrayList<>();
        t.add(at);
        while (!left.isEmpty()) {
            int k = 0;
            for (int j = 1; j < left.size(); j++) if (far(at, left.get(j)) < far(at, left.get(k))) k = j;
            t.add(at = left.remove(k));
        }
        t.add(end);
        int n = t.size();
        boolean better = true;
        for (int round = 0; better && round < 20; round++) {
            better = false;
            for (int i = 1; i < n - 1; i++) for (int j = i + 1; j < n - 1; j++)
                if (far(t.get(i - 1), t.get(j)) + far(t.get(i), t.get(j + 1)) < far(t.get(i - 1), t.get(i)) + far(t.get(j), t.get(j + 1))) { java.util.Collections.reverse(t.subList(i, j + 1)); better = true; }
        }
        return new ArrayList<>(t.subList(1, n - 1));
    }

    // ---- MCB_WALKPLACE
    /** Where and in what world walkNo holds; the cells that will not do from here. */
    private int walkCell = -1;
    private long walkEdits = -1;
    private final IntOpenHashSet walkNo = new IntOpenHashSet();
    public long walkPlaced;

    /** (hunger) Running costs food: something to eat is carried, or the bar is not down to where the bot would eat ({@link Builder#EAT}). Without hunger food() is 20. */
    @Override protected boolean fedToRun() {
        if (c.food() > 14) return true;
        for (int k = 0; k < 36; k++) if (!c.inventorySlot(k).isEmpty() && isFood(c.inventorySlot(k).getItem())) return true;
        return false;
    }

    /**
     * While it walks (main programme only) the bot puts down what is in reach and needs no care: the next cell of a column that is allowed, a block that is right as it goes in, from the hotbar,
     * and not in the way of the route. The click comes first in a tick, from where the eyes are, and the step after it: so the keys of that tick are chosen for the way the click looks.
     * Returns the click, already checked against the rules; null: none. (The click itself goes the way of all others: {@link Client#look}, forceHit, clickUse, tick.)
     */
    @Override protected WalkClick walkClick(int[] path, int i, double tx, double tz) {
        // (path == one: a step to the middle of a cell belongs to a placement under way: what it holds for that stays in the hand. eba71f4a: bedrock went in where dirt was wanted)
        if (path == one || mainDone || colNext == null || sweeping || cleaning || rescuing || leaning || mendOnly || helperCell >= 0 || goingAway != null || !rope.isEmpty()
            || !c.onGround() || c.screenOpen() || onTower()) return null;
        int bx = cx(), by = cy(), bz = cz(), here = g.idx(bx, by, bz);
        // (the keys of a click's tick hold the way to an eighth of a turn only: not beside a drop that hurts)
        if (rules.fallDamage && Strides.edgeNear(g, c.x(), by, c.z(), 1)) return null;
        if (walkCell != here || walkEdits != worldEdits) { walkCell = here; walkEdits = worldEdits; walkNo.clear(); }
        var e = c.eye();
        for (int dz = -4; dz <= 4; dz++) for (int dx = -4; dx <= 4; dx++) {
            int x = bx + dx, z = bz + dz;
            if (!g.inBox(x, g.oy, z)) continue;
            int y = colNext[col(x, z)];
            if (y == NONE || y > by + 5 || y < by - 4) continue;
            int i0 = g.idx(x, y, z);
            if (g.cur[i0] != 0 || walkNo.contains(i0) || i0 == cellNow) continue;
            double ex = x + 0.5 - e.x, ey = y + 0.5 - e.y, ez = z + 0.5 - e.z;
            if (ex * ex + ey * ey + ez * ez > 25) continue;
            int t = g.tgt[i0];
            Spec sp = spec(t);
            if (!sp.placeable || sp.multi || sp.chest || sp.tool != 0 || sp.content != ItemInfo.NONE || !inHotbar(sp.item)
                || !eligible(x, z) || waitsForWater(x, y, z, t) || stillBlocked(i0) || bodyIn(x, y, z)) { walkNo.add(i0); continue; }
            if (StateInfo.gravity[t]) { int b = g.get(x, y - 1, z); if (b == 0 || StateInfo.walkThrough[b] || StateInfo.replaceable[b]) { walkNo.add(i0); continue; } }
            if (scaffoldInColumn[col(x, z)] != 0 && looseBelow(x, y, z)) { walkNo.add(i0); continue; }
            if (onTheWay(c.x(), cy(), c.z(), path, i, tx, tz, x, y, z)) continue;
            if (besideWet(x, y, z)) { walkNo.add(i0); continue; }
            // (the faces it could be clicked on, as in tryPlace)
            boolean needsSupport = !oracle.floats(sp.first);
            WalkClick found = null;
            for (int f = 0; f < 6 && found == null; f++) {
                int nx = x + DX[f], ny = y + DY[f], nz = z + DZ[f];
                if (needsSupport && g.in(nx, ny, nz) && scaffold.contains(g.idx(nx, ny, nz))) continue;
                if (!findClick(x, y, z, sp.first, sp.table, e.x, e.y, e.z, false, 1 << f, click)) continue;
                boolean force = click.air || click.forced;
                Hit hit = force ? new Hit(click.ax, click.ay, click.az, click.face, click.nx, click.ny, click.nz, false) : oracle.pick(c, click.yaw, click.pitch);
                if (hit == null || hit.x != click.nx || hit.y != click.ny || hit.z != click.nz || hit.face != click.face) continue;
                int pred = oracle.predict(sp.item, hit, click.yaw, click.pitch, false);
                if (pred == 0 || oracle.placedX != x || oracle.placedY != y || oracle.placedZ != z || !matches(pred, t) || !gateOk(pred, sp.first, x, y, z)) continue;
                found = new WalkClick(i0, x, y, z, sp.item, click.yaw, click.pitch, force ? hit : null);
            }
            if (found == null) { walkNo.add(i0); continue; }
            // (a step of the tour puts nothing up on its way: asked like that, a bot that would climb out on scaffolding counts as shut in already, and nothing would be refused)
            boolean was = noScaffoldNav, shut;
            if (coverGoing) noScaffoldNav = false;
            try { shut = sealsIn(x, y, z, sp.first) || shutsEnd(path, i0, sp.first) || towerShutOff(x, y, z, sp.first) >= 0; } finally { noScaffoldNav = was; }
            if (shut) { walkNo.add(i0); continue; }
            return found;
        }
        return null;
    }

    /** Does the cell touch one that is to hold water or lava (its corners too)? The wall of a pool is not put up in passing: with something shut in behind it, or a gap in it, the water ends up
     *  in the build (0ee6fcbe, 7268d5f0, 613dee86). */
    private boolean besideWet(int x, int y, int z) {
        var t = site.target;
        if (t.wet == null) return false;
        x -= g.ox; y -= g.oy; z -= g.oz;
        for (int yy = Math.max(0, y - 1); yy <= Math.min(t.sy - 1, y + 1); yy++) for (int zz = Math.max(0, z - 1); zz <= Math.min(t.sz - 1, z + 1); zz++) for (int xx = Math.max(0, x - 1); xx <= Math.min(t.sx - 1, x + 1); xx++)
            if (t.wet[t.index(xx, yy, zz)] != 0) return true;
        return false;
    }

    /** sealsIn asks for the place the bot is at; this one for the place it is going to (down a drop, into a room): would the block leave no way out from there? */
    private boolean shutsEnd(int[] path, int i0, int t) {
        if (StateInfo.walkThrough[t]) return false;
        int k = path.length / 3 - 1;
        while (k >= 0 && g.stand16(path[k * 3], path[k * 3 + 1], path[k * 3 + 2]) < 0) k--;
        if (k < 0) return false;
        int x = path[k * 3], y = path[k * 3 + 1], z = path[k * 3 + 2];
        if (x == cx() && y == cy() && z == cz()) return false;
        if (exitValid && !exitCells.contains(i0) && exitNodes.contains(g.idx(x, y, z))) return false;
        char old = g.cur[i0];
        boolean was = witnessUsable;
        g.cur[i0] = (char) t;
        witnessUsable = exitValid && !exitCells.contains(i0);
        try { return !wayOut(x, y, z, acceptTraps); } finally { witnessUsable = was; g.cur[i0] = old; }
    }

    /** Would a block in (x,y,z) stand in the way of the route from step i on ((px,pz), feet at level by: where the bot is; tx,tz: where it walks to now, in a straight line)? */
    static boolean onTheWay(double px, int by, double pz, int[] path, int i, double tx, double tz, int x, int y, int z) {
        int n = path.length / 3, wy = path[i * 3 + 1];
        int steps = (int) Math.max(1, Math.ceil(Math.max(Math.abs(tx - px), Math.abs(tz - pz)) * 4));
        if (y >= Math.min(by, wy) - 1 && y <= Math.max(by, wy) + 2)
            for (int k = 0; k <= steps; k++) {
                double f = (double) k / steps;
                if (Math.abs(px + (tx - px) * f - x - 0.5) < 1 && Math.abs(pz + (tz - pz) * f - z - 0.5) < 1) return true;
            }
        for (int k = i; k < n; k++) {
            int a = k * 3, b = k + 1 < n ? a + 3 : a;
            // (a gap that is jumped: what lies between the two cells as well)
            if (x >= Math.min(path[a], path[b]) && x <= Math.max(path[a], path[b]) && z >= Math.min(path[a + 2], path[b + 2]) && z <= Math.max(path[a + 2], path[b + 2])
                && y >= Math.min(path[a + 1], path[b + 1]) - 1 && y <= Math.max(path[a + 1], path[b + 1]) + 2) return true;
        }
        // (a column may go up where the route ends)
        return path[n * 3 - 3] == x && path[n * 3 - 1] == z && y >= path[n * 3 - 2] - 1;
    }

    /** The tick with the click is over: the books as sweepHere keeps them. */
    @Override protected void walkClicked(WalkClick k) {
        if (g.get(k.x(), k.y(), k.z()) == 0) { failedClicks++; walkNo.add(k.cell()); return; }
        placed++;
        walkPlaced++;
        coverSwept++;
        blocked.remove(k.cell());
        setNext(k.x(), k.z(), scanColumn(k.x(), needs(k.cell()) ? k.y() : k.y() + 1, k.z()));
    }
}
