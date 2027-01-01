package mcb.bot;

import mcb.build.ItemInfo;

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

/** Choosing where to stand for a cell: somewhere that exists, an edge to lean over, or a temporary column. */
abstract class Stances extends Placing {
    Stances(Client c, Grid g, Site site, Oracle oracle, Rules rules) { super(c, g, site, oracle, rules); }

    final int towerState = StateInfo.defaultState("scaffolding");
    static final int[] DYS = {0, 1, -1, -2, 2, -3, -4};
    static final double PLAN_REACH = Cheat.REACH ? 7.65 : 4.15;
    final int[] candX = new int[64], candY = new int[64], candZ = new int[64], candD = new int[64];

    int dbgUnsafe;
    private final int[][] floating = new int[24][];
    private int nFloating;
    /** MCB_HUNGNEAR: once the list of spots for step 4 is full it stays as it is, so the nearest are tried; without it later, farther spots
     *  overwrite them (in open air 52 are noted: no spot beside the cell is left). */
    boolean hungNear = Sw.env("MCB_HUNGNEAR") != null;
    /** MCB_HUNGWALK: the walk to a stand on a hung block (step 4) searches as far as the plan for it did. Off: it searches less far and may find no way,
     *  and the cell is done from elsewhere. Off by default: with it 896c4378 took 22 % and da0c7935 26 % longer, 395c354e 4 % less. */
    boolean hungWalk = "1".equals(Sw.env("MCB_HUNGWALK"));
    /** (MCB_HUNGWALK=2) so only after the main part, or where the plan needed the long searches of MCB_FARLOOK. */
    boolean hungWalkLate = "2".equals(Sw.env("MCB_HUNGWALK"));

    /** LOW_COL (reach experiment, MCB_LOWCOL): see planStance, step 3. */
    static final boolean LOW_COL = Sw.env("MCB_LOWCOL") != null;
    public long lowCols;

    /** planStance1(), but the clean-up's "from where can this block be broken" is not worked out again when the answer was
     *  "nowhere" and nothing has changed since (see unlessNoWayBefore). */
    Stance planStance(int x, int y, int z, Spec sp, boolean breaking) {
        if (!breaking || sp != null) return planStance1(x, y, z, sp, breaking);
        Stance[] st = new Stance[1];
        unlessNoWayBefore(STANCE_Q, java.util.Objects.hash(planWork, planTopUp, aimDirs, columnMax), x, y, z, () -> (st[0] = planStance1(x, y, z, sp, breaking)) != null);
        return st[0];
    }

    private Stance planStance1(int x, int y, int z, Spec sp, boolean breaking) {
        plans++;
        nFloating = 0;
        newPlan();
        dbgStand = dbgClick = dbgNav = dbgPillar = dbgPillarClick = dbgUnsafe = 0;
        Stance best = null;
        int found = 0;
        reach = PLAN_REACH;
        try {
            // 0. on top of the block below the cell itself, placing underfoot with a jump
            if (!breaking && selfPlaceable(x, y, z, sp) && !badStand.contains(g.idx(x, y, z)) && Math.abs(cx() - x) + Math.abs(cz() - z) <= Tune.SELF_DIST && cy() >= y - 1
                && (depot || selfWayDown(x, y, z)) && route(x, y, z, Tune.SELF_BUDGET)) {
                best = new Stance(); best.x = x; best.y = y; best.z = z; best.cost = nav.goalCost;
                nSelf++;
                return best;
            }
            // 1. somewhere one can already stand: collect the spots that would do, then take the first that can be reached,
            //    trying those nearest to the bot first
            int nc = 0;
            int bx = cx(), by = cy(), bz = cz();
            boolean touchesInteractive = false;
            for (int d = 0; d < 6 && !touchesInteractive; d++) touchesInteractive = StateInfo.interactive[g.get(x + DX[d], y + DY[d], z + DZ[d])];
            nc = naturalCollect(x, y, z, sp, breaking, touchesInteractive, nc, bx, by, bz);
            if (WIDE_CONE && nc == 0 && !breaking) nc = wideCollect(x, y, z, sp, touchesInteractive, bx, by, bz);
            best = naturalPick(x, y, z, breaking, nc);
            if (best != null) { nNatural++; return best; }
            // 2. on top of a block beside the cell, leaning out over it
            if (!breaking) {
                best = leanStance(x, y, z, sp);
                if (best != null) { nLean++; return best; }
            }
            // 3. a temporary column near the cell: scaffolding to climb if possible, else a pillar of loose blocks
            // LOW_COL (pass 1, only when pass 0 found no column): for a block that takes its state from the click, also
            // columns further out (the whole ring) and lower (the bot's feet down to six below the cell), and one
            // right under the cell - from there the steep looks up are had that a dropper facing down, an observer
            // or a piston facing up need
            columnsBegin();
            best = columnStance(x, y, z, sp, breaking, touchesInteractive);
            if (best != null) return best;
            // 4. nothing near by to stand a column on (the tip of a steep roof ...): a loose block hung in the air beside
            //    the cell, reached by bridging out from wherever a column can stand
            // In the careful clean-up: at most two of them, each with a search of 6,000 cells and no more. The careful
            // rule turns down most columns, each of them is then offered here as a block hung in the air, and the
            // routes to those - up to twelve a plan, up to 40,000 cells each, nearly all in vain - were nine tenths
            // of the clean-up's computing in one build.
            return floatingStance(x, y, z, sp, breaking);
        } finally {
            reach = 4.5;
        }
    }

