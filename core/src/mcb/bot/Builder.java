package mcb.bot;

import mcb.game.SlotClick;

import mcb.build.ItemInfo;
import mcb.game.Stack;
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

/**
 * The builder. It works through the target layer by layer from the ground up. For every cell it finds a place to
 * stand (on the ground, on what it has built, leaning over an edge, or on a temporary pillar) from which a click
 * on a neighbouring block face yields exactly the wanted block state, goes there and clicks. Materials come from
 * the supply chests. Temporary blocks are tracked and taken away again: pillars are dug down when the bot leaves
 * them, anything in the way of the build is removed before it would be covered, and what is left goes at the end.
 */
public final class Builder extends Fail {
    private static final boolean REPAIR_TWICE = Sw.env("MCB_REPAIRTWICE") != null;
    /** A builder for the headless runs' and the singleplayer mod's world ({@link Rules#headless()}). */
    public Builder(Client c, Grid g, Site site, Oracle oracle) { this(c, g, site, oracle, Rules.headless()); }

    /** A builder for a world described by {@code rules} (the client mod passes {@link Rules#client(int)}). */
    public Builder(Client c, Grid g, Site site, Oracle oracle, Rules rules) {
        super(c, g, site, oracle, rules);
        g.noWade = mcb.build.Target.FLUIDS && hasFluids();
        if (quarryHill() && g.y0 < g.oy - 1) g.farRules(6);   // (the usual margin: ModView.siteMargin)
    }

    /** (The client mod) Called when an item the build needs is gone from inventory and containers alike: true when the
     *  owner has been asked and says there is more now (the call returns after the owner resumes). */
    public java.util.function.IntPredicate shortage;
    /** The owner was asked for temporary blocks since they last ran low ({@link #shortage}). */
    boolean looseAsked, lowAsked;
    /** Few loose blocks left and none in the containers: the owner is asked now, while the bot can still get down
     *  (once per such stretch). */
    /** (scaffold experiment) counters for the run's row. */
    long downAtBuilt = -1, upAtBuilt = -1;
    @Override String scafExtra() { return "egTicks:" + (downAtBuilt < 0 ? -1 : ticks - buildTicks) + ",egDown:" + (downAtBuilt < 0 ? -1 : downTicks - downAtBuilt) + ",egUp:" + (upAtBuilt < 0 ? -1 : upTicks - upAtBuilt) + ",builtScaf:" + builtScaffold + ",pillarMoves:" + nPillarMoves + ",bridgeMoves:" + nBridgeMoves + ",ufPieces:" + ufPieces + ",ufTicks:" + ufTicks + ",fastUndos:" + fastUndos + "," + "fastTower:" + fastTowerPieces + ",climbGaps:" + climbGaps + ",wings:" + nWings + ",stilts:" + nStilts + ",stiltFails:" + stiltFails + ",climbSweeps:" + climbSweeps + ",safeUndos:" + safeUndos + ",safeUndoFails:" + safeUndoFails + ",noStrandKept:" + noStrandKept + ",climbSwept:" + climbSwept + ",ropeStays:" + ropeStays + ",ropeStayLow:" + ropeStayLow + ",ropeStayNoBack:" + ropeStayNoBack + ",ropeStayNewCol:" + ropeStayNewCol + ",ropeOrphaned:" + ropeOrphaned + ",stSelf:" + nSelf + ",stNat:" + nNatural + ",stLean:" + nLean + ",stCol:" + nPillarStance + ",towerBlocks:" + nTowerBlocks + ",digMoves:" + nDigMoves + ",mv:" + mvStats() + ",restockGuards:" + restockGuards + ",hangGuards:" + hangGuards + ",topBad:" + topBad + ",colSt:" + colStances + ",colPc:" + colPieces + ",colAlt:" + colAlt[0] + "/" + colAlt[1] + "/" + colAlt[2] + "/" + colAlt[3] + ",routeUp:" + routeK[0] + "/" + routeKT[0] + "/" + routeKP[0] + ",routeValley:" + routeK[1] + "/" + routeKT[1] + "/" + routeKP[1] + ",routeDownUp:" + routeK[2] + "/" + routeKT[2] + "/" + routeKP[2] + ",colAltPc:" + colAltPieces[0] + "/" + colAltPieces[1] + "/" + colAltPieces[2] + "/" + colAltPieces[3] + "," + "boxPacks:" + boxPacks + ",boxUnpacks:" + boxUnpacks + ",boxFails:" + boxFails + ",boxLost:" + boxLost + ",boxTicks:" + boxTicks + ",boxPackTicks:" + boxPackTicks + ",boxNoSpot:" + boxNoSpot + ",boxNoOpen:" + boxNoOpen + ",boxRetry:" + boxBreakRetries + ",boxWalkPick:" + boxWalkPicks + ",boxSearchPick:" + boxSearchPicks + ",boxTool:" + boxToolBreaks + ",boxDefer:" + boxDeferred + ",boxRoom:" + boxRoomMoves + ",boxStand:" + boxStandMoves + ",boxAtDepot:" + boxAtDepot + ",boxRefused:" + boxUnpackRefused + ",boxFlush:" + boxFlushes + "/" + boxFlushedStacks + "," + hugeCounters() + reachCounters(); }
    /** (reach experiment) counters of the reach switches for the run's row. */
    String reachCounters() { return ",sweepBacks:" + sweepBacks + ",lowCols:" + lowCols + ",freeLooks:" + freeLookClicks + ",freeLookKinds:" + freeLookKinds.toString().replace(", ", "/"); }

    void askLow() {
        if (shortage == null || lowAsked) return;
        lowAsked = true;
        if (shortage.test(scaffoldItem)) { survey(); checkScaffold(); }
    }
    /** Loose blocks to be had from the supplies: always so for a depot site (its stock is not counted down to the
     *  last block); for registered containers, some of the kind in use or of another kind it can change to - else a
     *  trip to them for loose blocks would be for nothing. */

    /**
     * (The client mod) Clears the build box of what is in the way before building: every block in a cell where the target
     * has nothing, or something else, top layer first and the nearest first. Only cells the predicate allows (the
     * caller leaves out what cannot be broken by hand in reasonable time). Returns the cells that could not be cleared.
     */
    /** (survival) MCB_CLEARSTOCK: a trip to the containers before clearing the box, so that the clearing (which digs into
     *  natural terrain) is done with temporary blocks at hand to climb back out. */
    static final boolean CLEAR_STOCK = Sw.env("MCB_CLEARSTOCK") != null;
    /** FLOOD_SEAL (Body.FLOOD_SEAL): seal blocks put into water cells; the ones in the box are temporary (scaffold). */
    public long floodSeals, floodSealFails, floodFills, floodFillFails;
    final it.unimi.dsi.fastutil.ints.IntOpenHashSet fillTried = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    final it.unimi.dsi.fastutil.ints.IntOpenHashSet sealCells = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    private boolean sealing;
    @Override protected void beforeBreak(int x, int y, int z, int before) {
        // (only blocks of the box hold water back from it: outside, the bot breaks nothing but its own pieces, most of
        // them put into water - taking them away gives the water back its cell)
        if (sealing || !g.inBox(x, y, z) || floodSeals > 600) return;
        boolean ownSeal = sealCells.contains(g.idx(x, y, z));
        sealing = true;
        try {
            for (int d = 0; d < 6; d++) {
                if (DY[d] < 0) continue;   // (water does not rise into the cell from below)
                int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
                if (!g.in(nx, ny, nz) || !StateInfo.water[g.get(nx, ny, nz)]) continue;
                boolean inBox = g.inBox(nx, ny, nz);
                // (taking one of its own seals in the box away: only the water outside the box is shut off again)
                if (ownSeal && inBox) continue;
                // (between two cells of the water the build pours itself, once it pours: Pour.pourRow breaks its row's blocks one by one)
                if (inBox && pour != null && pour.pours > 0 && fluidWanted(x, y, z, g.get(nx, ny, nz)) && fluidWanted(nx, ny, nz, g.get(nx, ny, nz))) continue;
                if (sealWater(nx, ny, nz, inBox)) floodSeals++; else floodSealFails++;
            }
        } finally { sealing = false; }
    }

    /** FLOOD_SEAL: a loose block into the water cell (x,y,z) from where the bot stands (ANYFACE: any neighbour face in
     *  reach, such as the block about to be broken). */
    boolean sealWater(int x, int y, int z, boolean inBox) {
        if (count(scaffoldItem) == 0 || bodyIn(x, y, z)) return false;
        Spec ss = spec(scaffoldState);
        if (!tryPlace(x, y, z, scaffoldState, ss)) return false;
        if (verbose) log("flood seal " + rel(x, y, z) + (inBox ? " (in the box)" : ""));
        if (inBox) { addScaffold(x, y, z); sealCells.add(g.idx(x, y, z)); } else outSeals.add(g.idx(x, y, z));
        return true;
    }
    /** FLOOD_SEAL: its seal blocks outside the box (they stay; only unstrand takes one away again). */
    final it.unimi.dsi.fastutil.ints.IntOpenHashSet outSeals = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    private boolean unstranding;
    @Override protected boolean mayBreak(int x, int y, int z) {
        return super.mayBreak(x, y, z) || (hole != null && x == hole[0] && z == hole[2] && y < hole[1] && y >= hole[1] - 3) || (unstranding && g.in(x, y, z) && outSeals.contains(g.idx(x, y, z)));
    }