    // (javaspeed) planStance's steps in their own methods: as one method (3,900 bytes of bytecode) it used up C2's
    // inlining budget per compile (DesiredMethodLimit). Pure code motion, the same tests in the same order.

    /** planStance step 1: the spots one can already stand on that would do (candX/Y/Z/D), their number. */
    private int naturalCollect(int x, int y, int z, Spec sp, boolean breaking, boolean touchesInteractive, int nc, int bx, int by, int bz) {
        for (int[] o : RING) {
            int nx = x + o[0], nz = z + o[1];
            for (int dy : DYS) {
                int ny = y + dy;
                if (nx == x && nz == z && (ny == y || ny == y - 1)) continue;
                int h = g.stand16(nx, ny, nz);
                if (h < 0 || badStand.contains(g.idx(nx, ny, nz))) continue;
                if (shaky(g.get(nx, ny - 1, nz))) continue;
                dbgStand++;
                double ex = nx + 0.5, ey = ny + h / 16.0 + 1.62, ez = nz + 0.5;
                if (!stanceDirOk(x, z, ex, ez)) continue;
                boolean ok = breaking ? (planWork != ItemInfo.NONE ? workVisible(x, y, z, planWork, ex, ey, ez) : planTopUp != 0 ? topUpVisible(x, y, z, planTopUp, sp, ex, ey, ez) : findBreak(x, y, z, ex, ey, ez, click)) : findClick(x, y, z, sp.first, sp.table, ex, ey, ez, false, 0x3f, click);
                // against chests, doors and other things that react to a click one sneaks (eyes 0.35 lower)
                if (!ok && !breaking && touchesInteractive && !g.isTower(nx, ny - 1, nz)) ok = findClick(x, y, z, sp.first, sp.table, ex, ey - 0.35, ez, true, 0x3f, click);
                if (!ok) continue;
                dbgClick++;
                if (nc < candX.length) {
                    candX[nc] = nx; candY[nc] = ny; candZ[nc] = nz;
                    candD[nc] = Math.abs(nx - bx) + Math.abs(nz - bz) + Tune.SPOT_UP * Math.max(0, ny - by);
                    nc++;
                }
            }
        }
        return nc;
    }