    /** FLOOD_SEAL: the bot stands in water (it ran into a dip, or the bot walked in) and cannot get to where it must:
     *  a 26.2 player does not climb a block out of water. Every water cell in reach at the feet and the head level
     *  but its own gets a loose block; flowing water in its own cell then drains. A source there: a filled cell
     *  beside it is opened again, the bot steps into it and fills its old cell (the source is gone; what ran into
     *  the new cell drains). True if the feet are dry at the end. */
    public long unstrands, unstrandFails;
    long lastUnstrand = -1000;
    /** (survmid) MCB_STRANDHOLD: cut off from the chests (stranded) is not a reason to give cells up. Before the
     *  'blocked when nothing else was left' flush puts cells off, and before a cell is skipped as 'stranded without
     *  material', the bot tries to get back: up to MCB_STRANDHOLD_ROUNDS rounds of FLOOD_SEAL's unstrand (water) ->
     *  MCB_PITESCAPE's climb (below the floor) -> a wait of MCB_STRANDHOLD_WAIT ticks (mobs, a night, falling blocks
     *  settle) -> the way to the chests once more. Still stranded: the cell is put off (deferred), not skipped, so the
     *  later passes and MCB_SUPPLYFIX's rounds still get it. At most MCB_STRANDHOLD_MAX holds per run. */
    static final boolean STRAND_HOLD = Sw.env("MCB_STRANDHOLD") != null;
    static final int STRAND_HOLD_ROUNDS = Sw.envInt("MCB_STRANDHOLD_ROUNDS", 3);
    static final int STRAND_HOLD_WAIT = Sw.envInt("MCB_STRANDHOLD_WAIT", 600);
    static final int STRAND_HOLD_MAX = Sw.envInt("MCB_STRANDHOLD_MAX", 12);
    public long strandHolds, strandHoldRounds, strandHoldOk;
    boolean strandHolding;
    /** Returns true when the bot is no longer stranded. */
    boolean strandHold(int y) {
        if (!stranded) return true;
        if (strandHolding || strandHolds >= STRAND_HOLD_MAX || timeShort() || c.dead()) return false;
        strandHolding = true; strandHolds++;
        if (Trace.sink != null) Trace.sink.event(ticks, "strand_hold", cx(), cy(), cz(), "stranded: getting back before cells are put off");
        try {
            for (int round = 0; round < STRAND_HOLD_ROUNDS && stranded && !timeShort() && !c.dead(); round++) {
                strandHoldRounds++;
                if (FLOOD_SEAL && StateInfo.water[g.get(cx(), cy(), cz())]) { lastUnstrand = ticks; unstrand(); }
                if (cy() < g.oy) pitEscape(g.ox + g.sx / 2, g.oy, g.oz + g.sz / 2);
                if (BLOCK_DOWN && round == 0 && cy() >= g.oy && blockDownStrand()) { stranded = false; restock(y); continue; }
                if (round > 0 || cy() >= g.oy) for (int w = 0; w < STRAND_HOLD_WAIT && !c.dead() && !timeShort(); w++) { if (w % 20 == 0) careHook(); tick(); }
                stranded = false;
                restock(y);
            }
        } finally { strandHolding = false; }
        if (!stranded) strandHoldOk++;
        if (Trace.sink != null) Trace.sink.event(ticks, "strand_hold_end", cx(), cy(), cz(), stranded ? "still stranded" : "back: carried temp " + count(scaffoldItem) + "/" + count(towerItem));
        return !stranded;
    }
    public long blockDownStrands;
    /** The cells MCB_STRANDDOWN has tried from. */
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet downTried = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
    @Override void downFromCleanup() {
        if (!STRAND_DOWN || !BLOCK_DOWN || !stranded || !lendRefused || c.dead() || !c.onGround() || cy() < g.oy) return;
        if (!downTried.add(mcb.game.Pos.pack(cx(), cy(), cz()))) return;
        if (!blockDownStrand()) return;
        stranded = false;
        unreachable.clear();
        badStand.clear();
    }
    /** A thin block of the build that blockDown went through is mended later, as after digging. */
    @Override protected void bdBroke(int x, int y, int z, int state) {
        mined++;
        spent(state);
        if (g.in(x, y, z) && g.tgt[g.idx(x, y, z)] != 0) { deferred.add(g.idx(x, y, z)); brokenOut.add(g.idx(x, y, z)); }
    }
    /** (MCB_LENDDOWN) The one block of blockDown that stays (the step out to the side) is never put in a cell of the build
     *  when it is a borrowed one: a build block there would pass for part of the build. */
    private boolean mayStand(int lent, int x, int y, int z) { return lent == 0 || g.in(x, y, z) && g.tgt[g.idx(x, y, z)] == 0; }
    /** (MCB_BLOCKDOWN) Stranded at or above the floor: down with Body.blockDown, in place when the block underfoot is the
     *  bot's own temporary block, else first out over the nearest side whose cell one below the feet is open air. */
    boolean blockDownStrand() {
        // (MCB_LENDDOWN) short of loose blocks (the way down takes one in hand and one to spare): a plain build block of
        // the bag stands in, chosen as lend() chooses it
        int lent = 0;
        if (count(scaffoldItem) < 2) {
            if (LEND_DOWN && (!depot || DOWN_NOW) && lentState == 0) lent = lendState(looseStates, scaffoldItem, this::count, pickaxe() != ItemInfo.NONE, count(scaffoldItem) + 2);
            if (lent == 0) return false;
        }
        int x = cx(), y = cy(), z = cz();
        int dx = 0, dz = 0;
        // (ENDDOWN) on a half-height floor (feet not at a whole block) the support is in the feet's own cell
        int sup = END_DOWN && c.y() - Math.floor(c.y()) > 1e-3 ? y : y - 1;
        boolean own = g.in(x, sup, z) && scaffold.contains(g.idx(x, sup, z));
        if (!own) {
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            boolean found = false;
            for (int[] d : dirs) {
                int nx = x + d[0], nz = z + d[1];
                if (mayStand(lent, nx, sup, nz) && StateInfo.air[g.get(nx, sup, nz)] && StateInfo.air[g.get(nx, sup - 1, nz)] && StateInfo.walkThrough[g.get(nx, sup + 1, nz)] && StateInfo.walkThrough[g.get(nx, sup + 2, nz)]) { dx = d[0]; dz = d[1]; found = true; break; }
            }
            // (ENDDOWN) no free side here: the nearest cell of the floor the bot is on (same level, walkable) that has one;
            // walk there first, then down
            if (!found && END_DOWN) {
                java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>(); it.unimi.dsi.fastutil.longs.LongOpenHashSet seen = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
                q.add(new int[] {x, z}); seen.add(((long) x << 32) ^ (z & 0xffffffffL));
                int[] goal = null; int gdx = 0, gdz = 0;
                while (!q.isEmpty() && goal == null && seen.size() < 64) {
                    int[] p = q.poll();
                    for (int[] d : dirs) {
                        int nx = p[0] + d[0], nz = p[1] + d[1];
                        if (goal == null && mayStand(lent, nx, sup, nz) && StateInfo.air[g.get(nx, sup, nz)] && StateInfo.air[g.get(nx, sup - 1, nz)] && StateInfo.walkThrough[g.get(nx, sup + 1, nz)] && StateInfo.walkThrough[g.get(nx, sup + 2, nz)]) { goal = p; gdx = d[0]; gdz = d[1]; }
                        long k = ((long) nx << 32) ^ (nz & 0xffffffffL);
                        if (g.stand16(nx, y, nz) >= 0 && seen.add(k)) q.add(new int[] {nx, nz});
                    }
                }
                if (goal != null && (goal[0] != x || goal[1] != z) && walkTo(goal[0], y, goal[1], 5000) && cx() == goal[0] && cz() == goal[1]) { dx = gdx; dz = gdz; found = true; }
                else if (goal != null && goal[0] == x && goal[1] == z) { dx = gdx; dz = gdz; found = true; }
            }
            // (MCB_CLEANFREE) between panes or bars there is no side to step out to: in place all the same, through the block of the build underfoot,
            // which is mended later as after digging (fbaaa74e, client: 44 up in a net of iron bars)
            if (!found && !(Finish.CLEANFREE && !depot && lent == 0 && c.y() == y && g.in(x, sup, z) && mayBreak(x, sup, z) && !isSupplyChest(x, sup, z))) return false;
        }
        int under = g.in(x, sup, z) ? g.get(x, sup, z) : 0;
        blockDownStrands++;
        if (Trace.sink != null) Trace.sink.event(ticks, "block_down", x, y, z, own ? "in place" : "out " + dx + "," + dz);
        if (lent != 0) {
            // (lend()'s way: the borrowed state is the loose one until lendEnd)
            lends++;
            log("lending: getting down with " + StateInfo.name(lent) + ", " + count(scaffoldItem) + " loose carried");
            if (Trace.sink != null) Trace.sink.event(ticks, "lend", x, y, z, "getting down with " + StateInfo.name(lent));
            lentState = lent;
            lentBack = scaffoldState;
            scaffoldState = lent;
            scaffoldItem = StateInfo.item[lent];
        }
        boolean ok;
        try { ok = blockDown(scaffoldItem, dx, dz); } finally { if (lent != 0) lendEnd(); }
        if (!own && dx == 0 && dz == 0 && under != 0 && g.get(x, sup, z) != under) {
            mined++;
            spent(under);
            if (g.tgt[g.idx(x, sup, z)] != 0) { deferred.add(g.idx(x, sup, z)); brokenOut.add(g.idx(x, sup, z)); }
        }
        if (Trace.sink != null) Trace.sink.event(ticks, "block_down_end", cx(), cy(), cz(), ok ? "down" : "failed: " + bdWhy);
        return ok;
    }
    @Override boolean untrapUnstrand() { lastUnstrand = ticks; return unstrand(); }
    @Override boolean unstrand() {
        int x = cx(), y = cy(), z = cz();
        if (!StateInfo.water[g.get(x, y, z)] || count(scaffoldItem) == 0) return false;
        if (StateInfo.water[g.get(x, y - 1, z)] || !g.in(x, y, z)) return false;   // (deep water: swimming)
        if (verbose) log("unstrand: in water at " + rel(x, y, z));
        unstranding = true;
        try { return unstrand0(x, y, z); } finally { unstranding = false; }
    }
    private boolean unstrand0(int x, int y, int z) {
        for (int round = 0; round < 3; round++) {
            for (int dy = 1; dy >= 0; dy--) for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) {
                int nx = x + dx, ny = y + dy, nz = z + dz;
                if ((dx == 0 && dz == 0) || !g.in(nx, ny, nz) || !StateInfo.water[g.get(nx, ny, nz)]) continue;
                if (sealWater(nx, ny, nz, g.inBox(nx, ny, nz))) floodSeals++;
            }
            for (int k = 0; k < 40 && StateInfo.water[g.get(x, y, z)]; k++) tick();
            if (!StateInfo.water[g.get(x, y, z)]) { unstrands++; stranded = false; settle(); return true; }
            // a source under the bot: step aside into a neighbour it opens, then fill the old cell
            boolean moved = false;
            for (int d = 0; d < 6 && !moved; d++) {
                int nx = x + DX[d], nz = z + DZ[d];
                if (DY[d] != 0) continue;
                int w = g.get(nx, y, nz), h = g.get(nx, y + 1, nz);
                if (!StateInfo.walkThrough[h] || g.stand16(nx, y, nz) != 0 && !(w != 0 && !StateInfo.walkThrough[w])) continue;
                if (w != 0 && !StateInfo.walkThrough[w]) {
                    // (only a loose block of its own, put there just now or before)
                    if (StateInfo.loose[w] != StateInfo.loose[scaffoldState]) continue;
                    var e = c.eye();
                    if (!findBreak(nx, y, nz, e.x, e.y, e.z, click)) continue;
                    if (!breakBlock(nx, y, nz, click.ax, click.ay, click.az, 80)) continue;
                    if (g.in(nx, y, nz)) { unmarkStray(g.idx(nx, y, nz)); sealCells.remove(g.idx(nx, y, nz)); outSeals.remove(g.idx(nx, y, nz)); }
                }
                if (g.stand16(nx, y, nz) < 0) continue;
                for (int k = 0; k < 30 && !(cx() == nx && cz() == nz && Math.abs(c.x() - nx - 0.5) < 0.3 && Math.abs(c.z() - nz - 0.5) < 0.3); k++) {
                    c.look(yawTo(nx + 0.5 - c.x(), nz + 0.5 - c.z()), 30f);
                    c.keys(true, false, false, false, false, false, false);
                    tick();
                }
                c.releaseKeys(); tick();
                moved = cx() == nx && cz() == nz;
            }
            if (!moved) break;
            int ox = x, oz = z;
            x = cx(); z = cz();
            if (StateInfo.water[g.get(ox, y, oz)] && sealWater(ox, y, oz, g.inBox(ox, y, oz))) floodSeals++;
        }
        unstrandFails++;
        if (verbose) log("unstrand failed at " + rel(cx(), cy(), cz()));
        return !StateInfo.water[g.get(cx(), cy(), cz())];
    }

    /**
     * MCB_AFLOAT: a bot in a pool, afloat or on its feet, that no way leads out of (banks two high, thin running water it cannot be lifted out by) puts a loose block under itself: into the water at
     * the surface when it bobs up that far, else one lower; with none left, scaffolding from the floor up. From there it has columns and ways through a wall, as from any floor. If it stands in water still and finds no way, that is
     * shut out as well ({@link #unstrand}). 47cb90ea floated for 3 million ticks in a shaft it had dug through a wall and its own pool ran into:
     * from a cell to swim in the route search knows only the water beside it and the bank.
     */
    public long afloatTries, afloatStood;
    private long footingFrom;
    private boolean onlyWater;
    private int maybeCell = -1;
    private long maybeFrom;
    @Override boolean offTheWater(int step) {
        if (step == 0) { onlyWater = false; return waterFooting(); }
        return onlyWater && c.onGround() && unstrand();
    }
    private boolean waterFooting() {
        if (ticks < footingFrom) return false;
        int x = cx(), z = cz(), top = wet(x, cy(), z) ? cy() : !c.onGround() && wet(x, cy() - 1, z) ? cy() - 1 : Integer.MIN_VALUE;
        if (top == Integer.MIN_VALUE) return outBelow(x, cy(), z);
        if (!g.in(x, top, z)) return false;
        // the water it can swim to, nearest first
        int[] qx = new int[POOL], qz = new int[POOL], from = new int[POOL];
        int n = 1;
        boolean maybe = false;
        qx[0] = x; qz[0] = z; from[0] = -1;
        for (int k = 0; k < n; k++) for (int d = 0; d < 4 && n < POOL; d++) {
            int nx = qx[k] + DXH[d], nz = qz[k] + DZH[d];
            if (!g.in(nx, top, nz)) { maybe = true; continue; }
            if (!wet(nx, top, nz)) { maybe |= stepsOut(qx[k], top, qz[k], nx, nz); continue; }
            boolean had = false;
            for (int j = 0; j < n && !had; j++) had = qx[j] == nx && qz[j] == nz;
            if (!had) { qx[n] = nx; qz[n] = nz; from[n++] = k; }
        }
        if (nav.expanded > n) return false;   // (the search came further than the water)
        // (a way out by a step or by swimming that the search has given up for now: unstick has it tried again, for a while)
        if (maybe) {
            if (g.idx(x, top, z) != maybeCell) { maybeCell = g.idx(x, top, z); maybeFrom = ticks; }
            if (ticks - maybeFrom < 10 * Tune.UNSTICK_WAIT) return false;
        }
        if (count(scaffoldItem) == 0) switchLoose();
        // (while it pours the bag is full of buckets, and there is no loose block)
        boolean loose = count(scaffoldItem) > 0;
        if (!loose && count(towerItem) == 0) return false;
        // (while the build's water is poured no block goes where it may run: Pour)
        if (tempBan != null && tempBan.test(g.idx(x, top, z))) return false;
        afloatTries++;
        onlyWater = true;
        footingFrom = Long.MAX_VALUE;
        for (int k = 0, tries = 0, at = 0; k < n && tries < 4 && !c.dead(); k++) {
            int px = qx[k], pz = qz[k];
            boolean here = WaterSteer.full(g.get(px, top, pz)) && holdsBlock(px, top, pz), lower = holdsBlock(px, top - 1, pz);
            if (loose && !here && !lower) continue;
            tries++;
            // (from the cell of the last try back to the first one, where all the ways begin, and on)
            IntArrayList way = new IntArrayList(), on = new IntArrayList();
            for (int j = at; j >= 0; j = from[j]) { way.add(qx[j]); way.add(top); way.add(qz[j]); }
            for (int j = k; j > 0; j = from[j]) { on.add(0, qz[j]); on.add(0, top); on.add(0, qx[j]); }
            way.addAll(on);
            if (at != k && !swim(way.toIntArray(), 0, way.size() / 3)) break;
            at = k;
            if (!(loose ? here && blockUnder(px, top, pz) || lower && blockUnder(px, top - 1, pz) : columnUnder(px, top, pz))) continue;
            settle();
            if (!c.onGround()) continue;
            afloatStood++;
            footingFrom = ticks + Tune.UNSTICK_WAIT;
            nav.blockedEdges.clear();
            unreachable.clear();
            if (verbose) log("afloat with no way out: stands on a block of its own at " + rel(px, cy() - 1, pz));
            if (Trace.sink != null) Trace.sink.event(ticks, "afloat", px, cy() - 1, pz, "no way out of the water: stands on a block of its own");
            return true;
        }
        footingFrom = ticks + 10 * Tune.UNSTICK_WAIT;
        if (verbose) log("afloat with no way out: no block went under the feet at " + rel(cx(), cy(), cz()));
        return false;
    }
    /**
     * Held up in water under a lid (glass, a hopper), with no surface to swim at: down to the floor, at most four blocks, and out to a side where the head is in air. 47cb90ea broke a
     * hopper over its head, the pool over that came down on it and lifted it under the glass, and there it stayed for 3 million ticks.
     */
    private boolean outBelow(int x, int y, int z) {
        if (!inWaterCell()) return false;
        int f = y;
        for (; StateInfo.noCollision[g.get(x, f - 1, z)]; f--) if (f == y - 4 || f <= g.y0 || !Grid.wet(g.get(x, f - 1, z)) || hurtsToEnter(g.get(x, f - 1, z))) return false;
        if (hurtsToEnter(g.get(x, f - 1, z))) return false;
        for (int d = 0; d < 4; d++) {
            int nx = x + DXH[d], nz = z + DZH[d], h = g.stand16(nx, f, nz);
            if (!g.in(nx, f, nz) || StateInfo.water[g.get(nx, f + 1, nz)] || !g.passable(nx, f, nz) || !g.passable(nx, f + 1, nz) || !(h >= 0 && h <= 9 || g.wadeCell(nx, f, nz))) continue;
            afloatTries++;
            sinkDown();
            try {
                for (int k = 0; k < 40 && !c.dead() && !(cx() == nx && cz() == nz && Math.abs(c.x() - nx - 0.5) < 0.3 && Math.abs(c.z() - nz - 0.5) < 0.3); k++) {
                    c.look(yawTo(nx + 0.5 - c.x(), nz + 0.5 - c.z()), 30);
                    c.keys(true, false, false, false, false, false, false);
                    tick();
                }
            } finally { c.releaseKeys(); }
            settle();
            boolean out = cx() == nx && cz() == nz && c.onGround();
            if (out) { afloatStood++; nav.blockedEdges.clear(); unreachable.clear(); }
            if (verbose) log("afloat under a lid: down to the floor and out to " + rel(nx, f, nz) + ": " + out);
            if (out && Trace.sink != null) Trace.sink.event(ticks, "afloat", nx, f, nz, "no way out of the water: down to the floor and out to the side");
            if (!out) footingFrom = ticks + 10 * Tune.UNSTICK_WAIT;
            return out;
        }
        return false;
    }
    /** Out of the water in (x,top,z) onto (nx,nz) beside it, level with it or one up (Nav.swimMoves, and the step up out of water one stands in). */
    private boolean stepsOut(int x, int top, int z, int nx, int nz) {
        int s = g.get(x, top, z), h = g.stand16(nx, top, nz);
        return h >= 0 && h <= 9 || g.stand16(nx, top + 1, nz) == 0 && g.passable(x, top + 2, z) && (g.swimCell(x, top, z) ? WaterSteer.swimsOut(s) : !WaterSteer.noStepUp(s));
    }
    /** A cell at the surface of water, to swim in or to stand in. */
    private boolean wet(int x, int y, int z) { return g.swimCell(x, y, z) || g.wadeCell(x, y, z); }
    /** Water with something beside or under it that a block can be put against. */
    private boolean holdsBlock(int x, int y, int z) {
        if (!g.in(x, y, z) || !StateInfo.water[g.get(x, y, z)]) return false;
        for (int d = 0; d < 6; d++) { int s = g.get(x + DX[d], y + DY[d], z + DZ[d]); if (DY[d] <= 0 && s != 0 && !StateInfo.replaceable[s] && !StateInfo.water[s]) return true; }
        return false;
    }
    /** Afloat over the water cell (x,y,z), or in it: a loose block into it as soon as the body is clear of it (it bobs). */
    private boolean blockUnder(int x, int y, int z) {
        try {
            for (int k = 0; k < 60 && !c.dead() && cx() == x && cz() == z; k++) {
                c.keys(false, false, false, false, true, false, false);
                tick();
                if (!bodyIn(x, y, z) && sealWater(x, y, z, g.inBox(x, y, z))) { floodSeals++; return true; }
            }
            return false;
        } finally { c.releaseKeys(); }
    }

    /** With no loose block: scaffolding from the floor up to the surface at (x,top,z), looking straight down. */
    private boolean columnUnder(int x, int top, int z) {
        int y = top;
        while (y > g.y0 && StateInfo.water[g.get(x, y - 1, z)]) y--;
        try {
            for (int k = 0; k < 120 && y <= top && !c.dead() && cx() == x && cz() == z; k++) {
                if (g.isTower(x, y, z)) { y++; continue; }
                if (count(towerItem) == 0 || !hold(towerItem)) return false;
                boolean sneak = g.isTower(x, y - 1, z);   // (else it goes beside the piece that is clicked)
                c.keys(false, false, false, false, true, sneak, false);
                c.look(c.yaw(), 90);
                tick();
                mcb.game.Hit hit = oracle.pick(c, c.yaw(), 90);
                if (hit == null) continue;
                int pred = oracle.predict(towerItem, hit, c.yaw(), 90, sneak);
                if (pred == 0 || !StateInfo.scaffolding[pred] || oracle.placedX != x || oracle.placedY != y || oracle.placedZ != z) continue;
                c.clickUse();
                tick();
                if (!g.isTower(x, y, z)) tick();
                if (!g.isTower(x, y, z)) continue;
                placed++; nTowerBlocks++;
                addScaffold(x, y, z);
            }
            // (up over the top piece, then down onto it)
            for (int k = 0; k < 60 && y > top && c.y() < top + 1 && !c.dead(); k++) { c.keys(false, false, false, false, true, false, false); tick(); }
            return y > top;
        } finally { c.releaseKeys(); }
    }

    /** (survmid) MCB_LEFTCLEAR: after the late kinds, the box is cleared once more with the first clearBox's rule:
     *  what that clear could not reach (blocks high on the box's edge, before anything stood to reach them from, or
     *  leaves the bot stood on) is otherwise never tried again and stays as leftovers (4 base failures had nothing else). */
    public static final boolean LEFT_CLEAR = Sw.env("MCB_LEFTCLEAR") != null;
    java.util.function.IntPredicate clearAllowed;
    /** Set by SurvivalRun only: LEFTCLEAR acts in survival runs (depot/client identical by construction). */
    public boolean leftClearHere;
    public long leftCleared, leftStill;
    String clearWhy;
    /** MCB_CLEARTRAP (off): the clear's goTo accepts a stance whose way out needs digging. */
    static final boolean CLEAR_TRAP = Sw.env("MCB_CLEARTRAP") != null;
    /** Set by the caller for this build: without it MCB_CLEARTRAP does nothing. */
    public boolean clearTrapHere;
    private int clearMargin;
    /** Clears the replaceable plants in the ring one round the box (see ringPlant), those
     *  {@code breakable} allows. Only while this runs may a block of the ring be broken. */
    public java.util.List<int[]> clearRingPlants(java.util.function.IntPredicate breakable) {
        var first = clearAllowed;
        clearMargin = 1;
        ringPlants = true;
        try { return clearBox(i -> ringPlant(g.xOf(i), g.yOf(i), g.zOf(i)) && breakable.test(i)); }
        finally { clearMargin = 0; ringPlants = false; clearAllowed = first; }
    }

    /** Set by the client mod's Job for a gathered build: the plants of the ring that may be broken when a cell beside one is still bad at the end. */
    private java.util.function.IntPredicate ringAtRepair;
    public void ringPlantsAtRepair(java.util.function.IntPredicate breakable) { ringAtRepair = breakable; }

    /** The plants of the ring right beside a cell that is missing or wrong: one of them may have taken the click meant for it. Only
     *  those, and only once something is bad: clearing the whole ring before every build took 3 % more build time (102 places slower,
     *  5 faster; won 3 and lost 5 of 365, which is luck). */
    java.util.List<int[]> clearRingAtBadCells() {
        if (ringAtRepair == null) return java.util.List.of();
        return clearRingPlants(i -> {
            int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
            return (badInBox(x - 1, y, z) || badInBox(x + 1, y, z) || badInBox(x, y, z - 1) || badInBox(x, y, z + 1)) && ringAtRepair.test(i);
        });
    }

    private boolean badInBox(int x, int y, int z) {
        if (!g.in(x, y, z) || !g.inBox(x, y, z)) return false;
        int k = badKind(g.idx(x, y, z));
        return k == 1 || k == 2;
    }

    /** CLEAR_FRESH: -Dmcb.clearFresh=off. */
    static final boolean CLEAR_FRESH = !"off".equals(System.getProperty("mcb.clearFresh"));

    public java.util.List<int[]> clearBox(java.util.function.IntPredicate allowed) {
        if (clearAllowed == null) clearAllowed = allowed;
        java.util.List<int[]> left = new java.util.ArrayList<>();
        if (CLEAR_STOCK) {
            boolean any = false;
            for (int y = g.oy; y < g.oy + g.sy && !any; y++) for (int z = g.oz; z < g.oz + g.sz && !any; z++) for (int x = g.ox; x < g.ox + g.sx && !any; x++) {
                int i = g.idx(x, y, z);
                if (clearWanted(i) && allowed.test(i)) any = true;
            }
            if (any) { colNext = new int[g.nx * g.nz]; java.util.Arrays.fill(colNext, NONE); restock(g.oy); }
        }
        // CLEAR_FRESH: what an earlier pass could not reach is asked again. Those marks only end when the bot moves or places a block; the
        // undoRope at the end of a pass does neither when it breaks from where the bot stands. (Seen: shut in on a jungle tree by a
        // block of its own way at head height, 67 cells marked; undoRope took the block, and the next pass refused all 67 without a search.)
        if (CLEAR_FRESH) { unreachable.clear(); badStand.clear(); }
        String old = enter("clear");
        long clear0 = ticks;
        try {
            for (int y = g.oy + g.sy - 1; y >= g.oy; y--) {
                it.unimi.dsi.fastutil.ints.IntArrayList layer = new it.unimi.dsi.fastutil.ints.IntArrayList();
                for (int z = g.oz - clearMargin; z < g.oz + g.sz + clearMargin; z++) for (int x = g.ox - clearMargin; x < g.ox + g.sx + clearMargin; x++) {
                    if (!g.in(x, y, z)) continue;
                    int i = g.idx(x, y, z);
                    if (clearWanted(i) && allowed.test(i)) layer.add(i);
                }
                int guard = 0;
                while (!layer.isEmpty() && guard++ < 100000) {
                    // the nearest first
                    int best = -1; double bd = Double.MAX_VALUE;
                    for (int k = 0; k < layer.size(); k++) {
                        int i = layer.getInt(k);
                        double dx = g.xOf(i) + 0.5 - c.x(), dy = g.yOf(i) - c.y(), dz = g.zOf(i) + 0.5 - c.z();
                        double d = dx * dx + dy * dy * 2 + dz * dz;
                        if (d < bd) { bd = d; best = k; }
                    }
                    int i = layer.removeInt(best);
                    if (!clearWanted(i)) continue;
                    // (survmid) MCB_TREEFELL: a tree's log or leaves -> fell the tree (its logs, also outside the box), and
                    // leave its leaves to decay: they are broken only at the end, if still there
                    if (TREE_FELL && (treeLeaf(g.cur[i]) || naturalLog(g.cur[i]))) {
                        if (naturalLog(g.cur[i])) fellTree(i);
                        else {
                            // a leaf: its tree felled first (if it has one); with no log near now it decays on its own: wait
                            if (!leafWait.containsKey(i)) fellTree(i);
                            if (clearWanted(i) && treeLeaf(g.cur[i]) && (leafWait.containsKey(i) || logsNear(i).isEmpty())) { leafWait.putIfAbsent(i, ticks); continue; }
                        }
                        if (!clearWanted(i)) continue;
                    }
                    int was = g.cur[i];
                    clearBroke = false;
                    boolean cleared = clearCell(i);
                    if (cleared && clearBroke && StateInfo.leaves[was]) leavesHand++;
                    if (!cleared) {
                        left.add(new int[] {g.xOf(i), g.yOf(i), g.zOf(i), g.cur[i]});
                        if (Trace.sink != null) Trace.sink.event(ticks, "clear_left", g.xOf(i), g.yOf(i), g.zOf(i), StateInfo.name(g.cur[i]).replaceAll("\\[.*", "") + ": " + clearWhy);
                        if (verbose) log("clear: left " + rel(g.xOf(i), g.yOf(i), g.zOf(i)) + " " + StateInfo.name(g.cur[i]) + ": " + clearWhy);
                    }
                }
            }
            if (TREE_FELL && !treeLeavesLater) left.addAll(treeLeavesNow(allowed));
        } finally { clearTicks += ticks - clear0; enter(old); }
        undoRope();
        return left;
    }

    // ------------------------------------------------------------------ (survmid, owner 12-10) MCB_TREEFELL
    /** MCB_TREEFELL (owner: "teach the bot what a tree is, and that chopping a tree's logs causes its leaves to disappear.
     *  this only needs to happen during the levelling phase"). In the clear (clearBox): a tree is a connected group of
     *  natural logs (any wood; 2x2, big oak and jungle shapes: 26-neighbour connected) and the non-persistent leaves within
     *  leaf distance (6) of them; player-placed (persistent) leaves are not part of one. When the clear comes to a log or
     *  such a leaf, the bot chops every log of that tree it can reach, also logs outside the box (a tree rooted outside
     *  whose leaves hang in: those logs may be broken, see BuildState.mayBreak's treeAllow), and does not break the leaves
     *  one by one: they decay on random ticks once no log is near. The clear goes on with its other cells; the leaves
     *  still standing are broken at the end: after the levelling (SurvivalRun calls {@link #treeLeavesNow} after
     *  levelSite), waiting at most MCB_TREEFELL_WAIT ticks (2,400 = 2 min) from the felling. Drops are left to the
     *  existing pick-up logic. Counted (every arm, for the A/B): leavesHand (leaves broken in a clear), clearTicks;
     *  TREEFELL only: treesFelled, treeLogs (chopped), treeLogsLeft, leavesDecayed, leavesTimedOut. Off by default. */
    static final boolean TREE_FELL = Sw.env("MCB_TREEFELL") != null;
    /** MCB_TREEFELL=2 (narrow, 12-11 after the A/B): only logs in the box or at/above the floor are chopped (no holes
     *  dug in the ground outside the box), the leaves wait at most MCB_TREEFELL_WAIT = 600 ticks, and the felling's
     *  temporary pieces are taken down before the build (cleanup). */
    static final boolean TREE_NARROW = "2".equals(Sw.env("MCB_TREEFELL"));
    static final int TREE_WAIT = Sw.envInt("MCB_TREEFELL_WAIT", TREE_NARROW ? 600 : 2400);
    public long treesFelled, treeLogs, treeLogsLeft, leavesHand, leavesDecayed, leavesTimedOut, clearTicks;
    /** SurvivalRun: the first clear leaves its tree leaves for {@link #treeLeavesNow} (after the levelling). */
    public boolean treeLeavesLater;
    boolean clearBroke;
    /** leaf cell -> tick it started waiting */
    final it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap leafWait = new it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap();
    final it.unimi.dsi.fastutil.ints.IntOpenHashSet logsTried = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    private static byte[] treeKind;   // per state: 0 none, 1 natural log, 2 non-persistent leaves
    private static byte kind(int w) {
        if (treeKind == null || treeKind.length != StateInfo.leaves.length) {
            byte[] k = new byte[StateInfo.leaves.length];
            for (int s = 1; s < k.length; s++) {
                String n = StateInfo.name(s);
                if (n == null) continue;
                if (StateInfo.leaves[s] && n.contains("persistent=false")) k[s] = 2;
                else if (!n.contains("stripped") && (n.matches("^(minecraft:)?[a-z_]+_log(\\[.*)?$") || n.matches("^(minecraft:)?[a-z_]+_wood(\\[.*)?$") && !n.contains("stripped"))) k[s] = 1;
            }
            treeKind = k;
        }
        return w > 0 && w < treeKind.length ? treeKind[w] : 0;
    }
    static boolean naturalLog(int w) { return kind(w) == 1; }
    static boolean treeLeaf(int w) { return kind(w) == 2; }

    /** The tree of cell i (a log, or a non-persistent leaf: the logs within 6 steps through leaves): chop its logs, nearest
     *  first. True if a tree was found (its logs tried now or before). */
    boolean fellTree(int i0) {
        it.unimi.dsi.fastutil.ints.IntArrayList seeds = naturalLog(g.cur[i0]) ? it.unimi.dsi.fastutil.ints.IntArrayList.of(i0) : logsNear(i0);
        if (TREE_NARROW) seeds.removeIf((int j) -> !g.inBox(g.xOf(j), g.yOf(j), g.zOf(j)) && g.yOf(j) < g.oy);
        if (seeds.isEmpty()) return false;
        // the logs: 26-neighbour connected natural logs
        it.unimi.dsi.fastutil.ints.IntOpenHashSet logs = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
        java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>();
        for (int s0 : seeds) if (logs.add(s0)) q.add(s0);
        while (!q.isEmpty() && logs.size() < 400) {
            int i = q.poll();
            int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
            for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                int nx = x + dx, ny = y + dy, nz = z + dz;
                if (!g.in(nx, ny, nz)) continue;
                int j = g.idx(nx, ny, nz);
                if (naturalLog(g.cur[j]) && (!TREE_NARROW || g.inBox(nx, ny, nz) || ny >= g.oy) && logs.add(j)) q.add(j);
            }
        }
        boolean fresh = false;
        for (int j : logs) if (logsTried.add(j)) fresh = true;
        if (!fresh) return true;
        treesFelled++;
        if (Trace.sink != null) Trace.sink.event(ticks, "tree_fell", g.xOf(i0), g.yOf(i0), g.zOf(i0), logs.size() + " logs");
        if (treeAllow == null) treeAllow = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
        treeAllow.addAll(logs);
        try {
            it.unimi.dsi.fastutil.ints.IntArrayList todo = new it.unimi.dsi.fastutil.ints.IntArrayList(logs);
            while (!todo.isEmpty()) {
                int best = -1; double bd = Double.MAX_VALUE;
                for (int k = 0; k < todo.size(); k++) {
                    int j = todo.getInt(k);
                    double dx = g.xOf(j) + 0.5 - c.x(), dy = g.yOf(j) - c.y(), dz = g.zOf(j) + 0.5 - c.z();
                    double dd = dx * dx + dy * dy * 2 + dz * dz;
                    if (dd < bd) { bd = dd; best = k; }
                }
                int j = todo.removeInt(best);
                if (!naturalLog(g.cur[j])) continue;
                if (clearCell(j) && g.cur[j] == 0) treeLogs++;
                else {
                    treeLogsLeft++;
                    if (Trace.sink != null) Trace.sink.event(ticks, "tree_log_left", g.xOf(j), g.yOf(j), g.zOf(j), clearWhy);
                }
                if (c.dead()) break;
            }
        } finally { treeAllow.removeAll(logs); }
        return true;
    }
    /** The natural logs within 6 steps of leaf cell i0 through non-persistent leaves (vanilla's leaf distance). */
    it.unimi.dsi.fastutil.ints.IntArrayList logsNear(int i0) {
        it.unimi.dsi.fastutil.ints.IntArrayList seeds = new it.unimi.dsi.fastutil.ints.IntArrayList();
        it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap d = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
        java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>();
        d.put(i0, 0); q.add(i0);
        while (!q.isEmpty()) {
            int i = q.poll(), di = d.get(i);
            int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
            for (int[] o : N6) {
                int nx = x + o[0], ny = y + o[1], nz = z + o[2];
                if (!g.in(nx, ny, nz)) continue;
                int j = g.idx(nx, ny, nz);
                if (d.containsKey(j)) continue;
                int w = g.cur[j];
                if (naturalLog(w)) { d.put(j, di + 1); seeds.add(j); }
                else if (treeLeaf(w) && di + 1 < 6) { d.put(j, di + 1); q.add(j); }
            }
        }
        return seeds;
    }
    static final int[][] N6 = { {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1} };

    /** (MCB_TREEFELL) the leaves left to decay: those gone are counted, the rest waited for (until MCB_TREEFELL_WAIT ticks
     *  after they began waiting) and then broken as the clear breaks a cell. Returns the cells still left. */
    public java.util.List<int[]> treeLeavesNow(java.util.function.IntPredicate allowed) {
        java.util.List<int[]> left = new java.util.ArrayList<>();
        treeLeavesLater = false;   // later clears (LEFTCLEAR, after a death) finish their own leaves
        if (!TREE_FELL || (leafWait.isEmpty() && !(TREE_NARROW && treesFelled > 0 && !scaffold.isEmpty()))) return left;
        String old = enter("clear");
        long t0 = ticks;
        try {
            long first = Long.MAX_VALUE;
            for (long v : leafWait.values()) first = Math.min(first, v);
            if (Trace.sink != null) Trace.sink.event(ticks, "tree_leaves", Trace.NO, 0, 0, leafWait.size() + " leaves waited for");
            // wait while any is still there and the time is not up
            while (!c.dead() && ticks - first < TREE_WAIT) {
                boolean any = false;
                for (int i : leafWait.keySet()) if (clearWanted(i)) { any = true; break; }
                if (!any) break;
                idle(20);
            }
            it.unimi.dsi.fastutil.ints.IntArrayList rest = new it.unimi.dsi.fastutil.ints.IntArrayList();
            for (int i : leafWait.keySet()) { if (clearWanted(i)) rest.add(i); else leavesDecayed++; }
            leafWait.clear();
            if (Trace.sink != null) Trace.sink.event(ticks, "tree_leaves_end", Trace.NO, 0, 0, rest.size() + " still there after " + (ticks - first) + " ticks");
            while (!rest.isEmpty()) {
                int best = -1; double bd = Double.MAX_VALUE;
                for (int k = 0; k < rest.size(); k++) {
                    int j = rest.getInt(k);
                    double dx = g.xOf(j) + 0.5 - c.x(), dy = g.yOf(j) - c.y(), dz = g.zOf(j) + 0.5 - c.z();
                    double dd = dx * dx + dy * dy * 2 + dz * dz;
                    if (dd < bd) { bd = dd; best = k; }
                }
                int i = rest.removeInt(best);
                if (!clearWanted(i)) { leavesDecayed++; continue; }
                if (allowed != null && !allowed.test(i)) continue;
                leavesTimedOut++;
                int was = g.cur[i];
                clearBroke = false;
                if (clearCell(i) && clearBroke && StateInfo.leaves[was]) leavesHand++;
                if (clearWanted(i)) left.add(new int[] {g.xOf(i), g.yOf(i), g.zOf(i), g.cur[i]});
                if (c.dead()) break;
            }
            // (TREEFELL=2) the felling's temporary pieces (towers, pillars to high logs) down before the build
            if (TREE_NARROW && !scaffold.isEmpty() && !c.dead()) { treeCleanPieces += scaffold.size(); cleanup(); }
        } finally { clearTicks += ticks - t0; enter(old); }
        undoRope();
        return left;
    }
    public long treeCleanPieces;

    // ------------------------------------------------------------------ (survival3, owner 12-07 "Let the bot level it")
    /** MCB_LEVEL=<depth>: after clearing the box (the cut) and before building, the bot fills the dips under the
     *  footprint (the fill): in every column of the box, the cells from just under the floor (oy-1) down to the
     *  ground that are air, replaceable or water, when the ground is at most <depth> cells down (deeper dips keep the
     *  old way: the bottom layer is supported as the bot goes). Lowest cells first, the nearest first; full blocks of
     *  natural kinds the bot carries beyond what the build still needs first (the dirt and stone the cut gave), then
     *  the loose block while more than MCB_LEVEL_KEEP (64) stay for climbing (carried and in the containers); at most 512 blocks per
     *  run (MCB_LEVEL_MAX, 512). The fill sits outside the box: the judge does not count it, the clean-up leaves it. Off by default. */
    static final int LEVEL = Sw.envInt("MCB_LEVEL", 0);
    static final int LEVEL_MAX = Sw.envInt("MCB_LEVEL_MAX", 512), LEVEL_KEEP = Sw.envInt("MCB_LEVEL_KEEP", 64);
    /** MCB_LEVEL_CARRY (32): loose blocks the bot always keeps on itself while levelling (its own way out and to the chests:
     *  levelling down to 0 carried left it stranded in the footprint, 8e4b187c / afc8571f on s3-c17). */
    static final int LEVEL_CARRY = Sw.envInt("MCB_LEVEL_CARRY", 32);
    static final String[] LEVEL_FILLERS = {"dirt", "coarse_dirt", "rooted_dirt", "cobblestone", "cobbled_deepslate", "stone", "andesite", "diorite",
        "granite", "tuff", "deepslate", "netherrack", "blackstone", "calcite", "mud", "packed_mud", "moss_block"};
    public static long levelCells, levelFilled, levelFails, levelDeep, levelLoose, levelOwn, levelStrands;
    /** MCB_LEVELGAP (despawn, off by default): a dip cell whose fill attempt fails (the bot stood in its column: selfPlace
     *  failed, or no click) is tried once more after the rest of its layer, when the bot has moved on; before, it was
     *  never retried and every cell above it was skipped ("the cell under it could not be filled"), leaving a 1x1 hole
     *  down to the ground beside filled neighbours - q0e3 d8aebac9 s1: a 2-deep pit with the fill's moss at head level,
     *  which the bot fell into in the end-game clean-up and could not leave (every route failed: 339 pieces left).
     *  Also: a dip cell holding a plant (levelFillable counts it, but no block goes into a flower's cell) is cleared first
     *  (a one-cell break allowance, BuildState.levelAllow) - that, not the bot's position, was d8aebac9's gap. */
    static final boolean LEVEL_GAP = Sw.env("MCB_LEVELGAP") != null;
    public static long levelRetries, levelRetryFilled, levelPlants;
    boolean levelFillable(int s) { return s == 0 || StateInfo.air[s] || (StateInfo.replaceable[s] && !StateInfo.lava[s]) || (StateInfo.water[s] && !StateInfo.lava[s])
            // LEVELGAP: a plant one walks through (flower, ...) is no ground: without this the column scan stopped at it, took
            // it for the ground, found it not sturdy and skipped the whole column as 'too deep' (d8aebac9 s1: an azure_bluet
            // 2 under the floor left a 1x1 pit between filled neighbours). The fill clears the plant first (levelAllow).
            || (LEVEL_GAP && StateInfo.walkThrough[s] && !StateInfo.lava[s] && !StateInfo.scaffolding[s]); }

    /** MCB_SANDFLOOR: a falling block of the bottom layer (sand, gravel, concrete powder) over a hole gets one block right under it,
     *  put against a neighbour. MCB_LEVEL fills whole columns, at most 4 deep and 512 blocks a run: what is left stayed "no way to
     *  place" (seen: 44e2bf59 12 gravel, 5022b206 263 sand). The block lies outside the box like the fill. On by default in survival; =off turns it off. */
    static final boolean SAND_FLOOR = Sw.env("MCB_SANDFLOOR") != null;

    public void levelSite() {
        levelSite0();
        if (SAND_FLOOR && !c.dead()) sandFloor();
    }

    private boolean holdsUp(int x, int y, int z) { return g.in(x, y, z) && !levelFillable(g.get(x, y, z)) && StateInfo.fullCube[g.get(x, y, z)]; }

    private void sandFloor() {
        if (!StateInfo.fullCube[scaffoldState] || StateInfo.gravity[scaffoldState]) return;
        int y = g.oy - 1;
        it.unimi.dsi.fastutil.ints.IntArrayList open = new it.unimi.dsi.fastutil.ints.IntArrayList();
        for (int z = g.oz; z < g.oz + g.sz; z++) for (int x = g.ox; x < g.ox + g.sx; x++) {
            int t = g.tgt[g.idx(x, g.oy, z)];
            if (t != 0 && StateInfo.gravity[t] && g.in(x, y, z) && levelFillable(g.get(x, y, z))) open.add(g.idx(x, y, z));
        }
        if (open.isEmpty()) return;
        String old = enter("level");
        boolean wasStranded = stranded;
        int all = open.size(), put = 0, trips = 0;
        it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap tries = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
        try {
            while (!open.isEmpty() && !c.dead()) {
                // the nearest one that has something to be put against; one that failed waits until the others are done
                int best = -1; double bd = Double.MAX_VALUE;
                for (int k = 0; k < open.size(); k++) {
                    int i = open.getInt(k), x = g.xOf(i), z = g.zOf(i);
                    if (!(holdsUp(x, y - 1, z) || holdsUp(x - 1, y, z) || holdsUp(x + 1, y, z) || holdsUp(x, y, z - 1) || holdsUp(x, y, z + 1))) continue;
                    double dx = x + 0.5 - c.x(), dz = z + 0.5 - c.z(), d = dx * dx + dz * dz + 1e6 * tries.get(i);
                    if (d < bd) { bd = d; best = k; }
                }
                if (best < 0) break;
                if (count(scaffoldItem) <= LEVEL_CARRY) {
                    if (count(scaffoldItem) + inDepot(scaffoldItem) <= LEVEL_KEEP || trips >= 40 || stranded) break;
                    trips++;
                    restock(g.oy);
                    if (count(scaffoldItem) <= LEVEL_CARRY) break;
                }
                int i = open.getInt(best), x = g.xOf(i), z = g.zOf(i);
                if (!levelFillable(g.get(x, y, z)) || attempt(x, y, z, scaffoldState, spec(scaffoldState), false) == PLACED) { open.removeInt(best); put++; }
                else if (tries.addTo(i, 1) >= 1) open.removeInt(best);
            }
        } finally {
            enter(old);
            undoRope();
            if (stranded && !wasStranded) stranded = false;
            if (Trace.sink != null) Trace.sink.event(ticks, "sandfloor", Trace.NO, 0, 0, put + " of " + all + " put under falling blocks");
        }
    }

    private void levelSite0() {
        if (LEVEL <= 0 || c.dead()) return;
        // the dip cells, column by column
        it.unimi.dsi.fastutil.ints.IntArrayList cells = new it.unimi.dsi.fastutil.ints.IntArrayList();
        for (int z = g.oz; z < g.oz + g.sz; z++) for (int x = g.ox; x < g.ox + g.sx; x++) {
            int y = g.oy - 1, n = 0;
            while (n <= LEVEL && g.in(x, y, z) && levelFillable(g.get(x, y, z))) { y--; n++; }
            if (n == 0) continue;
            int ground = g.in(x, y, z) ? g.get(x, y, z) : 0;
            if (n > LEVEL || ground == 0 || StateInfo.lava[ground] || !(StateInfo.fullCube[ground] || StateInfo.sturdyTop[ground])) { levelDeep++; continue; }
            for (int k = 1; k <= n; k++) cells.add(g.idx(x, y + k, z));
        }
        if (cells.isEmpty()) return;
        levelCells += cells.size();
        // what the build still needs of each item (the cut's surplus may go into the fill)
        it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap need = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
        for (int y = g.oy; y < g.oy + g.sy; y++) for (int z = g.oz; z < g.oz + g.sz; z++) for (int x = g.ox; x < g.ox + g.sx; x++) {
            int i = g.idx(x, y, z);
            if (needs(i)) need.addTo(spec(g.tgt[i]).item, 1);
        }
        int[] fillers = new int[LEVEL_FILLERS.length];
        for (int k = 0; k < fillers.length; k++) fillers[k] = StateInfo.defaultState(LEVEL_FILLERS[k]);
        String old = enter("level");
        boolean wasStranded = stranded;
        if (Trace.sink != null) Trace.sink.event(ticks, "level", Trace.NO, 0, 0, cells.size() + " dip cells, " + levelDeep + " columns too deep");
        try {
            int done = 0, trips = 0;
            for (int y = g.y0; y < g.oy && done < LEVEL_MAX && !c.dead(); y++) {
                it.unimi.dsi.fastutil.ints.IntArrayList layer = new it.unimi.dsi.fastutil.ints.IntArrayList();
                for (int k = 0; k < cells.size(); k++) if (g.yOf(cells.getInt(k)) == y) layer.add(cells.getInt(k));
                it.unimi.dsi.fastutil.ints.IntArrayList again = new it.unimi.dsi.fastutil.ints.IntArrayList();
                it.unimi.dsi.fastutil.ints.IntOpenHashSet retried = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
                while ((!layer.isEmpty() || (LEVEL_GAP && !again.isEmpty())) && done < LEVEL_MAX && !c.dead()) {
                    // LEVELGAP: the layer's failed cells once more, after the rest of it
                    if (layer.isEmpty()) { layer.addAll(again); again.clear(); }
                    int best = -1; double bd = Double.MAX_VALUE;
                    for (int k = 0; k < layer.size(); k++) {
                        int i = layer.getInt(k);
                        double dx = g.xOf(i) + 0.5 - c.x(), dz = g.zOf(i) + 0.5 - c.z();
                        if (dx * dx + dz * dz < bd) { bd = dx * dx + dz * dz; best = k; }
                    }
                    int i = layer.removeInt(best);
                    int x = g.xOf(i), z = g.zOf(i);
                    if (!levelFillable(g.get(x, y, z))) continue;
                    int below = g.get(x, y - 1, z);
                    if (levelFillable(below)) { levelFails++; continue; }   // (the cell under it could not be filled)
                    // the filler: a natural block carried beyond the build's need, else the loose block above the reserve
                    int state = -1; boolean loose = false;
                    for (int f : fillers) {
                        if (f < 0) continue;
                        int it = StateInfo.item[f];
                        if (it == scaffoldItem) continue;
                        if (count(it) - need.get(it) > 0) { state = f; break; }
                    }
                    // (the reserve counts the containers too: a restock fetches loose blocks 64 and more at a time)
                    boolean looseOk = StateInfo.fullCube[scaffoldState] && !StateInfo.gravity[scaffoldState] && count(scaffoldItem) + inDepot(scaffoldItem) > LEVEL_KEEP;
                    if (state < 0 && looseOk && count(scaffoldItem) <= LEVEL_CARRY && trips < 3 && !stranded) { trips++; restock(g.oy); }
                    if (state < 0 && looseOk && count(scaffoldItem) > LEVEL_CARRY) { state = scaffoldState; loose = true; }
                    if (state < 0) { if (Trace.sink != null) Trace.sink.event(ticks, "level_end", x, y, z, "no filler"); return; }
                    // LEVELGAP: a plant (flower, grass ...) in the dip cell takes no block: break it first (d8aebac9 s1: an
                    // azure_bluet at the bottom of a dip column left the whole column open, a 2-deep 1x1 pit)
                    int here = g.get(x, y, z);
                    if (LEVEL_GAP && here != 0 && !StateInfo.air[here] && !StateInfo.water[here]) {
                        levelAllow = i;
                        try { if (clearCell(i)) levelPlants++; } finally { levelAllow = -1; }
                    }
                    int r = attempt(x, y, z, state, spec(state), false);
                    boolean retry = retried.contains(i);
                    if (r == PLACED) { done++; levelFilled++; if (loose) levelLoose++; else levelOwn++; if (retry) levelRetryFilled++; }
                    else { levelFails++; if (LEVEL_GAP && !retry) { retried.add(i); again.add(i); levelRetries++; } }
                }
            }
        } finally {
            enter(old);
            undoRope();
            // (a restock for the fill that could not reach the chests must not strand the build itself: the main loop tries again)
            if (stranded && !wasStranded) { stranded = false; levelStrands++; }
        }
    }

    /** the clear after the build runs: what grew in stays (MCB_GREWIN) */
    private boolean lateClear;

    /** A block where the target has nothing or something of another kind. */
    public boolean clearWanted(int i) {
        int w = g.cur[i];
        if (w == 0 || scaffold.contains(i) || lateClear && g.grewIn.get(i)) return false;   // (MCB_GREWIN: 038eda9a, the late clear went after 275 such vines and gave up the 26 that were its own; the first clear takes them as ever)
        int t = g.tgt[i];
        if (t != 0 && (matches(w, t) || StateInfo.loose[w] == StateInfo.loose[t])) return false;
        if (t != 0 && StateInfo.workTool != null && StateInfo.workBase(w, StateInfo.workTool[t])) return false;   // (TOOLWORK: the soil is there, only the tool's use is missing; Site.stillNeeded asks for no dirt)
        if (LEFT_PAIR && partOfCorrect(i, w)) { leftPairKept++; return false; }
        return true;
    }

    /** (survmid) MCB_LEFTPAIR: the clearing passes do not take down the second part of a two-part block (an extended
     *  piston's head, a door's or tall plant's upper half, a bed's head) whose first part stands correct: breaking it takes
     *  the correct part with it (abd9b6a5: both sticky pistons lost in the left clear in 7 of 7 salts; 2 failed). */
    public static final boolean LEFT_PAIR = Sw.env("MCB_LEFTPAIR") != null;
    public long leftPairKept;
    private boolean partOfCorrect(int i, int w) {
        if (!StateInfo.technical[w] && !StateInfo.secondary[w]) return false;
        String n = StateInfo.name(w);
        if (n == null) return false;
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i), px = x, py = y, pz = z;
        String f = prop(n, "facing");
        if (n.contains("piston_head") || n.contains("_bed") && "head".equals(prop(n, "part"))) {
            if (f == null) return false;
            switch (f) {   // the first part is one step against the facing
                case "north" -> pz++; case "south" -> pz--; case "east" -> px--; case "west" -> px++; case "up" -> py--; case "down" -> py++;
                default -> { return false; }
            }
        } else if ("upper".equals(prop(n, "half"))) py--;
        else return false;
        if (!g.in(px, py, pz)) return false;
        int j = g.idx(px, py, pz), pw = g.cur[j], pt = g.tgt[j];
        return pw != 0 && pt != 0 && matches(pw, pt);
    }

    private static String prop(String name, String key) {
        int k = name.indexOf(key + "=");
        if (k < 0) return null;
        int e = k + key.length() + 1, end = e;
        while (end < name.length() && name.charAt(end) != ',' && name.charAt(end) != ']') end++;
        return name.substring(e, end);
    }

    boolean clearCell(int i) {
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
        for (int attempt = 0; attempt < 4; attempt++) {   // (three stands; the fourth round only breaks, from the third stand)
            if (!clearWanted(i)) return true;
            if (!c.onGround()) settle();
            var e = c.eye();
            clearWhy = "no face in reach";
            if (!shaky(g.get(cx(), cy() - 1, cz())) && findBreak(x, y, z, e.x, e.y, e.z, click)) {
                if (breakBlock(x, y, z, click.ax, click.ay, click.az, Math.max(80, breakTicks(g.get(x, y, z)) * 2))) { clearBroke = true; settle(); return true; }
                clearWhy = breakRefusal != null ? "break refused (" + breakRefusal + ")" : "break failed";
                // (LEFTCLEAR) refused because the bot stands where the break would drop it: not this stand again
                if (LEFT_CLEAR && leftClearHere && breakRefusal != null && !breakRefusal.equals("rules")) badStand.add(g.idx(cx(), cy(), cz()));
            }
            if (attempt == 3) break;
            Stance st;
            boolean clearingWas = clearingCell;
            clearingCell = true;
            try { st = planStance(x, y, z, null, true); } finally { clearingCell = clearingWas; }
            if (st == null) { clearWhy += ", no stance"; return false; }
            // (MCB_CLEARTRAP) a stance at the foot of a pit the clear itself is digging has no way out that needs no
            // digging: wayOut() refuses it as a trap and goTo() fails ("stance not reached"). The clear may dig its way
            // out of a pit it made, so the stance is taken as a way out that breaks blocks (acceptTraps)
            boolean trapsWas = acceptTraps;
            if (CLEAR_TRAP && clearTrapHere) { acceptTraps = true; clearGo = true; }
            boolean reached;
            clearingCell = true;
            try { reached = goTo(st); } finally { acceptTraps = trapsWas; clearGo = false; clearingCell = clearingWas; }
            if (!reached) { badStand.add(g.idx(st.x, st.y, st.z)); replans++; clearWhy += ", stance " + rel(st.x, st.y, st.z) + " not reached from " + rel(cx(), cy(), cz()) + " (" + goToWhy + ")"; }
        }
        return !clearWanted(i);
    }

    /**
     * Order of work. Every column is built bottom-up, and a column may only take its next block when none of its
     * eight neighbours still has something lower to do. So the build front never roofs over unfinished work, wide
     * masses rise as terraces the bot can walk on, and a lone pillar or tower is finished in one visit. Among the
     * cells that are allowed, the bot takes the one nearest to it.
     */
    /** (MCB_FLUIDS) the pour phase of this run, if it had one */
    Pour pour;
    @Override boolean heldByPour(int x, int y, int z) { return pour != null && pour.holds(x, y, z); }
    public String pourStats() { return pour == null ? "" : pour.stats(); }

    public void run() {
        try {
            colNext = new int[g.nx * g.nz];
            java.util.Arrays.fill(colNext, NONE);
            tilesX = (g.sx + 7) >> 3; tilesZ = (g.sz + 7) >> 3;
            tilePending = new int[tilesX * tilesZ];
            for (int z = g.oz; z < g.oz + g.sz; z++) for (int x = g.ox; x < g.ox + g.sx; x++) setNext(x, z, scanColumn(x, g.oy, z));
            if (Trace.sink != null) Trace.sink.event(ticks, "phase", Trace.NO, 0, 0, "start");
            restock(g.oy);
            if (Trace.sink != null) Trace.sink.event(ticks, "phase", Trace.NO, 0, 0, "main");
            if (mcb.build.Target.FLUIDS && Pour.EARLY && pours()) pour = new Pour(this);
            mainLoop();
            if (pour != null) pour.earlyRest();   // (MCB_FLUIDS: before the put-off cells: a cane goes in only beside water)
            // WALK_WAY: if none of the walkway is left hanging, the clean-up is the one it was (Rust's `walkdown` line before
            // this one - undo_rope and wings_down when wing_recs is not empty - is left out: wing_recs stays empty without it)
            if (!wingsHang) setHangFloor(false);
            // what was put off: one more try each, now that everything else stands - first from places the bot can
            // leave again, then from anywhere (it breaks its way out afterwards and repairs that from outside)
            { int nd = 0; for (int cell : deferred) if (needs(cell)) nd++; noteMainDone(nd); if (Trace.sink != null) Trace.sink.event(ticks, "phase", Trace.NO, 0, 0, "deferred (" + nd + " put off)"); }
            if (NOFACE_DIAG > 0 && Trace.sink != null) noFaceDiagEnd(false);
            mainDone = true; homeLookOver(cellsPlaced); egScafAtMain = scaffoldPlaced; long[] egPre = egMark();
            lateToo = false;
            deferredPass(false);
            undoRope();
            reconcile();
            layerNow = Integer.MAX_VALUE;
            // then trapdoors and doors that only open by redstone
            if (Trace.sink != null) Trace.sink.event(ticks, "phase", Trace.NO, 0, 0, "late kinds");
            lateToo = true;
            deferredPass(false);
            undoRope();
            reconcile();
            if (LEFT_CLEAR && leftClearHere && clearAllowed != null) {
                lateClear = true;
                try {
                int n0 = 0; for (int y = g.oy; y < g.oy + g.sy; y++) for (int z = g.oz; z < g.oz + g.sz; z++) for (int x = g.ox; x < g.ox + g.sx; x++) { int i = g.idx(x, y, z); if (clearWanted(i) && clearAllowed.test(i)) n0++; }
                if (n0 > 0) {
                    if (Trace.sink != null) Trace.sink.event(ticks, "phase", Trace.NO, 0, 0, "left clear (" + n0 + ")");
                    leftStill = clearBox(clearAllowed).size(); leftCleared = n0 - leftStill;
                    reconcile();
                }
                } finally { lateClear = false; }
            }
            egStageEnd("pre", egPre);
            status = "built";
            buildTicks = ticks; buildWallMs = System.currentTimeMillis() - wallStart;
            builtUse = new java.util.TreeMap<>(tickUse); builtScaffold = scaffold.size();
            downAtBuilt = downTicks; upAtBuilt = upTicks;
            // (MCB_FLUIDS) pour while the temporary blocks still stand: the ways to the pouring places are
            // open then. What does not go in here is tried again at the end.
            if (mcb.build.Target.FLUIDS && pours() && !scaffold.isEmpty() && !timeShort()) {
                if (Trace.sink != null) Trace.sink.event(ticks, "phase", Trace.NO, 0, 0, "pour before clean-up");
                if (pour == null) pour = new Pour(this);
                pour.run(false);
                pour.unsafeCells = 0;
                pour.unreachedCells = 0; pour.unreachedLava = 0;
            }
            if (Trace.sink != null) Trace.sink.event(ticks, "phase", Trace.NO, 0, 0, "end game");
            endGame();
            // FREE_LOOK=5: the pistons no real look gave. Everything else stands and the clean-up is through: the put-off
            // pass once more with free look allowed for them, again for what rests on them, then the clean-up again
            if (FREE_LOOK == 5 && !timeShort() && requeuePistons() > 0) {
                if (Trace.sink != null) Trace.sink.event(ticks, "phase", Trace.NO, 0, 0, "free-look pistons");
                flPistons = true;
                unreachable.clear();
                badStand.clear();
                long had = cellsPlaced;
                deferredPass(false);
                undoRope();
                reconcile();
                if (cellsPlaced > had) { deferredPass(false); undoRope(); reconcile(); }
                endGame();
            }
            // (multibot round 2, -Dhelp=true) through with its own clean-up: take over part of a partner's standing
            // scaffolding (whole columns of it, away from where the partner is) and clean that up too, again and again
            if (helpClean != null) for (int h = 0; h < 40 && !timeShort() && helpClean.getAsBoolean(); h++) {
                long h0 = ticks; int had = scaffold.size();
                helps++; endGame(); helpTicks += ticks - h0;
                // (HELP_STOP) what was taken over mostly still stands: this bot is no use at it, stop helping
                if (HELP_STOP && scaffold.size() * 2 > had) break;
            }
            // (multibot round 2, -Dshare=true) through with its own: take over columns a partner still has cells left
            // in (put off, failed), with their stock, and build them as the rest of the programme was (MultiRun.steal2)
            if (shareTail != null) for (int h = 0; h < 40 && !timeShort() && shareTail.getAsBoolean(); h++) {
                long h0 = ticks; shares++;
                mainLoop();
                deferredPass(false);
                undoRope();
                reconcile();
                deferredPass(true);
                undoRope();
                reconcile();
                endGame();
                shareTicks += ticks - h0;
            }
            // (multibot) the repair pass is had once, by the last bot still at work, over the whole build: it takes
            // over every cell and whatever temporary blocks its partners left standing (soloRepair answers that)
            // (multibot round 2) tail=own: each bot first repairs its own columns; tail=split: the bots wait for one
            // another, then split what is still bad by column (MultiRun.splitTail) and repair their parts side by side
            if (Trace.sink != null) Trace.sink.event(ticks, "phase", Trace.NO, 0, 0, "repair");
            if (ownRepair) { long r0 = ticks; repair(); repairTicks += ticks - r0; }
            if (tailSplit != null && tailSplit.getAsBoolean()) { long r0 = ticks; repair(); repairTicks += ticks - r0; splitRepairs++; }
            if (soloRepair == null || soloRepair.getAsBoolean()) { long r0 = ticks; repair(); repairTicks += ticks - r0; soloRepairTicks += ticks - r0; }
            restOfEnd();   // (a partner that has no repair pass)
            // (survmid) MCB_SUPPLYFIX: cut off from the chests at some point and the build still fails: not given up -
            // wait, forget the stranding and the remembered failures, and repair again (bounded; two rounds that place
            // nothing end it)
            if (SUPPLY_FIX && supplyFailTick > -1_000_000) {
                int idle = 0;
                for (int round = 0; round < SUPPLY_ROUNDS && idle < 2 && !timeShort() && !c.dead(); round++) {
                    if (failingSections(new long[1]).isEmpty()) break;
                    if (Trace.sink != null) Trace.sink.event(ticks, "supply_round", Trace.NO, 0, 0, "cut off from the chests earlier; waiting, then repairing again (round " + (round + 1) + ")");
                    supplyRounds++;
                    for (int w = 0; w < SUPPLY_WAIT * SUPPLY_WAITS && !c.dead() && !timeShort(); w++) { if (w % 20 == 0) careHook(); tick(); }
                    stranded = false; supplyFailTick = -1_000_000 + 1; supplyFailAt.clear();
                    long had = cellsPlaced;
                    repair();
                    idle = cellsPlaced > had ? 0 : idle + 1;
                }
            }
            // (idea-fluids, MCB_FLUIDS) the water and lava source cells and the waterlogged blocks, last (see Pour)
            if (mcb.build.Target.FLUIDS && pours() && !timeShort()) {
                if (Trace.sink != null) Trace.sink.event(ticks, "phase", Trace.NO, 0, 0, "pour");
                if (pour == null) pour = new Pour(this);
                try { pour.run(true); } finally {
                    if (pour.unsafeCells > 0) skipReasons.merge("fluid could flood", (int) pour.unsafeCells, Integer::sum);
                    if (pour.unreachedLava > 0) skipReasons.merge("lava not poured", (int) pour.unreachedLava, Integer::sum);
                    if (pour.unreachedCells > pour.unreachedLava) skipReasons.merge("water not poured", (int) (pour.unreachedCells - pour.unreachedLava), Integer::sum);
                }
                // (MCB_CANEWAIT) canes whose water came only now
                if (!caneWaited.isEmpty()) {
                    reconcile();
                    if (canesReady().length > 0) { deferredPass(false); undoRope(); reconcile(); }
                }
                if (!scaffold.isEmpty() && !timeShort() && !pour.leftStream) endGame();   // (the clean-up in full, as at the end of the build: the restricted one gave up on pour towers)
            }
            if (Trace.sink != null) Trace.sink.event(ticks, "phase", Trace.NO, 0, 0, "finish");
            if (REACH_DIAG) {
                java.util.TreeMap<String, Integer> cls = new java.util.TreeMap<>();
                for (int cell : deferred) if (needs(cell)) {
                    int t = g.tgt[cell];
                    Spec sp = spec(t);
                    if (!sp.placeable || g.cur[cell] != 0) continue;
                    String r = reachDiag(g.xOf(cell), g.yOf(cell), g.zOf(cell), sp);
                    String k = r.replaceAll("@.*", "").replaceAll("[0-9]$", "");
                    cls.merge(k, 1, Integer::sum);
                    cls.merge(k + " " + StateInfo.blockName[t], 1, Integer::sum);
                    System.out.println("REACHDIAG " + rel(g.xOf(cell), g.yOf(cell), g.zOf(cell)) + " " + StateInfo.name(t) + " " + r + " table=" + (sp.table != null));
                }
                System.out.println("REACHDIAGSUM " + cls);
            }
            if (NOFACE_DIAG > 0 && Trace.sink != null) noFaceDiagEnd(true);
            for (int cell : deferred) if (needs(cell)) skip(cell, waitsForWater(cell) ? NO_WATER : "no way to place");
            if (verbose && !scaffold.isEmpty()) {
                // what is the bot's situation, with scaffolding still standing?
                Site.Stock first = home();
                boolean plain = search(standX(first), standY(first), standZ(first), 200000);
                int e1 = nav.expanded;
                nav.mine = this::mineTicks; nav.effort = 20;
                boolean mining = search(standX(first), standY(first), standZ(first), 200000);
                int e2 = nav.expanded;
                desperate = true;
                boolean anyhow = search(standX(first), standY(first), standZ(first), 200000);
                desperate = false;
                nav.mine = null; nav.effort = 1;
                StringBuilder sb = new StringBuilder("END with " + scaffold.size() + " scaffold blocks left; way to the chests: plain=" + plain + " (" + e1 + ") breaking=" + mining + " (" + e2 + ") stand=" + g.stand16(cx(), cy(), cz()) + " carried loose/scaffolding=" + count(scaffoldItem) + "/" + count(towerItem) + " in the chests=" + inDepot(scaffoldItem) + "/" + inDepot(towerItem) + " stranded=" + stranded + " around (y+2..y-1; rows z-1..z+1, cols x-1..x+1):");
                for (int dy = 2; dy >= -1; dy--) { sb.append(" | y").append(dy >= 0 ? "+" : "").append(dy).append(':'); for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) sb.append(' ').append(StateInfo.name(g.get(cx() + dx, cy() + dy, cz() + dz))); }
                log(sb.toString());
            }
            status = "done";
        } catch (OutOfTime e) {
            status = died ? "died" : ticks - freed >= maxTicks ? "out of time" : "wall limit";
        }
        if (Trace.sink != null) Trace.sink.event(ticks, "run_end", Trace.NO, 0, 0, status);
        PerfSw.stat(status + " t" + ticks);
        c.releaseKeys();
        c.holdAttack(false);
    }

    // ---- (multibot) work handed between bots (see mcb.headless.MultiRun)
    /** Asked when the bot has nothing of its own left in the main programme: true when it was given more. */
    public java.util.function.BooleanSupplier steal;
    /** Asked before the repair pass: false = skip it (a partner still at work will have it). */
    public java.util.function.BooleanSupplier soloRepair;
    /** (MCB_MULTIPOUR) Asked before each pour phase: false = a partner pours. Null: this bot pours. */
    public java.util.function.BooleanSupplier mayPour;
    private boolean pours() { return hasFluids() && (mayPour == null || mayPour.getAsBoolean()); }
    /** (round 2) Asked after the own end game: true when part of a partner's scaffolding was handed over. */
    public java.util.function.BooleanSupplier helpClean, shareTail;
    public long shares, shareTicks;
    static final boolean HELP_STOP = Boolean.getBoolean("helpStop");
    /** (round 2) ticks by activity and scaffolding standing when "built" (what the tail after it is made of) */
    public java.util.TreeMap<String, Long> builtUse; public int builtScaffold;
    public long helps, helpTicks;
    /** (round 2) The pieces of temporary blocks standing (own). */
    public int tempCount() { return scaffold.size(); }
    /** (round 2) Repair the own columns first, before the solo/split pass. */
    public boolean ownRepair;
    /** A section fails with any bad cell, not above 3 %: the repair rounds take up every bad cell. Set by the caller
     *  for a build whose verdict is {@link mcb.build.Judge.Result#passStrict}. */
    public boolean strictSections;
    /** (round 2) Waits for the partners, takes a share of what is still bad; true when that share has work. */
    public java.util.function.BooleanSupplier tailSplit;
    /** (round 2) ticks spent in repair passes / in the solo one / waiting at the tail barrier; split passes had */
    public long repairTicks, soloRepairTicks, waitTicks, splitRepairs;
    /** (round 2) taking stock from the chests just now (its ledger must not change under it) */
    public boolean isRestocking() { return restocking; }
    /** (round 2) A temporary block of mine is now a partner's to take down: forget it. */
    public void dropTemp(int i) { unmarkStray(i); }
    /** (round 2) Bad cells of a column by this bot's picture, whoever owns them (judge kinds 1-3). */
    public int badIn(int x, int z) {
        var m = mine; mine = null;
        try { int n = 0; for (int y = g.oy; y < g.oy + g.sy; y++) if (badKind(g.idx(x, y, z)) != 0) n++; return n; }
        finally { mine = m; }
    }
    /** (round 2) Adds what the missing/wrong cells of a column take (by item) into m, whoever owns them. */
    public void badItems(int x, int z, java.util.Map<Integer, Integer> m) {
        var mm = mine; mine = null;
        try {
            for (int y = g.oy; y < g.oy + g.sy; y++) {
                int i = g.idx(x, y, z), k = badKind(i);
                if (k != 1 && k != 2) continue;
                int t = g.tgt[i];
                if (StateInfo.itemCount[t] == 0) continue;
                m.merge(StateInfo.item[t], (int) StateInfo.itemCount[t], Integer::sum);
                int extra = StateInfo.contentItem[t];
                if (extra != mcb.build.ItemInfo.NONE) m.merge(extra, 1, Integer::sum);
            }
        } finally { mine = mm; }
    }
    /** Whatever stands in cell i is a temporary block to take down (a partner's, left behind). */
    public void adoptStray(int i) { if (g.cur[i] != 0 && markStray(i)) adopted++; }
    /** (multibot) partner temporary blocks seen and left alone; partner blocks taken over at the end. */
    public long partnerTemp, adopted;
    /** Cells of this bot's own temporary blocks. */
    public int[] tempCells() { return scaffold.toIntArray(); }
    /** Still in the main programme (cells may be taken from it). */
    public boolean inMain() { return colNext != null && !mainDone; }
    /** A column is no longer this bot's (ownership already changed): forget its next cell. */
    public void dropColumn(int x, int z) { setNext(x, z, NONE); }
    /** A column is now this bot's (ownership already changed): its next cell. */
    public void takeColumn(int x, int z) { setNext(x, z, scanColumn(x, g.oy, z)); }
    /** needs(i), for code outside the package. */
    public boolean wouldNeed(int i) { return needs(i); }
    /** Cells of a column still to do, by this bot's picture and ownership. */
    public int remainingIn(int x, int z) { int n = 0; for (int y = g.oy; y < g.oy + g.sy; y++) if (needs(g.idx(x, y, z))) n++; return n; }
    /** Target cells of a column still to do by this bot's picture, whoever owns them. */
    public int openIn(int x, int z) { int n = 0; for (int y = g.oy; y < g.oy + g.sy; y++) { int i = g.idx(x, y, z); int t = g.tgt[i]; if (t != 0 && !skipped.get(i) && !matches(g.cur[i], t) && !StateInfo.secondary[t]) n++; } return n; }

    /** True when the ticks left are about what taking down the standing scaffolding will need. */
    /** The main programme: the nearest allowed cell, again and again, until none is left or time is short. */
    void mainLoop() {
            int guard = 0;
            while (true) {
                homeLookOver(cellsPlaced);
                // near the end of the time allowed: what stands must still be cleared of scaffolding, and a few
                // blocks short is better than scaffolding all over
                if (timeShort()) { if (Trace.sink != null) Trace.sink.event(ticks, "time_short", Trace.NO, 0, 0, (maxTicks + freed - ticks) + " ticks left, " + scaffold.size() + " temporary blocks standing"); if (verbose) log("time is running out: " + (maxTicks + freed - ticks) + " ticks left, " + scaffold.size() + " scaffold blocks standing - on to the clean-up"); cutShort = true; break; }
                if (pour != null) pour.early();   // (MCB_FLUIDS_EARLY)
                scarceLook();   // (MCB_SCARCE: Fail)
                // COVER_TOUR: the spot nearby that serves the most cells first (coverTour)
                if (coverTour()) { guard = 0; continue; }
                boundCheck();   // (hugefix: BOUND)
                dropWatch();    // (hugefix: DROPWATCH)
                int i = pickNext();
                if (i < 0) {
                    // (multibot) nothing of my own left that may go now: take over part of a partner's share
                    if (blocked.isEmpty() && steal != null && steal.getAsBoolean()) { guard = 0; continue; }
                    // everything that may go next has been tried and found no way: let those cells wait (they may
                    // hang from something built later) and move on above them
                    if (blocked.isEmpty()) break;
                    if (mainFree(cellsPlaced)) continue;
                    if (STRAND_HOLD && stranded) strandHold(g.oy);
                    boolean any = false;
                    int[] aside = blocked.keySet().toIntArray();
                    for (int k = 0; k < aside.length; k++) {
                        int cell = aside[k];
                        lastTries(aside, k);   // (MCB_LOADWAY: LessWalking)
                        blocked.remove(cell);
                        if (!needs(cell)) continue;
                        // Before the cell is put off until everything else stands: one more try, with the helper block
                        // that may rest on a second helper (placeHelper). By the time the passes after the main one
                        // get to it, an upright log that hangs in the air is walled in by its leaves, and every log
                        // of the trunk above it has waited in vain for the face of the one below. (Not in machines.)
                        chainHere = carriesSand(cell);   // (MCB_SANDCHAIN: Fail)
                        if (!hasPistons() || (HELP_EARLY & 1) != 0 || chainHere) {
                            int r;
                            helperChainNow = true;
                            try { r = doCell(cell); } finally { helperChainNow = chainHere = false; }
                            reconcile();
                            if ((r != DEFER && !needs(cell)) || r == SKIP) {
                                if (r != SKIP) orphans++;
                                int x = g.xOf(cell), z = g.zOf(cell);
                                setNext(x, z, scanColumn(x, g.yOf(cell) + 1, z));
                                any = true;
                                continue;
                            }
                        }
                        deferred.add(cell);
                        deferReasons.merge("blocked when nothing else was left", 1, Integer::sum);
                        if (Trace.sink != null) Trace.sink.event(ticks, "defer", g.xOf(cell), g.yOf(cell), g.zOf(cell), "blocked when nothing else was left");
                        int x = g.xOf(cell), z = g.zOf(cell);
                        setNext(x, z, scanColumn(x, g.yOf(cell) + 1, z));
                        any = true;
                    }
                    if (!any && ++guard > 3) break;
                    continue;
                }
                guard = 0;
                work(i);
            }
    }

    // ------------------------------------------------------------------ COVER_TOUR (Rust cover.rs)
    // Stands chosen by the cells they serve, in the main pass of a build behind its pace. Measured in the simulator on
    // huge builds out of time: most stands are on the build's own finished blocks already, but each serves 3.7-5.6
    // cells, while the best spot within four blocks of a departure would serve 8-11 at once under the bot's own rules.
    // So: before the next cell is picked, a walk (nothing new put up) to the spot nearby that serves the most cells
    // now, and sweepHere there.

    /** COVER_TOUR (Rust `cover_on`): the main pass of a build behind its pace. The terms in the Rust order, behindPace()
     *  last (it latches); Rust's ckpt::armed has no Java counterpart. */
    boolean coverOn() {
        return !mainDone && !cleaning && colNext != null && behindPace();
    }

    /** COVER_TOUR: scratch click for coverAt (Rust saves and restores `self.click` around its looks instead). */
    private final Click coverClick = new Click();

    /**
     * COVER_TOUR (Rust `cover_at`): the cells other than {@code skip} that a click from the eye of one standing at
     * (sx,sy,sz) would place now under the bot's own rules: the next cell of its column, the layer rule kept, a kind it
     * carries, not put off, a falling block only on something that holds it, not one the sweep passes over (loose
     * block below in a column with scaffolding), in reach and with a face to click. Stops counting at {@code cap}.
     */
    long coverAt(int sx, int sy, int sz, int skip, long cap) {
        int h = g.stand16(sx, sy, sz);
        if (h < 0) return 0;
        double ex = sx + 0.5, ey = sy + h / 16.0 + 1.62, ez = sz + 0.5;
        double r2 = (reach + 0.9) * (reach + 0.9);
        long n = 0;
        int lastItem = -1, lastCount = 0;
        all:
        for (int z = sz - 4; z <= sz + 4; z++) for (int x = sx - 4; x <= sx + 4; x++) {
            if (!g.inBox(x, g.oy, z)) continue;
            int y = colNext[col(x, z)];
            if (y == NONE || y > sy + 5 || y < sy - 4) continue;
            if (x == sx && z == sz && (y == sy || y == sy + 1)) continue;
            int i = g.idx(x, y, z);
            if (i == skip || g.cur[i] != 0 || deferred.contains(i)) continue;
            double cx = x + 0.5 - ex, cy = y + 0.5 - ey, cz = z + 0.5 - ez;
            if (cx * cx + cy * cy + cz * cz > r2) continue;
            int t = g.tgt[i];
            Spec sp = spec(t);
            // (the cheap column test first; the carried count for the last item asked is kept: nothing ticks in here)
            if (!sp.placeable || !eligible(x, z) || waitsForWater(x, y, z, t)) continue;
            if (sp.item != lastItem) { lastItem = sp.item; lastCount = count(sp.item); }
            if (lastCount == 0) continue;
            if (StateInfo.gravity[t]) { int b = g.get(x, y - 1, z); if (b == 0 || StateInfo.walkThrough[b] || StateInfo.replaceable[b]) continue; }
            if (blocked.containsKey(i) && blocked.get(i) == surroundings(i)) continue;
            if (scaffoldInColumn[col(x, z)] != 0 && looseBelow(x, y, z)) continue;
            if (findClick(x, y, z, sp.first, sp.table, ex, ey, ez, false, 63, coverClick)) { n++; if (n >= cap) break all; }
        }
        return n;
    }

    /** COVER_TOUR: score weight of a cell in quarters of a block (Rust MCSIM_COVW), least cells a spot must serve
     *  (MCSIM_COVK), how far across (MCSIM_COVR) and up or down (MCSIM_COVDY) spots are looked for: the Rust defaults. */
    static final int COVER_W = Tune.COVER_W, COVER_K = Tune.COVER_K, COVER_R = Tune.COVER_R, COVER_DY = Tune.COVER_DY;

    /** COVER_TOUR: may the tour stop in this cell to work? */
    boolean coverSpot(int x, int y, int z) {
        if (!g.in(x, y, z) || g.stand16(x, y, z) < 0) return false;
        // (the tour worked standing on magma, was hurt, and the client paused the build)
        if (shaky(g.get(x, y - 1, z))) return false;
        int k = g.idx(x, y, z);
        if (badStand.contains(k) || coverDud.containsKey(k)) return false;
        // no stand on a piece of the bot's own: the tour goes over the build and the ground
        return !g.in(x, y - 1, z) || !scaffold.contains(g.idx(x, y - 1, z));
    }

    /**
     * COVER_TOUR (Rust `cover_tour`): one step of the tour - the spot within COVER_R blocks (COVER_DY up or down) that
     * serves the most cells now (COVER_W quarters of a block a cell), less its distance, if it serves COVER_K or more;
     * walked to with nothing new put up and swept. Of the three best spots, the first one a route is found to is gone
     * to. True when target cells were placed there.
     */
    boolean coverTour() {
        if (!coverOn()) return false;
        guardHealth();
        // what is allowed from here goes first (the step must not walk off from cells in reach)
        sweepHere();
        if (comeAway()) guardHealth();
        if (!c.onGround()) return false;
        int bx = cx(), by = cy(), bz = cz();
        long now = ticks;
        for (var it = coverDud.int2LongEntrySet().fastIterator(); it.hasNext(); ) if (it.next().getLongValue() <= now) it.remove();
        // the three best spots, best first; a spot goes after those with the same score found before it (Rust: push,
        // stable sort by score descending, truncate to 3; a spot no better than the third of three is not taken)
        int[][] cands = new int[Tune.COVER_SPOTS][];
        int nc = 0;
        for (int sy = by - COVER_DY; sy <= by + COVER_DY; sy++) for (int sz = bz - COVER_R; sz <= bz + COVER_R; sz++) for (int sx = bx - COVER_R; sx <= bx + COVER_R; sx++) {
            if ((sx == bx && sy == by && sz == bz) || !coverSpot(sx, sy, sz)) continue;
            int e = Math.max(Math.abs(sx - bx), Math.abs(sz - bz)) + Tune.COVER_UP * Math.max(0, sy - by) + Tune.COVER_DOWN * Math.max(0, by - sy);
            long n = coverAt(sx, sy, sz, -1, 64);
            if (n < COVER_K) continue;
            int score = COVER_W * (int) n - Tune.COVER_DIST * e;
            if (nc >= cands.length && score <= cands[cands.length - 1][3]) continue;
            int p = Math.min(nc, cands.length - 1);
            while (p > 0 && cands[p - 1][3] < score) { if (p < cands.length) cands[p] = cands[p - 1]; p--; }
            cands[p] = new int[] {sx, sy, sz, score};
            if (nc < cands.length) nc++;
        }
        for (int j = 0; j < nc; j++) {
            int sx = cands[j][0], sy = cands[j][1], sz = cands[j][2];
            // (the way there, and the route goTo makes again, with nothing new put up: no column, pillar or bridge)
            boolean gone;
            long s1 = coverSwept;   // (MCB_WALKPLACE: what goes in on the way there counts too)
            noScaffoldNav = coverGoing = true;
            try {
                if (!route(sx, sy, sz, Tune.COVER_BUDGET)) continue;
                // (nothing may be put up here, so a drop past running water can be the only way: the tour can do without that spot)
                if (nav.goalCost >= Nav.C_STREAM) continue;
                coverMoves++;
                Stance st = new Stance();
                st.x = sx; st.y = sy; st.z = sz; st.lean = -1; st.cost = nav.goalCost;
                gone = goTo(st);
            } finally { noScaffoldNav = coverGoing = false; }
            int dud = g.idx(sx, sy, sz);
            if (!gone) { coverFails++; coverDud.put(dud, now + Tune.COVER_DUD); return false; }
            // (counted: target cells the sweep placed, not blocks put down on the way)
            long s0 = Strides.WALKPLACE ? s1 : coverSwept;
            sweepHere();
            long got = coverSwept - s0;
            coverPlaced += got;
            if (got == 0) { coverFails++; coverDud.put(dud, now + Tune.COVER_DUD); return false; }
            return true;
        }
        return false;
    }

    /** One field for the result row: ticks by activity, by phase (main pass / end game), travel by move kind. */
    public String profStr() {
        StringBuilder b = new StringBuilder();
        tickUse.forEach((k, v) -> b.append(k.replace(' ', '_').replace(':', '_')).append('=').append(v).append(','));
        b.append("|built=").append(buildTicks).append(",total=").append(ticks);
        b.append("|walk=").append(stepTicks[0]).append('/').append(stepTicks[1]).append('/').append(stepTicks[2]).append('/').append(stepTicks[3]);
        b.append(",routes=").append(travels).append(",travelT=").append(travelTicks);
        b.append("|mv=");
        for (int k = 0; k < 16; k++) if (moveTicks[k] > 0) b.append("WJDPBdcMCSTGLH?R".charAt(k)).append(moveTicks[k]).append(';');
        b.append("|settle=").append(settleTicks);
        b.append("|sweeps=").append(sweeps).append(",cover=").append(coverMoves).append('/').append(coverPlaced);
        return b.toString();
    }

    /** Everything after the build proper: the clean-up rounds, the put-off cells in between, the rounds that may
     *  break through, and the mending of what they broke. */
    /** (default3 12-14, straggler repair 6) MCB_ENDDOWN (off; with MCB_BLOCKDOWN): stranded when the end game begins (no way
     *  out of where the last cells were placed: 23ad37w1 ended on a strip of bottom slabs 5.5 up, every exit a drop over
     *  the cap or blocked overhead, and its whole clean-up failed at once - 37 pieces and 11 leftover cells), the bot first
     *  climbs down with loose blocks (Body.blockDown, as STRANDHOLD does during the build), then cleans up. */
    static final boolean END_DOWN = Sw.env("MCB_ENDDOWN") != null;
    public long endDowns;
    /** What happens about scaffolding put up by the end game's last mend pass (MCB_ENDMEND): "tidy" (default) one
     *  clean-up of it after the pass; "ban" the pass puts up none at all; "off" neither. The same flag leak in the
     *  turns' clean-ups that are to put nothing up: held there under "tidy" and "ban". */
    static final String END_MEND = System.getenv().getOrDefault("MCB_ENDMEND", "tidy");
    static final boolean END_MEND_TIDY = "tidy".equals(END_MEND), END_MEND_BAN = "ban".equals(END_MEND);
    static final boolean END_MEND_HOLD = !"off".equals(END_MEND);

    void endGame() {
            egBest = Long.MAX_VALUE;
            long[] m0 = egMark();
            cleanup();
            // (END_DOWN) the first clean-up found the bot stranded (its restock could not reach the chests) with pieces still
            // standing: down first, then the clean-up again
            if (END_DOWN && BLOCK_DOWN && stranded && !scaffold.isEmpty() && !c.dead()) {
                boolean down = blockDownStrand();
                if (verbose || Trace.sink != null) log("ENDDOWN stranded with " + scaffold.size() + " pieces: down=" + down + " " + bdWhy);
                if (down) { endDowns++; stranded = false; unreachable.clear(); badStand.clear(); cleanup(); }
            }
            websToo = true;
            // cells that waited for scaffolding under them to go
            deferredPass(false);
            undoRope();
            reconcile();
            cleanup();
            // (only now from places the bot may not get out of again: whatever shuts it in for good then costs the
            // scaffolding of that last errand, not all that stood at the end of the building)
            noRoofing = false;
            deferredPass(false);
            deferredPass(true);
            undoRope();
            reconcile();
            cleanup();
            egStageEnd("eg0", m0);
            if (backFirst()) return;
            for (int round = 0; round < Tune.EG_ROUNDS && (!scaffold.isEmpty() || anyDeferred()) && !timeShort(); round++) {
                long[] mr = egMark();
                // what is left is walled in: go in through the build, then put back what was taken out
                forceMine = true;
                acceptTraps = true;
                unreachable.clear();   // (what could not be reached before may be reachable by breaking through)
                badStand.clear();
                cleanup();
                forceMine = false;
                acceptTraps = false;
                undoRope();
                deferredPass(false);
                if (round > 0) deferredPass(true);
                undoRope();
                reconcile();
                cleanup();
                long needR = egNeed();
                boolean bestR = egStageEnd("egR", mr);
                // EG_CAP (endgame experiment): the rounds stop at the first one with no new best in (cells to do +
                // pieces standing) - they ran 3 times while anything was put off, whether or not anything came of
                // them - except after a round that left more cells to do and no more pieces standing: it broke them
                // out on the way, and the next round (its pass with traps accepted) mends them. (Stopping there too,
                // as first written, left the cell missing and the pieces standing: gate hut, client hut. Going on
                // after any round that merely changed something was too much: a repair's end game went 3 -> 2 cells,
                // 4 -> 11 pieces, then 11 -> 28 in the round that "only best" would not have run, and the final turns
                // could not take those down - 081651c2.)
                boolean brokeOut = needR > mr[1] && scaffold.size() <= mr[2];
                if (!bestR && !brokeOut) break;
            }
            long[] mt = egMark();
            if (!scaffold.isEmpty()) {
                // the last cells may have been placed from somewhere the bot cannot leave: out it comes (breaking
                // through if it must), the scaffolding goes, the hole is mended from outside
                forceMine = true;
                unreachable.clear();
                badStand.clear();
                cleanup();
                forceMine = false;
                undoRope();
                deferredPass(false);
                undoRope();
                reconcile();
                cleanup();
                // shut in again while mending, or columns that only come down in a certain order: keep taking turns
                // (with new columns allowed / breaking through instead) for as long as that still removes something
                for (int turn = 0; turn < 4 && !scaffold.isEmpty(); turn++) {
                    int before = scaffold.size();
                    it.unimi.dsi.fastutil.ints.IntOpenHashSet stood = new it.unimi.dsi.fastutil.ints.IntOpenHashSet(scaffold);
                    forceMine = true;
                    unreachable.clear();
                    badStand.clear();
                    cleanup();
                    forceMine = false;
                    undoRope();
                    if (scaffold.isEmpty()) break;
                    unreachable.clear();
                    // (this late nothing new is put up to get at what is left: it would only have to come down again -
                    // a tower down a shaft for two blocks at its bottom ended as 28 blocks left instead of 2)
                    noScaffoldNav = true;
                    noPutUp = END_MEND_HOLD;
                    try { cleanup(); } finally { noScaffoldNav = false; noPutUp = false; }
                    undoRope();
                    // A round that breaks through gives up after a number of tries without getting below where it
                    // began - and what it put up on those tries to get at the rest stands where it stopped (a tree
                    // top: 4 pieces at the start, 104 at the end, 56 of them out of reach without new scaffolding).
                    // Those the bot can get at, it has just been there: they come down the ordinary way, with
                    // whatever that takes. The old pieces are left alone in this.
                    int put = 0;
                    for (int i : scaffold) if (!stood.contains(i)) put++;
                    if (put > 0) {
                        forcedWorse++;
                        unreachable.clear();
                        leaveAlone = stood;
                        try { cleanup(); } finally { leaveAlone = null; }
                        undoRope();
                        int still = 0;
                        for (int i : scaffold) if (!stood.contains(i)) still++;
                        tidied += put - still;
                        if (verbose) log("end game: " + put + " pieces of the round's own were out of reach without scaffolding, " + still + " of them still standing, " + scaffold.size() + " in all");
                        unreachable.clear();
                        noScaffoldNav = true;
                        noPutUp = END_MEND_HOLD;
                        try { cleanup(); } finally { noScaffoldNav = false; noPutUp = false; }
                        undoRope();
                    }
                    if (scaffold.size() >= before) break;
                }
                // The turns above break through the build to get at what stands behind it, and nothing after them
                // puts back what they broke (four pieces fewer for thirteen blocks of a wall missing). So: one more
                // pass, over the cells the bot broke out itself and nothing else (what never went in has had its
                // passes), with nothing new put up for it (scaffolding for this would stand at the end: in three
                // builds one to five pieces left became 40 to 112) and without breaking out again to get anywhere
                // (that broke more than was mended; nothing follows this pass, so the bot need not get back).
                if (brokenToMend() > 0 && !timeShort()) {
                    int missing = brokenToMend();
                    unreachable.clear();
                    badStand.clear();
                    // what stands now: what the pass puts up beside it is counted below
                    it.unimi.dsi.fastutil.ints.IntOpenHashSet before = new it.unimi.dsi.fastutil.ints.IntOpenHashSet(scaffold);
                    mendOnly = true;
                    noScaffoldNav = true;
                    noPutUp = END_MEND_BAN;
                    boolean cleared = false;
                    try { deferredPass(false); cleared = !noScaffoldNav; } finally { noScaffoldNav = false; mendOnly = false; noPutUp = false; }
                    undoRope();
                    reconcile();
                    mended += missing - brokenToMend();
                    int put = 0;
                    for (int i : scaffold) if (!before.contains(i)) put++;
                    if (cleared) skipReasons.merge("end mend: its own no-scaffolding flag was cleared inside it", 1, Integer::sum);
                    if (put > 0) skipReasons.merge("end mend: pieces it put up", put, Integer::sum);
                    if (Trace.sink != null) Trace.sink.event(ticks, "end_mend", Trace.NO, 0, 0, "put up " + put + ", flag cleared " + cleared);
                    // Nothing followed this pass, so what it did put up stood at the end (nested errands set and clear
                    // noScaffoldNav for themselves, and with it the pass's). One clean-up of those pieces only, breaking
                    // nothing of the build (mendOnly: no way through it), so that what was mended stays mended.
                    if (put > 0 && END_MEND_TIDY && !timeShort()) {
                        unreachable.clear();
                        badStand.clear();
                        mendOnly = true;
                        leaveAlone = before;
                        try { cleanup(); } finally { leaveAlone = null; mendOnly = false; }
                        undoRope();
                        reconcile();
                        int still = 0;
                        for (int i : scaffold) if (!before.contains(i)) still++;
                        if (still > 0) skipReasons.merge("end mend: pieces still standing", still, Integer::sum);
                    }
                }
                egStageEnd("egT", mt);
            }
            lastTurns();
    }

    // ------------------------------------------------------------------------------------------------ the repair pass
    /** What the judge would say of a cell, by the bot's picture: 0 right or not judged, 1 missing, 2 wrong, 3 left over. */
    /** (MCB_VINEGROWN) A vine that grew from the build's own vines is right where it is, as the judge has it: not a stray to climb after. */
    static final boolean VINE_GROWN = Sw.env("MCB_VINEGROWN") != null;
    /** The cells grownVine goes over: the whole picture, or (boxOnly) the build's box alone, as the judge has it. */
    private mcb.build.Judge.Cells vineCells(boolean boxOnly) {
        return new mcb.build.Judge.Cells() {
            private boolean in(int x, int y, int z) { return boxOnly ? g.inBox(x, y, z) : g.in(x, y, z); }
            public int target(int x, int y, int z) { return in(x, y, z) ? g.tgt[g.idx(x, y, z)] : 0; }
            public int world(int x, int y, int z) { return in(x, y, z) ? g.cur[g.idx(x, y, z)] : 0; }
        };
    }
    private final mcb.build.Judge.Cells vinesInBox = vineCells(true), vinesAll = vineCells(false);
    /** A cell of the box: as the judge says (a vine joined to the build's only round the outside is left over there, and comes down). One outside, which
     *  the judge does not look at: by the whole picture, so that the bot does not climb after what grew out of the box. */
    boolean grownVine(int i) {
        if (g.grewIn.get(i)) return true;
        if (!VINE_GROWN || g.tgt[i] != 0) return false;
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
        return mcb.build.Judge.grownVine(g.inBox(x, y, z) ? vinesInBox : vinesAll, x, y, z);
    }

    int badKind(int i) {
        if (mine != null && !mine.test(i)) return 0;
        int a = g.tgt[i], w = g.cur[i];
        if (StateInfo.air[w]) w = 0;
        if (a != 0 && (StateInfo.decorative(a) || StateInfo.gameMaster(a))) return 0;
        if (a == 0) return w != 0 && !StateInfo.fluid[w] && !StateInfo.technical[w] && !StateInfo.secondary[w] && !grownVine(i) ? 3 : 0;
        if (GRASS_DIRT && grassDirtHere && grassOk(i)) return 0;   // (as needs() has it: dug out, it would leave a hole)
        if (w == 0) return 1;
        return mcb.build.Judge.cellOk(a, w) || grassForDirt && mcb.build.Judge.grassOnDirt(a, w) ? 0 : 2;
    }

    /** The failing sections as {bad, missing + wrong, machine parts (0/1), x0, y0, z0, x1, y1, z1}; total[0] gets the bad cells of the build. */
    java.util.ArrayList<int[]> failingSections(long[] total) {
        java.util.ArrayList<int[]> out = new java.util.ArrayList<>();
        int nx = (g.sx + 15) >> 4, ny = (g.sy + 15) >> 4, nz = (g.sz + 15) >> 4;
        for (int cy = 0; cy < ny; cy++) for (int cz = 0; cz < nz; cz++) for (int cx = 0; cx < nx; cx++) {
            int x0 = g.ox + (cx << 4), y0 = g.oy + (cy << 4), z0 = g.oz + (cz << 4);
            int x1 = g.ox + Math.min(g.sx, (cx + 1) << 4) - 1, y1 = g.oy + Math.min(g.sy, (cy + 1) << 4) - 1, z1 = g.oz + Math.min(g.sz, (cz + 1) << 4) - 1;
            int tgt = 0, bad = 0, mw = 0, machine = 0;
            for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) {
                int i = g.idx(x, y, z), a = g.tgt[i];
                if (a != 0 && !StateInfo.decorative(a) && !StateInfo.gameMaster(a)) tgt++;
                if (a != 0) {
                    if (StateInfo.machine[a]) machine = 1;
                }
                int k = badKind(i);
                if (k != 0) { bad++; if (k != 3) mw++; }
            }
            total[0] += bad;
            if (tgt == 0 || strictSections ? bad > 0 : (double) bad / tgt > 0.03) out.add(new int[]{bad, mw, machine, x0, y0, z0, x1, y1, z1});
        }
        return out;
    }

    /** Puts the bad target cells of a box back into the ordinary programme: no longer given up, put off or blocked,
     *  and the columns' next cell set back to the lowest of them. */
    int requeue(int x0, int y0, int z0, int x1, int y1, int z1) {
        int n = 0;
        for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) {
            int i = g.idx(x, y, z), k = badKind(i);
            if (k != 1 && k != 2) continue;
            if (skipped.get(i)) { skipped.clear(i); skippedCells--; }
            if (!needs(i)) continue;
            deferred.remove(i);
            tries.remove(i);
            blocked.remove(i);
            n++;
        }
        for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) {
            int y = scanColumn(x, y0, z);
            if (y != NONE && y <= y1 && y < colNext[col(x, z)]) setNext(x, z, y);
        }
        return n;
    }

    boolean inBuild(int x, int y, int z) { return x >= g.ox && x < g.ox + g.sx && y >= g.oy && y < g.oy + g.sy && z >= g.oz && z < g.oz + g.sz; }

    /** Whatever stands in the cell is from now on a block to take away (as the bot treats strays). */
    boolean markStray(int i) {
        if (g.cur[i] == 0 || scaffold.contains(i)) return g.cur[i] != 0;
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
        if (y < g.oy || isSupplyChest(x, y, z) || StateInfo.technical[g.cur[i]] || StateInfo.secondary[g.cur[i]]) return false;
        scaffold.add(i);
        scaffoldInColumn[col(x, z)]++;
        return true;
    }
    void unmarkStray(int i) { if (scaffold.remove(i)) scaffoldInColumn[col(g.xOf(i), g.zOf(i))]--; }

    /** Breaks whatever stands in a cell; true when the cell is empty afterwards. */
    boolean takeOut(int i) {
        if (g.cur[i] == 0) return true;
        boolean had = scaffold.contains(i);
        if (!markStray(i)) return false;
        boolean gone;
        mustRemove = true;
        try { gone = removeScaffold(i); } finally { mustRemove = false; }
        if (g.cur[i] != 0) { if (!had) unmarkStray(i); return false; }
        return gone;
    }

    /** One more try at a cell with the ordinary routine; true when it stands right afterwards (deferWhy says why not). */
    boolean tryCell(int i) {
        if (g.tgt[i] == 0) return false;
        if (skipped.get(i)) { skipped.clear(i); skippedCells--; }
        if (badKind(i) == 2 && !takeOut(i)) { deferWhy = "the wrong block there could not be taken out"; return false; }
        if (!needs(i)) return badKind(i) == 0;
        int r = doCell(i);
        reconcile();
        if (r == PLACED && !needs(i)) { deferred.remove(i); return true; }
        if (r != SKIP) deferred.add(i);
        return false;
    }

    /** Straight shafts to a cell from open space, fewest blocks first (up before sideways): the cells to break,
     *  outermost first. Open space is two free cells in a row beyond the last block, or the edge of the build. */
    java.util.ArrayList<int[]> shaftsFor(int i, int maxDepth) {
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
        int[][] D = {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
        java.util.ArrayList<int[]> found = new java.util.ArrayList<>();
        java.util.ArrayList<Integer> cost = new java.util.ArrayList<>();
        for (int k = 0; k < D.length; k++) {
            it.unimi.dsi.fastutil.ints.IntArrayList solid = new it.unimi.dsi.fastutil.ints.IntArrayList();
            int air = 0;
            boolean open = false;
            for (int step = 1; step <= maxDepth + 8; step++) {
                int nx = x + D[k][0] * step, ny = y + D[k][1] * step, nz = z + D[k][2] * step;
                if (!g.in(nx, ny, nz)) { open = air >= 1 || solid.isEmpty(); break; }
                int n = g.idx(nx, ny, nz), w = g.cur[n], a = g.tgt[n];
                // another hole on the way: nothing to break, but not open space either
                if (w == 0 && inBuild(nx, ny, nz) && a != 0 && !StateInfo.decorative(a) && !StateInfo.gameMaster(a)) continue;
                if (w == 0 || StateInfo.walkThrough[w]) {
                    if (++air >= 2 || !inBuild(nx, ny, nz)) { open = true; break; }
                } else {
                    if (isSupplyChest(nx, ny, nz) || ny < g.oy || StateInfo.technical[w] || StateInfo.secondary[w]) break;
                    air = 0;
                    solid.add(n);
                    if (solid.size() > maxDepth) break;
                }
            }
            if (!open || solid.isEmpty() || solid.size() > maxDepth) continue;
            int[] shaft = new int[solid.size()];
            for (int q = 0; q < shaft.length; q++) shaft[q] = solid.getInt(shaft.length - 1 - q);
            int c = shaft.length * 2 + (k == 0 ? 0 : 1), at = 0;
            while (at < cost.size() && cost.get(at) <= c) at++;   // (stable: equal costs stay in the order up, east, west, south, north)
            found.add(at, shaft); cost.add(at, c);
        }
        return found;
    }

    /** Is there one of the item for each block the shaft takes out, and what the hole itself takes? A spare besides only for the kinds taken
     *  out (a misplaced click there would leave a new hole), not for the hole's own block: often just that one is left. */
    boolean enoughFor(int i, int[] shaft) {
        java.util.HashMap<Integer, Integer> need = new java.util.HashMap<>();
        for (int v : shaft) if (g.cur[v] != 0 && g.tgt[v] != 0) need.merge(StateInfo.item[g.tgt[v]], 1, Integer::sum);
        need.replaceAll((item, n) -> n + 1);
        if (g.cur[i] == 0) need.merge(StateInfo.item[g.tgt[i]], Math.max(1, StateInfo.itemCount[g.tgt[i]]), Integer::sum);
        for (var e : need.entrySet()) if (count(e.getKey()) + inDepot(e.getKey()) < e.getValue()) return false;
        return true;
    }

    /** For bad cells shut in by blocks that stand around them: a short straight shaft from the nearest open side, the
     *  cell put right through it, and the shaft closed again from the inside out - what a player does to mend a hole
     *  inside a wall. Only where every block taken out can be put back from the stock (what is broken drops nothing).
     *  Returns the cells put right. */
    int excavate(int[] cells) {
        undoRope();
        unreachable.clear();
        badStand.clear();
        boolean[] mended = new boolean[cells.length];
        int fixed = 0;
        // twice over them: first only with shafts that take no finished block (a leaf that hangs before a door: the bot went through its
        // own lintel and window instead), then with any
        for (int pass = REPAIR_TWICE ? 0 : 1; pass < 2; pass++) {
        boolean[] done = mended.clone();
        for (int n = 0; n < cells.length && n < 300; n++) {
            if (timeShort()) break;
            int bx = cx(), by = cy(), bz = cz(), k = -1;
            long best = Long.MAX_VALUE;
            for (int j = 0; j < cells.length; j++) {
                if (done[j]) continue;
                long d = Math.abs(g.xOf(cells[j]) - bx) + Math.abs(g.zOf(cells[j]) - bz) + (long) Tune.DEFER_UP * Math.abs(g.yOf(cells[j]) - by);
                if (d < best) { best = d; k = j; }
            }
            if (k < 0) break;
            done[k] = true;
            int i = cells[k];
            if (badKind(i) == 0) continue;
            if (tryCell(i)) { fixed++; mended[k] = true; continue; }
            // a shaft only helps where the trouble is getting at the cell
            String why = String.valueOf(deferWhy);
            if (!(why.startsWith("no face") || why.startsWith("no way") || why.startsWith("could not get") || why.startsWith("click failed") || why.startsWith("would shut") || why.startsWith("the wrong block"))) continue;
            boolean ok = false;
            for (int[] shaft : shaftsFor(i, 4)) {
                if (pass == 0) {
                    boolean finished = false;
                    for (int v : shaft) finished |= g.tgt[v] != 0 && matches(g.cur[v], g.tgt[v]);
                    if (finished) continue;
                }
                // only what can be put back (one of the item for each block taken out, and one for the cell)
                if (!enoughFor(i, shaft)) continue;
                int opened = 0;
                for (int v : shaft) {
                    if (g.cur[v] == 0) { opened++; continue; }
                    boolean wasTarget = g.tgt[v] != 0 && matches(g.cur[v], g.tgt[v]);
                    if (!takeOut(v)) break;
                    if (wasTarget) brokeOut(v);
                    opened++;
                }
                if (opened == shaft.length) { unreachable.clear(); badStand.clear(); ok = tryCell(i); }
                // close the shaft, innermost first
                for (int q = opened - 1; q >= 0; q--) {
                    int v = shaft[q];
                    if (g.tgt[v] == 0 || !inBuild(g.xOf(v), g.yOf(v), g.zOf(v))) continue;
                    unreachable.clear(); badStand.clear();
                    tryCell(v);
                }
                undoRope();
                if (ok) break;
            }
            if (ok) { fixed++; mended[k] = true; }
        }
        }
        undoRope();
        reconcile();
        return fixed;
    }

    /** (simulator revision "repair", bot/repair.rs) When the programme is over and sections still fail by the bot's own
     *  picture, it takes them up again with its own routines. Up to three rounds: if more than six sections fail and
     *  more than 150,000 ticks are left the whole build goes back into the main programme (the bot had stopped early);
     *  otherwise the failing sections with the fewest bad cells, up to 24, sections with machine parts left alone
     *  (in a gathered build, where one bad cell fails it, their cells are built again too, but no shaft is dug there).
     *  Their bad cells are forgotten as "given up" and built again by the main loop, then tried with the helper rules
     *  and with the trap rules; then the whole end game runs again. A round that does not lower the bad cells is the
     *  last. */
    void repair() {
        inRepair = true;
        for (int round = 0; round < 3; round++) {
            if (timeShort()) break;
            long[] mp = egMark();
            long[] before = new long[1];
            java.util.ArrayList<int[]> secs = failingSections(before);
            if (secs.isEmpty()) break;
            undoRope();
            unreachable.clear();
            badStand.clear();
            clearRingAtBadCells();
            boolean whole = secs.size() > 6 && maxTicks + freed - ticks > 150000;
            int queued = 0;
            if (whole) queued = requeue(g.ox, g.oy, g.oz, g.ox + g.sx - 1, g.oy + g.sy - 1, g.oz + g.sz - 1);
            else {
                secs.sort((p, q) -> Integer.compare(p[0], q[0]));   // (a stable sort: sections of equal count stay in scan order)
                for (int n = 0; n < secs.size() && n < 24; n++) {
                    int[] s = secs.get(n);
                    if (s[2] != 0 && !strictSections || s[1] == 0) continue;
                    queued += requeue(s[3], s[4], s[5], s[6], s[7], s[8]);
                }
            }
            if (verbose) log("repair round " + round + ": " + secs.size() + " sections fail, " + before[0] + " bad cells in the build; " + queued + " cells taken up again" + (whole ? " (the whole build)" : ""));
            if (queued > 0) {
                boolean lateWas = lateToo; int layerWas = layerNow;
                mainLoop();
                lateToo = true;
                layerNow = Integer.MAX_VALUE;
                deferredPass(false);
                undoRope();
                reconcile();
                // the other ways of placing: a helper block that may rest on a second one, then with traps accepted
                helperChainNow = true;
                try { deferredPass(false); } finally { helperChainNow = false; }
                undoRope();
                deferredPass(true);
                undoRope();
                reconcile();
                // what is still bad in the sections taken up (the 24 with the fewest bad cells) and shut in by standing blocks
                if (whole) secs.sort((p, q) -> Integer.compare(p[0], q[0]));
                it.unimi.dsi.fastutil.ints.IntArrayList cells = new it.unimi.dsi.fastutil.ints.IntArrayList();
                for (int n = 0; n < secs.size() && n < 24; n++) {
                    int[] sc = secs.get(n);
                    if (sc[2] != 0 || sc[1] == 0) continue;
                    for (int y = sc[4]; y <= sc[7]; y++) for (int z = sc[5]; z <= sc[8]; z++) for (int x = sc[3]; x <= sc[6]; x++) { int i = g.idx(x, y, z), k = badKind(i); if ((k == 1 || k == 2) && !waitsForWater(i)) cells.add(i); }
                }
                int fixed = excavate(cells.toIntArray());
                if (verbose) log("repair round " + round + ": " + cells.size() + " cells still bad in those sections, " + fixed + " put right through a shaft");
                lateToo = lateWas; layerNow = layerWas;
            }
            endGame();   // the clean-up again in full
            long[] after = new long[1];
            failingSections(after);
            egStageEnd("rep", mp);
            if (verbose) log("repair round " + round + ": bad cells " + before[0] + " -> " + after[0]);
            if (after[0] >= before[0]) break;
        }
        restOfEnd();
    }
    /** (MCB_BACKFIRST) What the last end game left out. */
    private void restOfEnd() {
        if (!endCut) return;
        endCut = false;
        endCutLast = true;
        endGame();
    }

    /** (huge round 2) TS_PER (MCB_TS_PER=n, armed from a checkpoint's tick): ticks reserved per standing temporary piece
     *  for the clean-up at the end (45 before). */
    static final long TS_PER = Sw.envInt("MCB_TS_PER", 45);
    boolean timeShort() {
        if (stageHeld) return false;   // this stage is not the last: no clean-up reserve on it
        boolean s = maxTicks + freed - ticks < (Ckpt.armed(ticks) ? TS_PER : 45L) * scaffold.size() + Tune.TS_BASE;
        if (s && stageGoOn != null && !stageAsked && (stageAsked = true) && stageGoOn.getAsBoolean()) { stageHeld = true; if (Trace.sink != null) Trace.sink.event(ticks, "stage_go_on", Trace.NO, 0, 0, (maxTicks + freed - ticks) + " ticks left, " + scaffold.size() + " temporary blocks standing: not the last stage, no clean-up reserve"); return false; }
        return s;
    }

    /** (MCB_STAGE; null = unchanged) Asked once, when the clean-up reserve is reached on a stage: true = the
     *  build goes on into another 48-hour stage, so this one keeps building to its end (the reserve is not held back)
     *  and leaves its temporary blocks standing for the next stage's bot. The runner (BuildRun) decides. */
    public java.util.function.BooleanSupplier stageGoOn;
    /** the runner said "goes on" on this stage; it was asked on this stage (once per stage) */
    public boolean stageHeld, stageAsked;
    /** temporary blocks taken over from the stage before (adoptStanding) */
    public int stageAdopted;

    /** A stage starts with a new bot on the world as it stands (a player logging back on). The temporary
     *  blocks still standing are its own: every scaffolding block in the grid, and every loose temporary block above the
     *  ground that is not what the target wants there, is booked as a temporary block again (so the clean-up takes it
     *  down and nothing treats it as part of the build). Not counted as placed. Returns the count. */
    public int adoptStanding() {
        long placedWas = scaffoldPlaced;
        int n = 0;
        for (int y = g.oy; y < g.y0 + g.ny; y++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) {
            int i = g.idx(x, y, z), w = g.cur[i];
            if (w == 0 || scaffold.contains(i)) continue;
            int t = g.tgt[i];
            if (t != 0 && matches(w, t)) continue;
            int it = StateInfo.item[w];
            if (it == towerItem || isLoose(it)) { addScaffold(x, y, z); n++; }
        }
        scaffoldPlaced = placedWas;
        stageAdopted = n;
        return n;
    }

    /** Target cells (not second parts) that stand as wanted, by the bot's picture: the stage runner's
     *  progress measure. */
    public long doneCells() {
        long d = 0;
        for (int y = g.oy; y < g.oy + g.sy; y++) for (int z = g.oz; z < g.oz + g.sz; z++) {
            int i = g.idx(g.ox, y, z);
            for (int x = 0; x < g.sx; x++, i++) { int t = g.tgt[i]; if (t != 0 && !StateInfo.secondary[t] && matches(g.cur[i], t)) d++; }
        }
        return d;
    }
    /** the temporary blocks standing, as grid indices */
    public it.unimi.dsi.fastutil.ints.IntOpenHashSet standingSet() { return new it.unimi.dsi.fastutil.ints.IntOpenHashSet(scaffold); }

    /** Cells the bot broke out of the build itself that are still missing. */
    int brokenToMend() {
        int n = 0;
        for (int c : deferred) if (brokenOut.contains(c) && needs(c)) n++;
        return n;
    }

    final java.util.HashMap<Integer, Long> failedAs = new java.util.HashMap<>();
    /** set when the repair pass begins (the build fails by the bot's own picture) */
    boolean inRepair;
    /** FREE_LOOK=5: the end game is over; a piston may now be placed with a free look (Builder.attempt). */
    boolean flPistons;
    /** FREE_LOOK=5: the pistons still missing are taken up again as put-off cells, whatever they failed with before
     *  (as the repair pass takes up a failing section); how many. */
    int requeuePistons() {
        int n = 0;
        for (int i = 0; i < g.tgt.length; i++) {
            int st = g.tgt[i];
            if (st == 0 || !StateInfo.pistonBase[st] || matches(g.cur[i], st)) continue;
            if (skipped.get(i)) { skipped.clear(i); skippedCells--; }
            if (!needs(i)) continue;
            tries.remove(i); blocked.remove(i); failedAs.remove(i); noFaceAs.remove(i);
            deferred.add(i);
            n++;
        }
        return n;
    }

    /** What of the bot's own a put-off cell waited for (failSig does not see it): the pieces in it, on top of it and in the open space under it, and being
     *  cut off from the chests. A cell is tried again once any of that is gone. */
    final java.util.HashMap<Integer, Integer> failedOwn = new java.util.HashMap<>();
    int ownInTheWay(int i) {
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i), m = stranded ? 8 : 0;
        if (scaffold.contains(i)) m |= 1;
        if (g.in(x, y + 1, z) && scaffold.contains(g.idx(x, y + 1, z))) m |= 2;
        for (int yy = y - 1; yy >= g.y0; yy--) {   // (as clearBelow looks: through the open space under the cell)
            if (scaffold.contains(g.idx(x, yy, z))) { m |= 4; break; }
            if (g.cur[g.idx(x, yy, z)] != 0) break;
        }
        return m;
    }
    static boolean waitsForOwn(String why) {
        return why != null && (why.startsWith("stranded") || why.equals("own way out stands in the cell") || why.equals("scaffold below") || why.equals("something on top of the soil"));
    }
    void noteOwn(int cell, int r) { if (r == DEFER && waitsForOwn(deferWhy)) failedOwn.put(cell, ownInTheWay(cell)); else failedOwn.remove(cell); }
    boolean ownGone(int cell) { Integer was = failedOwn.get(cell); return was != null && (was & ~ownInTheWay(cell)) != 0; }

    /** The rules in force, the blocks within two cells (scaffolding counted as nothing) and whether the block is in the inventory. */
    long failSig(int i, boolean traps) {
        long h = (traps ? 1 : 0) | (noRoofing ? 2 : 0) | (helperChainNow ? 4 : 0) | (forceMine ? 8 : 0) | (mendOnly ? 16 : 0) | (noScaffoldNav ? 32 : 0) | (lateToo ? 64 : 0);
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
        for (int dy = -2; dy <= 2; dy++) for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) {
            int v = 0;
            if (g.in(x + dx, y + dy, z + dz)) { int n = g.idx(x + dx, y + dy, z + dz); v = scaffold.contains(n) ? 0 : g.cur[n]; }
            h = h * 1000003L + v;
        }
        return h * 31 + (count(StateInfo.item[g.tgt[i]]) > 0 ? 1 : 0);
    }

    /** EG_SF2 (endgame experiment): a cell that failed with "no face to click from anywhere" (no stance, pillar stances
     *  included, gives a click: geometry only) is not tried again under other rules (traps, breaking through ...)
     *  either, until something within EG_SF2_R cells of it changes. */
    final java.util.HashMap<Integer, Long> noFaceAs = new java.util.HashMap<>();
    public long sf2Skips, egSwept;
    /** EG_SF2 radius: clicks are had from up to ~5 blocks away, so what makes a face reachable can stand further off
     *  than the 2 of the samefail signature. */
    static final int EG_SF2_R = 5;
    long failSig0(int i, int r) {
        long h = 17;
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
        for (int dy = -r; dy <= r; dy++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            int v = 0;
            if (g.in(x + dx, y + dy, z + dz)) { int n = g.idx(x + dx, y + dy, z + dz); v = scaffold.contains(n) ? 0 : g.cur[n]; }
            h = h * 1000003L + v;
        }
        return h * 31 + (count(StateInfo.item[g.tgt[i]]) > 0 ? 1 : 0);
    }
    /** EG_SWEEP (endgame experiment): after a put-off cell's try, the other put-off cells within reach of
     *  where the bot stands go in from here, with nothing new put up (plain blocks only: no falling, multi, potted,
     *  scaffolding or door-order cells; the pass's own rules for late, cobweb and mend-only cells kept). */
    void egSweep(int[] cells, boolean[] done, boolean traps) {
        if (!c.onGround()) return;
        boolean again = true;
        for (int round = 0; again && round < 8; round++) {
            again = false;
            int bx = cx(), by = cy(), bz = cz();
            for (int j = 0; j < cells.length; j++) {
                if (done[j]) continue;
                int i = cells[j], x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
                if (Math.abs(x - bx) > 4 || Math.abs(z - bz) > 4 || y > by + 5 || y < by - 4) continue;
                if (!needs(i) || g.cur[i] != 0 || bodyIn(x, y, z)) continue;
                if (climbSweeping && sweepAvoid.contains(i)) continue;
                if (!lateToo && isLate(i)) continue;
                if (!websToo && isCobweb(g.tgt[i])) continue;
                if (mendOnly && !brokenOut.contains(i)) continue;
                if (waitsForDoor(i) || waitsForWater(i)) continue;
                int t = g.tgt[i];
                Spec sp = spec(t);
                if (!sp.placeable || sp.multi || sp.content != ItemInfo.NONE || StateInfo.gravity[t] || StateInfo.scaffolding[t] || StateInfo.tnt[t]) continue;
                if (count(sp.item) == 0) continue;
                if (noRoofing && g.in(x, y - 1, z) && scaffold.contains(g.idx(x, y - 1, z))) continue;
                if (placeFromHere(x, y, z, t, sp)) {
                    cellsPlaced++; egSwept++;
                    done[j] = true; deferred.remove(i); failedAs.remove(i); noFaceAs.remove(i);
                    if (sp.tool != 0 && needs(i)) deferred.add(i);   // (TOOLWORK: the tool use still to come, from a stance)
                    egTry(i, PLACED, 0, 0, isLate(i));
                    again = true;
                }
            }
        }
    }

    /** RETRY_SCAF (client sites): a cell skipped because the bot's own scaffolding stood
     *  in it and would not come away then is taken up again once the clean-up has had it away. (The walk-way pieces
     *  of a client build behind its pace can stand in cells of the build: the shortage check's glass tower ended one
     *  glass short with nothing left standing.) */
    final IntOpenHashSet skipScaffold = new IntOpenHashSet();
    public long scafRetried;

    static final boolean DEFER_SORT = PerfSw.DEFERSORT != PerfSw.OFF, DEFER_SORT_CHECK = PerfSw.DEFERSORT == PerfSw.CHECK;

    void deferredPass(boolean traps) {
        deferredPass(traps, null);
        // (MCB_CANEWAIT) a cane that waited for the one below it, which went in during this pass
        for (int[] canes = canesReady(); canes.length > 0 && !timeShort(); canes = canesReady()) deferredPass(traps, canes);
    }
    /** only: these put-off cells; null: all of them. */
    private void deferredPass(boolean traps, int[] only) {
        if (timeShort()) return;
        if (!skipScaffold.isEmpty()) {
            for (int i : skipScaffold.toIntArray()) {
                if (scaffold.contains(i)) continue;
                skipScaffold.remove(i);
                if (!skipped.get(i)) continue;
                skipped.clear(i); skippedCells--;
                failedAs.remove(i);   // (it failed because of that piece)
                if (needs(i)) { deferred.add(i); scafRetried++; }
            }
        }
        phase("deferred cells" + (traps ? " (traps accepted)" : "") + ": " + deferred.size());
        acceptTraps = traps;
        try {
            // nearest first, from wherever the last one left the bot (height counts double: every level is a climb)
            int[] cells = only != null ? only : deferred.toIntArray();
            boolean[] done = new boolean[cells.length];
            egCellsNow = cells; egDoneNow = done;
            // (MCBX_DEFERSORT, mcsim e394a35 + bb16f35) the scan picks, again and again, the first of the nearest cells
            // not yet done: while the bot stays where it is, those picks are the cells not done in the order of
            // (distance, position in the list). So the second pick from one spot sorts them once (distance << 32 | j) and
            // later picks from that spot read on, passing over cells done meanwhile (egSweep, climbSweep mark them).
            long[] sorted = null; int sortedN = 0, sortedAt = 0;
            boolean sortedOk = false, lastOk = false;
            int sX = 0, sY = 0, sZ = 0, lX = 0, lY = 0, lZ = 0;
            for (int n = 0; n < cells.length; n++) {
                boundCheck(); dropWatch();   // (hugefix: BOUND, DROPWATCH in the passes over put-off cells too)
                int bx = cx(), by = cy(), bz = cz(), k = -1;
                boolean scan = true, fromSorted = false;
                if (DEFER_SORT) {
                    boolean atSorted = sortedOk && sX == bx && sY == by && sZ == bz;
                    if (!atSorted && lastOk && lX == bx && lY == by && lZ == bz) {
                        if (sorted == null) sorted = new long[cells.length];
                        sortedN = 0;
                        for (int j = 0; j < cells.length; j++) {
                            if (done[j]) continue;
                            long d = Math.abs(g.xOf(cells[j]) - bx) + Math.abs(g.zOf(cells[j]) - bz) + (long) Tune.DEFER_UP * Math.abs(g.yOf(cells[j]) - by);
                            sorted[sortedN++] = d << 32 | j;
                        }
                        java.util.Arrays.sort(sorted, 0, sortedN);
                        PerfSw.deferSorts++;
                        sortedAt = 0; sortedOk = true; sX = bx; sY = by; sZ = bz; atSorted = true;
                    }
                    lastOk = true; lX = bx; lY = by; lZ = bz;
                    if (atSorted) {
                        while (sortedAt < sortedN && done[(int) sorted[sortedAt]]) sortedAt++;
                        k = sortedAt < sortedN ? (int) sorted[sortedAt++] : -1;
                        fromSorted = true;
                        PerfSw.deferSortedPicks++;
                        scan = DEFER_SORT_CHECK;
                    }
                }
                if (scan) {
                    if (DEFER_SORT) PerfSw.deferScans++;
                    int k0 = k;
                    k = -1;
                    long best = Long.MAX_VALUE;
                    for (int j = 0; j < cells.length; j++) {
                        if (done[j]) continue;
                        long d = Math.abs(g.xOf(cells[j]) - bx) + Math.abs(g.zOf(cells[j]) - bz) + (long) Tune.DEFER_UP * Math.abs(g.yOf(cells[j]) - by);
                        if (d < best) { best = d; k = j; }
                    }
                    if (fromSorted && k0 != k)
                        throw new IllegalStateException("MCBX_DEFERSORT=check: put-off pass pick " + k0 + " from the sorted list, the scan picks " + k + " (of " + cells.length + ", tick " + ticks + ")");
                }
                if (k < 0) break;
                done[k] = true;
                int cell = cells[k];
                if (timeShort()) break;
                if (!needs(cell)) { deferred.remove(cell); continue; }
                if (!lateToo && isLate(cell)) continue;
                if (!websToo && isCobweb(g.tgt[cell])) continue;   // (revision "weblate")
                if (mendOnly && !brokenOut.contains(cell)) continue;
                // (revision "samefail") in the repair pass: a cell that failed under these rules with these surroundings is
                // not tried again until something within two cells of it has changed (scaffolding not counted)
                // (from the end of the main programme on, not only in the repair pass: EG_SF2 needs it there)
                boolean sf = mainDone;
                if (sf) {
                    Long was = failedAs.get(cell);
                    if (was != null && was == failSig(cell, traps) && !ownGone(cell)) continue;
                    // (EG_SF2) found with no face to click from anywhere: under any rules, until something nearby changes
                    if (!helperChainNow) { Long nf = noFaceAs.get(cell); if (nf != null && nf == failSig0(cell, EG_SF2_R)) { sf2Skips++; continue; } }
                }
                long eT0 = ticks, eS0 = scaffoldPlaced; boolean eLate = isLate(cell);
                int r = doCell(cell);
                if (mainDone) egTry(cell, r, ticks - eT0, scaffoldPlaced - eS0, eLate);
                if (r == PLACED) egRoundPlaced++;
                egRoundTries++;
                if (sf) { if (r == PLACED) failedAs.remove(cell); else if (!waitsForMore) failedAs.put(cell, failSig(cell, traps)); }
                if (sf) { if (r == DEFER && "no face to click from anywhere".equals(deferWhy) && !helperChainNow) noFaceAs.put(cell, failSig0(cell, EG_SF2_R)); else noFaceAs.remove(cell); }
                if (sf) noteOwn(cell, r);
                // (EG_SWEEP) from where the bot is now: the other put-off cells it can place without a step
                if (mainDone) egSweep(cells, done, traps);
                if (r != DEFER) deferred.remove(cell);
            }
        } finally {
            egCellsNow = null; egDoneNow = null;
            acceptTraps = false;
            if (mainDone && egRoundTries > 0) { egRounds++; if (egRoundPlaced == 0) egRoundsEmpty++; }
            egRoundTries = 0; egRoundPlaced = 0;
        }
    }

    int[] egCellsNow; boolean[] egDoneNow;
    /** CLIMB_SWEEP: from a level of a climb - in the main pass what sweepHere places, after it the put-off cells of the pass */
    @Override void climbSweep() {
        if (!c.onGround()) settle();
        if (!mainDone) { sweepHere(); return; }
        if (egCellsNow != null && !cleaning) egSweep(egCellsNow, egDoneNow, acceptTraps);
    }

    // ---- (endgame experiment) counters of the passes over put-off cells after the main programme; read only
    long egRoundTries, egRoundPlaced;
    public long egRounds, egRoundsEmpty, egCleanCalls, egCleanTicks, egCleanScaf, egClean1T, egClean1S, egClean1St, egCleanRestSt, egCleanEmpty;
    /** per cell: tries, ticks, scaffold put up, placed (0/1), late (0/1) */
    final java.util.HashMap<Integer, long[]> egCell = new java.util.HashMap<>();
    final java.util.TreeMap<String, Integer> egWhy = new java.util.TreeMap<>();
    void egTry(int cell, int r, long dt, long ds, boolean late) {
        long[] a = egCell.computeIfAbsent(cell, k -> new long[5]);
        a[0]++; a[1] += dt; a[2] += ds; if (r == PLACED) a[3] = 1; if (late) a[4] = 1;
        if (r != PLACED) egWhy.merge(r == SKIP ? "skip" : String.valueOf(deferWhy), 1, Integer::sum);
    }
    /** One field for the result row: what the end game was spent on. */
    public String egStats() {
        long tries = 0, tTry = 0, sTry = 0, okCells = 0, never = 0, tNever = 0, sNever = 0, trNever = 0, multi = 0, tMultiOk = 0, late = 0, tLate = 0, sLate = 0, lateNever = 0, wasted = 0, tWasted = 0, sWasted = 0;
        for (long[] a : egCell.values()) {
            tries += a[0]; tTry += a[1]; sTry += a[2];
            if (a[3] == 1) okCells++; else { never++; tNever += a[1]; sNever += a[2]; trNever += a[0]; }
            if (a[0] >= 2) multi++;
            if (a[4] == 1) { late++; tLate += a[1]; sLate += a[2]; if (a[3] == 0) lateNever++; }
        }
        StringBuilder w = new StringBuilder();
        egWhy.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(4).forEach(e -> w.append(e.getKey().replace(' ', '_').replace(';', ',')).append(':').append(e.getValue()).append(','));
        return "post=" + (ticks - mainTicksAt) + ";main=" + mainTicksAt + ";built=" + buildTicks + ";rounds=" + egRounds + ";empty=" + egRoundsEmpty
            + ";cells=" + egCell.size() + ";ok=" + okCells + ";never=" + never + ";multi=" + multi + ";tries=" + tries + ";tTry=" + tTry + ";sTry=" + sTry
            + ";trNever=" + trNever + ";tNever=" + tNever + ";sNever=" + sNever + ";late=" + late + ";lateNever=" + lateNever + ";tLate=" + tLate + ";sLate=" + sLate
            + ";cleans=" + egCleanCalls + ";tClean=" + egCleanTicks + ";sClean=" + egCleanScaf + ";tClean1=" + egClean1T + ";sClean1=" + egClean1S + ";stand1=" + egClean1St + ";standRest=" + egCleanRestSt + ";cleanEmpty=" + egCleanEmpty + ";scafMain=" + scaffoldAtMain + ";scafPost=" + (scaffoldPlaced - egScafAtMain) + ";repairT=" + repairTicks + ";why=" + w + ";sf2=" + sf2Skips + ";swept=" + egSwept + ";kept=" + ropeKept + ";stepoff=" + stepOffs + "/" + stepOffTries + "/" + stepOffFalls + ";st=" + egStageStr();
    }
    long egScafAtMain;
    @Override long egScafAtMain0() { return egScafAtMain; }
    /** per stage: ticks, ticks of stages that placed no cell and left no fewer pieces standing, count, useless count */
    final java.util.TreeMap<String, long[]> egStage = new java.util.TreeMap<>();
    String egStageStr() { StringBuilder b = new StringBuilder(); egStage.forEach((k, a) -> b.append(k).append(':').append(a[0]).append('/').append(a[1]).append('/').append(a[2]).append('/').append(a[3]).append(',')); return b.toString(); }
    long[] egMark() { return new long[] {ticks, egNeed(), scaffold.size()}; }
    /** EG_CAP: the least of (cells to do + pieces standing) at the end of any end-game round so far */
    long egBest = Long.MAX_VALUE;
    /** target cells still to do (by the bot's picture) */
    long egNeed() { long n = 0; for (int i = 0; i < g.tgt.length; i++) if (g.tgt[i] != 0 && needs(i)) n++; return n; }
    /** true when the stage since m left fewer target cells to do or fewer pieces standing */
    boolean egStageEnd(String name, long[] m) {
        long need = egNeed();
        // useful: less to do or fewer pieces standing than at its start, and (rounds) a new best of the two together
        boolean useful = need < m[1] || scaffold.size() < m[2];
        if (!name.equals("pre")) { if (need + scaffold.size() >= egBest) useful = false; else egBest = need + scaffold.size(); }
        long[] a = egStage.computeIfAbsent((inRepair ? "r" : "") + name, k -> new long[4]);
        long dt = ticks - m[0];
        if (verbose) log("EGSTAGE " + name + " ticks=" + dt + " useful=" + useful + " need " + m[1] + " -> " + need + " standing " + m[2] + " -> " + scaffold.size());
        a[0] += dt; a[2]++;
        if (!useful) { a[1] += dt; a[3]++; }
        return useful;
    }

    /** Marks the start of a stage of the run in the log (with the tick, so that what each stage costs can be read off). */
    void phase(String what) { if (verbose) log("PHASE " + what + " | scaffold blocks standing: " + scaffold.size()); }

    boolean anyDeferred() {
        for (int cell : deferred) if (needs(cell)) return true;
        return false;
    }

    int scanColumn(int x, int fromY, int z) {
        for (int y = Math.max(fromY, g.oy); y < g.oy + g.sy; y++) {
            int i = g.idx(x, y, z);
            if (g.tgt[i] == 0 || !needs(i) || deferred.contains(i)) continue;
            // doors and the like wait until everything else is built
            if (isLate(i) || waitsForDoor(i)) { if (deferred.add(i)) deferReasons.merge(isLate(i) ? "late kind" : "door order", 1, Integer::sum); continue; }
            return y;
        }
        return NONE;
    }

    boolean eligible(int x, int z) {
        int y = colNext[col(x, z)];
        if (pour != null && y != NONE && pour.holds(x, y, z)) return false;   // (MCB_FLUIDS: lava goes in first)
        if (y == NONE) return false;
        if (STAIRS_FIRST && stairsFirstHere) {
            // the floor in front of a roofed stairs cell waits for the stairs (they are placed from the floor's own level, before it closes the gap)
            for (int d = 0; d < 4; d++) {
                int nx = x + DXH[d], nz = z + DZH[d];
                if (nx < g.ox || nz < g.oz || nx >= g.ox + g.sx || nz >= g.oz + g.sz) continue;
                int ny = colNext[col(nx, nz)];
                if (ny == y + 1 && stairsFirst(nx, ny, nz) && !deferred.contains(g.idx(nx, ny, nz))) return false;
            }
        }
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            if (dx == 0 && dz == 0) continue;
            int nx = x + dx, nz = z + dz;
            if (nx < g.ox || nz < g.oz || nx >= g.ox + g.sx || nz >= g.oz + g.sz) continue;
            if (colNext[col(nx, nz)] < y) return stairsFirst(x, y, z);
        }
        return true;
    }

    /** MCB_STAIRSFIRST (off): a stairs cell under a natural roof (the box is cut into a hill and the block above it is
     *  not the build's) takes its turn before the floor in front of it: once that floor is in, the gap in front is 1.5 high and the stair, which
     *  can be clicked only from there (it needs its facing), has no stance (a row of stairs under a dirt roof: 5 of 9 runs failed). */
    static final boolean STAIRS_FIRST = Sw.env("MCB_STAIRSFIRST") != null;
    /** Set by the caller for this build: without it MCB_STAIRSFIRST does nothing. */
    public boolean stairsFirstHere;
    public long stairsFirstUsed;
    private boolean stairsFirst(int x, int y, int z) {
        if (!STAIRS_FIRST || !stairsFirstHere) return false;
        int t = g.tgt[g.idx(x, y, z)];
        if (t == 0) return false;
        String n = StateInfo.name(t);
        if (n == null || !n.contains("_stairs")) return false;
        int above = g.get(x, y + 1, z);
        if (above == 0 || StateInfo.walkThrough[above] || (g.in(x, y + 1, z) && g.tgt[g.idx(x, y + 1, z)] != 0)) return false;
        return true;
    }

    // pending columns are counted per 8x8 tile so that the search below can skip finished areas
    int tilesX, tilesZ;
    int[] tilePending;

    void setNext(int x, int z, int y) {
        int c0 = col(x, z);
        int old = colNext[c0];
        colNext[c0] = y;
        if (Trace.sink != null && Trace.full && old != y) Trace.sink.colHead(ticks, x, z, y);
        if ((old == NONE) != (y == NONE)) tilePending[((z - g.oz) >> 3) * tilesX + ((x - g.ox) >> 3)] += y == NONE ? -1 : 1;
    }

    /** ATTACHFIRST (MCB_ATTACHFIRST, bridging experiment): see pickNext. */
    static final boolean ATTACH_FIRST = Sw.env("MCB_ATTACHFIRST") != null;
    static final int ATTACH_PEN = Integer.parseInt(java.util.Objects.requireNonNullElse(Sw.env("MCB_ATTACH_PEN"), "300"));
    /** ATTACHFIRST: only cells with at least this many empty levels under them (MCB_ATTACH_MINH, default 0 = all). */
    static final int ATTACH_MINH = Integer.parseInt(java.util.Objects.requireNonNullElse(Sw.env("MCB_ATTACH_MINH"), "0"));
    int airBelow(int x, int y, int z) {
        int n = 0;
        for (int yy = y - 1; yy >= g.y0 && g.isAir(x, yy, z); yy--) n++;
        return n;
    }
    boolean laterAttach(int x, int y, int z) {
        for (int d = 0; d < 6; d++) {
            if (DY[d] > 0) continue;
            int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
            if (!g.inBox(nx, ny, nz)) continue;
            int n = g.idx(nx, ny, nz);
            if (g.tgt[n] != 0 && needs(n) && !deferred.contains(n) && !StateInfo.noCollision[g.tgt[n]]) return true;
        }
        return false;
    }
    int pnAtt, pnUn, pnBlocked;
    /** The allowed cell nearest to the bot, or -1. */
    /** (huge round 2) PICK_DY (MCB_PICK_DY=w, armed from a checkpoint's tick): the weight of the height difference in the
     *  choice of the next cell (0.4 before); MCB_PICK_UP=w adds w per block for cells above the bot. */
    static final double PICK_DY = Double.parseDouble(System.getenv().getOrDefault("MCB_PICK_DY", "0.4"));
    static final double PICK_UP = Double.parseDouble(System.getenv().getOrDefault("MCB_PICK_UP", "0"));
    int pickNext() {
        pnAtt = pnUn = pnBlocked = 0;
        boolean armed = Ckpt.armed(ticks);
        double wdy = armed ? PICK_DY : 0.4, wup = armed ? PICK_UP : 0;
        int bx = Math.max(g.ox, Math.min(g.ox + g.sx - 1, cx())), bz = Math.max(g.oz, Math.min(g.oz + g.sz - 1, cz())), by = cy();
        int btx = (bx - g.ox) >> 3, btz = (bz - g.oz) >> 3;
        int best = -1;
        double bestCost = Double.MAX_VALUE;
        int maxR = Math.max(tilesX, tilesZ);
        if (pour != null) pour.heldSkips = 0;
        carried.clear();
        for (int k = 0; k < 36; k++) { Stack st = c.inventorySlot(k); if (!st.isEmpty()) carried.add(st.getItem()); }
        addBoxKinds(carried);   // (SHULKER: what the boxes hold counts as carried)
        for (int r = 0; r <= maxR; r++) {
            // every column in tile ring r is at least (r - 1) * 8 + 1 away
            if (best >= 0 && (r - 1) * 8 + 1 > bestCost) break;
            for (int dtz = -r; dtz <= r; dtz++) {
                int tz = btz + dtz;
                if (tz < 0 || tz >= tilesZ) continue;
                int step = (dtz == -r || dtz == r) ? 1 : 2 * r;
                for (int dtx = -r; dtx <= r; dtx += Math.max(1, step)) {
                    int tx = btx + dtx;
                    if (tx < 0 || tx >= tilesX || tilePending[tz * tilesX + tx] == 0) continue;
                    int x0 = g.ox + (tx << 3), z0 = g.oz + (tz << 3);
                    int x1 = Math.min(x0 + 8, g.ox + g.sx), z1 = Math.min(z0 + 8, g.oz + g.sz);
                    for (int z = z0; z < z1; z++) for (int x = x0; x < x1; x++) {
                        int y = colNext[col(x, z)];
                        if (y == NONE || !eligible(x, z)) continue;
                        int i = g.idx(x, y, z);
                        if (blocked.containsKey(i) && blocked.get(i) == surroundings(i)) { if (TRACE && verbose) pnBlocked++; continue; }
                        double cost = Math.max(Math.abs(x - bx), Math.abs(z - bz)) + wdy * Math.abs(y - by) + (y > by ? wup * (y - by) : 0);
                        // cells with nothing to attach to yet are left for later: usually a neighbour arrives first
                        boolean attached = false;
                        for (int d = 0; d < 6 && !attached; d++) attached = g.get(x + DX[d], y + DY[d], z + DZ[d]) != 0;
                        if (!attached) cost += Tune.PICK_UNATT + Tune.PICK_UNATT_UP * Math.max(0, y - by);
                        // ATTACHFIRST: a cell with nothing to attach to but a cell of the build still to come beside or
                        // below it gets something to attach to once that one stands: it waits for it (only cells with no
                        // such neighbour start a new part of the build, on a temporary support)
                        if (!attached && ATTACH_FIRST && laterAttach(x, y, z)) cost += airBelow(x, y, z) >= ATTACH_MINH ? ATTACH_PEN : 0;
                        if (!carried.contains(StateInfo.item[g.tgt[i]]) && !(Cheat.ALL_KINDS && armed)) cost += Tune.PICK_NOTCARRIED;
                        if (TRACE && verbose) { if (attached) { pnAtt++; } else pnUn++; }
                        if (cost < bestCost) { bestCost = cost; best = i; }
                    }
                }
            }
        }
        if (Trace2.ON && best >= 0) {   // (huge: Trace2) why so far: the nearest open column at all, the nearest eligible one (any block)
            int dAny = 999, dElig = 999;
            for (int z = g.oz; z < g.oz + g.sz; z++) for (int x = g.ox; x < g.ox + g.sx; x++) {
                int y = colNext[col(x, z)];
                if (y == NONE) continue;
                int d = Math.max(Math.abs(x - bx), Math.abs(z - bz));
                if (d < dAny) dAny = d;
                if (d < dElig && eligible(x, z)) { int i = g.idx(x, y, z); if (!(blocked.containsKey(i) && blocked.get(i) == surroundings(i))) dElig = d; }
            }
            int dC = Math.min(999, Math.max(Math.abs(g.xOf(best) - bx), Math.abs(g.zOf(best) - bz)));
            boolean car = carried.contains(StateInfo.item[g.tgt[best]]);
            Trace2.cell(this, 'P', best, (car ? 0 : 1) * 1_000_000_000 + dC * 1_000_000 + Math.min(999, dElig) * 1000 + Math.min(999, dAny));
        }
        if (best < 0 && pour != null && pour.heldSkips > 0) { pour.release(); return pickNext(); }
        return best;
    }
    int escapeBudget = 40;

    /** (bridging experiment, instrument) per Nav move kind with any use: letter count/ticks. */
    String mvStats() {
        StringBuilder sb = new StringBuilder();
        String L = "WJDPBdcMCSTGLHKXRGwn";
        for (int m = 0; m < 18; m++) if (moveCount[m] > 0) sb.append(L.charAt(m)).append(moveCount[m]).append('/').append(moveTicks[m]).append(' ');
        return sb.toString().trim();
    }

    /** (debug) around (x,y,z): for each column within 2, levels y-4..y+4 as chars: '#' built target, '+' pending target,
     *  's' own temporary, 'x' other block, '.' air */
    String colDump(int x, int y, int z) {
        StringBuilder sb = new StringBuilder(" cols(y-4..y+4):");
        for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) {
            sb.append(' ').append(dx).append(',').append(dz).append('=');
            for (int yy = y - 4; yy <= y + 4; yy++) {
                if (!g.in(x + dx, yy, z + dz)) { sb.append('?'); continue; }
                int i = g.idx(x + dx, yy, z + dz);
                char ch = g.cur[i] != 0 ? (scaffold.contains(i) ? 's' : g.tgt[i] != 0 ? '#' : 'x') : g.tgt[i] != 0 ? (deferred.contains(i) ? 'd' : '+') : '.';
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    long progressMark = -1, progressTick;
    /** What attempt() says when the way was the trouble, not the click. */
    private static final java.util.Set<String> NO_WAY = java.util.Set.of("no way to a spot", "could not get to the spot", "stranded");

    void work(int i) {
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
        layerNow = y;
        // watchdog: a long time without a single block placed or removed means the bot is going in circles
        if (placed + broken != progressMark) { progressMark = placed + broken; progressTick = ticks; }
        if (ticks - progressTick > Tune.STUCK_TICKS) { progressTick = ticks; if (Trace.sink != null) Trace.sink.event(ticks, "stuck", x, y, z, "no block placed or removed for 4000 ticks"); skip(i, "stuck"); setNext(x, z, scanColumn(x, y + 1, z)); badStand.clear(); return; }
        monitorExit();
        guardHealth();
        int r = doCell(i);
        reconcile();
        if (PARANOID && paranoidLogs < 3 && c.onGround() && g.stand16(cx(), cy(), cz()) >= 0 && !wayOut(cx(), cy(), cz())) {
            paranoidLogs++;
            StringBuilder sb = new StringBuilder("PARANOID: no way out after " + rel(x, y, z) + " " + StateInfo.name(g.tgt[i]) + " result=" + r + " stand=" + g.stand16(cx(), cy(), cz()) + "; around (y+3..y-1; rows z-1..z+1, cols x-1..x+1):");
            for (int dy = 3; dy >= -1; dy--) { sb.append(" | y").append(dy >= 0 ? "+" : "").append(dy).append(':'); for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) sb.append(' ').append(StateInfo.name(g.get(cx() + dx, cy() + dy, cz() + dz)).replaceAll("\\[.*", "")); }
            log(sb.toString());
        }
        // placed but not yet in its final form (a slab still to be doubled, a pot still empty ...): keep it on the list
        if (r == PLACED && needs(i)) r = DEFER;
        // (HELP_CHAIN) the cell is about to be put off with no face to click: first the helper that may rest on a second one
        if (HELP_CHAIN && r == DEFER && tries.get(i) >= 11 && "no face to click from anywhere".equals(deferWhy) && !hasPistons() && !timeShort()) {
            helpChainTries++;
            try { helperChainNow = true; r = doCell(i); } finally { helperChainNow = false; }
            reconcile();
            if (r == PLACED && needs(i)) r = DEFER;
            if (r == PLACED) helpChainPlaced++;
        }
        if (r == DEFER) {
            // after a few vain tries the cell goes to the end of the queue so that the rest can go on
            if (tries.addTo(i, 1) >= Tune.TRIES_OFF || waitsForMore) { deferred.add(i); deferReasons.merge(deferWhy, 1, Integer::sum); blocked.remove(i); setNext(x, z, scanColumn(x, y + 1, z)); if (Trace.sink != null) Trace.sink.event(ticks, "defer", x, y, z, deferWhy); }
            else { blocked.put(i, surroundings(i)); if (NO_WAY.contains(deferWhy)) noWayCells++; blockedWhy.merge(deferWhy, 1, Integer::sum); if (Trace.sink != null) Trace.sink.event(ticks, "block", x, y, z, deferWhy); }
            return;
        }
        blocked.remove(i);
        setNext(x, z, scanColumn(x, y + 1, z));
        doorsReady();
        if (r == PLACED && !deferred.isEmpty()) {
            // something that was waiting for this block?
            if (CHAIN_RETRY > 0) { chainRetry(i); return; }
            for (int d = 0; d < 6; d++) {
                int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
                if (!g.in(nx, ny, nz)) continue;
                int n = g.idx(nx, ny, nz);
                if (deferred.contains(n) && needs(n) && !isLate(n) && count(StateInfo.item[g.tgt[n]]) > 0 && doCell(n) != DEFER) deferred.remove(n);
            }
        }
    }

    /** CHAIN_RETRY (noface probe 12-14, MCB_CHAINRETRY=N, default 256 since owner 12-16; off = 0): the retry of put-off neighbours after a placement
     *  follows the chain: a put-off cell placed that way has its own put-off neighbours tried in turn (up to N cells per
     *  placement). A column of upright logs hanging from a beam (f4b2ac51: 47.5k of 49.5k "no face" cells, with air or
     *  a missing log on both axis sides) can only be built from the top down, each log against the one above; the plain
     *  retry placed one log under the beam and stopped, and the put-off pass that would take the rest never runs once the
     *  clean-up reserve ends the main pass. Main pass only, the same tests as the plain retry. */
    /** HELP_CHAIN (noface probe 12-14, MCB_HELPCHAIN, off by default): a cell put off after its 12th vain try with "no face
     *  to click from anywhere" first gets one more try with the chained helper (placeHelper's helper that rests on a
     *  second helper), which the main pass otherwise allows only when nothing else may go next (pickNext() < 0) - on a
     *  big build almost never. f4b2ac51: 29,272 of its 30,911 runs of upright logs start on air; each needs a helper.
     *  Not in builds with pistons (as for the existing chained try). */
    static final boolean HELP_CHAIN = System.getenv("MCB_HELPCHAIN") != null;
    public long helpChainTries, helpChainPlaced;
    static final int CHAIN_RETRY;   // default 256 (owner 12-16, Q1215-210200: "Yes, default on"); MCB_CHAINRETRY=off or 0 restores the plain retry
    static {
        String v = System.getenv().getOrDefault("MCB_CHAINRETRY", "256").trim();
        CHAIN_RETRY = v.equalsIgnoreCase("off") ? 0 : Integer.parseInt(v);
    }
    public long chainPlaced, chainTried;
    /** CHAIN_R (MCB_CHAINR, default 2 since owner 12-16; 1 = the 6 face neighbours): the cells within this Manhattan distance of a placed block
     *  are retried. 2 takes in the cell whose helper spot (placeHelper's direct helper) the new block now anchors: a shell
     *  of upright logs steps diagonally, and the run beside a hanging one touches only the cell under it. */
    static final int CHAIN_R = Integer.parseInt(System.getenv().getOrDefault("MCB_CHAINR", "2"));
    static final int[][] CHAIN_OFF;
    static {
        java.util.List<int[]> l = new java.util.ArrayList<>();
        for (int d = 0; d < 6; d++) l.add(new int[] {DX[d], DY[d], DZ[d]});   // (the face neighbours first, in the plain retry's order)
        for (int r = 2; r <= CHAIN_R; r++) for (int dx = -r; dx <= r; dx++) for (int dy = -r; dy <= r; dy++) for (int dz = -r; dz <= r; dz++)
            if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) == r) l.add(new int[] {dx, dy, dz});
        CHAIN_OFF = l.toArray(new int[0][]);
    }
    void chainRetry(int start) {
        IntArrayList work = new IntArrayList();
        work.add(start);
        int budget = CHAIN_RETRY;
        while (!work.isEmpty() && budget > 0 && !timeShort()) {
            int p = work.removeInt(work.size() - 1);
            int x = g.xOf(p), y = g.yOf(p), z = g.zOf(p);
            for (int d = 0; d < CHAIN_OFF.length && budget > 0; d++) {
                int nx = x + CHAIN_OFF[d][0], ny = y + CHAIN_OFF[d][1], nz = z + CHAIN_OFF[d][2];
                if (!g.in(nx, ny, nz)) continue;
                int n = g.idx(nx, ny, nz);
                if (!deferred.contains(n) || !needs(n) || isLate(n) || count(StateInfo.item[g.tgt[n]]) <= 0) continue;
                budget--; chainTried++;
                int rn = doCell(n);
                if (rn == DEFER) continue;
                deferred.remove(n);
                if (rn == PLACED && !needs(n)) { chainPlaced++; work.add(n); }
            }
        }
    }

    /**
     * Doors that waited for the blocks beside them, and blocks that waited for a door (see waitsForDoor): once what
     * they waited for stands - however it got there - they go back into their column's queue, so that their material
     * is fetched and they are placed while the bot can still get at them.
     */
    void doorsReady() {
        while (!doorEvents.isEmpty()) {
            int p = doorEvents.removeInt(doorEvents.size() - 1);
            int[] waiters = doorWaiters.get(p);
            if (waiters == null || needs(p)) continue;
            for (int n : waiters) {
                if (!deferred.contains(n) || !needs(n) || isLate(n) || waitsForDoor(n)) continue;
                deferred.remove(n);
                int wx = g.xOf(n), wz = g.zOf(n), wy = g.yOf(n), cur = colNext[col(wx, wz)];
                if (cur == NONE || cur > wy) setNext(wx, wz, wy);
            }
        }
    }

    private long lastMonitor = -100000;
    private boolean wasShut;

    /**
     * The safety invariant, sampled: from where the bot stands there is a way back to the chests (2 = with what
     * stands, 1 = with new scaffolding, 0 = none). Counts episodes of "none" and when the first began. Reads only:
     * the searches it makes leave no trace in what the bot remembers (checked: same ticks with and without).
     */
    void monitorExit() {
        if (ticks - lastMonitor < 600 || !c.onGround() || !g.in(cx(), cy(), cz()) || g.stand16(cx(), cy(), cz()) < 0) return;
        lastMonitor = ticks;
        int tc = (int) trapChecks;
        int level = exitLevel(cx(), cy(), cz());
        trapChecks = tc;
        exitSamples[level]++;
        boolean shut = level == 0;
        if (shut && !wasShut) { shutEpisodes++; if (firstShut == 0) firstShut = ticks; }
        wasShut = shut;
    }

    long retreats;
    long retreatCount() { return retreats; }

    /**
     * Hurt (a magma floor, a brush with a campfire): get off whatever does it and wait until the damage has mended
     * (the world is peaceful: health comes back by itself).
     */
    // ------------------------------------------------------------------ (survival) eating, tools, the night
    /** MCB_EAT: eat when the food bar is down to 14 (or below 20 while hurt) and something to eat is carried. */
    static final boolean EAT = Sw.env("MCB_EAT") != null;
    /** (survival3) MCB_EAT_HP=<h>: eat (food under 20) whenever health is under h (default 14): with saturation the
     *  body heals a point every 10 ticks instead of every 80, which outpaces mob attrition (zombie 0.38 per hit). */
    static final float EAT_HP = (float) Sw.envDouble("MCB_EAT_HP", 14);
    /** MCB_SLEEP: at night go to the bed (Builder.bed), sleep; if the bed cannot be used, wait beside it until day. */
    static final boolean SLEEP = Sw.env("MCB_SLEEP") != null;
    /** MCB_HUTNIGHT (no beds, 9b9t): at nightfall into the supply hut, the doorway walled off from inside with two
     *  temporary blocks, the night waited out there; in the morning the blocks come down and work goes on. */
    static final boolean HUTNIGHT = Sw.env("MCB_HUTNIGHT") != null;
    /** (survival3) MCB_ROPENIGHT: the nightfall check at route searches also runs while the bot stands on its own rope of
     *  temporary blocks (round 2 skipped it there and some nights the bot stayed out): the hut trip takes the rope down
     *  first (undoRope), as the bed trip always did; and a hut trip whose way failed is tried again 100 ticks later
     *  (round 2 set the night as done and worked through it). */
    static final boolean ROPE_NIGHT = Sw.env("MCB_ROPENIGHT") != null;
    /** MCB_EATROUTE: hunger is looked at from every route search too, not only between cells. Long restocks and tidying up go
     *  without a cell for thousands of ticks: the bot starved with 80 meals on it (301e1d21). On by default; =off turns it off. */
    static final boolean EAT_ROUTE = Sw.env("MCB_EATROUTE") != null;
    public long hutNights, hutTicks;
    /** (survmid) MCB_LOGOFF=night: see hideInHut. The harness sets the hook (server ticks passed while offline). */
    static final boolean LOGOFF_NIGHT = "night".equals(Sw.env("MCB_LOGOFF"));
    public java.util.function.ToLongFunction<java.util.function.BooleanSupplier> logoffHook;
    public long logoffs, logoffTicks;
    /** MCB_TORCHES: where the bot stands outside the box (not a target cell, on a full floor that is not its own) and the
     *  block light is under 8, it puts a torch at its feet (Builder.torchItem, from the kit): the paths and stands round
     *  the build get lit, and no monster spawns there. */
    static final boolean TORCHES = Sw.env("MCB_TORCHES") != null;
    /** (survival) the torch item id; -1 none. */
    public int torchItem = -1;
    public long torchesPlaced;
    /** MCB_FLEE (avoidance, not combat): hurt below 12 with a hostile mob within 6 blocks, the bot goes into the hut,
     *  walls the doorway and waits until healed (18) with no hostile within 16, then goes back to work. */
    static final boolean FLEE = Sw.env("MCB_FLEE") != null;
    public long flees, fleeTicks;
    /** (survival) Items that are food (set by the runner). */
    public final java.util.Set<Integer> foods = new java.util.HashSet<>();
    /** Eaten only when it has nothing of {@link #foods} and is near starving: enchanted golden apples (one starved with 56 of them on it). */
    public final java.util.Set<Integer> lastFoods = new java.util.HashSet<>();
    static final int LAST_FOOD = 8;
    @Override boolean isFood(int it) { return foods.contains(it) || lastFoods.contains(it); }
    /** What it would eat now: an item id, or -1. */
    private int meal() {
        int last = -1;
        for (int i = 0; i < 36; i++) {
            Stack s = c.inventorySlot(i);
            if (s.isEmpty()) continue;
            if (foods.contains(s.getItem())) return s.getItem();
            if (last < 0 && c.food() <= LAST_FOOD && lastFoods.contains(s.getItem())) last = s.getItem();
        }
        return last;
    }
    /** (survival) The bed: head cell x,y,z and the cell to stand in beside it; null = none. */
    public int[] bed;
    public long meals, sleeps, nightWaits, nightTicks;

    private boolean nightDone;
    boolean inCare;
    private long nightRetryAt;
    public static long nightRetries;
    /** (survival) What the runner calls after a respawn: eat / sleep if due. */
    public void careNow() { if (EAT || SLEEP) survivalCare(); }
    /** (MCB_RECOVER, the survival runner after a death) Walks to (x, y, z) without temporary blocks; true if there. */
    public boolean walkTo(int x, int y, int z, int maxExpand) {
        if (cx() == x && cy() == y && cz() == z) return true;
        boolean old = noScaffoldNav;
        noScaffoldNav = true;
        try { return search(x, y, z, maxExpand) && travel(); } finally { noScaffoldNav = old; }
    }
    /** (MCB_RECOVER) Stands still for n ticks (eats if due). */
    public void idle(int n) {
        c.releaseKeys();
        for (int i = 0; i < n && !c.dead(); i++) { if (FIGHT && fightFooting() && fightHook()) c.releaseKeys(); tick(); }
        if (EAT && !foods.isEmpty() && c.food() <= 14) eat();
    }
    /** (SLEEP) From every route search (BuildState.careHook): at nightfall, once a night, when standing on the ground
     *  and not on a rope of temporary blocks, the trip to the bed. */
    @Override void careHook() {
        if (mustBreathe() && !inCare) { inCare = true; try { breathe(); } finally { inCare = false; } }
        if (FIGHT && fightFooting()) fightHook();
        if (FLEE && !inCare && bed != null && bed.length >= 12 && fleeDue()) { inCare = true; try { hideInHut(false); } finally { inCare = false; } return; }
        if (!inCare) backOnMap();
        if (!inCare && shelter(false)) return;
        if (MOBREST && meetCreepers && !resting && !inCare && !inFight && !undoingRope && rope.isEmpty() && c.onGround() && !c.dead() && c.health() <= REST_HP && carriesFood()) {
            resting = true; rests++;
            try { guardHealth(); } finally { resting = false; }
        }
        if (EAT_ROUTE && EAT && !inCare && !c.dead() && !foods.isEmpty() && c.food() <= 14) { inCare = true; try { eat(); } finally { inCare = false; } }
        if (!(SLEEP || HUTNIGHT) || inCare || bed == null) return;
        if (!night()) { nightDone = false; return; }
        if (nightDone || !c.onGround() || (!rope.isEmpty() && !(ROPE_NIGHT && !undoingRope && !restocking))) return;
        survivalCare();
    }

    void survivalCare() {
        if (c.dead() || inCare) return;
        inCare = true;
        try { survivalCare0(); } finally { inCare = false; }
    }

    void survivalCare0() {
        if (EAT && !foods.isEmpty() && (c.food() <= 14 || (c.food() < 20 && c.health() < EAT_HP))) eat();
        if (TORCHES && torchItem >= 0) torchHere();
        if (TOOL_REPAIR) repairIfWorn();
        if (FLEE && bed != null && bed.length >= 12 && fleeDue()) hideInHut(false);
        if (SLEEP && bed != null && night() && !nightDone) { nightDone = true; sleepTrip(); }
        else if (HUTNIGHT && bed != null && bed.length >= 12 && night() && !nightDone && ticks >= nightRetryAt) {
            nightDone = true;
            long h0 = hutNights;
            hutNight();
            // (survival3, ROPENIGHT) the way into the hut failed: try again in a while instead of working through the night
            if (ROPE_NIGHT && hutNights == h0 && night() && !c.dead()) { nightDone = false; nightRetryAt = ticks + 100; nightRetries++; }
        }
        if ((SLEEP || HUTNIGHT) && !night()) nightDone = false;
    }

    /** (the survival runner after a death, MCB_RECOVER_NONIGHT) This builder takes no night: it fetches the dropped items, which last
     *  6,000 ticks, and a night waited out in the hut is up to 10,900. */
    public boolean nightOff;
    boolean night() { if (nightOff) return false; long t = c.dayTime(); return (t >= 12542 && t < 23460) || c.thunder(); }

    /** (survmid) MCB_OOSMEMO: items a restock trip came back without (cleared per segment: a new Builder). See doCell. */
    static final boolean OOS_MEMO = Sw.env("MCB_OOSMEMO") != null;
    final it.unimi.dsi.fastutil.ints.IntOpenHashSet oosTried = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    public long oosMemoSkips;
    void eat() {
        int food = meal();
        // (int3) never mid-air, never while sneaking (letting go of sneak at an edge drops the bot), never with a screen
        // open; the client mod uses the item straight away (no block under the crosshair is used)
        if (food < 0 || !c.onGround() || c.sneaking() || c.containerOpen() || !hold(food)) return;
        meals++;
        if (Trace.sink != null) Trace.sink.event(ticks, "eat", Trace.NO, 0, 0, "food " + c.food());
        int before = c.food();
        c.releaseKeys();
        c.allowItemUse(true);
        try {
            c.look(c.yaw(), -90f);
            c.holdUse(true);
            for (int t = 0; t < 45 && c.food() <= before && !c.dead(); t++) tick();
        } finally {
            c.holdUse(false);
            tick();
            c.allowItemUse(false);
        }
    }

    void sleepTrip() {
        if (!rope.isEmpty()) undoRope();
        int sx = bed[3], sy = bed[4], sz = bed[5];
        if (Trace.sink != null) Trace.sink.event(ticks, "night", sx, sy, sz, "to the bed at " + c.dayTime());
        long t0 = ticks;
        if (!(cx() == sx && cy() == sy && cz() == sz) && !(search(sx, sy, sz, 20000) && travel())) {
            if (verbose) log("night: no way to the bed");
            return;
        }
        for (int tries = 0; night() && !c.dead() && tries < 200; tries++) {
            if (!c.sleeping()) {
                lookAt(bed[0] + 0.5, bed[1] + 0.3, bed[2] + 0.5);
                tick();
                c.clickUse();
                tick();
            }
            if (c.sleeping()) { sleeps++; while (c.sleeping() && !c.dead()) tick(); }
            else { for (int w = 0; w < 100 && night(); w++) tick(); nightWaits++; }
            if (EAT && !foods.isEmpty() && c.food() <= 14) eat();
        }
        nightTicks += ticks - t0;
        if (Trace.sink != null) Trace.sink.event(ticks, "morning", Trace.NO, 0, 0, (ticks - t0) + " ticks");
    }

    /** HUTNIGHT: bed[6..8] = the hut's cell just inside the door, bed[9..11] = the cell behind it to stand in. */
    boolean fleeDue() { return c.health() < 12 && !c.dead() && c.hostilesNear(6) > 0; }

    /** (variance 12-11) MCB_FIGHTWATER (on by default in survival, owner 12-12): the fight checks of the place / break /
     *  care paths ran only on the ground, so a bot in water was hit to death without fighting back (q0e3 5022b206 s3
     *  t279,222: drowned, the bot in water 1,773 of its last 2,501 rows; scenario water-fight-5022b206-s3 A FAIL / B PASS).
     *  With the switch they also run with the feet or eyes in a water cell. MCB_FIGHTWATER=off turns it off. */
    static final boolean FIGHT_WATER = Sw.env("MCB_FIGHTWATER") != null;
    @Override protected boolean fightFooting() { return c.onGround() || (FIGHT_WATER && (StateInfo.water[g.get(cx(), cy(), cz())] || StateInfo.water[g.get(cx(), (int) Math.floor(c.eye().y), cz())])); }

    void hutNight() { hideInHut(true); }

    /** Into the hut, doorway walled; night: until morning; flee: until healed and no hostile near (or 3000 ticks). */
    void hideInHut(boolean forNight) {
        if (!forNight) { flees++; }
        long f0 = ticks;
        if (!rope.isEmpty()) undoRope();
        int dx = bed[6], dy = bed[7], dz = bed[8], sx = bed[9], sy = bed[10], sz = bed[11];
        if (Trace.sink != null) Trace.sink.event(ticks, forNight ? "night" : "flee", sx, sy, sz, (forNight ? "into the hut at " : "hurt " + c.health() + ", hostiles near, into the hut at ") + c.dayTime());
        long t0 = ticks;
        if (!(cx() == sx && cy() == sy && cz() == sz) && !(search(sx, sy, sz, 20000) && travel())) { if (verbose) log("night: no way into the hut"); return; }
        if (forNight) hutNights++;
        boolean[] put = new boolean[2];
        if (count(scaffoldItem) >= 2) for (int k = 0; k < 2; k++) put[k] = putTemp(dx, dy + k, dz);
        long w0 = ticks;
        // (survmid) MCB_LOGOFF=night: in the walled hut, the bot logs off; the harness runs the server (site unloaded)
        // until morning and logs it in again. The time passed counts toward the run's clock (real time on a server).
        if (forNight && LOGOFF_NIGHT && logoffHook != null && night() && !c.dead()) {
            long n = logoffHook.applyAsLong(() -> !night());
            ticks += n; logoffTicks += n; logoffs++;
            if (Trace.sink != null) Trace.sink.event(ticks, "logoff", cx(), cy(), cz(), n + " ticks offline");
        }
        while (!c.dead() && (forNight ? night() : (ticks - w0 < 3000 && (c.health() < 18 || c.hostilesNear(16) > 0)))) {
            for (int w = 0; w < 100 && !c.dead() && (forNight ? night() : true); w++) tick();
            if (EAT && !foods.isEmpty() && (c.food() <= 14 || (c.food() < 20 && c.health() < EAT_HP))) eat();
            if (!forNight && HUTNIGHT && night()) forNight = true;   // (a flight that runs into the night: stay)
        }
        for (int k = 1; k >= 0; k--) if (put[k] && g.get(dx, dy + k, dz) != 0) {
            var e = c.eye();
            if (findBreak(dx, dy + k, dz, e.x, e.y, e.z, click)) breakBlock(dx, dy + k, dz, click.ax, click.ay, click.az, Math.max(40, breakTicks(g.get(dx, dy + k, dz)) * 2));
        }
        if (forNight) hutTicks += ticks - t0; else fleeTicks += ticks - f0;
        if (Trace.sink != null) Trace.sink.event(ticks, "morning", Trace.NO, 0, 0, (ticks - t0) + " ticks");
    }

    // ------------------------------------------------------------------ (survival3) MCB_FIGHT: fighting off mobs
    /** MCB_FIGHT: at safe points (each tick of a walk, before a block is broken, before each cell, at route searches,
     *  while idling) a hostile mob that can hurt the bot now (a melee mob within reach of the bot's level, a creeper close
     *  by, an archer within sword reach) is fought where the bot stands: keys let go, the sword in hand, the view on the
     *  mob, an attack each time the attack strength is full (the vanilla client's attack: one attack packet + swing,
     *  within the 3-block entity range). Ends when no such mob is left, or after MCB_FIGHT_MAX ticks (300). */
    static final boolean FIGHT = Body.FIGHT_HOOK;
    static final int FIGHT_MAX = Sw.envInt("MCB_FIGHT_MAX", 300);
    /** MCB_FIGHT_R: how close (blocks, eye to the mob's box) a melee mob must be to start a fight (default 3.5). */
    static final double FIGHT_R = Sw.envDouble("MCB_FIGHT_R", 3.5);
    /** (survival) the sword item id (set by the runner); -1 none. */
    public int swordItem = -1;
    /** The sword in hand: {@link #swordItem}; with TOOLSCAN the best sword carried, by slot (none carried: as before). */
    boolean holdSword(boolean mayOpenInventory) {
        if (swordItem < 0) return true;   // (bareHands: whatever is in the hand)
        if (TOOLSCAN) { int r = holdBest(KitPicker.SWORD, false, mayOpenInventory); if (r != HELD_NONE) return r != HELD_FAILED; }
        return hold(swordItem, mayOpenInventory);
    }
    /** Fight without a sword too: with {@link #swordItem} as another tool, or (-1) with what the hand holds. A gathering
     *  run starts with nothing, and a bot that only fights with a sword chops on until it is dead (recorded: tick 231, one zombie, hard). */
    public boolean bareHands;
    /** Step back between the strikes ({@link #keepAway}). Off: the builder's fight stands where it is (its kit takes 0.4 a hit). */
    public boolean backStep;
    public static long backSteps;
    /** The target is an animal it hunts: after it, instead of away from it. */
    public boolean chase;
    /** A melee mob strikes from about 1.4 blocks (centre to centre), the player from 3 (eye to box), and the player walks
     *  faster than all but the smallest: so the feet stay between the two. */
    static final double KEEP_NEAR = 2.1, KEEP_FAR = 2.9, CREEPER_BLAST = 7.5, CREEPER_SWELL = 3.0;

    /** The keys for this tick of a fight: away from the mobs that are too close, over ground that is safe to step on without
     *  looking (the view stays on the target). */
    private void keepAway(double[] hs) {
        double px = c.x(), pz = c.z(), near = nearestMelee(hs, px, pz);
        int go = -1;
        if (near < KEEP_FAR && c.onGround()) {
            double best = near + 0.15;
            for (int k = 0; k < 8; k++) {
                double a = Math.toRadians(c.yaw() + 45 * k), ux = -Math.sin(a), uz = Math.cos(a);
                if (!stepOk(px + ux * 0.6, pz + uz * 0.6) || !stepOk(px + ux * 1.2, pz + uz * 1.2)) continue;
                double d = nearestMelee(hs, px + ux * 1.2, pz + uz * 1.2);
                if (d > best) { best = d; go = k; }
            }
            if (go >= 0 && near >= KEEP_NEAR && (attackWait >= 0 || c.attackStrength() >= 0.95)) go = -1;   // (the strike is due and it is not in its reach yet)
        }
        // (0 ahead, 1 ahead right, 2 right ... as the yaw turns)
        c.keys(go == 0 || go == 1 || go == 7, go >= 3 && go <= 5, go >= 5, go >= 1 && go <= 3, false, false, false);
        if (go >= 0) backSteps++;
    }

    private int circle = 1;
    /** The keys for this tick of a fight against something that keeps its distance: after it; an archer is circled at arm's length
     *  meanwhile (who crosses its line at 4 blocks is hit by 7 of 42 arrows, who stands by all, measured). */
    private void goAfter(double[] hs, int k) {
        double sx = hs[k + 2] - c.x(), sz = hs[k + 4] - c.z(), d = Math.max(0.01, Math.hypot(sx, sz)), ux = sx / d, uz = sz / d;
        boolean on = d > 1.8 && stepOk(c.x() + ux * 0.8, c.z() + uz * 0.8), left = false, right = false;
        if (mcb.game.MobKind.ranged((int) hs[k + 1])) {
            // (to the right of the way to it is (-uz, ux): the yaw turns clockwise)
            for (int n = 0; n < 2; n++) {
                if (stepOk(c.x() - uz * circle * 0.8, c.z() + ux * circle * 0.8)) { right = circle > 0; left = !right; break; }
                circle = -circle;
            }
        }
        c.keys(on, false, left, right, false, false, on && !left && !right && d > 2.5);
    }

    /** The horizontal distance from (x, z) to the centre of the nearest mob that strikes at arm's length, on about the bot's level. */
    private double nearestMelee(double[] hs, double x, double z) {
        double d = 1e9;
        for (int k = 0; k < hs.length; k += 8) {
            if (mcb.game.MobKind.ranged((int) hs[k + 1]) || Math.abs(hs[k + 3] - c.y()) > 2.2) continue;
            // (a creeper that hisses: its blast reaches 6 blocks, so it counts as that much nearer until it is that far away)
            // One that does not hiss yet begins to within 3 blocks, and a sword reaches it from 3.2: struck from there it
            // never begins, so the strike's near limit is 3 for it instead of KEEP_NEAR.
            boolean creeper = (int) hs[k + 1] == mcb.game.MobKind.CREEPER;
            double r = !creeper ? 0 : ((int) hs[k + 7] & 1) != 0 ? CREEPER_BLAST - KEEP_FAR : CREEPER_SWELL - KEEP_NEAR;
            d = Math.min(d, Math.hypot(hs[k + 2] - x, hs[k + 4] - z) - (hs[k + 5] - 0.6) / 2 - r);
        }
        return d;
    }

    /** The player's box fits at (x, z) on the bot's level or one block lower, on a floor, with no lava, fire or water about its feet. */
    private boolean stepOk(double x, double z) { return stepOk(x, z, (int) Math.floor(c.y() + 0.01)); }
    private boolean stepOk(double x, double z, int y) {
        if (MOBREST && meetCreepers && !onMap(x, z) && onMap(c.x(), c.z())) return false;   // (a supplied or gathered build: not off its map)
        for (int k = 0; k < 4; k++) {
            int cx = (int) Math.floor(x + ((k & 1) == 0 ? -0.3 : 0.3)), cz = (int) Math.floor(z + ((k & 2) == 0 ? -0.3 : 0.3));
            if (!g.passable(cx, y, cz) || !g.passable(cx, y + 1, cz)) return false;
            int f = g.passable(cx, y - 1, cz) ? y - 2 : y - 1;
            if (g.passable(cx, f, cz)) return false;
            for (int q = f; q <= y; q++) { int s = g.get(cx, q, cz); if (StateInfo.lava[s] || StateInfo.water[s] || StateInfo.hazard[s] || StateInfo.hot[s]) return false; }
        }
        return true;
    }

    /** One look for a mob worth a fight now, and the fight: {@link #fightHook}, for a caller whose loop is not the builder's. */
    public boolean careFight() { return fightFooting() && fightHook(); }
    /** Whether {@link #careFight} would fight now: nothing is done. */
    public boolean fightDue() { return !c.screenOpen() && wouldFight(); }
    /** {@link #fightDue} were no menu open: is it worth shutting one for a fight? */
    public boolean wouldFight() {
        if (!FIGHT || c.dead() || (swordItem < 0 && !bareHands) || !fightFooting()) return false;
        double[] hs = c.hostiles(CREEPER_R > 5 ? (int) Math.ceil(CREEPER_R + 1) : 6);
        var e = c.eye();
        for (int k = 0; k < hs.length; k += 8) if (!ignoredMob(hs, k) && fightThreat(hs, k, e) && clearTo(e, hs[k + 2], hs[k + 3] + hs[k + 6] * 0.6, hs[k + 4])) return true;
        return false;
    }
    // ---- a creeper comes to the build: out to meet it
    /** A creeper within this many blocks is met away from the build; this far outside the box (a blast breaks blocks to about 4). */
    static final int MEET_R = 14, MEET_OUT = 5;   // (the client's grid ends 6 outside the box)
    /** Set for a gathered build: nobody mends it, and inside it there is no room to step back. */
    public boolean meetCreepers;
    private boolean goingOut;
    private long meetAfter;
    /** Creepers waited for that did not come (in a cave under the site, behind a wall): id -> {not gone out to before this tick, for how long}.
     *  Only going out leaves them alone: one that comes after all is fought and run from as any other. */
    private final java.util.HashMap<Integer, long[]> noShow = new java.util.HashMap<>();
    static final int NO_SHOW = 1200, NO_SHOW_MAX = 48000;
    boolean waitedInVain(double[] hs, int k) { long[] v = noShow.get((int) hs[k]); return v != null && ticks < v[0]; }
    /** Not out to this creeper again for a while, twice as long each time: the ticks. */
    long leaveAlone(int id) {
        long[] v = noShow.computeIfAbsent(id, q -> new long[] {0, NO_SHOW / 2});
        v[1] = Math.min(v[1] * 2, NO_SHOW_MAX); v[0] = ticks + v[1];
        return v[1];
    }
    public static long creepersMet;

    /**
     * (a creeper scene: 10 runs, 5 blasts) The bot stood in the two by two blocks of the hut it built and placed on until 12 ticks before
     * the blast, with the creeper at the wall. So it goes out as soon as one is near, to a place beside the build on the creeper's side, and
     * fights it there. Between two cells only, from the ground.
     */
    @Override boolean comeAway() { return creeperNear() != null; }

    /** The nearest creeper the bot should go out to now, as {@link mcb.game.Client#hostiles} gives it (8 doubles); null: none, or not now. */
    private double[] creeperNear() {
        if (!meetCreepers || !FIGHT || goingOut || inFight || c.dead() || !c.onGround() || !rope.isEmpty() || ticks < meetAfter) return null;
        double[] hs = c.hostiles(MEET_R);
        int k = -1;
        double bd = 1e9;
        for (int i = 0; i < hs.length; i += 8) {
            if ((int) hs[i + 1] != mcb.game.MobKind.CREEPER || Math.abs(hs[i + 3] - c.y()) > 5 || ignoredMob(hs, i) || waitedInVain(hs, i)) continue;
            double d = Math.hypot(hs[i + 2] - c.x(), hs[i + 4] - c.z());
            if (d < bd) { bd = d; k = i; }
        }
        return k < 0 ? null : java.util.Arrays.copyOfRange(hs, k, k + 8);
    }

    /**
     * A creeper hisses: turned round and away at a sprint, at once. It goes off 30 ticks later unless the player is more than 7
     * blocks off by then; walking he must start within 5 ticks, sprinting within 10. Backing off with the view on it
     * made 4 blocks in 28 ticks (scene creeper, sg20: 7 dead of 10). True if it ran in this tick.
     */
    /** For so many ticks after the first hiss it still strikes: a blow pushes the creeper back, and it shrinks again. Then it has to sprint. */
    static final int HISS_STRIKE = 5;
    private long hissFrom = -1, hissLast = -10;
    private boolean runFromBlast(double[] hs) {
        double px = c.x(), pz = c.z(), mx = 0, mz = 0, bd = CREEPER_BLAST;
        boolean any = false;
        for (int k = 0; k < hs.length; k += 8) {
            if ((int) hs[k + 1] != mcb.game.MobKind.CREEPER || ((int) hs[k + 7] & 1) == 0) continue;
            double d = Math.hypot(hs[k + 2] - px, hs[k + 4] - pz);
            if (d < bd) { bd = d; mx = hs[k + 2]; mz = hs[k + 4]; any = true; }
        }
        if (!any) return false;
        if (ticks - hissLast > 3) hissFrom = ticks;
        hissLast = ticks;
        if (ticks - hissFrom < HISS_STRIKE) return false;
        float away = yawTo(px - mx, pz - mz), go = Float.NaN;
        // (straight away, else as near to it as the ground allows; a gathered build first tries the ways that stay on its map, round the
        // build: hiss after hiss drove it 28 blocks out, where it finds no way back and writes its cells off)
        for (int n = meetCreepers ? 0 : 13; n < 26 && Float.isNaN(go); n++) {
            int k = n % 13;
            float yaw = away + (k % 2 == 0 ? 1 : -1) * ((k + 1) / 2) * 25f;
            double r = Math.toRadians(yaw), ux = -Math.sin(r), uz = Math.cos(r);
            if (n < 13 && !g.in((int) Math.floor(px + ux * 3), g.oy, (int) Math.floor(pz + uz * 3))) continue;
            if (n >= 13 && k >= 9) break;
            if (n < 13 && k >= 5) continue;   // (only while it still gets out of the blast: within 50 degrees of straight away)
            if (stepOk(px + ux * 0.6, pz + uz * 0.6) && stepOk(px + ux * 1.3, pz + uz * 1.3)) go = yaw;
        }
        attackWait = -1;
        if (Float.isNaN(go)) return false;
        c.look(go, 0);
        c.keys(true, false, false, false, false, false, true);
        return true;
    }

    /**
     * (MCB_FLURRY; off by default) Against two and more in reach: strike each as soon as it can be hurt again (10 ticks after its last
     * blow), turned to it at once, without waiting for the full meter. The blows are weak, but every one throws its mob back, so few of them get
     * to strike. The adviser's hint : in the game's own classes 3 zombies against an iron sword then kill 0 of 100 instead of 20, 4
     * against a stone sword 5 instead of 69; against six he still has to run. A switch because it turns in one tick, as no mouse does.
     */
    static final boolean FLURRY = Sw.env("MCB_FLURRY") != null;
    static final int HURT_AGAIN = 10;
    private final java.util.HashMap<Integer, Long> struck = new java.util.HashMap<>();
    /** One strike of it; true if it struck in this tick (the view and the attack are set). */
    private boolean flurry(double[] hs) {
        var e = c.eye();
        int in = 0, best = -1;
        double bd = 1e9;
        for (int k = 0; k < hs.length; k += 8) {
            if (mcb.game.MobKind.ranged((int) hs[k + 1]) || (int) hs[k + 1] == mcb.game.MobKind.CREEPER) continue;
            double d = mobDist(hs, k, e);
            if (d <= FIGHT_R) in++;
            if (d > FIGHT_REACH || d >= bd || ticks - struck.getOrDefault((int) hs[k], -100L) < HURT_AGAIN || !clearTo(e, hs[k + 2], hs[k + 3] + hs[k + 6] * 0.6, hs[k + 4])) continue;
            bd = d;
            best = k;
        }
        if (in < 2 || best < 0) return false;
        double tx = hs[best + 2] - e.x, ty = hs[best + 3] + hs[best + 6] * 0.6 - e.y, tz = hs[best + 4] - e.z;
        c.look(yawTo(tx, tz), (float) -Math.toDegrees(Math.atan2(ty, Math.hypot(tx, tz))));
        c.attackEntity((int) hs[best]);
        struck.put((int) hs[best], ticks);
        attacksMade++;
        attackWait = -1;
        return true;
    }

    /** This many melee mobs within {@link #RING} blocks are a ring; the bot runs until the nearest is {@link #RING_OUT} away, {@link #RING_TICKS} at most. */
    static final int RING_MOBS = 3, RING_TICKS = 40;
    static final double RING = 2.8, RING_OUT = 6;
    private long ringUntil = -1, ringAgain = -1;
    private float ringYaw;
    public static long ringsBroken;

    /**
     * Out of a ring of mobs at a sprint, through its widest gap, so that they come one after the other instead of all at once.
     * In iron a bot in the middle of six zombies traded blow for blow, 15 against 15, and died (horde/busy mining-iron). True while it runs.
     */
    private boolean breakOut(double[] hs) {
        double px = c.x(), pz = c.z(), near = nearestMelee(hs, px, pz);
        if (ticks < ringUntil) {
            double r = Math.toRadians(ringYaw), ux = -Math.sin(r), uz = Math.cos(r);
            // (in the air over the rim of a pit it goes on; on the ground the way ahead is level, one down, or a jump up)
            int go = c.onGround() ? stepTo(px + ux * 0.7, pz + uz * 0.7) : 1;
            if (near >= RING_OUT || go == 0) { ringUntil = -1; ringAgain = ticks + 20; return false; }
            c.look(ringYaw, 0);
            c.keys(true, false, false, false, go == 2, false, true);
            return true;
        }
        if (ticks < ringAgain) return false;
        int n = 0;
        for (int k = 0; k < hs.length; k += 8)
            if (!mcb.game.MobKind.ranged((int) hs[k + 1]) && Math.abs(hs[k + 3] - c.y()) < 2.2 && Math.hypot(hs[k + 2] - px, hs[k + 4] - pz) <= RING) n++;
        if (n < (FLURRY ? 5 : RING_MOBS)) return false;
        double best = 0.75;   // (a gap the player's box fits through: half of it and half a zombie's are 0.6)
        float go = Float.NaN;
        for (int a = 0; a < 360; a += 15) {
            double r = Math.toRadians(a), ux = -Math.sin(r), uz = Math.cos(r), clear = 1e9;
            // (out of a pit one deep, the kind it digs itself: up over the rim, then over the ground there. In it a bot in iron died 15 blows
            // against 15, six zombies at the rim: horde/busy mining-iron)
            boolean ok = true;
            int up = 0, y = (int) Math.floor(c.y() + 0.01);
            for (double s = 0.6; s <= 4.2 && ok; s += 0.6) {
                if (stepOk(px + ux * s, pz + uz * s, y + up)) ok = true;
                else if (up == 0 && g.passable(cx(), y + 2, cz()) && stepOk(px + ux * (s + 0.4), pz + uz * (s + 0.4), y + 1)) up = 1;
                else ok = false;
                clear = Math.min(clear, nearestMelee(hs, px + ux * s, pz + uz * s));
            }
            if (ok && clear > best) { best = clear; go = a; }
        }
        if (Float.isNaN(go)) { ringAgain = ticks + 5; return false; }   // (a corner, a hole, too tight: stand and fight)
        ringYaw = go;
        ringUntil = ticks + RING_TICKS;
        ringsBroken++;
        attackWait = -1;
        c.look(go, 0);
        double r = Math.toRadians(go);
        c.keys(true, false, false, false, c.onGround() && stepTo(px - Math.sin(r) * 0.7, pz + Math.cos(r) * 0.7) == 2, false, true);
        return true;
    }

    void meetCreeper() {
        double[] hs = creeperNear();
        if (hs == null) return;
        int k = 0;
        meetAfter = ticks + 200;
        // from the middle of the box towards it, MEET_OUT beyond the edge; the nearest cell to stand in round there
        double mx = g.ox + g.sx / 2.0, mz = g.oz + g.sz / 2.0, dx = hs[k + 2] - mx, dz = hs[k + 4] - mz, len = Math.max(0.1, Math.hypot(dx, dz));
        double far = Math.min((g.sx / 2.0 + MEET_OUT) / Math.max(1e-6, Math.abs(dx / len)), (g.sz / 2.0 + MEET_OUT) / Math.max(1e-6, Math.abs(dz / len)));
        int tx = (int) Math.floor(mx + dx / len * far), tz = (int) Math.floor(mz + dz / len * far);
        int[] at = null;
        int best = Integer.MAX_VALUE;
        for (int y = g.oy - 2; y <= g.oy + 2; y++) for (int z = tz - 2; z <= tz + 2; z++) for (int x = tx - 2; x <= tx + 2; x++) {
            int d = (x - tx) * (x - tx) + (z - tz) * (z - tz) + 2 * Math.abs(y - g.oy);
            if (d < best && g.in(x, y, z) && g.stand16(x, y, z) >= 0) { best = d; at = new int[] {x, y, z}; }
        }
        if (Trace.sink != null) Trace.sink.event(ticks, "creeper", cx(), cy(), cz(), at == null ? "no place to meet it" : "out to " + at[0] + "," + at[1] + "," + at[2]);
        if (at == null) return;
        creepersMet++;
        c.note("out to meet a creeper");
        goingOut = true;
        try { if (!walkTo(at[0], at[1], at[2], 8000)) return; } finally { goingOut = false; }
        boolean fought = false;
        for (int t = 0; t < 200 && !c.dead(); t++) {
            boolean there = false;
            double[] now = c.hostiles(MEET_R + 4);
            for (int i = 0; i < now.length && !there; i += 8) there = now[i] == hs[k];
            if (!there) return;
            // (no blow to be had, out of sight or footing: it still runs from the hiss; it stood at 2.7 blocks till the blast, simbot m02 381)
            if (careFight()) fought = true;
            else { if (runFromBlast(now)) fought = true; else c.releaseKeys(); tick(); }
        }
        if (fought || c.dead()) return;
        // (else it was out here again after every block, as long as the creeper lived)
        long alone = leaveAlone((int) hs[k]);
        if (Trace.sink != null) Trace.sink.event(ticks, "creeper", cx(), cy(), cz(), "it does not come: left alone for " + alone + " ticks");
    }

    // ---- under fire
    /** Archers farther than this shoot at nothing (their bow's range, and a block). */
    static final int BOW = 16;

    /** The nearest archer within bow range with a clear line to the bot's eye: where it stands, {x, y, z}; null: none. */
    public double[] archer() {
        double[] hs = c.hostiles(BOW), best = null;
        var e = c.eye();
        double bd = 1e9;
        for (int k = 0; k < hs.length; k += 8) {
            if (!mcb.game.MobKind.ranged((int) hs[k + 1])) continue;
            double d = mobDist(hs, k, e);
            if (d >= bd || !clearTo(e, hs[k + 2], hs[k + 3] + hs[k + 6] * 0.85, hs[k + 4])) continue;
            bd = d;
            best = new double[] {hs[k + 2], hs[k + 3], hs[k + 4]};
        }
        return best;
    }

    /** 1: the bot can walk to (x, z), a step from here, on its level or one down ({@link #stepOk}); 2: it has to jump up one; 0: neither. */
    private int stepTo(double x, double z) {
        if (stepOk(x, z)) return 1;
        int y = (int) Math.floor(c.y() + 0.01), cx = (int) Math.floor(x), cz = (int) Math.floor(z);
        int f = g.get(cx, y, cz);
        return !g.passable(cx, y, cz) && StateInfo.fullCube[f] && !StateInfo.hazard[f] && g.passable(cx, y + 1, cz) && g.passable(cx, y + 2, cz) && g.passable(cx(), y + 2, cz()) ? 2 : 0;
    }

    /** Below this health it does not go for an archer. */
    public static final float CHARGE_HP = 8;
    /** By hand it takes 20 blows: only from this health on. */
    public static final float CHARGE_HP_BARE = 12;
    /**
     * Goes for an archer that shoots at the bot, and strikes it down. Not straight: a skeleton hits whoever stands with every arrow, and one
     * who walks across its line with none at 8 and 12 blocks (42 arrows each). So it closes in at an angle, always
     * across the line, and turns to the other side where the ground ends. A mob in reach on the way is fought first. Null: nothing shoots
     * any more; else why it broke off.
     */
    public String charge(int max) {
        long t0 = ticks;
        int side = 1, lost = 0;
        while (ticks - t0 < max && !c.dead()) {
            if (c.health() <= CHARGE_HP) return "too weak";
            double[] a = archer();
            if (a == null) {   // (behind a corner, or dead)
                c.releaseKeys();
                if (++lost > 10) return null;
                tick();
                continue;
            }
            lost = 0;
            double dx = a[0] - c.x(), dz = a[2] - c.z(), d = Math.hypot(dx, dz);
            chase = d <= 3.5;
            if (careFight()) continue;
            double off = d > 5 ? 50 : d > 3 ? 25 : 0;
            int go = 0;
            float yaw = 0;
            for (int k = 0; k < 3 && go == 0; k++) {
                yaw = yawTo(dx, dz) + (float) (k == 2 ? 0 : off * (k == 0 ? side : -side));
                double r = Math.toRadians(yaw);
                go = stepTo(c.x() - Math.sin(r) * 0.8, c.z() + Math.cos(r) * 0.8);
                if (go != 0 && k == 1) side = -side;
            }
            if (go == 0) { c.releaseKeys(); return "no way to it"; }
            c.look(yaw, 0);
            c.keys(true, false, false, false, go == 2 && c.onGround(), false, true);
            tick();
        }
        c.releaseKeys();
        return c.dead() ? "died" : "not caught";
    }

    // ---- shut in: a hole of its own size, three deep, closed over the head
    /** The cell the bot stood in when it began to dig (x, y, z), while the hole is its own; null: none. */
    private int[] hole;

    /** Whether a hole can be dug under cell (x, y, z): three blocks a hand gets through quickly, firm ground round and under them, nothing
     *  that flows or falls in. Null, or why not. */
    public String holeProblem(int x, int y, int z) { return holeProblem(x, y, z, lidState() >= 0); }
    /** Full blocks that stay where they are put and may close a hole besides the loose ones (no block the plan counted). */
    private static final String[] LIDS = {"sandstone", "red_sandstone"};
    /** What closes the hole, as a block state: a loose block carried, or a sandstone; -1: neither. Not sand: it would fall onto the bot. */
    private int lidState() {
        for (int st : looseStates) if (count(StateInfo.item[st]) > 0) return st;
        for (String b : LIDS) { int st = StateInfo.defaultState(b); if (count(StateInfo.item[st]) > 0) return st; }
        return -1;
    }
    public boolean hasLid() { return lidState() >= 0; }
    /** Sand and gravel stay only on something: with a lid that does not fall they may floor and wall a hole. */
    private boolean firm(int x, int y, int z, boolean lid) {
        int s = g.get(x, y, z);
        return StateInfo.fullCube[s] && (!StateInfo.gravity[s] || lid && StateInfo.fullCube[g.get(x, y - 1, z)]);
    }
    private String holeProblem(int x, int y, int z, boolean lid) {
        for (int k = 1; k <= 4; k++) {
            int s = g.get(x, y - k, z);
            if (!firm(x, y - k, z, lid) || StateInfo.hazard[s]) return "no firm ground";
            if (k == 4) break;
            if (breakTicks(s) < 0 || breakTicks(s) > 60 || StateInfo.needsTool[s]) return "too hard to dig";   // (under 0: bedrock and the like)
            for (int d = 2; d < 6; d++) {
                if (!firm(x + DX[d], y - k, z + DZ[d], lid)) return "an open side";
            }
        }
        for (int d = 0; d < 6; d++) { int n = g.get(x + DX[d], y + DY[d], z + DZ[d]); if (StateInfo.lava[n] || StateInfo.water[n]) return "a fluid beside it"; }
        return null;
    }

    /** The nearest cell round (x, y, z) to stand in with a place for a hole under it, {x, y, z}; null: none within r. */
    public int[] holeNear(int x, int y, int z, int r) {
        int[] best = null;
        int bd = Integer.MAX_VALUE;
        boolean lid = lidState() >= 0;
        for (int dy = -2; dy <= 2; dy++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            int d = dx * dx + dz * dz + 3 * dy * dy;
            if (d >= bd || !g.passable(x + dx, y + dy, z + dz) || !g.passable(x + dx, y + dy + 1, z + dz) || holeProblem(x + dx, y + dy, z + dz, lid) != null) continue;
            bd = d;
            best = new int[] {x + dx, y + dy, z + dz};
        }
        return best;
    }

    /** Digs in where the bot stands, closes the hole, waits there (eating when due) until {@code out} says so, and opens it again. Null if it
     *  was closed and waited, else why not. The way up is the caller's. */
    public String shutIn(java.util.function.BooleanSupplier out) {
        settle();
        int x = cx(), y = cy(), z = cz();
        String no = holeProblem(x, y, z);
        if (no != null) return no;
        // the middle of the cell, so that it falls in
        for (int t = 0; t < 40 && Math.max(Math.abs(c.x() - x - 0.5), Math.abs(c.z() - z - 0.5)) > 0.15; t++) {
            c.look(yawTo(x + 0.5 - c.x(), z + 0.5 - c.z()), c.pitch());
            c.keys(true, false, false, false, false, true, false);
            tick();
        }
        settle();
        if (cx() != x || cz() != z || cy() != y) return "could not stand in the middle";
        hole = new int[] {x, y, z};
        try {
            int over = g.get(x, y, z);   // (grass and the like in the cell itself goes with the block under it)
            for (int k = 1; k <= 3; k++) {
                var e = c.eye();
                int s = g.get(x, y - k, z);
                if (s != 0 && (!findBreak(x, y - k, z, e.x, e.y, e.z, click) || !breakBlock(x, y - k, z, click.ax, click.ay, click.az, Math.max(40, breakTicks(s) * 2)))) return "could not dig (" + breakRefusal + ")";
                for (int t = 0; t < 20 && !(c.onGround() && cy() == y - k); t++) tick();
                if (cy() != y - k) return "did not fall in";
            }
            if (Trace.sink != null) Trace.sink.event(ticks, "shutin", x, y, z, StateInfo.name(over));
            // what it dug lies at its feet: a moment to pick it up
            int have = -1;
            for (int t = 0; t < 40 && have < 0; t++) {
                have = lidState();
                if (have < 0) tick();
            }
            if (have < 0) return "nothing to close it with";
            scaffoldState = have; scaffoldItem = StateInfo.item[have];
            boolean shut = false;
            // (MOBREST: a mob in the opening or in the hole itself: it is fought until the lid goes on; given up, the bot sat in an open pit till it was dead)
            for (int t = 0; t < (MOBREST && meetCreepers ? 600 : 4) && !shut && !c.dead(); t++) {
                if (MOBREST && meetCreepers && t > 0 && fightHook()) continue;
                shut = putTemp(x, y - 1, z);
                if (!shut) tick();
            }
            if (!shut) return "could not close it";
            for (int turns = 1; !c.dead() && !out.getAsBoolean(); turns++) {
                for (int t = 0; t < 20 && !c.dead(); t++) { if (MOBREST && meetCreepers && fightHook()) continue; tick(); }
                careMeal();
                if (turns % 60 == 0 && !c.dead()) stir(turns / 60 % 2 == 0);
            }
            var e = c.eye();
            if (findBreak(x, y - 1, z, e.x, e.y, e.z, click)) breakBlock(x, y - 1, z, click.ax, click.ay, click.az, 120);
            return null;
        } finally {
            hole = null;
            c.releaseKeys();
        }
    }

    /** Once a minute in its hole it takes a small step to one side and turns: a night dug in is some 630 s, and some servers put out who has not moved for 600. */
    private void stir(boolean back) {
        c.look(back ? 90f : -90f, 20f);
        for (int t = 0; t < 6 && !c.dead(); t++) { c.keys(true, false, false, false, false, false, false); tick(); }
        c.releaseKeys();
        tick();
    }

    /** A meal is due by the builder's own rule (MCB_EAT, MCB_EAT_HP) and there is one in the inventory. */
    public boolean mealDue() {
        if (!EAT || c.food() > 14 && !(c.food() < 20 && c.health() < EAT_HP)) return false;
        return meal() >= 0;
    }
    /** {@link #eat}, if one is due; true if it ate. */
    public boolean careMeal() { if (!mealDue()) return false; int f = c.food(); eat(); return c.food() > f; }
    /** What an earlier builder of the same run knew of the mobs it gave up on, {@code gap} ticks ago. */
    public void rememberFights(Builder before, long gap) {
        ticks = before.ticks + gap;
        fightIgnore.putAll(before.fightIgnore);
        staleMob = before.staleMob; staleIdle = before.staleIdle; staleEnd = before.staleEnd;
    }
    /** A hiss going on goes on in the next builder: care hands the player back and takes it again every few ticks beside a creeper, and
     *  with the count begun anew each time it never ran (seen: from full health, 3 blocks off, till the blast). */
    public void carryHiss(Builder before, long gap) {
        long since = before.ticks - before.hissLast + gap;
        if (before.hissLast < 0 || since > 3) return;
        hissLast = ticks - since;
        hissFrom = hissLast - (before.hissLast - before.hissFrom);
    }
    /** {@link Body#pickKit}, and the sword: the best one carried. */
    @Override public KitPicker.Kit pickKit() { KitPicker.Kit k = super.pickKit(); swordItem = k.sword; return k; }
    /** (per JVM: the survival runner runs one build per JVM; recovery planners count too) */
    public static long fights, fightTicks, attacksMade;
    private boolean inFight;
    private long lastFightCheck = -1;
    /** A mob a fight gave up on (it stayed out of sword reach for 60 ticks) is ignored until the tick stored here; the
     *  window doubles each time (MCB_FIGHT_IGNORE, default 600 ticks first), so a stuck or penned mob cannot hold
     *  the bot in a fight loop. */
    static final int FIGHT_IGNORE = Sw.envInt("MCB_FIGHT_IGNORE", 600);
    private final java.util.HashMap<Integer, long[]> fightIgnore = new java.util.HashMap<>();
    public static long fightGiveUps;
    boolean ignoredMob(double[] hs, int k) {
        long[] v = fightIgnore.get((int) hs[k]);
        if (v == null || ticks >= v[0]) return false;
        // (MCB_HITBACK) given up as out of reach, and now it stands at the bot, which has lost health since: it reaches the bot, so it is fought again
        v[2] = Math.max(v[2], (long) (c.health() * 10));   // (it heals meanwhile: the blow counts from there)
        if (!HIT_BACK || c.health() > v[2] / 10.0 - 0.9 || mobDist(hs, k, c.eye()) > HIT_BACK_R) return true;
        v[0] = 0;
        return false;
    }
    /** MCB_HITBACK=off: a mob once given up ({@link #FIGHT_IGNORE}) is left alone for the whole window, even while it strikes the bot. */
    static final boolean HIT_BACK = !"off".equals(Sw.env("MCB_HITBACK"));
    static final double HIT_BACK_R = 2.5;

    /** Distance from the eye to the box of hostile k in hs (8 doubles per mob). */
    double mobDist(double[] hs, int k, mcb.game.Vec3 e) {
        double hw = hs[k + 5] / 2, x0 = hs[k + 2] - hw, x1 = hs[k + 2] + hw, y0 = hs[k + 3], y1 = hs[k + 3] + hs[k + 6], z0 = hs[k + 4] - hw, z1 = hs[k + 4] + hw;
        double dx = Math.max(0, Math.max(x0 - e.x, e.x - x1)), dy = Math.max(0, Math.max(y0 - e.y, e.y - y1)), dz = Math.max(0, Math.max(z0 - e.z, e.z - z1));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
    /** Is hostile k (8 doubles per mob) a threat worth a fight now? */
    boolean fightThreat(double[] hs, int k, mcb.game.Vec3 e) {
        int kind = (int) hs[k + 1];
        double d = mobDist(hs, k, e), dy = hs[k + 3] - c.y();
        if (kind == mcb.game.MobKind.CREEPER && backStep && ((int) hs[k + 7] & 1) != 0) return d <= CREEPER_BLAST;
        if (kind == mcb.game.MobKind.CREEPER) return d <= (goingOut ? 3.0 : CREEPER_R > 0 ? CREEPER_R : 4.0);   // (on the way out only one that is upon it)
        if (kind == mcb.game.MobKind.ENDERMAN || kind == mcb.game.MobKind.PHANTOM) return d <= 3.0;
        if (mcb.game.MobKind.ranged(kind)) return d <= 3.0;
        // melee: only a mob on (about) the bot's level can strike it
        return d <= FIGHT_R && dy > -2.2 && dy < (MOBREST && meetCreepers ? 2.1 : 1.6);   // (over a pit it strikes down to its own feet)
    }
    /** Line of sight from the eye to (x, y, z) through the grid. */
    boolean clearTo(mcb.game.Vec3 e, double x, double y, double z) {
        double dx = x - e.x, dy = y - e.y, dz = z - e.z, d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        return !ray.cast(g, e.x, e.y, e.z, x, y, z, d);
    }

    /** (survmid) MCB_CREEPER=<r>: a creeper within r blocks (eye to box) starts the fight, not only one within 4: the sword
     *  is in hand (its attack meter full again) and the view on the creeper by the time it walks into reach. At 4 the
     *  swap to the sword (which empties the meter), the turn and the wait left one hit before the 30-tick fuse ended:
     *  creeper blasts took 701 build cells in 28 of 84 survival runs (6b5b6c99: 40 lost, 27 missing). While a creeper is
     *  still coming, the fight waits up to CREEPER_WAIT ticks for it (default 100) instead of 60. Off by default. */
    static final double CREEPER_R = Sw.envDouble("MCB_CREEPER", 0);
    static final int CREEPER_WAIT = Sw.envInt("MCB_CREEPER_WAIT", 100);
    @Override protected boolean fightHook() {
        if (!FIGHT || inFight || c.dead() || c.screenOpen() || (swordItem < 0 && !bareHands) || ticks == lastFightCheck) return false;
        lastFightCheck = ticks;
        double[] hs = c.hostiles(CREEPER_R > 5 ? (int) Math.ceil(CREEPER_R + 1) : 6);
        if (hs.length == 0) return false;
        var e = c.eye();
        boolean any = false;
        for (int k = 0; k < hs.length && !any; k += 8) any = !ignoredMob(hs, k) && fightThreat(hs, k, e) && clearTo(e, hs[k + 2], hs[k + 3] + hs[k + 6] * 0.6, hs[k + 4]);
        if (!any) return false;
        fight();
        return true;
    }

    /** MCB_FIGHT_TURN: the most the view turns in one tick while fighting (degrees of yaw; pitch 0.6 of it), default 25:
     *  a turn toward a mob takes a few ticks, as with a mouse, instead of a snap. */
    static final double FIGHT_TURN = Sw.envDouble("MCB_FIGHT_TURN", 25);
    /** MCB_FIGHT_JITTER: an attack waits a random 0..n ticks after the cooldown is full (default 3). */
    static final int FIGHT_JITTER = Math.max(0, Sw.envInt("MCB_FIGHT_JITTER", 3));
    /** The entity interaction range the crosshair must reach the mob within (the vanilla 3.0, less a margin). */
    static final double FIGHT_REACH = 2.95;
    /** Aim and timing variation; seeded, so a run repeats exactly (MCB_SURV_DET). */
    private final java.util.Random fightRng = new java.util.Random(0x6d63622d66L);
    private int aimId = -1, attackWait = -1;
    private double aimDx, aimDz, aimFy;
    public static long aimTurns;

    /** One tick's turn of the view toward (tx, ty, tz): a share of the remaining angle (55-75 %), at most FIGHT_TURN
     *  degrees of yaw (varied +-20 %) and 0.6 of that in pitch, plus a little noise; small rests are closed at once. */
    void turnToward(double tx, double ty, double tz) {
        mcb.game.Vec3 e = c.eye();
        double dx = tx - e.x, dy = ty - e.y, dz = tz - e.z, h = Math.sqrt(dx * dx + dz * dz);
        float wantYaw = h < 1e-6 ? c.yaw() : yawTo(dx, dz), wantPitch = (float) -Math.toDegrees(Math.atan2(dy, h));
        double ry = wrapDeg(wantYaw - c.yaw()), rp = wantPitch - c.pitch();
        double share = 0.55 + fightRng.nextDouble() * 0.2, maxY = FIGHT_TURN * (0.8 + fightRng.nextDouble() * 0.4), maxP = maxY * 0.6;
        double sy = Math.abs(ry) < 1.5 ? ry : Math.max(-maxY, Math.min(maxY, ry * share));
        double sp = Math.abs(rp) < 1.5 ? rp : Math.max(-maxP, Math.min(maxP, rp * share));
        if (Math.abs(ry) >= 1.5) sy += (fightRng.nextDouble() - 0.5) * 0.6;
        if (Math.abs(rp) >= 1.5) sp += (fightRng.nextDouble() - 0.5) * 0.4;
        if (sy != 0 || sp != 0) aimTurns++;
        c.look((float) (c.yaw() + sy), (float) Math.max(-90, Math.min(90, c.pitch() + sp)));
    }
    static double wrapDeg(double a) { a %= 360; if (a >= 180) a -= 360; if (a < -180) a += 360; return a; }
    /** The view direction (vanilla Entity.calculateViewVector) as of the last look. */
    double[] viewDir() {
        double yr = Math.toRadians(c.yaw()), pr = Math.toRadians(c.pitch());
        return new double[] { -Math.sin(yr) * Math.cos(pr), -Math.sin(pr), Math.cos(yr) * Math.cos(pr) };
    }
    /** Distance along the view ray from the eye to the box (x0..x1, y0..y1, z0..z1), -1 if the ray misses it (slab test). */
    double viewHit(mcb.game.Vec3 e, double x0, double y0, double z0, double x1, double y1, double z1) {
        double[] v = viewDir(), o = {e.x, e.y, e.z}, lo = {x0, y0, z0}, hi = {x1, y1, z1};
        double tmin = 0, tmax = 1e9;
        for (int a = 0; a < 3; a++) {
            if (Math.abs(v[a]) < 1e-12) { if (o[a] < lo[a] || o[a] > hi[a]) return -1; continue; }
            double t1 = (lo[a] - o[a]) / v[a], t2 = (hi[a] - o[a]) / v[a];
            tmin = Math.max(tmin, Math.min(t1, t2)); tmax = Math.min(tmax, Math.max(t1, t2));
            if (tmin > tmax) return -1;
        }
        return tmin;
    }
    /** No block in the view ray's first t blocks. */
    boolean clearAlongView(mcb.game.Vec3 e, double t) {
        double[] v = viewDir();
        return clearTo(e, e.x + v[0] * t, e.y + v[1] * t, e.z + v[2] * t);
    }

    /** (survmid) MCB_FIGHTSTALE: the no-attack time of back-to-back fights against the same mob adds up, so the give-up
     *  (idle > 60 ticks -> the mob is ignored for a while) is reached. Without it a fight that ends after a few ticks
     *  (the target drops out of sight) restarts with idle 0 and a mob out of reach (005a5c50 s1: a creeper 4 blocks above
     *  the bot, 1,563 fights of ~10 ticks from t44,300) holds the bot in fights until it starves. */
    static final boolean FIGHT_STALE = Sw.env("MCB_FIGHTSTALE") != null;
    /** MCB_FIGHTMISS (off): a blow the client dropped (the crosshair was not on the mob) is no blow: it is not counted, and the time without one
     *  goes on, so the give-up is reached. And a plant round the bot's own eye (it stands in tall grass) is broken first: the game's pick stops
     *  at it whichever way the bot looks, while the grid's ray leaves it out. */
    boolean fightMiss = Sw.env("MCB_FIGHTMISS") != null;
    public static long eyePlants;
    /** Is the eye inside the outline of a loose plant the build does not want? */
    boolean eyeInPlant(mcb.game.Vec3 e) {
        int x = (int) Math.floor(e.x), y = (int) Math.floor(e.y), z = (int) Math.floor(e.z), s = g.get(x, y, z);
        if (s == 0 || !RING_PLANTS.contains(StateInfo.blockName[s])) return false;
        if (g.inBox(x, y, z) && StateInfo.blockName[s].equals(StateInfo.blockName[g.tgt[g.idx(x, y, z)]])) return false;
        double ex = e.x - x - StateInfo.offsetX(s, x, z), ey = e.y - y - StateInfo.offsetY(s, x, z), ez = e.z - z - StateInfo.offsetZ(s, x, z);
        float[] b = Ray.outline(s);
        for (int k = 0; k < b.length; k += 6) if (ex > b[k] && ey > b[k + 1] && ez > b[k + 2] && ex < b[k + 3] && ey < b[k + 4] && ez < b[k + 5]) return true;
        return false;
    }
    int staleMob = -1, staleIdle; long staleEnd = -100000; public long staleGiveUps;
    void fight() {
        inFight = true;
        c.trackCrosshair(true);
        fights++;
        long t0 = ticks;
        int idle = 0;
        long attacks0 = attacksMade;
        long missed = c.attackMisses();
        int idleAtBlow = 0, waits = 0;   // (fightMiss) the time without a blow when the last one was struck; the ticks it waited
        boolean dropped = false;
        int lastTarget = -1;
        boolean carry = FIGHT_STALE && staleMob >= 0 && ticks - staleEnd < 200;
        boolean sneakWas = c.sneaking();
        if (Trace.sink != null) Trace.sink.event(ticks, "fight", cx(), cy(), cz(), "health " + c.health());
        try {
            c.releaseKeys();
            if (sneakWas) c.sneak(true);   // (keep a crouch held at an edge)
            holdSword(c.onGround() && !sneakWas);
            while (ticks - t0 < FIGHT_MAX && !c.dead()) {
                double[] hs = c.hostiles(CREEPER_R > 5 ? (int) Math.ceil(CREEPER_R + 1) : 6);
                if (backStep && runFromBlast(hs)) { idle = 0; tick(); continue; }
                if (backStep && breakOut(hs)) { idle = 0; tick(); continue; }
                if (FLURRY && backStep && flurry(hs)) { idle = 0; keepAway(hs); tick(); continue; }
                var e = c.eye();
                if (fightMiss && c.attackMisses() > missed) { missed = c.attackMisses(); attacksMade--; idle += idleAtBlow + 1; idleAtBlow = 0; dropped = true; }
                int best = -1; double bd = 1e9;
                for (int k = 0; k < hs.length; k += 8) {
                    if (ignoredMob(hs, k) || !fightThreat(hs, k, e)) continue;
                    double d = mobDist(hs, k, e);
                    if (!clearTo(e, hs[k + 2], hs[k + 3] + hs[k + 6] * 0.6, hs[k + 4])) continue;
                    if (hs[k + 1] == mcb.game.MobKind.CREEPER) d -= 2;   // creepers first
                    if (d < bd) { bd = d; best = k; }
                }
                if (best < 0) break;
                // (MCB_FIGHTSTALE) back to the same mob soon after a fight with no hit: its no-attack time goes on
                if (carry && lastTarget < 0) { if ((int) hs[best] == staleMob) idle = staleIdle; }
                lastTarget = (int) hs[best];
                if ((int) hs[best] != aimId) {   // a new target: a new point to aim at, somewhere on its upper body
                    aimId = (int) hs[best];
                    aimDx = (fightRng.nextDouble() - 0.5) * 0.3; aimDz = (fightRng.nextDouble() - 0.5) * 0.3;
                    aimFy = 0.55 + fightRng.nextDouble() * 0.25;
                    attackWait = -1;
                }
                if (dropped && idle > 60) {   // (as below, where a mob the blows are aimed at never comes)
                    long[] v = fightIgnore.computeIfAbsent((int) hs[best], q -> new long[] {0, FIGHT_IGNORE / 2, 0});
                    v[1] = Math.min(v[1] * 2, 48000); v[0] = ticks + v[1]; v[2] = (long) (c.health() * 10);
                    fightGiveUps++;
                    staleMob = -2;
                    break;
                }
                if (fightMiss && idle < 10 && mobDist(hs, best, e) <= FIGHT_REACH && eyeInPlant(e)) {
                    c.clickAttack();
                    eyePlants++; idle++;
                    tick();
                    continue;
                }
                double hw = hs[best + 5] / 2;
                double tx = hs[best + 2] + aimDx * hs[best + 5], ty = hs[best + 3] + hs[best + 6] * aimFy, tz = hs[best + 4] + aimDz * hs[best + 5];
                turnToward(tx, ty, tz);
                double d = mobDist(hs, best, e);
                // attack only when the crosshair (the view ray after this turn) is on the mob within reach, nothing in front;
                // the client checks it again with the game's own pick and drops the click otherwise
                double t = viewHit(e, hs[best + 2] - hw, hs[best + 3], hs[best + 4] - hw, hs[best + 2] + hw, hs[best + 3] + hs[best + 6], hs[best + 4] + hw);
                boolean onIt = t >= 0 && t <= FIGHT_REACH && clearAlongView(e, t);
                if (d <= 2.95 && onIt && c.attackStrength() >= 0.95) {
                    // human-like timing: a few ticks' random wait after the cooldown is full, new for each swing
                    if (attackWait < 0) waits = attackWait = fightRng.nextInt(FIGHT_JITTER + 1);
                    if (attackWait-- == 0) {
                        if (swordItem >= 0 && heldItem() != swordItem) holdSword(false);
                        c.attackEntity((int) hs[best]);
                        attacksMade++;
                        idleAtBlow = idle + waits;
                        attackWait = -1;
                        idle = 0;
                    }
                } else if (++idle > (CREEPER_R > 0 && hs[best + 1] == mcb.game.MobKind.CREEPER && d > 2.95 ? CREEPER_WAIT : 60)) {   // (only an attack resets it: a mob the crosshair never gets onto is given up too)   // (it does not come closer): leave it alone for a while
                    long[] v = fightIgnore.computeIfAbsent((int) hs[best], q -> new long[] {0, FIGHT_IGNORE / 2, 0});
                    v[1] = Math.min(v[1] * 2, 48000); v[0] = ticks + v[1]; v[2] = (long) (c.health() * 10);
                    fightGiveUps++;
                    if (carry && (int) hs[best] == staleMob) staleGiveUps++;
                    staleMob = -2;   // (given up: the finally block clears the carry)
                    break;
                }
                if (chase) goAfter(hs, best);
                else if (backStep) keepAway(hs);
                tick();
            }
        } finally {
            if (FIGHT_STALE) {   // a fight with no attack against one mob: its idle time is carried to the next fight
                if (attacksMade == attacks0 && lastTarget >= 0 && staleMob != -2) { staleIdle = idle; staleMob = lastTarget; staleEnd = ticks; }
                else { staleMob = -1; staleIdle = 0; }
            }
            c.releaseKeys();
            c.trackCrosshair(false);
            aimId = -1; attackWait = -1;
            inFight = false;
            lastFightTicks = ticks - t0;
            fightTicks += ticks - t0;
            if (Trace.sink != null) Trace.sink.event(ticks, "fight_end", cx(), cy(), cz(), (ticks - t0) + " ticks, health " + c.health());
        }
    }

    // ------------------------------------------------------------------ (survival3) MCB_REPAIR: mending by bottles
    /** MCB_REPAIR (final mode: breakable mending tools): at the safe points of survivalCare, a carried tool worn past
     *  MCB_REPAIR_AT (0.75 of its durability) goes into the off hand (an inventory swap), the bot throws experience
     *  bottles at its feet until it is mended below 0.1 (or bottles run out), and the tool goes back. Mending gives the
     *  orbs' experience to a damaged mending item among the equipped ones: the worn tool in the off hand. */
    static final boolean TOOL_REPAIR = Sw.env("MCB_REPAIR") != null;
    static final double REPAIR_AT = Sw.envDouble("MCB_REPAIR_AT", 0.75);
    /** (survival) the experience bottle item id (set by the runner); -1 none. */
    public int bottleItem = -1;
    public static long repairs, bottlesThrown;

    void repairIfWorn() {
        if (bottleItem < 0 || count(bottleItem) == 0 || !c.onGround() || c.sneaking() || c.dead()) return;
        for (int i = 0; i < 36; i++) {
            int[] d = c.durability(i);
            if (d[1] <= 0 || d[0] < d[1] * REPAIR_AT) continue;
            if (c.inventorySlot(i).getItem() == bottleItem) continue;
            repair(i);
            return;
        }
    }

    void repair(int slot) {
        int item = c.inventorySlot(slot).getItem();
        int menu = slot < 9 ? 36 + slot : slot;   // the inventory screen: main 9..35, hotbar 36..44
        if (Trace.sink != null) Trace.sink.event(ticks, "repair", cx(), cy(), cz(), mcb.build.ItemInfo.name(item) + " " + c.durability(slot)[0] + "/" + c.durability(slot)[1]);
        c.releaseKeys();
        inventoryOpenByMe = true;
        c.openInventory(); tick();
        c.clickSlot(menu, 40, SlotClick.SWAP); tick();   // -> off hand
        c.closeScreen(); tick();
        inventoryOpenByMe = false;
        repairs++;
        try {
            if (!hold(bottleItem)) return;
            c.allowItemUse(true);
            c.look(c.yaw(), 90f);
            for (int n = 0; n < 200 && count(bottleItem) > 0 && !c.dead(); n++) {
                // (the tool is in the off hand: its durability is not in the 36 slots; stop after enough throws for it)
                c.clickUse(); bottlesThrown++;
                for (int w = 0; w < 4; w++) tick();
                if (offhandMended()) break;
            }
            for (int w = 0; w < 20; w++) tick();   // the last orbs
        } finally {
            c.allowItemUse(false);
            // back from the off hand into the slot it came from (empty now, or holding what took its place)
            inventoryOpenByMe = true;
            c.openInventory(); tick();
            c.clickSlot(menu, 40, SlotClick.SWAP); tick();
            c.closeScreen(); tick();
            inventoryOpenByMe = false;
        }
    }
    boolean offhandMended() { int[] d = c.durability(40); return d[1] <= 0 || d[0] <= d[1] * 0.1; }

    // ------------------------------------------------------------------ (survival3) MCB_TILL
    /** MCB_TILL: a farmland cell of the target that holds dirt, grass or a dirt path (dry farmland turns back to dirt by
     *  random ticks, and the bill has only so much farmland) is tilled with the kit hoe (a use click on its top face, air
     *  above) instead of being broken and replaced from stock. */
    static final boolean TILL = Sw.env("MCB_TILL") != null;
    public static long tills;
    static boolean[] tillT, tillW;
    static void tillTables() {
        int n = StateInfo.block.length; boolean[] a = new boolean[n], b = new boolean[n];
        for (int i = 0; i < n; i++) { String nm = StateInfo.name(i).replaceAll("\\[.*", ""); nm = nm.substring(nm.indexOf(':') + 1);
            a[i] = nm.equals("farmland"); b[i] = nm.equals("dirt") || nm.equals("grass_block") || nm.equals("dirt_path"); }
        tillT = a; tillW = b;
    }
    static int tillDirtState = -1;
    static int tillDirt() {
        if (tillDirtState < 0) tillDirtState = Math.max(0, StateInfo.defaultState("dirt"));
        return tillDirtState;
    }
    static boolean tillTarget(int t) { if (tillT == null) tillTables(); return tillT[t]; }
    static boolean tillable(int w) { if (tillT == null) tillTables(); return tillW[w]; }
    int hoeItem() { return tools != null && tools.length >= 4 && count(tools[3]) > 0 ? tools[3] : -1; }
    boolean till(int x, int y, int z) {
        if (g.get(x, y + 1, z) != 0) return false;
        for (int attempt = 0; attempt < 2; attempt++) {
            var e = c.eye();
            double dx = x + 0.5 - e.x, dy = y + 1 - e.y, dz = z + 0.5 - e.z;
            mcb.game.Hit hit = new mcb.game.Hit(x + 0.5, y + 1, z + 0.5, 1, x, y, z, false);
            if (Math.sqrt(dx * dx + dy * dy + dz * dz) > reach - 0.3 || dy > -0.2) {
                // (a stand for the hoe on the soil itself: asked for the air above it, as if to break that, no stand would ever do)
                planWork = tools[3];
                Stance st;
                try { st = planStance(x, y, z, spec(g.tgt[g.idx(x, y, z)]), true); } finally { planWork = ItemInfo.NONE; }
                if (st == null) return false;
                if (!goTo(st)) { badStand.add(g.idx(st.x, st.y, st.z)); continue; }
                if (!c.onGround()) settle();
                e = c.eye();
                hit = workHit(x, y, z, tools[3], g.tgt[g.idx(x, y, z)], e.x, e.y, e.z);
                if (hit == null) { badStand.add(g.idx(st.x, st.y, st.z)); continue; }
            }
            if (!hold(tools[3])) return false;
            lookAt(hit.px, hit.py, hit.pz);
            c.forceHit(hit);
            c.clickUse();
            tick(); tick();
            if (tillTarget(g.get(x, y, z))) { tills++; return true; }
        }
        return false;
    }

    // ------------------------------------------------------------------ (survival3) MCB_HARVEST
    /** MCB_HARVEST: when a build block that the ground round the site is made of (grass, dirt, sand, red sand, gravel,
     *  stone and its kinds, clay, podzol, mycelium, moss, snow, terracotta, sandstone ...) is out of stock in the
     *  inventory and the containers, the bot digs up to n of it from ground cells of the grid outside the box (two
     *  clear of it and of the containers), standing on each and breaking it underfoot with the silk-touch tool (the
     *  block drops itself; dirt from grass with the sword: no silk). As QUARRY, only those cells become breakable. */
    static final boolean HARVEST = Sw.env("MCB_HARVEST") != null;
    public static long harvests, harvested, harvestFails;
    final java.util.HashMap<Integer, Long> harvestNext = new java.util.HashMap<>();
    static final String[] HARVEST_NAMES = {"grass_block", "dirt", "coarse_dirt", "podzol", "mycelium", "sand", "red_sand", "gravel", "stone", "granite", "diorite", "andesite",
        "deepslate", "tuff", "calcite", "clay", "moss_block", "snow_block", "terracotta", "white_terracotta", "orange_terracotta", "yellow_terracotta", "brown_terracotta",
        "red_terracotta", "light_gray_terracotta", "sandstone", "red_sandstone", "mud", "packed_ice", "ice", "rooted_dirt", "netherrack", "cobblestone", "mossy_cobblestone"};
    boolean harvestable(int item) {
        for (String n : HARVEST_NAMES) { int st = StateInfo.defaultState(n); if (st > 0 && StateInfo.item[st] == item) return true; }
        return false;
    }
    @Override long harvestLoose(int item, int n) {
        long h0 = harvested;
        harvestingLoose = true;
        // (not through water, not near lava: the client mod would pause the job there. dryOnly: no search memory made for the usual footing)
        boolean dryWas = g.dryOnly, tripWas = g.trip;
        g.dryOnly = g.trip = true;
        try { harvest(item, n); } finally { harvestingLoose = false; g.dryOnly = dryWas; g.trip = tripWas; unreachable.clear(); }
        return harvested - h0;
    }
    private boolean harvestingLoose;
    /** (QUARRY_HILL) Ground to dig from above: not dug at in vain before, not the bot's own, room to stand on it, something
     *  solid under it, no water or lava that could run in, no supply container near. */
    private boolean looseGround(int x, int y, int z) {
        int i = g.idx(x, y, z);
        if (quarryBad.contains(i) || scaffold.contains(i)) return false;
        for (int k = 1; k <= 2; k++) { int a = g.get(x, y + k, z); if (!StateInfo.walkThrough[a] || StateInfo.water[a] || StateInfo.lava[a] || StateInfo.climbable[a]) return false; }
        int under = g.get(x, y - 1, z);
        if (StateInfo.walkThrough[under]) return false;
        for (int d = 0; d < 4; d++) { int b = g.get(x + DXH[d], y, z + DZH[d]); if (StateInfo.water[b] || StateInfo.lava[b]) return false; }
        for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) for (int dy = -1; dy <= 3; dy++) if (isSupplyChest(x + dx, y + dy, z + dz)) return false;
        return true;
    }
    void harvest(int item, int n) {
        int grass = StateInfo.block[StateInfo.defaultState("grass_block")], dirtSt = StateInfo.defaultState("dirt");
        boolean dirtFromGrass = dirtSt > 0 && StateInfo.item[dirtSt] == item && (swordItem >= 0 || harvestingLoose);   // (no silk-touch tool on a client site: grass gives dirt)
        long t0 = ticks, h0 = harvested;
        harvests++;
        if (Trace.sink != null) Trace.sink.event(ticks, "harvest", cx(), cy(), cz(), mcb.build.ItemInfo.name(item));
        String old = enter("harvest");
        int bx = cx(), bz = cz(), callFails = 0;
        try {
            for (int round = 0; round < n + 8 && harvested - h0 < n && freeSlots() > 1 && !c.dead(); round++) {
                int best = -1; long bestD = Long.MAX_VALUE;
                for (int z = g.z0 + 1; z < g.z0 + g.nz - 1; z++) for (int x = g.x0 + 1; x < g.x0 + g.nx - 1; x++) {
                    if (x >= g.ox - 2 && x < g.ox + g.sx + 2 && z >= g.oz - 2 && z < g.oz + g.sz + 2) continue;
                    // the top solid cell of the column
                    for (int y = g.y0 + g.ny - 3; y > g.y0; y--) {
                        int w = g.cur[g.idx(x, y, z)];
                        if (w == 0 || StateInfo.walkThrough[w]) continue;
                        int i = g.idx(x, y, z);
                        if (harvestingLoose) {
                            // any ground with room to stand on it, under trees too; not over a hole, not beside water or lava
                            if ((StateInfo.item[w] == item || StateInfo.block[w] == grass) && looseGround(x, y, z)) {
                                long d = (long) Math.abs(x - bx) + Math.abs(z - bz) + 2L * Math.abs(y - cy());
                                if (d < bestD) { bestD = d; best = i; }
                            }
                            continue;
                        }
                        boolean kind = StateInfo.item[w] == item || (dirtFromGrass && StateInfo.block[w] == grass);
                        if (kind && !quarryBad.contains(i) && !scaffold.contains(i) && g.cur[g.idx(x, y + 1, z)] == 0 && g.cur[g.idx(x, y + 2, z)] == 0 && !StateInfo.gravity[g.cur[g.idx(x, y + 1, z)]]) {
                            boolean nearChest = false;
                            for (int dz = -2; dz <= 2 && !nearChest; dz++) for (int dx = -2; dx <= 2 && !nearChest; dx++) for (int dy = -1; dy <= 3 && !nearChest; dy++) nearChest = isSupplyChest(x + dx, y + dy, z + dz);
                            if (nearChest) quarryBad.add(i);
                            else { long d = (long) Math.abs(x - bx) + Math.abs(z - bz) + 2L * Math.abs(y - cy()); if (d < bestD) { bestD = d; best = i; } }
                        }
                        break;
                    }
                }
                if (best < 0) break;
                int x = g.xOf(best), y = g.yOf(best), z = g.zOf(best);
                boolean ok = false;
                int before = count(item);
                if (route(x, y + 1, z, 6000) && travel()) {
                    quarryAllow = best;
                    forceTool = StateInfo.item[g.cur[best]] == item ? -1 : swordItem;
                    try { ok = breakUnderfoot(x, y + 1, z, x, y, z); } finally { quarryAllow = -1; forceTool = -1; }
                    if (ok) { for (int t = 0; t < 10; t++) tick(); if (harvestingLoose) collectFresh(); else collectDrops(item); }
                }
                if (ok && count(item) > before) { harvested += count(item) - before; bx = x; bz = z; } else { harvestFails++; quarryBad.add(best); if (++callFails >= (harvestingLoose ? 8 : 4)) break; }
            }
        } finally { activity = old; }
        if (verbose) log("HARVEST " + mcb.build.ItemInfo.name(item) + ": " + (harvested - h0) + " in " + (ticks - t0) + " ticks");
    }

    void torchHere() {
        if (!c.onGround() || count(torchItem) == 0) return;
        int x = cx(), y = cy(), z = cz();
        if (g.inBox(x, y, z) || !g.in(x, y - 1, z) || g.get(x, y, z) != 0 || c.blockLight(x, y, z) >= 8) return;
        int f = g.get(x, y - 1, z);
        if (!StateInfo.fullCube[f] || scaffold.contains(g.idx(x, y - 1, z)) || isSupplyChest(x, y - 1, z) || StateInfo.interactive[f]) return;
        if (!hold(torchItem)) return;
        c.look(c.yaw(), 90f);
        c.forceHit(new mcb.game.Hit(x + 0.5, y, z + 0.5, 1, x, y - 1, z, false));
        c.clickUse();
        tick();
        if (g.get(x, y, z) != 0) torchesPlaced++;
    }

    /** A temporary (loose) block into cell (x,y,z) from where the bot stands; true if it went in. */
    boolean putTemp(int x, int y, int z) {
        if (g.get(x, y, z) != 0 || !hold(scaffoldItem)) return false;
        var e = c.eye();
        if (!findClick(x, y, z, scaffoldState, null, e.x, e.y, e.z, false, 63, click)) return false;
        c.look(click.yaw, click.pitch);
        if (click.forced) c.forceHit(new mcb.game.Hit(click.ax, click.ay, click.az, click.face, click.nx, click.ny, click.nz, false));
        c.clickUse();
        tick();
        if (g.get(x, y, z) == 0) { tick(); if (g.get(x, y, z) == 0) return false; }
        placed++;
        addScaffold(x, y, z);
        return true;
    }

    /** MCB_MOBREST, for a build that fights ({@link #meetCreepers}): it fights and shoots down no longer only between the cells. The wait for
     *  its health strikes back at what comes; an archer that shoots at it is gone for from the ground; and at health {@link #REST_HP} it rests from
     *  a route search too, not only before the next cell. On in a client world; =off: as before. */
    static final boolean MOBREST = Sw.env("MCB_MOBREST") != null;
    static final float REST_HP = 9;
    static final int CHARGE_TICKS = 400;
    private boolean resting;
    private long noChargeUntil;
    public static long charges, rests;
    private void goForArcher() {
        if (!MOBREST || !meetCreepers || !FIGHT || inFight || c.dead() || !c.onGround() || !rope.isEmpty() || ticks < noChargeUntil || c.health() >= 18
            || c.health() <= CHARGE_HP + 2 || swordItem < 0 && c.health() < CHARGE_HP_BARE || archer() == null) return;
        charges++;
        String why = charge(CHARGE_TICKS);
        chase = false;
        if (why != null) noChargeUntil = ticks + 200;
        if (Trace.sink != null) Trace.sink.event(ticks, "archer", cx(), cy(), cz(), why == null ? "went for it" : "went for it, broke off: " + why);
    }

    /** With a mob nearer than this it fights first and digs in after (dug in beside zombies, it died in the pit). */
    static final double DIG_CLEAR = 6;
    /** Nights are spent dug in, from dusk on, before the mobs are there (set by the runner, never in a peaceful world). Among mobs all night it was chased about
     *  and placed nothing, in netherite too, and waiting until one was in sight was too late (188b8444 and fbaaa74e among mobs). */
    public boolean hideAtNight;
    private long shelterAfter;
    public static long shelters, shelterTicks;
    /** Why the last look at a shelter ended as it did (tests). */
    public static String shelterSaid = "";
    /** Told once when it goes into its hole, when it is out again, and when it finds no place for one (the client says it in chat). */
    public java.util.function.Consumer<String> nightTold;
    private String nightLast = "";
    private void tellNight(String s) { if (nightTold != null && !s.equals(nightLast)) nightTold.accept(s); nightLast = s; }
    public String restState() { return "rope " + rope.size() + " fight " + inFight + " care " + inCare + " rest " + resting + " hole " + (hole != null) + " ground " + c.onGround() + " said " + shelterSaid; }
    private int inSight() {
        double[] hs = c.hostiles(16);
        var e = c.eye();
        int n = 0;
        for (int k = 0; k < hs.length; k += 8) if (Math.abs(hs[k + 3] - c.y()) <= 6 && clearTo(e, hs[k + 2], hs[k + 3] + hs[k + 6] * 0.6, hs[k + 4])) n++;
        return n;
    }

    /** (MOBREST) Night, or weak with a mob in sight: into a hole beside the build ({@link #shutIn}) until morning, or until it is well. */
    public static long stuckInHole;
    /** Dusk comes sooner for one that hides: down from a tall build and to its hole takes most of a minute (1a8623b3 was caught on the way). */
    private boolean hideTime() { if (!hideAtNight || nightOff) return false; long t = c.dayTime(); return night() || t >= 12000 && t < 23460; }
    private boolean shelter(boolean mayUndo) {
        if (!MOBREST || !meetCreepers || resting || inFight || undoingRope || goingOut || c.dead() || !c.onGround() || ticks < shelterAfter || !rope.isEmpty() && !mayUndo) return false;
        boolean weak = c.health() <= REST_HP;
        if (!weak && !hideTime()) return false;
        int n = inSight();
        if (!hideTime() && !(weak && n > 0)) return false;
        shelterAfter = ticks + 20;
        if (nearestMelee(c.hostiles(16), c.x(), c.z()) < DIG_CLEAR) { shelterSaid = "too near " + ticks; return false; }   // (the fight hook has them)
        shelterAfter = ticks + 100;
        if (!rope.isEmpty()) { resting = true; try { undoRope(); } finally { resting = false; } if (!rope.isEmpty() || !c.onGround() || c.dead()) { shelterSaid = "on its rope " + ticks; return false; } }
        int[] h = holeOutside(cx(), cy(), cz(), 24);
        // (from the middle of a wide build every spot within 24 lies under it: 1a8623b3 built on through the night)
        if (h == null) h = holeOutside(cx(), cy(), cz(), Math.max(g.nx, g.nz));
        if (h == null) { shelterSaid = "no place " + ticks; tellNight("found no place near to dig in: it builds on"); return false; }
        boolean care = inCare;
        resting = inCare = true;
        long t0 = ticks;
        String why = "no way to it";
        try {
            if (walkTo(h[0], h[1], h[2], 6000) || downTo(h)) {
                tellNight("digs in here " + (night() ? "until morning" : "to heal"));
                long[] in = {-1, 0};
                why = shutIn(() -> { if (in[0] < 0) in[0] = ticks; long day = c.dayTime();
                    if (night() || hideTime() || hideAtNight && (day >= 23460 || day < 600)) { in[1] = 0; return false; }   // (they burn from sunrise on: out at 23460 it met them all)
                    // (not up into those that wait at the edge: they burn, or lose it, in a minute or two)
                    if (c.hostilesNear(7) > 0 && (in[1] += 20) < 3600) return false;
                    return c.health() >= 18 || ticks - in[0] > 6000 || c.food() < 18 && !carriesFood(); });
            }
            // up again on blocks under its feet, which stay and fill the hole (from the bottom of it the clean-up found no way to anything and gave up
            // 1,264 temporary blocks at once: 188b8444 among mobs)
            for (int t = 0; t < 12 && !c.dead() && cx() == h[0] && cz() == h[2] && cy() < h[1]; t++) {
                int y = cy();
                if (lidState() >= 0) { scaffoldState = lidState(); scaffoldItem = StateInfo.item[scaffoldState]; }
                if (g.get(h[0], y + 2, h[2]) != 0) { var e = c.eye(); if (findBreak(h[0], y + 2, h[2], e.x, e.y, e.z, click)) breakBlock(h[0], y + 2, h[2], click.ax, click.ay, click.az, 120); }
                if (pillar(h[0], y, h[2])) scaffold.remove(g.idx(h[0], y, h[2]));
                else if (!fightHook()) tick();
            }
            if (!c.dead() && cy() < h[1]) stuckInHole++;
        } finally { resting = false; inCare = care; }
        shelterSaid = (why == null ? "done " : why + " ") + ticks;
        tellNight(why == null ? "out of its hole again: goes on" : "could not dig in (" + why + "): it builds on");
        if (why == null) { shelters++; shelterTicks += ticks - t0; shelterAfter = ticks; }
        if (Trace.sink != null) Trace.sink.event(ticks, "shelter", h[0], h[1], h[2], why == null ? (ticks - t0) + " ticks" : why);
        return why == null;
    }

    /** No way on foot (30 blocks up on a tall build: 1a8623b3 stayed there all night): with temporary blocks, as to a chest, or down on them first. */
    private boolean downTo(int[] h) {
        for (int k = 0; k < 4 && !c.dead(); k++) {
            if (search(h[0], h[1], h[2], 60000) && travel() || cx() == h[0] && cy() == h[1] && cz() == h[2]) return true;
            if (!downNow()) return walkTo(h[0], h[1], h[2], 20000);
        }
        return false;
    }
    private boolean byContainer(int x, int z) { for (var st : site.stock) if (Math.abs(st.chestX - x) <= 2 && Math.abs(st.chestZ - z) <= 2) return true; return false; }
    /** As {@link #holeNear}, outside the build and a block off it and off the containers. */
    private int[] holeOutside(int x, int y, int z, int r) {
        int[] best = null;
        int bd = Integer.MAX_VALUE;
        boolean lid = lidState() >= 0;
        for (int dy = Math.min(-4, g.oy - 1 - y); dy <= 2; dy++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            int d = dx * dx + dz * dz + 3 * dy * dy, hx = x + dx, hy = y + dy, hz = z + dz;
            if (d >= bd || hx >= g.ox - 1 && hx <= g.ox + g.sx && hz >= g.oz - 1 && hz <= g.oz + g.sz || !g.in(hx, hy, hz) || !g.passable(hx, hy, hz) || !g.passable(hx, hy + 1, hz)) continue;
            if (byContainer(hx, hz) || holeProblem(hx, hy, hz, lid) != null) continue;
            bd = d;
            best = new int[] {hx, hy, hz};
        }
        return best;
    }

    private boolean onMap(double x, double z) { int bx = (int) Math.floor(x), bz = (int) Math.floor(z); return bx > g.x0 && bz > g.z0 && bx < g.x0 + g.nx - 1 && bz < g.z0 + g.nz - 1; }
    private long offMapAfter;
    public static long offMap;
    /** (MOBREST) Driven off its map (a blow, a blast it ran from), it plans nothing: straight back, over ground it can step on, round what stands in the way. */
    private void backOnMap() {
        if (!MOBREST || !meetCreepers || inFight || resting || goingOut || c.dead() || !c.onGround() || onMap(c.x(), c.z()) || ticks < offMapAfter) return;
        offMap++;
        double tx = Math.max(g.x0 + 3, Math.min(g.x0 + g.nx - 4, c.x())), tz = Math.max(g.z0 + 3, Math.min(g.z0 + g.nz - 4, c.z()));
        int turn = 0;
        for (int t = 0; t < 1200 && !c.dead() && Math.hypot(tx + 0.5 - c.x(), tz + 0.5 - c.z()) > 1; t++) {
            if (fightFooting() && fightHook()) continue;
            int go = 0;
            float yaw = 0;
            for (int k = 0; k < 7 && go == 0; k++) {
                yaw = yawTo(tx + 0.5 - c.x(), tz + 0.5 - c.z()) + (turn >= 0 ? 1 : -1) * (k % 2 == 0 ? 1 : -1) * ((k + 1) / 2) * 35f;
                double r = Math.toRadians(yaw);
                go = stepTo(c.x() - Math.sin(r) * 0.8, c.z() + Math.cos(r) * 0.8);
            }
            if (go == 0) { c.releaseKeys(); break; }
            c.look(yaw, 0);
            c.keys(true, false, false, false, go == 2 && c.onGround(), false, true);
            tick();
        }
        c.releaseKeys();
        settle();
        offMapAfter = ticks + 40;
    }

    @Override void guardHealth() {
        backOnMap();
        shelter(true);
        if (FIGHT && fightFooting()) { meetCreeper(); fightHook(); goForArcher(); }
        if (EAT || SLEEP || HUTNIGHT || TORCHES || TOOL_REPAIR) survivalCare();
        if (Nav.SNOW_DIG && !c.dead()) snowEscape();
        if (c.health() >= 10 || c.dead()) return;
        retreats++;
        if (verbose && retreats <= 5) log("hurt (health " + c.health() + "): stepping aside to recover");
        if (!rope.isEmpty()) undoRope();
        int bx = cx(), by = cy(), bz = cz();
        if (!safeSpot(bx, by, bz)) {
            int best = -1, bestD = Integer.MAX_VALUE;
            for (int dy = -3; dy <= 3; dy++) for (int dz = -8; dz <= 8; dz++) for (int dx = -8; dx <= 8; dx++) {
                int x = bx + dx, y = by + dy, z = bz + dz;
                if (!g.in(x, y, z) || !safeSpot(x, y, z)) continue;
                int d = Math.abs(dx) + Math.abs(dz) + 2 * Math.abs(dy);
                if (d < bestD && (d < 6 || tryCount++ < 40) && search(x, y, z, 800) && nav.scaffoldMoves == 0 && nav.towerMoves == 0) { bestD = d; best = g.idx(x, y, z); }
            }
            tryCount = 0;
            if (best >= 0 && search(g.xOf(best), g.yOf(best), g.zOf(best), 800)) travel();
        }
        // MAGMA_SNEAK (revision "magmasneak"): no safe spot was reached and the bot still stands on the hot floor - crouch while
        // it waits (a sneaking player takes no harm from magma) instead of standing on it until the wait kills it
        boolean crouch = !holdSneak && (StateInfo.hot[g.get(cx(), cy() - 1, cz())] || StateInfo.hot[g.get(cx(), cy(), cz())]);
        if (crouch) c.keys(false, false, false, false, false, true, false);
        // (a gathered build in a survival launch eats what it has, and does not wait for healing that cannot come: food under 18 and nothing
        // to eat, it stood 500 ticks here, again at every call)
        for (int n = 0; n < 500 && c.health() < 18 && !c.dead() && !(meetCreepers && c.food() < 18 && !carriesFood()); n++) {
            if (MOBREST && meetCreepers && fightFooting() && fightHook()) { c.releaseKeys(); goForArcher(); }
            if (meetCreepers && n % 40 == 0) careMeal();
            tick();
        }
        if (crouch) c.releaseKeys();
    }

    private int tryCount;
    private boolean carriesFood() {
        for (int i = 0; i < 36; i++) { Stack q = c.inventorySlot(i); if (!q.isEmpty() && foods.contains(q.getItem())) return true; }
        return false;
    }

    boolean safeSpot(int x, int y, int z) {
        if (g.stand16(x, y, z) < 0) return false;
        int below = g.get(x, y - 1, z);
        return !StateInfo.hot[below] && !StateInfo.hot[g.get(x, y, z)];
    }

    static final boolean PARANOID = System.getenv("MCB_PARANOID") != null;
    int paranoidLogs;

    int surroundings(int i) {
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i), h = 17;
        // (temporary blocks do not count as a change worth another try)
        for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            int nx = x + dx, ny = y + dy, nz = z + dz;
            h = h * 31 + (g.in(nx, ny, nz) && scaffold.contains(g.idx(nx, ny, nz)) ? 0 : g.get(nx, ny, nz));
        }
        return h;
    }

    int doCell(int i) {
        if (Trace.sink != null) Trace.sink.target(ticks, g.xOf(i), g.yOf(i), g.zOf(i));
        if (!Trace2.ON) return doCellT(i);
        long t0 = ticks;
        int r = doCellT(i);
        Trace2.cell(this, 'A', i, (int) Math.min(Integer.MAX_VALUE, (ticks - t0) * 16 + (r & 15)));   // (huge: Trace2) code = ticks*16 + result
        if (r != PLACED) Trace2.fail(this, i, (int) Math.min(Integer.MAX_VALUE, ticks - t0), r == SKIP ? "skip" : deferWhy);
        return r;
    }

    int doCellT(int i) {
        int r, was = cellNow;
        cellNow = i;
        try { r = doCell0(i); }
        finally { cellNow = was; if (g.dryOnly) { g.dryOnly = false; unreachable.clear(); } }   // (not reached dry: other cells may still ask)
        // (TOOLWORK) the dirt went in but the tool could not be used on it from where it was placed (out of reach): a stance
        // for the use now, before the column goes on (a cell left as dirt here waited for good: no change around it)
        if (r == PLACED && TOOLWORK && g.tgt[i] != 0) {
            Spec sp = spec(g.tgt[i]);
            int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
            if (sp.tool != 0 && !matches(g.get(x, y, z), g.tgt[i]) && workable(g.get(x, y, z), g.tgt[i], sp) && !workSoil(x, y, z, g.tgt[i], sp, true)) {
                deferWhy = workToolItem(sp.tool) == ItemInfo.NONE ? "no " + (sp.tool == 4 ? "hoe" : "shovel") : "tool use failed";
                r = DEFER;
                deferred.add(i);   // (to the end of the queue at once: tried again there, from a stance, then skipped)
            }
        }
        if (r == PLACED) cellsPlaced++;
        if (Trace.sink != null) Trace.sink.cellResult(ticks, g.xOf(i), g.yOf(i), g.zOf(i), r, r == PLACED ? "" : r == SKIP ? lastSkipWhy : deferWhy);
        return r;
    }

    /** Cells put off because the last block for them lies on the ground (at most twice each: it may never be reached). */
    final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap lostDefers = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
    /** (QUARRY_HILL) An item of this kind lies near: the bot looks for it before the player is asked for more. */
    boolean lostNearby(int item) {
        if (!OWN_DROPS) {   // (with it the caller has just looked)
            lastCollect = Math.min(lastCollect, ticks - 100);
            if (collectDrops(item) && count(item) > 0) return true;
        }
        int[] li = c.lyingItems(24);
        for (int k = 0; k + 4 < li.length; k += 5) if (li[k + 3] == item && g.in(li[k], li[k + 1], li[k + 2])) return true;
        return false;
    }

    /**
     * (the client mod) No temporary blocks carried, and none in the containers or no way to them: without them every cell
     * that needs a pillar, a bridge or a stand is skipped, one after another, the clean-up cannot reach what stands high,
     * and the build ends short with nothing said. The owner is asked ({@link #shortage}), once each time they run out.
     * A run with no one to ask (shortage null) goes on as it always did; the check itself changes nothing.
     */
    void askForLoose(int y) {
        if (shortage == null) return;
        switchLoose();
        boolean out = count(scaffoldItem) == 0 && (stranded || inDepot(scaffoldItem) == 0);
        if (!out) { looseAsked = false; if (count(scaffoldItem) >= 12 || looseInStock()) lowAsked = false; return; }
        if (looseAsked) return;
        if (quarryHill() && quarryCheck(0)) { checkScaffold(); return; }
        looseAsked = true;
        looseOut++;
        if (Trace.sink != null) Trace.sink.event(ticks, "out_of_temp", Trace.NO, 0, 0, "no loose blocks carried or in the containers");
        if (shortage.test(scaffoldItem)) { survey(); restock(y); checkScaffold(); }
    }

    /** The clean-up needs temporary blocks too (to climb to what stands high): asked for first when there are none. */
    @Override void cleanup() {
        if (!scaffold.isEmpty()) askForLoose(cy());
        long eT0 = ticks, eS0 = scaffoldPlaced; int eSt = scaffold.size();
        super.cleanup();
        if (mainDone) {
            egCleanCalls++; egCleanTicks += ticks - eT0; egCleanScaf += scaffoldPlaced - eS0;
            if (egCleanCalls == 1) { egClean1T = ticks - eT0; egClean1S = scaffoldPlaced - eS0; egClean1St = eSt; } else egCleanRestSt += eSt;
            if (eSt == 0) egCleanEmpty++;
        }
    }

    /** ROPE_FAR: target cells placed, the target cells of the build, and whether the build was found behind its pace. */
    long cellsPlaced, cellsTotal = -1;
    @Override long cellsDone() { return cellsPlaced; }
    @Override long cellsInAll() {
        if (cellsTotal < 0) { long n = 0; for (int t : g.tgt) if (t != 0) n++; cellsTotal = n; }
        return cellsTotal;
    }
    boolean behind;

    /** CLIENT_PACE (client sites): a client site has no tick budget (maxTicks unbounded), so the pace-gated speed-ups
     *  (ROPE_FAR, WALK_WAY, COVER_TOUR, NEAR_CLEAN, TOWER_SERVE, HUNG_BACK) never came on there. A client build counts as
     *  behind its pace from the start.
     *
     *  <p>DEPOT_PACE: a depot build of at least DEPOT_PACE_MIN target cells counts as
     *  behind its pace from the start, as client builds do (CLIENT_PACE), so the pace-gated speed-ups (cover tour, far
     *  rope, walk-way wings, near clean ...) are on throughout. Full tier: ticks -20%; on the builds under 1000 cells
     *  the few ticks won came with lost builds (6be96f44, 012c962d), hence the floor. */
    static final long DEPOT_PACE_MIN = Long.parseLong(System.getenv().getOrDefault("MCB_DEPOT_PACE_MIN", "1000"));

    /** ROPE_LITTER (depot builds; MCB_ROPE_LITTER=<n>, default 64, -1 turns it off): far rope (Scaffolds, ROPE_FAR)
     *  leaves the bot's way standing when the build is behind its pace. With DEPOT_PACE that is every big depot build,
     *  and the pieces left standing pile up (02dc970d: 2,822 orphaned, ticks 0.88M -> 2.16M). So while the bot takes a
     *  rope in (undoRope, main pass), the build does not count as behind its pace once more than n of the bot's loose
     *  blocks (not columns, not the rope itself) already stand: the bot walks back for its rope as before. Done here,
     *  around undoRope, so that P's Scaffolds stays as it is; in undoRope's main-pass part behindPace() is asked only
     *  by ROPE_FAR. Full tier: 284 = 284, ticks -4.0%, 02dc970d 2.16M -> 1.01M. */
    static final int ROPE_LITTER = Integer.parseInt(System.getenv().getOrDefault("MCB_ROPE_LITTER", "64"));
    private boolean undoingRope;
    public long litterRefused;
    @Override void undoRope() {
        boolean was = undoingRope;
        undoingRope = true;
        try { super.undoRope(); } finally { undoingRope = was; }
    }
    private boolean ropeLitterHigh() {
        if (ROPE_LITTER < 0 || !depot || cleaning || mainDone) return false;
        int n = -rope.size();
        for (var it = scaffold.iterator(); it.hasNext(); ) { int i = it.nextInt(); if (!StateInfo.scaffolding[g.cur[i]]) n++; }
        if (n <= ROPE_LITTER) return false;
        litterRefused++;
        return true;
    }

    /** ROPE_FAR: is the build behind its pace - at the rate so far, would placing every target cell alone take more
     *  than 60 % of the ticks allowed? Asked once 2 % of the cells (300 at least) stand; a build found behind stays so. */
    boolean behindPace() {
        if (undoingRope && ropeLitterHigh()) return false;
        if (behind) return true;
        if (cellsTotal < 0) { long n = 0; for (int t : g.tgt) if (t != 0) n++; cellsTotal = n; }
        if (!depot) return behind = true;
        if (depot && cellsTotal >= DEPOT_PACE_MIN) return behind = true;
        if (cellsPlaced < Math.max(300, cellsTotal / 50)) return false;
        behind = (double) ticks * cellsTotal / cellsPlaced > maxTicks * 0.60;
        return behind;
    }

    /** GATE_PLACE: an open fence gate is placed with the facing its target has (a
     *  closed gate takes the facing of the look that places it), not merely along the right axis. Opening a gate that
     *  faces the target's way takes a click from any side but its back; one placed the other way round needs a click
     *  looking the target's way, which against a wall no stand gives (decor-loss: gates-corridor, 4 of 8 gates shut and
     *  backwards, in `blocked` silently). Tried from the usual stances, then from the fine search of placeClose
     *  (spots off the middle of a block: on the stairs beside a gate against a wall, at the wall side, looking down past
     *  the gate's far edge); otherwise the cell waits for the end, and then goes in either way round as before. */
    public long gateStrictPlaced, gateClose, gateLooseFallback;

    /** For a cell already begun (an empty pot, half a double slab): none carried of the item its further clicks need - from a box carried, from the
     *  containers, from the ground, or the owner is asked, as doCell0 does before the first click. True if it is carried now. */
    boolean fetchMore(int item, int y) {
        if (count(item) == 0 && shulkerOn()) unpack(item);
        if (count(item) == 0) cheatGive(item);
        if (count(item) == 0 && !stranded && inDepot(item) > 0) { mustFetch = item; restock(y); mustFetch = ItemInfo.NONE; }
        if (count(item) == 0 && !stranded) { lastCollect = Math.min(lastCollect, ticks - 100); collectDrops(item); }
        if (count(item) == 0 && !stranded && inDepot(item) == 0 && shortage != null && shortage.test(item)) {
            survey();
            mustFetch = item; restock(y); mustFetch = ItemInfo.NONE;
        }
        return count(item) > 0;
    }

    /** (survival) MCB_CELLCLEAR: a target cell held by another block that can be broken by hand in reasonable time
     *  (natural terrain the box clearing left: powder snow it could not reach, terrain uncovered later) is cleared from a
     *  stance and then placed, instead of being skipped as "occupied by another block". */
    static final boolean CELL_CLEAR = Sw.env("MCB_CELLCLEAR") != null;
    public long cellCleared;
    boolean cellClearable(int i, int w) {
        if (StateInfo.fluid[w] || StateInfo.technical[w] || StateInfo.secondary[w]) return false;
        if (clearAllowed != null && !clearAllowed.test(i)) return false;   // (what the clear before the build spares stays: the player's supply chests, what the preview says it leaves)
        float h = StateInfo.destroyTime[w];
        return h >= 0 && h <= 3.0f;
    }

    /** Set by doCell0 when it put the cell off for want of something still to be built (MCB_MULTIFACE: what holds a face; MCB_MUSHROOM: shade): to the end of
     *  the queue at once, the column goes on (the block above may be the one); a block placed beside it, and the passes at the end, take it up again. */
    boolean waitsForMore;

    /** (MCB_MULTIFACE) The plant in the cell has some of its faces: the others that can go on now; what becomes of the cell. */
    int moreFaces(int i, int x, int y, int z, int t, Spec sp) {
        if (openFaces(x, y, z, t, sp) != 0) {
            if (count(sp.item) == 0 && !stranded && inDepot(sp.item) > 0) { mustFetch = sp.item; restock(y); mustFetch = ItemInfo.NONE; }
            if (topUp(x, y, z, t, sp)) return PLACED;
            if (openFaces(x, y, z, t, sp) != 0) { deferWhy = "top-up failed"; return DEFER; }
        }
        if (faceToCome(x, y, z, t)) { deferWhy = "a face waits for what holds it"; waitsForMore = true; return DEFER; }
        skip(i, "nothing holds one of its faces");
        return SKIP;
    }

    /** MCB_MUSHROOM: a mushroom cell waits, without a search for a stand, until the game lets one stand there (shade from the build itself comes later). */
    static final boolean MUSHROOM = Sw.env("MCB_MUSHROOM") != null;
    /** (MCB_MUSHROOM) Would the game let the item's block stand on the block under the cell now (a mushroom: the light)? */
    boolean goesOnFloor(int x, int y, int z, Spec sp) {
        return oracle.predict(sp.item, new mcb.game.Hit(x + 0.5, y, z + 0.5, mcb.game.Hit.UP, x, y - 1, z, false), 0, 90, false) != 0 && oracle.placedX == x && oracle.placedY == y && oracle.placedZ == z;
    }

    int doCell0(int i) {
        waitsForMore = false;
        if (WATCH != null && g.xOf(i) - g.ox == WATCH[0] && g.yOf(i) - g.oy == WATCH[1] && g.zOf(i) - g.oz == WATCH[2]) log("WATCH doCell: waitsForDoor=" + waitsForDoor(i) + " acceptTraps=" + acceptTraps + " deferred=" + deferred.contains(i));
        if (waitsForDoor(i)) { deferWhy = "door order"; return DEFER; }
        if (waitsForWater(i)) { caneWaited.add(i); deferWhy = NO_WATER; return DEFER; }   // (MCB_CANEWAIT)
        checkScaffold();
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
        reclaimLoose(); collectDrops();
        askForLoose(y);
        int t = g.tgt[i];
        Spec sp = spec(t);
        if (!sp.placeable && !(TILL && tillTarget(t) && hoeItem() >= 0)) { skip(i, "cannot be placed by hand: " + StateInfo.descriptionId[t].replace("block.minecraft.", "")); return SKIP; }
        if (MUSHROOM && StateInfo.mushroom(t) && g.cur[i] == 0 && !goesOnFloor(x, y, z, sp)) { deferWhy = "too light for a mushroom, or no solid block under it"; waitsForMore = true; return DEFER; }
        // FLOOD_SEAL: water in the cell under a cell of the bottom layer (a dip below the floor the water ran into) is
        // filled with a loose block first: the bottom layer needs a face there, and the bot a floor (it stays: outside the box)
        if (FLOOD_SEAL && y == g.oy && g.in(x, y - 1, z) && StateInfo.water[g.get(x, y - 1, z)] && count(scaffoldItem) > 0 && fillTried.add(g.idx(x, y - 1, z))) {
            // (the ground changed: a way to the chests may be there now)
            if (attempt(x, y - 1, z, scaffoldState, spec(scaffoldState), false) == PLACED) { floodFills++; stranded = false; if (verbose) log("flood fill " + rel(x, y - 1, z)); }
            else floodFillFails++;
        }
        int w = g.cur[i];
        if (w != 0 && sp.content != ItemInfo.NONE && w == sp.first && !fetchMore(sp.content, y) && stranded) { deferWhy = "stranded"; return DEFER; }   // (a pot whose plant is not carried)
        if (w != 0 && sp.multi && StateInfo.block[w] == StateInfo.block[t] && !scaffold.contains(i)) fetchMore(sp.item, y);   // (the rest of a double slab, of snow layers ...)
        if (w != 0 && !placeInto(w)) {
            if (scaffold.contains(i)) { long kept = keptForExit; if (!removeScaffold(i)) { if (keptForExit > kept) { deferWhy = "own way out stands in the cell"; return DEFER; } skip(i, "scaffold in the way"); if (!depot) skipScaffold.add(i); return SKIP; } }
            else if (StateInfo.manyFaces(t) && StateInfo.block[w] == StateInfo.block[t] && (StateInfo.faces[w] & ~StateInfo.faces[t]) == 0) return moreFaces(i, x, y, z, t, sp);
            else if (sp.multi && !StateInfo.manyFaces(t) && StateInfo.block[w] == StateInfo.block[t]) { deferWhy = "top-up failed"; return topUp(x, y, z, t, sp) ? PLACED : DEFER; }
            else if (sp.content != ItemInfo.NONE && w == sp.first) { fillPot(x, y, z, t, sp); if (matches(g.get(x, y, z), t)) return PLACED; skip(i, "pot could not be filled"); return SKIP; }
            else if (sp.tool != 0 && workable(w, t, sp)) {
                // (TOOLWORK) dirt where farmland / a dirt path goes: the hoe / shovel on it
                if (workSoil(x, y, z, t, sp, true)) return PLACED;
                if (workToolItem(sp.tool) == ItemInfo.NONE && fetchWorkTool(sp.tool, y) && workSoil(x, y, z, t, sp, true)) return PLACED;
                // (the client: a worn-out one is asked for as a block is)
                if (workToolItem(sp.tool) == ItemInfo.NONE && !stranded && shortage != null && shortage.test(ItemInfo.byName(sp.tool == 4 ? "stone_hoe" : "stone_shovel")) && workSoil(x, y, z, t, sp, true)) return PLACED;
                if (workToolItem(sp.tool) == ItemInfo.NONE) { deferWhy = "no " + (sp.tool == 4 ? "hoe" : "shovel"); return DEFER; }
                // something on top (the game wants air there): the bot's own scaffolding / a temporary block goes away
                // later, so the cell waits; only the target's own block above makes it final
                if (g.in(x, y + 1, z)) {
                    int above = g.get(x, y + 1, z), ta = g.tgt[g.idx(x, y + 1, z)];
                    if (above != 0 && !StateInfo.air[above] && !(ta != 0 && matches(above, ta))) { deferWhy = "something on top of the soil"; return DEFER; }
                }
                skip(i, g.passable(x, y + 1, z) ? "could not be worked with the " + (sp.tool == 4 ? "hoe" : "shovel") : "covered: no tool use on it"); return SKIP;
            }
            else if (StateInfo.loose[w] == StateInfo.loose[t]) {
                // there, but not set the way it should be (a door that should stand open, a repeater's delay ...)
                for (int attempt = 0; attempt < 4 && !matches(g.get(x, y, z), t); attempt++) {
                    if (!c.onGround()) settle();
                    if (!aimGate(x, y, z, t)) {
                        Stance st;
                        aimDirs = gateDirs(g.get(x, y, z), t);
                        try { st = planStance(x, y, z, null, true); } finally { aimDirs = 0xF; }
                        if (TRACE && verbose && failLogs++ < 300) log("adjust stance for " + rel(x, y, z) + " " + StateInfo.name(g.get(x, y, z)) + ": " + (st == null ? "none" : rel(st.x, st.y, st.z)) + " | standable=" + dbgStand + " clickOk=" + dbgClick + " navOk=" + dbgNav + " pillarCols=" + dbgPillar + " pillarClick=" + dbgPillarClick);
                        if (st == null || !goTo(st)) break;
                        if (!aimGate(x, y, z, t)) { badStand.add(g.idx(st.x, st.y, st.z)); continue; }
                    }
                    adjust(x, y, z, t);
                }
                if (matches(g.get(x, y, z), t)) return PLACED;
                skip(i, "could not be set right"); return SKIP;
            }
            else if (TILL && tillTarget(t) && tillable(w) && hoeItem() >= 0) {
                // (survival3) MCB_TILL: farmland that dried back to dirt (or grass in a farmland cell): the hoe on its top
                if (till(x, y, z) && matches(g.get(x, y, z), t)) return PLACED;
                if (StateInfo.block[g.get(x, y, z)] == StateInfo.block[t]) return PLACED;   // (moisture differs only)
                if (CELL_CLEAR && cellClearable(i, w) && clearCell(i) && g.cur[i] == 0) { cellCleared++; }
                else { skip(i, "could not till"); return SKIP; }
            }
            else if (CELL_CLEAR && cellClearable(i, w) && clearCell(i) && g.cur[i] == 0) { cellCleared++; }   // (cleared: placed below)
            else { skip(i, "occupied by another block"); return SKIP; }
        }
        int looseNow = looseCarried();
        if (looseNow < Tune.RS_LOW && !stranded && !looseInStock()) askLow();
        if (count(sp.item) == 0 && shulkerOn()) {
            unpack(sp.item);   // (huge round 2: SHULKER)
            // (logistics) no spot for a box here even after looking for a stand with one within 6: a trip, as before (a
            // deferral instead made the picker spin through every nearby cell of a boxed kind without a tick passing)
        }
        if (count(sp.item) == 0) cheatGive(sp.item);   // (huge: all-kinds cheat)
        if (count(sp.item) == 0 || (looseNow < Tune.RS_LOW && !stranded && looseInStock())) {
            // cut off from the chests a moment ago: this cell waits; the way there is tried again later
            // (FLOOD_SEAL: stuck in water - drained, the way is tried again at once)
            if (FLOOD_SEAL && stranded && count(sp.item) == 0 && ticks - lastUnstrand > 200) { lastUnstrand = ticks; unstrand(); }
            if (stranded && count(sp.item) == 0 && ticks - strandedTick < Tune.STRAND_WAIT) { deferWhy = "stranded"; return DEFER; }
            mustFetch = sp.item;
            if (verbose) log("restock wanted: " + (shulkerOn() ? boxSummary() + " " : "") + (count(sp.item) == 0 ? "no " + sp.item : "loose blocks low (" + count(scaffoldItem) + "/" + looseNow + ")") + " placed=" + placed + " for " + rel(x, y, z) + " free=" + freeSlots() + (shulkerOn() && freeSlots() == 0 ? " inv " + inventorySummary() : ""));
            // (survmid) MCB_OOSMEMO: a trip for this item already came back empty, and the bot's own picture of the chests
            // still shows none: no trip again (the null's runaways: one wasted trip per remaining cell of a used-up kind)
            boolean oosKnown = OOS_MEMO && count(sp.item) == 0 && oosTried.contains(sp.item) && inDepot(sp.item) == 0;
            if (oosKnown) { oosMemoSkips++; if (Trace.sink != null && oosMemoSkips <= 50) Trace.sink.event(ticks, "oos_memo", x, y, z, ItemInfo.name(sp.item) + ": known out, no trip"); }
            else { fetchCell = i; try { restock(y); } finally { fetchCell = -1; } }
            if (OOS_MEMO && count(sp.item) == 0 && !stranded && !oosKnown) oosTried.add(sp.item);
            mustFetch = ItemInfo.NONE;
            // (logistics) the chests had none left because the boxes hold it all: unpack it here at the chests
            if (count(sp.item) == 0 && shulkerOn() && boxSlotWith(sp.item) >= 0) { unpack(sp.item); boxAtDepot++; }
            // (the client mod) nothing of it in the containers any more: the owner is asked for more (the build waits), then
            // the containers are read again
            // (first what the bot itself broke and what lies about: seen waiting for a slab that lay on its own roof)
            if (OWN_DROPS && count(sp.item) == 0 && !stranded && inDepot(sp.item) == 0 && shortage != null) { lastCollect = Math.min(lastCollect, ticks - 100); collectDrops(sp.item); }
            // - but first, one that lies about is looked for: broken again up on the build it fell to the ground. Out of reach
            // from here, its cell waits for the later passes, when the bot is down there (twice at most)
            if (count(sp.item) == 0 && !stranded && inDepot(sp.item) == 0 && shortage != null && quarryHill() && lostNearby(sp.item) && count(sp.item) == 0
                && lostDefers.merge(i, 1, Integer::sum) <= 2) { deferWhy = "its block lies on the ground"; return DEFER; }
            if (count(sp.item) == 0 && !stranded && inDepot(sp.item) == 0 && shortage != null && shortage.test(sp.item)) {
                survey();
                mustFetch = sp.item;
                restock(y);
                mustFetch = ItemInfo.NONE;
            }
            if (count(sp.item) == 0 && !stranded) { lastCollect = Math.min(lastCollect, ticks - 100); collectDrops(sp.item); }
            // (survival3) MCB_HARVEST: a natural block the build needs, out of stock everywhere: dug from the ground round the site
            if (HARVEST && count(sp.item) == 0 && !stranded && inDepot(sp.item) == 0 && harvestable(sp.item) && ticks >= harvestNext.getOrDefault(sp.item, 0L)) {
                long h0 = harvested;
                harvest(sp.item, 24);
                if (harvested == h0) harvestNext.put(sp.item, ticks + 6000);   // (nothing to be had: not again for a while)
            }
            // (logistics) a box holds it but neither a spot for the box nor the chests could be had from here: the cell
            // waits (once) rather than being given up
            if (count(sp.item) == 0 && shulkerOn() && boxSlotWith(sp.item) >= 0 && boxDefers.merge(i, 1, Integer::sum) <= 1) { boxDeferred++; deferWhy = "box: no spot, no way to the chests"; return DEFER; }
            if (STRAND_HOLD && count(sp.item) == 0 && stranded) {
                if (strandHold(y) && count(sp.item) == 0) { mustFetch = sp.item; restock(y); mustFetch = ItemInfo.NONE; }
                if (count(sp.item) == 0 && stranded) { deferWhy = "stranded (held)"; return DEFER; }
            }
            if (count(sp.item) == 0) {
                if (verbose) { int inStock = 0, entries = 0; for (Site.Stock st : stock) if (st.item == sp.item) { inStock += st.count; entries++; } log("OUT OF STOCK " + sp.item + ": depot has " + inStock + " in " + entries + " slots; free inventory slots " + freeSlots() + "; " + inventorySummary()); }
                skip(i, stranded ? "stranded without material" : "out of stock"); return SKIP;
            }
        }
        if (!clearBelow(x, y, z) && noRoofing) { deferWhy = "scaffold below"; return DEFER; }
        // scaffolding that is part of the build must not hang on the bot's own columns (it would come down with them)
        if (StateInfo.scaffolding[t]) {
            boolean held = false;
            int below = g.get(x, y - 1, z);
            boolean mineBelow = g.in(x, y - 1, z) && scaffold.contains(g.idx(x, y - 1, z));
            if (!mineBelow && (StateInfo.scaffolding[below] || StateInfo.sturdyTop[below])) held = true;
            for (int d = 0; d < 4 && !held; d++) {
                int nx = x + DXH[d], nz = z + DZH[d];
                held = g.isTower(nx, y, nz) && !scaffold.contains(g.idx(nx, y, nz));
            }
            if (!held) { deferWhy = "target scaffolding unsupported"; return DEFER; }
        }
        // TNT next to anything that carries power would go off the moment it is placed
        if (StateInfo.tnt[t] && c.neighborSignal(x, y, z)) {
            skip(i, "would be set off"); return SKIP;
        }
        // sand, gravel, anvils ...: only onto something that will stay there
        if (StateInfo.gravity[t]) {
            int below = g.get(x, y - 1, z);
            // (MCB_SANDSTRING: the game lets it fall through air, fire, fluids and what may be replaced (FallingBlock.isFree), not through a string, a torch or a sign:
            // cactus farms hang their sand on string)
            if (below == 0 || StateInfo.walkThrough[below] && !SANDSTRING || StateInfo.replaceable[below] || (g.in(x, y - 1, z) && scaffold.contains(g.idx(x, y - 1, z)))) { deferWhy = "gravity block without support"; return DEFER; }
        }
        // GATE_PLACE: an open fence gate goes in already facing the target's way (see gateStrictPlaced)
        boolean gateCell = StateInfo.fenceGate[t] && !StateInfo.closedGate[t] && gateDir(t) >= 0 && !gateLoose.contains(i);
        if (TILL && tillTarget(t) && hoeItem() >= 0) {
            // (survival3) MCB_TILL: dirt first, then the hoe makes it farmland
            int dirt = tillDirt();
            if (dirt > 0 && g.cur[i] == 0) { int rd = attempt(x, y, z, dirt, spec(dirt), true); if (rd != PLACED) return rd; }
            if (tillable(g.get(x, y, z)) && till(x, y, z)) return PLACED;
            if (StateInfo.block[g.get(x, y, z)] == StateInfo.block[t]) return PLACED;
            deferWhy = "till failed"; return DEFER;
        }
        // (WATER_PLACE without the rest of MCB_FLOODSEAL: a client) a cell under water is placed from dry stands only
        g.dryOnly = WATER_PLACE && !FLOOD_SEAL && StateInfo.water[g.cur[i]];
        int r = attempt(x, y, z, t, sp, true);
        if (gateCell && r == DEFER) {
            // (from beside a gate against a wall only a spot off the middle of a block will do)
            if (placeClose(x, y, z, t, sp)) { fromClose++; gateClose++; r = PLACED; }
            else if (!mainDone) { deferWhy = "gate: no click that gives its facing yet"; return DEFER; }
        }
        // (the last resorts below wait until everything else stands: see placeHelper)
        boolean noFace = mainDone && r == DEFER && "no face to click from anywhere".equals(deferWhy);
        if (r == DEFER) {
            // no face to click that gives the wanted state: lend it one with a temporary block, then take that away
            // Once everything else stands (noFace): with the helper in place also the fine search of placeClose -
            // spots off the middle of a block, sneaking or not - and if this helper gives nothing, the next side of
            // the cell gets one. (An observer whose back is built up: only a helper on one particular side, seen
            // from one particular spot, gives the click that makes it look the right way.)
            helperSkip = 0;
            try {
                while (true) {
                    int helper;
                    helperInWanted = helperAnywhere(t);
                    try { helper = placeHelper(x, y, z, sp); } finally { helperInWanted = false; }
                    if (helper < 0) break;
                    int base = helperBase, dir = helperDir;
                    helperCell = helper;
                    try {
                        r = attempt(x, y, z, t, sp, false);
                        if (noFace && r == DEFER) {
                            forgetCloseFailed(g.idx(x, y, z));
                            if (placeClose(x, y, z, t, sp)) { fromClose++; helpedClose++; r = PLACED; }
                        }
                    } finally { helperCell = -1; }
                    mustRemove = true;
                    try { removeScaffold(helper); if (base >= 0) removeScaffold(base); } finally { mustRemove = false; }
                    if (r == PLACED) { helped++; if (base >= 0) chained++; }
                    if (!noFace || r != DEFER || dir < 0) break;
                    helperSkip |= 1 << dir;
                }
            } finally { helperSkip = 0; }
        }
        // (MCB_FOOTING) nowhere for a column to stand near it either: a loose block on the floor there makes one
        if (r == DEFER && FOOTING && (mainDone || helperChainNow) && footing(x, y, z)) {
            r = attempt(x, y, z, t, sp, true);
            footingsVain = r == PLACED ? 0 : footingsVain + 1;
        }
        // still nowhere to click from: from inside the cell itself, if the thing is thin enough to stand beside
        if (r == DEFER && noFace && placeFromInside(x, y, z, t, sp)) { fromInside++; r = PLACED; }
        // ... or from right beside it, off the middle of the block and sneaking (things that want a steep view)
        if (r == DEFER && noFace && placeClose(x, y, z, t, sp)) { fromClose++; r = PLACED; }
        if (gateCell && r == PLACED) gateStrictPlaced++;
        if (gateCell && r != PLACED && mainDone) {
            // nowhere to give it its facing from: either way round, as before (opened later if some stand allows it)
            gateLoose.add(i);
            gateLooseFallback++;
            if (TRACE && verbose) log("gate " + rel(x, y, z) + " " + StateInfo.name(t) + ": no click with its facing; placed either way round");
            r = attempt(x, y, z, t, sp, true);
        }
        if (r == PLACED && StateInfo.manyFaces(t) && facesAt(x, y, z, t) != 0 && needs(i)) r = moreFaces(i, x, y, z, t, sp);
        return r;
    }

    /** NOFACE_DIAG (noface box 12-14, MCB_NOFACEDIAG=N; measuring only, needs a trace sink): for 1 cell in N (by a
     *  hash of the cell), the first time it is put off with "no face to click from anywhere" or "no way to a spot", and
     *  again at the end of the main pass (nf_main) and of the run (nf_end) for every sampled cell still to do: is there, by the bot's own click rules with the
     *  world as it stands, an eye position that gives the click (reachDiag: nat / col / hnat / hcol / none; then the
     *  same with any look, prefix "fl")? Written as trace events nf_skip / nf_end. At the end a "nat" spot also gets a
     *  route question with a 200,000 budget (the run is over then). Geometry questions only before the end: the world
     *  is put back after each, no random number is drawn. */
    static final int NOFACE_DIAG = Integer.parseInt(System.getenv().getOrDefault("MCB_NOFACEDIAG", "0"));
    final IntOpenHashSet nfDiagDone = new IntOpenHashSet();
    public long nfDiags;
    static boolean nfSampled(int cell) { return NOFACE_DIAG > 0 && Math.floorMod(cell * 0x9E3779B1 >>> 7, NOFACE_DIAG) == 0; }
    String nfClass(int x, int y, int z, Spec sp) {
        String r = reachDiag(x, y, z, sp);
        if (!"none".equals(r)) return r;
        boolean was = freeLook;
        freeLook = true;
        try { r = reachDiag(x, y, z, sp); } finally { freeLook = was; }
        return "none".equals(r) ? "none" : "fl" + r;
    }
    void noFaceDiag(int x, int y, int z, Spec sp, String why, int click, int pillarClick, int pillar) {
        if (Trace.sink == null || sp == null) return;
        int cell = g.idx(x, y, z);
        if (!nfSampled(cell) || !nfDiagDone.add(cell * 2 + (why.startsWith("no face") ? 0 : 1))) return;
        nfDiags++;
        String r = nfClass(x, y, z, sp);
        Trace.sink.event(ticks, "nf_skip", x, y, z, why + "|" + r + "|table=" + (sp.table != null) + "|main=" + (mainDone ? 1 : 0)
            + "|click=" + click + "|pclick=" + pillarClick + "|pillar=" + pillar + "|bot=" + rel(cx(), cy(), cz()));
    }
    void noFaceDiagEnd(boolean last) {
        for (int cell = 0; cell < g.tgt.length; cell++) {
            if (!nfSampled(cell) || !needs(cell) || g.cur[cell] != 0) continue;
            int t = g.tgt[cell];
            Spec sp = spec(t);
            if (sp == null || !sp.placeable) continue;
            int x = g.xOf(cell), y = g.yOf(cell), z = g.zOf(cell);
            String r = nfClass(x, y, z, sp);
            String rt = "";
            int at = r.indexOf("nat@");
            if (last && at >= 0 && !r.startsWith("h") && !r.startsWith("flh")) {
                String[] o = r.substring(at + 4).split(",");
                int sx = x + Integer.parseInt(o[0]), sy = y + Integer.parseInt(o[1]), sz = z + Integer.parseInt(o[2]);
                unreachable.clear();
                nav.extraEffort = 200000;
                boolean ok;
                try { ok = search(sx, sy, sz, 200000); } finally { nav.extraEffort = 0; }
                rt = "|route=" + (ok ? 1 : 0) + "|exp=" + nav.expanded;
            }
            Trace.sink.event(ticks, last ? "nf_end" : "nf_main", x, y, z, r + "|table=" + (sp.table != null) + "|deferred=" + (deferred.contains(cell) ? 1 : 0) + rt);
        }
    }

    /** Tries to place the cell from here or from a planned stance. */
    int attempt(int x, int y, int z, int t, Spec sp, boolean mayEscape) {
        wantHeld = sp.item;
        sealRefused = false;
        // (FLOOD_SEAL) the cell is where the bot wades in water it cannot jump out of: placing it from inside (a jump and a
        // block under the feet) fails there - the water is drained first
        if (FLOOD_SEAL && bodyIn(x, y, z) && Nav.wadeDeep(g.get(cx(), cy(), cz())) && ticks - lastUnstrand > 200) { lastUnstrand = ticks; unstrand(); }
        if (bodyIn(x, y, z)) {
            if (selfPlace(x, y, z, t, sp)) return PLACED;
        } else if (placeFromHere(x, y, z, t, sp)) return PLACED;
        // go somewhere better
        try {
        for (int attempt = 0; attempt < Tune.CELL_TRIES; attempt++) {
            avoidSeal = sealRefused && !acceptTraps ? sp.first : 0;
            Stance st = planStance(x, y, z, sp, false);
            if (mayEscape && st == null && dbgClick + dbgPillarClick > 0 && dbgNav == 0 && g.stand16(cx(), cy(), cz()) > 0 && escapeBudget-- > 0 && escapeFromHalfFloor()) {
                unreachable.clear();
                st = planStance(x, y, z, sp, false);
            }
            if (mayEscape && st == null && dbgClick + dbgPillarClick > 0 && dbgNav == 0) {
                if (++shutIn == 3) { unreachable.clear(); st = planStance(x, y, z, sp, false); }
            } else if (st != null) shutIn = 0;
            // (FLOOD_SEAL) in water with no way anywhere: drained, the stance is looked for again
            if (st == null && FLOOD_SEAL && ticks - lastUnstrand > 200 && StateInfo.water[g.get(cx(), cy(), cz())]) {
                lastUnstrand = ticks;
                if (unstrand()) st = planStance(x, y, z, sp, false);
            }
            // MCB_FARLOOK: good places, and no way to any of them: once more with long searches, and with them on the way there
            boolean far = false;
            if (st == null && farLookDue()) {
                unreachable.clear();
                nav.far = FARLOOK;
                try { st = planStance(x, y, z, sp, false); } finally { if (st == null) nav.far = 0; }
                far = st != null;
                farLooked(far);
            }
            if (st == null) {
                planFails++;
                if (verbose && (planFails <= 12 || (TRACE && planFails < 400))) {
                    StringBuilder sb = new StringBuilder("no stance for " + rel(x, y, z) + " " + StateInfo.name(t) + " table=" + (sp.table != null) + " neighbours:");
                    for (int d = 0; d < 6; d++) sb.append(' ').append(StateInfo.name(g.get(x + DX[d], y + DY[d], z + DZ[d])));
                    sb.append(" | dbg standable=" + dbgStand + " clickOk=" + dbgClick + " navOk=" + dbgNav + " pillarCols=" + dbgPillar + " pillarClick=" + dbgPillarClick);
                    log(sb.toString());
                    if (sp.table != null && dbgClick == 0 && clickDbgLogs++ < 6) {
                        for (int dz = -1; dz <= 1; dz += 2) {
                            int h = g.stand16(x, y, z + dz);
                            System.out.println("  stance " + rel(x, y, z + dz) + " stand=" + h);
                            System.out.println("   (nf) cells at " + rel(x, y, z + dz) + ": feet " + StateInfo.name(g.get(x, y, z + dz)) + " head " + StateInfo.name(g.get(x, y + 1, z + dz)) + " under " + StateInfo.name(g.get(x, y - 1, z + dz)) + " target feet " + StateInfo.name(g.tgt[g.idx(x, y, z + dz)]) + " under " + StateInfo.name(g.tgt[g.idx(x, y - 1, z + dz)]));
                            if (h < 0) continue;
                            debugClick = true;
                            findClick(x, y, z, sp.first, sp.table, x + 0.5, y + h / 16.0 + 1.62, z + dz + 0.5, false, 0x3f, click);
                            debugClick = false;
                        }
                    }
                }
                // FREE_LOOK: no stance gives the click with a real look, and the look decides this part's state: once more
                // with any look allowed for a click on a face in reach
                if (FREE_LOOK != 0 && (FREE_LOOK != 3 || mainDone) && (FREE_LOOK != 4 || mainDone || !StateInfo.pistonBase[sp.first]) && (FREE_LOOK != 5 || flPistons || inRepair || !StateInfo.pistonBase[sp.first]) && !freeLook && !sealRefused && dbgClick + dbgPillarClick == 0 && lookDecides(sp) >= (FREE_LOOK == 2 ? 1 : 2)) {
                    freeLook = true;
                    int r;
                    try { r = attempt(x, y, z, t, sp, mayEscape); } finally { freeLook = false; }
                    if (r == PLACED) return PLACED;
                    deferWhy = "no face to click from anywhere";
                    if (NOFACE_DIAG > 0) noFaceDiag(x, y, z, sp, "no face to click from anywhere (freelook)", 0, 0, 0);
                    return DEFER;
                }
                deferWhy = sealRefused ? "would shut the bot in" : dbgClick + dbgPillarClick == 0 ? "no face to click from anywhere" : "no way to a spot";
                if (NOFACE_DIAG > 0 && !freeLook) noFaceDiag(x, y, z, sp, deferWhy, dbgClick, dbgPillarClick, dbgPillar);
                return DEFER;
            }
            if (TRACE && verbose && nav.towerMoves >= 8) log("BIGTOWER cell " + rel(x, y, z) + " stance " + rel(st.x, st.y, st.z) + " col=" + st.column + " lean=" + st.lean + " towers=" + nav.towerMoves + " | standable=" + dbgStand + " clickOk=" + dbgClick + " navOk=" + dbgNav + " pillarCols=" + dbgPillar + " pillarClick=" + dbgPillarClick + " bot=" + rel(cx(), cy(), cz()) + " pick att/un/blocked=" + pnAtt + "/" + pnUn + "/" + pnBlocked + colDump(x, y, z));
            if (Trace.sink != null) Trace.sink.stand(ticks, x, y, z, st.x, st.y, st.z, st.lean, st.column, st.cap, st.cost);
            boolean gone;
            try { gone = !goTo(st); } finally { if (far) nav.far = 0; }
            if (finiteSupply() && matches(g.get(x, y, z), t)) { badStand.clear(); endLean(); return PLACED; }   // (placed on the way up)
            if (gone) { replans++; badStand.add(g.idx(st.x, st.y, st.z)); deferWhy = "could not get to the spot"; if (Trace.sink != null) Trace.sink.event(ticks, "replan", x, y, z, deferWhy); continue; }
            if (bodyIn(x, y, z)) { if (selfPlace(x, y, z, t, sp)) { badStand.clear(); return PLACED; } }
            else if (placeFromHere(x, y, z, t, sp)) { badStand.clear(); endLean(); return PLACED; }
            endLean();
            badStand.add(g.idx(st.x, st.y, st.z) ^ (st.lean >= 0 ? (st.lean + 1) << 28 : 0));
            deferWhy = sealRefused ? "would shut the bot in" : "click failed at the spot";
            if (Trace.sink != null) Trace.sink.event(ticks, "replan", x, y, z, deferWhy);
        }
        return DEFER;
        } finally { avoidSeal = 0; }
    }

    /**
     * Anything that turned up where it does not belong - a block in a cell the target leaves empty, or of another
     * kind than the target wants - and is not known scaffolding is treated like scaffolding from now on: removed
     * before the right block goes in, or at the end. (Sand that slid, a click that landed on another face ...)
     */
    /** (survival) MCB_STRAYBOX: only blocks inside the build box can become strays (see reconcile). */
    static final boolean STRAY_BOX = Sw.env("MCB_STRAYBOX") != null;
    /** MCB_FLUIDS: the target has a cell to pour (a source or a waterlogged block); else the run is as without it. */
    boolean hasFluids() { mcb.build.Target tg = site.target; return tg.fluid != null && tg.waterSources + tg.lavaSources + tg.waterlogged > 0; }

    /** MCB_FLUIDS: is w the fluid the target holds at (x,y,z) (a source, a flowing cell or a waterlogged block of it)? */
    boolean fluidWanted(int x, int y, int z, int w) {
        mcb.build.Target tg = site.target;
        if (!mcb.build.Target.FLUIDS || tg.wet == null || !StateInfo.fluid[w] || !g.inBox(x, y, z)) return false;
        int k = tg.wet[tg.index(x - g.ox, y - g.oy, z - g.oz)];
        return k == mcb.build.Target.KIND_WATER ? StateInfo.water[w] : k == mcb.build.Target.KIND_LAVA && StateInfo.lava[w];
    }

    /** Water or lava that runs (no source): the world's own stream through the box. No digging takes it away and a block goes into it as
     *  into air, so it is no temporary block. (A spring at the box's edge: up to 10 cells of the stream went on
     *  the clean-up's list, and the bot built ways to them and dug at water for ten minutes.) A source stays a stray, as before. */
    static boolean runningFluid(int w) {
        String b = StateInfo.blockName[w];   // (fluid[] has the plants in the water too: those are dug as before)
        return ("water".equals(b) || "lava".equals(b)) && w != StateInfo.defaultState(b);
    }

    /** MCB_FLUIDS: is w a fluid the plan itself pours? Where the plan has air it is that fluid running on, which the judge
     *  leaves out too and no digging takes away. (seen: 16 sources round a farm's edge, saved without what runs from them:
     *  53 cells of the stream went on the list of temporary blocks, and the bot walked into the water to break them.)
     *  A source is not running on: one in a cell the plan leaves empty stays a stray, as before. */
    boolean runsFromPlan(int w) {
        mcb.build.Target tg = site.target;
        if (!mcb.build.Target.FLUIDS || tg.fluid == null || !StateInfo.fluid[w]) return false;
        if (w == StateInfo.defaultState("water") || w == StateInfo.defaultState("lava")) return false;
        return StateInfo.water[w] ? tg.waterSources + tg.waterlogged > 0 : StateInfo.lava[w] && tg.lavaSources > 0;
    }

    void reconcile() {
        if (!changedAgain.isEmpty()) {
            for (int k = 0; k < changedAgain.size(); k++) {
                int i = changedAgain.getInt(k);
                if (needs(i) && !skipped.get(i)) deferred.add(i);
            }
            changedAgain.clear();
        }
        if (appeared.isEmpty()) return;
        for (int k = 0; k < appeared.size(); k++) {
            int i = appeared.getInt(k);
            int w = g.cur[i];
            if (w == 0 || scaffold.contains(i)) continue;
            int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
            if (y < g.oy) continue;
            // (survival) STRAY_BOX: outside the box a change the bot did not make is the world's own (leaves updating
            // their distance, vines growing, snow): not the bot's to take down
            if (STRAY_BOX && !g.inBox(x, y, z)) continue;
            // (MCB_QUARRYHILL) nor out in the farther part of the world: water that spread, grass that turned to dirt. The bot went to
            // take it down, into water and to lava, or took 78 cells of a brook for its own
            if (g.dryFar >= 0 && g.far(x, y, z)) continue;
            // (without STRAY_BOX, the client) out there only what can be the bot's own: it dug the leaves of trees beside the site, up to 88 at once
            if (rules.ownBlocksOnly && !g.inBox(x, y, z) && !ownOutside(i)) continue;
            int t = g.tgt[i];
            // (MCB_FLUIDS) water or lava where the target has that fluid: poured, not a stray
            if (fluidWanted(x, y, z, w) || t == 0 && runsFromPlan(w)) continue;
            // (multibot) a partner's temporary block: theirs to take down, unless it stands in a cell I am to build
            if (teamTemp != null && teamTemp.test(i) && !(t != 0 && mine != null && mine.test(i))) { partnerTemp++; continue; }
            // (a piston's head is part of the piston: breaking it would take the piston with it)
            // (nor is the upper half of a door, the head of a bed ... that came with its other part, even where the
            // target leaves that cell empty: breaking it would take the whole thing)
            boolean wrong = !StateInfo.technical[w] && !StateInfo.secondary[w] && (t == 0 ? !isSupplyChest(x, y, z) : !sameKind(w, t) && !sameFamily(w, t) && w != spec(t).first);
            if (wrong && GRASS_DIRT && grassDirtHere && grassOk(i)) wrong = false;
            // (grass that spread onto a dirt cell of the build is no stray: taken down, it would only come back)
            if (wrong && grassForDirt && mcb.build.Judge.grassOnDirt(t, w)) wrong = false;
            // (TOOLWORK: nor onto the soil of a farmland or path cell that waits for its tool)
            if (wrong && t != 0 && StateInfo.workTool != null && StateInfo.workBase(w, StateInfo.workTool[t])) wrong = false;
            if (wrong && t == 0 && grownVine(i)) wrong = false;
            if (wrong && runningFluid(w)) wrong = false;
            if (!wrong) continue;
            strays++;
            if (verbose && strays < 20) log("STRAY " + StateInfo.name(w) + " at " + rel(x, y, z) + " (target " + StateInfo.name(t) + ")");
            if (Trace.sink != null) { Trace.sink.event(ticks, "stray", x, y, z, "treated as temporary: " + StateInfo.name(w)); if (!scaffold.contains(i)) Trace.sink.temp(ticks, x, y, z, true); }
            scaffold.add(i);
            scaffoldInColumn[col(x, z)]++;
            // skipped as "occupied by another block" before that block was seen to be a stray: the clean-up takes it
            // down, so the cell is wanted again (a piston machine left its redstone block where a slime block belongs)
            if (t != 0 && skipped.get(i)) { skipped.clear(i); skippedCells--; if (needs(i)) deferred.add(i); }
        }
        appeared.clear();
    }

    /** While true, a block is not put on top of scaffolding that is still there (it waits instead). */
    boolean noRoofing = true;
}