    /** WIDE_CONE (noface probe 12-14, MCB_WIDECONE, off by default): when no spot of step 1's set gives the click, the
     *  spots outside it in reachDiag's box (dx, dz -4..4, feet -6..+3) that one can stand on are tried as well. */
    static final boolean WIDE_CONE = System.getenv("MCB_WIDECONE") != null;
    public long wideCands;
    private int wideCollect(int x, int y, int z, Spec sp, boolean touchesInteractive, int bx, int by, int bz) {
        int nc = 0;
        for (int dy = 3; dy >= -6; dy--) for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
            if (dx * dx + dz * dz <= 17 && dy >= -4 && dy <= 2) continue;   // (step 1's own set)
            int nx = x + dx, ny = y + dy, nz = z + dz;
            if (!g.in(nx, ny, nz)) continue;
            int h = g.stand16(nx, ny, nz);
            if (h < 0 || badStand.contains(g.idx(nx, ny, nz))) continue;
            double ex = nx + 0.5, ey = ny + h / 16.0 + 1.62, ez = nz + 0.5;
            if (!stanceDirOk(x, z, ex, ez)) continue;
            boolean ok = findClick(x, y, z, sp.first, sp.table, ex, ey, ez, false, 0x3f, click);
            if (!ok && touchesInteractive && !g.isTower(nx, ny - 1, nz)) ok = findClick(x, y, z, sp.first, sp.table, ex, ey - 0.35, ez, true, 0x3f, click);
            if (!ok) continue;
            dbgClick++;
            if (nc < candX.length) {
                candX[nc] = nx; candY[nc] = ny; candZ[nc] = nz;
                candD[nc] = Math.abs(nx - bx) + Math.abs(nz - bz) + 3 * Math.max(0, ny - by);
                nc++; wideCands++;
            }
        }
        return nc;
    }

    /** planStance step 1: the first of the collected spots that can be reached, nearest to the bot first; or null. */
    private int nfRouteLogs;
    private Stance naturalPick(int x, int y, int z, boolean breaking, int nc) {
        Stance best = null;
        for (int tries = 0; tries < Tune.SPOT_TRIES && tries < nc && best == null; tries++) {
            int k = -1;
            for (int j = 0; j < nc; j++) if (candD[j] >= 0 && (k < 0 || candD[j] < candD[k])) k = j;
            if (k < 0) break;
            candD[k] = -1;
            if (avoidSeal != 0 && !breaking && !bodyIn(x, y, z)) {
                // the block would close the room this spot is in (it was refused from in there once already):
                // look for a spot on the other side
                int ti = g.idx(x, y, z);
                char was = g.cur[ti];
                g.cur[ti] = (char) avoidSeal;
                boolean usableWas = witnessUsable;
                witnessUsable = exitValid && !exitCells.contains(ti);
                boolean open;
                try { open = wayOut(candX[k], candY[k], candZ[k]); } finally { witnessUsable = usableWas; }
                g.cur[ti] = was;
                if (!open) { tries--; dbgNav++; continue; }   // (counted as reachable: the bot is not shut in, it declines)
            }
            // (clean-up: not from a spot that what is being taken away is the only way out of)
            if (breaking && goingAway != null && !safeAfterRemoval(candX[k], candY[k], candZ[k])) { if (dbgUnsafe++ < Tune.SPOT_UNSAFE) tries--; continue; }
            if (breaking && scaffold.contains(g.idx(x, y, z)) && dropsWith(candX[k], candY[k], candZ[k], x, y, z)) { if (dbgUnsafe++ < Tune.SPOT_UNSAFE) tries--; continue; }
            if (breaking && scaffold.contains(g.idx(x, y, z)) && letsLavaIn(candX[k], candY[k], candZ[k], x, y, z)) { if (dbgUnsafe++ < Tune.SPOT_UNSAFE) tries--; continue; }
            if (breaking && Grid.LAVA_HANG && StateInfo.scaffolding[g.get(x, y, z)] && g.hangsOverLava(candX[k], candY[k], candZ[k], x, y, z)) { if (dbgUnsafe++ < Tune.SPOT_UNSAFE) tries--; continue; }
            if (!route(candX[k], candY[k], candZ[k], Tune.SPOT_BUDGET)) { if (verbose && nfRouteLogs++ < 40) log("(nf) stance " + rel(candX[k], candY[k], candZ[k]) + " for " + rel(x, y, z) + ": no route from " + rel(cx(), cy(), cz())); continue; }
            dbgNav++;
            best = new Stance(); best.x = candX[k]; best.y = candY[k]; best.z = candZ[k]; best.cost = nav.goalCost;
        }
        return best;
    }

    /** planStance step 2: on top of a block beside the cell, leaning out over it; the cheapest, or null. */
    private Stance leanStance(int x, int y, int z, Spec sp) {
        Stance best = null;
        for (int d = 0; d < 4; d++) {
            int nx = x + DXH[d], nz = z + DZH[d];
            if (!g.solidCube(nx, y, nz) || g.stand16(nx, y + 1, nz) != 0) continue;
            if (badStand.contains(g.idx(nx, y + 1, nz) ^ ((d ^ 1) + 1) << 28)) continue;
            // leaning from (nx,nz) towards the cell means moving in the direction opposite to d
            double ex = nx + 0.5 - DXH[d] * 0.75, ez = nz + 0.5 - DZH[d] * 0.75, ey = y + 1 + 1.27;
            if (!findClick(x, y, z, sp.first, sp.table, ex, ey, ez, true, 0x3c, click)) continue;
            if (!route(nx, y + 1, nz, Tune.LEAN_BUDGET)) continue;
            if (best == null || nav.goalCost < best.cost) { best = new Stance(); best.x = nx; best.y = y + 1; best.z = nz; best.lean = d ^ 1; best.cost = nav.goalCost; }
        }
        return best;
    }

    /** (Scaffolds.CLEAN_FOOT) No column higher than this is planned. */
    int columnMax = Integer.MAX_VALUE;

    /** planStance step 3: a temporary column near the cell; or null (the spots for step 4 noted in floating). */
    private Stance columnStance(int x, int y, int z, Spec sp, boolean breaking, boolean touchesInteractive) {
        // CLEAR_LOW: a block of a closed ceiling (the top layer of a box dug into a hillside, rock above it) is had only from
        // a column that ends lower: from top = y - 2 the head would be level with the block, in the rock beside it
        boolean lowCol = LOW_COL && !breaking && sp != null && sp.table != null || CLEAR_LOW && breaking && clearingCell;
        for (int pass = 0; pass < (lowCol ? 2 : 1); pass++)
        for (int[] o : RING) {
            boolean under = o[0] == 0 && o[1] == 0;
            if (under && pass == 0) continue;
            int r2 = o[0] * o[0] + o[1] * o[1];
            if (pass == 0 && r2 > Tune.COL_R2) break;
            int qx = x + o[0], qz = z + o[1];
            if (!g.in(qx, y, qz)) continue;
            boolean adjacent = Math.abs(o[0]) + Math.abs(o[1]) == 1;
            for (int top = pass == 1 ? (under ? y - 3 : r2 > Tune.COL_R2 ? y : adjacent ? y : y - 1) : adjacent ? y : y - 1; top >= (pass == 1 ? y - 7 : y - Tune.COL_LOW); top--) {  // top = y of the highest block of the column
                if (pass == 1 && r2 <= Tune.COL_R2 && !under && top >= y - Tune.COL_LOW) continue;   // (had in pass 0)
                if (!g.in(qx, top, qz)) continue;
                if (!g.passable(qx, top + 1, qz) || !g.passable(qx, top + 2, qz)) continue;
                if (badStand.contains(g.idx(qx, top + 1, qz))) continue;
                for (int variant = haveTower ? 0 : 1; variant < 2; variant++) {
                    boolean tw = variant == 0;
                    // find the base of the column
                    int base = top;
                    while (base >= g.y0 && g.isAir(qx, base, qz) && (tw ? towerOk(qx, base, qz) : scaffoldOk(qx, base, qz))) base--;
                    if (base == top || base < g.y0 || top - base > columnMax) continue;
                    int floor = g.get(qx, base, qz);
                    if (tw) {
                        if (!StateInfo.scaffolding[floor] && (!StateInfo.sturdyTop[floor] || scaffold.contains(g.idx(qx, base, qz)))) continue;
                    } else if (!Nav.flatTop(floor)) continue;
                    // loose blocks all the way, or (better) a scaffolding column with one loose block on top to sneak on
                    boolean cap = !tw && haveTower && scaffoldOk(qx, top, qz) && (StateInfo.scaffolding[floor] || (top - base >= Tune.CAP_MIN && StateInfo.sturdyTop[floor] && !scaffold.contains(g.idx(qx, base, qz))));
                    if (cap) for (int yy = base + 1; yy < top && cap; yy++) cap = towerOk(qx, yy, qz);
                    if (!tw && !cap && StateInfo.scaffolding[floor]) continue;
                    dbgPillar++;
                    // pretend the column is there
                    for (int yy = base + 1; yy <= top; yy++) g.cur[g.idx(qx, yy, qz)] = (char) (tw || (cap && yy < top) ? towerState : scaffoldState);
                    boolean ok;
                    int lean = -1;
                    double ex = qx + 0.5, ey = top + 1 + 1.62, ez = qz + 0.5;
                    ok = !stanceDirOk(x, z, ex, ez) ? false : breaking ? (planWork != ItemInfo.NONE ? workVisible(x, y, z, planWork, ex, ey, ez) : planTopUp != 0 ? topUpVisible(x, y, z, planTopUp, sp, ex, ey, ez) : findBreak(x, y, z, ex, ey, ez, click)) : findClick(x, y, z, sp.first, sp.table, ex, ey, ez, false, 0x3f, click);
                    if (!ok && !tw && !breaking && touchesInteractive) ok = findClick(x, y, z, sp.first, sp.table, ex, ey - 0.35, ez, true, 0x3f, click);
                    if (!ok && !tw && !breaking && adjacent && top == y) {
                        int d = o[0] == 1 ? 0 : o[0] == -1 ? 1 : o[1] == 1 ? 2 : 3;   // direction from the cell to the pillar
                        ex = qx + 0.5 - DXH[d] * 0.75; ez = qz + 0.5 - DZH[d] * 0.75; ey = top + 1 + 1.27;
                        ok = findClick(x, y, z, sp.first, sp.table, ex, ey, ez, true, 0x3c, click);
                        lean = d ^ 1;
                    }
                    for (int yy = base + 1; yy <= top; yy++) g.cur[g.idx(qx, yy, qz)] = 0;
                    if (!ok) continue;
                    dbgPillarClick++;
                    // (clean-up: a new column only where its foot can be walked away from afterwards)
                    if (breaking && goingAway != null && !safeAfterRemoval(qx, base + 1, qz)) { dbgUnsafe++; if (unsafeEnough()) return null; continue; }
                    towersOff = !tw && !cap;
                    nav.extraEffort = Tune.COL_EFFORT * (top - base);
                    boolean reach2;
                    try { reach2 = cap ? routePlan(qx, top, qz, Tune.COL_BUDGET) : routePlan(qx, top + 1, qz, Tune.COL_BUDGET); } finally { towersOff = false; nav.extraEffort = 0; }
                    if (!reach2) { if (TRACE && verbose && failLogs++ < 200) log("column stance " + rel(qx, top + 1, qz) + (tw ? " tower" : " loose") + " for " + rel(x, y, z) + ": no route, expanded=" + nav.expanded + " base=" + (base - g.oy) + " unreachableCached=" + unreachable.contains(g.idx(qx, top + 1, qz)) + " haveScaffold=" + haveScaffold + " count=" + count(scaffoldItem)); if (noColumnHere(breaking)) return null; continue; }
                    Stance s = new Stance();
                    s.x = qx; s.y = top + 1; s.z = qz; s.lean = lean; s.cost = nav.goalCost; s.moss = !tw && !cap; s.cap = cap; s.column = top - base; s.effort = Tune.COL_EFFORT * s.column;
                    if (!breaking) noteColumn(qx, top, qz, top - base);
                    nPillarStance++;
                    if (pass == 1) lowCols++;
                    return s;
                }
                if (pass == 1) continue;
                if (!hungNear || nFloating < floating.length) floating[nFloating % floating.length] = new int[] {qx, top, qz};
                nFloating++;
            }
        }
        return null;
    }

    /** planStance step 4: a loose block hung in the air beside the cell; or null. */
    private Stance floatingStance(int x, int y, int z, Spec sp, boolean breaking) {
        boolean few = breaking && goingAway != null;
        for (int k = 0; k < Math.min(nFloating, floating.length) && k < (few ? Tune.HUNG_FEW : Tune.HUNG_TRIES); k++) {
            int qx = floating[k][0], top = floating[k][1], qz = floating[k][2];
            if (!g.in(qx, top, qz) || !g.isAir(qx, top, qz) || !scaffoldOk(qx, top, qz) || g.stand16(qx, top + 1, qz) >= 0) continue;
            if (!g.passable(qx, top + 1, qz) || !g.passable(qx, top + 2, qz) || badStand.contains(g.idx(qx, top + 1, qz))) continue;
            g.cur[g.idx(qx, top, qz)] = (char) scaffoldState;
            double ex = qx + 0.5, ey = top + 1 + 1.62, ez = qz + 0.5;
            boolean ok = !stanceDirOk(x, z, ex, ez) ? false : breaking ? (planWork != ItemInfo.NONE ? workVisible(x, y, z, planWork, ex, ey, ez) : planTopUp != 0 ? topUpVisible(x, y, z, planTopUp, sp, ex, ey, ez) : findBreak(x, y, z, ex, ey, ez, click)) : findClick(x, y, z, sp.first, sp.table, ex, ey, ez, false, 0x3f, click);
            g.cur[g.idx(qx, top, qz)] = 0;
            if (!ok) continue;
            nav.extraEffort = few ? 0 : Tune.HUNG_EFFORT;
            boolean reached;
            try { reached = routePlan(qx, top + 1, qz, few ? Tune.HUNG_FEW_BUDGET : Tune.HUNG_BUDGET); } finally { nav.extraEffort = 0; }
            if (!reached) continue;
            Stance s = new Stance();
            s.x = qx; s.y = top + 1; s.z = qz; s.cost = nav.goalCost; s.effort = few || !(hungWalk || hungWalkLate && (mainDone || nav.far > 1)) ? 0 : Tune.HUNG_EFFORT;
            nPillarStance++;
            return s;
        }
        return null;
    }

    /** REACH_DIAG (reach experiment, MCB_REACHDIAG; measuring only, at the end of the run): for a cell that was never
     *  placed, is there - by the bot's own click rules, with the world as it stands - an eye position that gives the
     *  click? Classes, first that holds: nat (a spot one can stand on now), natx (the same with the AIMX aim points),
     *  col / colx (a spot with room for the body where a temporary block could go under the feet), hnat / hcol (the
     *  same with a temporary block lent as a face in an empty neighbour cell), none. Routes are not looked at. */
    static final boolean REACH_DIAG = System.getenv("MCB_REACHDIAG") != null;
    String reachDiag(int x, int y, int z, Spec sp) {
        boolean wasX = aimX;
        double wasReach = reach;
        reach = PLAN_REACH;
        try {
            String r = diagEyes(x, y, z, sp, "");
            if (r != null) return r;
            for (int d = 0; d < 6; d++) {
                int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
                if (!g.in(nx, ny, nz) || ny < g.oy || g.get(nx, ny, nz) != 0) continue;
                int hi = g.idx(nx, ny, nz);
                g.cur[hi] = (char) scaffoldState;
                try { r = diagEyes(x, y, z, sp, "h"); } finally { g.cur[hi] = 0; }
                if (r != null) return r + d;
            }
            return "none";
        } finally { aimX = wasX; reach = wasReach; }
    }
    private String diagEyes(int x, int y, int z, Spec sp, String pre) {
        String best = null;
        for (int pass = 0; pass < 2 && best == null; pass++) {
            aimX = pass == 1;
            String sfx = pass == 1 ? "x" : "";
            for (int dy = 3; dy >= -6; dy--) for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
                int sx = x + dx, sy = y + dy, sz = z + dz;
                if (!g.in(sx, sy, sz) || (dx == 0 && dz == 0 && (dy == 0 || dy == -1))) continue;
                int h = g.stand16(sx, sy, sz);
                boolean nat = h >= 0;
                if (!nat) {
                    // room for the body, and under the feet an empty cell a temporary block could go into
                    if (!g.passable(sx, sy, sz) || !g.passable(sx, sy + 1, sz) || !g.in(sx, sy - 1, sz) || g.get(sx, sy - 1, sz) != 0) continue;
                    if (sx == x && sz == z && sy - 1 == y) continue;
                    h = 0;
                }
                if (!nat && best != null) continue;
                double ex = sx + 0.5, ez = sz + 0.5, ey = sy + h / 16.0 + 1.62;
                boolean ok = findClick(x, y, z, sp.first, sp.table, ex, ey, ez, false, 0x3f, click) || findClick(x, y, z, sp.first, sp.table, ex, ey - 0.35, ez, true, 0x3f, click);
                if (!ok) continue;
                if (nat) return pre + "nat" + sfx + "@" + dx + "," + dy + "," + dz;
                best = pre + "col" + sfx + "@" + dx + "," + dy + "," + dz;
            }
        }
        return best;
    }

    /** (bridging experiment, instrument) a column stance was chosen: its height, and the nearest place along the 4
     *  directions, at the column top's level, where the build already gives a floor (a straight run of air cells between). */
    public long colStances, colPieces, colAlt[] = new long[4], colAltPieces[] = new long[4];
    void noteColumn(int qx, int top, int qz, int h) {
        colStances++; colPieces += h;
        int best = 99;
        for (int d = 0; d < 4; d++) for (int k = 1; k <= 8 && k < best; k++) {
            int x = qx + DXH[d] * k, z = qz + DZH[d] * k;
            if (!g.in(x, top, z)) break;
            if (g.isAir(x, top, z)) continue;
            if (g.solidCube(x, top, z) && g.stand16(x, top + 1, z) == 0 && !scaffold.contains(g.idx(x, top, z))) best = k;
            break;
        }
        int b = best <= 2 ? 0 : best <= 4 ? 1 : best <= 8 ? 2 : 3;
        colAlt[b]++; colAltPieces[b] += h;
    }
}
