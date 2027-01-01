package mcb.bot;

import mcb.game.Hit;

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
 * What the parts of the builder share: the picture of the site, what is carried and where the supplies are, which
 * temporary blocks stand where, what has been put off, plus the small helpers everything uses. The builder itself
 * is the chain {@link BuildState} - {@link Moves} - {@link Placing} - {@link Stances} - {@link Scaffolds} -
 * {@link Supplies} - {@link Builder}; each class holds one concern, and what a lower one needs from a higher one
 * is declared here.
 */
abstract class BuildState extends Body {
    final Oracle oracle;
    final List<Site.Stock> stock;
    /** The loose block in use (the client mod changes to another kind when this one runs out: {@link #switchLoose}). */
    int scaffoldItem;
    int scaffoldState;
    final int[] looseStates;
    /** The climbable kind of temporary block (real scaffolding): put up as columns that stay until they are in the way or the build is done. */
    final int towerItem = ItemInfo.SCAFFOLDING;
    final Nav nav;
    final IntOpenHashSet scaffold = new IntOpenHashSet();
    final int[] scaffoldInColumn;         // per (x,z) column: number of scaffold cells
    final short[] columnTop;              // per (x,z) column: highest target y (world), or Short.MIN_VALUE
    final BitSet skipped;
    final Click click = new Click();
    final IntOpenHashSet badStand = new IntOpenHashSet();
    public long skippedCells, trips, scaffoldPlaced, replans, plans, planFails;
    /** (cheat ladder) temporary pieces taken out again / times the bot found itself without any loose block */
    public long scaffoldRemoved, looseOut, scaffoldPeak;
    /** Wall-clock budget for one build in milliseconds (a safety net for the batch runner; 0 = none). */
    public long wallLimitMs;
    long wallStart = System.currentTimeMillis();
    public final TreeMap<String, Integer> skipReasons = new TreeMap<>();
    public String status = "";

    /** True when the supplies are the site's own depot of double chests (the headless runs, the singleplayer mod);
     *  false when they are containers someone registered (the client mod), read by {@code Supplies.survey}. */
    final boolean depot;
    /** (idea-fluids) the site, for its target's fluid cells */
    final Site site;

    BuildState(Client c, Grid g, Site site, Oracle oracle, Rules rules) {
        super(c, g, rules);
        this.site = site;
        this.oracle = oracle;
        this.depot = site.depot;
        this.stock = site.stock;
        this.scaffoldItem = site.scaffoldItem;
        this.scaffoldState = site.scaffoldState;
        this.looseStates = site.looseStates;
        this.nav = new Nav(g, scaffold);
        this.nav.lowPillar = true;
        this.nav.dryClimb = Fail.DRYCLIMB;
        this.nav.streamCost = Nav.C_STREAM;
        this.nav.maxFall16 = rules.maxFall16;
        // GAP: no gap jumps in the clean-up
        this.nav.gapGate = () -> !cleaning;
        this.nav.towerRule = this::towerOk;
        // WALK_WAY (Rust `wing_on`, nav.rs): the search's scaffold rule is tested in Nav; the rest in the Rust order.
        // WINGS (scaffold experiment): walkway moves in every build's main pass, not only one behind its pace. (Rust's `!probe`,
        // `!no_wings` and ckpt::armed have no Java counterpart: there are no probe searches, and no_wings is only ever
        // set by the `walkdown` part, which is left out.)
        this.nav.wingGate = () -> haveTower && !noScaffoldNav && !towersOff && (cleaning ? (Fail.CLEANWING & 1) != 0 : !mainDone || (Fail.CLEANWING & 2) != 0);   // (MCB_CLEANWING: Fail)
        this.nav.stiltGate = () -> count(scaffoldItem) > 0;
        this.nav.freeStilts = true;
        this.skipped = new BitSet(g.cur.length);
        this.scaffoldInColumn = new int[g.nx * g.nz];
        this.columnTop = new short[g.nx * g.nz];
        java.util.Arrays.fill(columnTop, Short.MIN_VALUE);
        for (int y = g.oy; y < g.oy + g.sy; y++) for (int z = g.oz; z < g.oz + g.sz; z++) for (int x = g.ox; x < g.ox + g.sx; x++) {
            if (g.tgt[g.idx(x, y, z)] != 0) columnTop[col(x, z)] = (short) y;
        }
        if (depot) {
            int chest = StateInfo.defaultState("chest");
            for (Site.Stock s : stock) {
                g.set(s.chestX, s.chestY, s.chestZ, chest);
                g.set(s.chestX + 1, s.chestY, s.chestZ, chest);
            }
        } else {
            // registered containers are real blocks the grid already holds; only remember where they are
            for (long p : site.containerBlocks) supplyBlocks.add(p);
        }
    }

    // Where the bot stands to open a supply container, and the point on it that it looks at. The depot's chests are
    // reached from the aisle in front of them, on the ground; registered containers carry their own (Site.Stock).
    int standX(Site.Stock s) { return depot ? s.chestX : s.ax; }
    int standY(Site.Stock s) { return depot ? g.oy : s.ay; }
    int standZ(Site.Stock s) { return depot ? s.chestZ + 1 : s.az; }
    double lookX(Site.Stock s) { return depot ? s.chestX + 0.5 : s.px; }
    double lookY(Site.Stock s) { return depot ? s.chestY + 0.45 : s.py; }
    double lookZ(Site.Stock s) { return depot ? s.chestZ + 0.7 : s.pz; }

    /**
     * HANGBREAK (deaths experiment; only where falls hurt): no break that would bring down the
     * scaffolding piece the bot stands on (or in) when that piece hangs over more air than a capped drop. Vanilla's
     * scaffolding distance (ScaffoldingBlock.getDistance: the piece below's distance, or 0 on a sturdy top; else the
     * least neighbour's + 1; 7 = it falls) is worked out again around the bot with the block gone. Covers every break
     * path at once (the clean-up sweep, rope and column take-downs, a walk's take-down of the way behind): ac5481c6 died
     * both ways, from the sweep (GAP off) and from a column take-down while on its walkway (GAP on).
     * FOOTFIX (deaths experiment; only where falls hurt): two clean-up take-down falls of 4+ blocks (the real client's
     * "paused: falling" after every cell is placed): see dangerousBreak and hangBreak.
     */
    public long hangBreaks;
    boolean hangBreak(int bx, int by, int bz) {
        if (PIECE_HOLD) return piecesGo(bx, by, bz);
        int fx = cx(), fy = cy(), fz = cz();
        int py;
        if (g.in(fx, fy, fz) && StateInfo.scaffolding[g.get(fx, fy, fz)]) py = fy;
        else if (g.in(fx, fy - 1, fz) && StateInfo.scaffolding[g.get(fx, fy - 1, fz)]) py = fy - 1;
        else return false;
        // the piece's own column down to what carries it; a column on a solid block is not at risk from a side break
        int ly = py;
        while (g.in(fx, ly - 1, fz) && StateInfo.scaffolding[g.get(fx, ly - 1, fz)]) ly--;
        int under = g.get(fx, ly - 1, fz);
        if (!(fx == bx && fz == bz && by < ly) && !StateInfo.walkThrough[under]) return false;   // (stands on a column on the ground)
        // the drop if it goes: down from the piece's level to the first thing that stops the fall
        int d = 0;
        while (g.in(fx, py - 1 - d, fz) && (g.passable(fx, py - 1 - d, fz) || (fx == bx && fz == bz && py - 1 - d == by)) && d * 16 <= nav.maxFall16 + 16) d++;
        // FOOTFIX: the fall starts at the feet; standing ON the piece (py = fy - 1) the bot also falls through the piece's
        // own cell, one block more than the cells below it (03e20e70: 3 cells below = 48/16 passed, the real drop was 4.0)
        if ((d + (fy - py)) * 16 <= nav.maxFall16) return false;
        if (Math.abs(bx - fx) > 8 || Math.abs(bz - fz) > 8 || by > py) return false;
        return scaffoldDistanceWithout(fx, py, fz, bx, by, bz) >= 7;
    }
    /** (MCB_PIECEHOLD) hangBreak for what the body really rests on: every piece under its feet, not only the one in the column of its middle, and the one below a piece it is inside of, where it
     *  stands on that one's top and not on the tray of its own. */
    private boolean piecesGo(int bx, int by, int bz) {
        double px = c.x(), pz = c.z(), up = c.y() - cy();
        int fx = cx(), fy = cy(), fz = cz();
        boolean any = false;
        for (int x = (int) Math.floor(px - 0.3); x <= (int) Math.floor(px + 0.3); x++) for (int z = (int) Math.floor(pz - 0.3); z <= (int) Math.floor(pz + 0.3); z++) for (int y = fy; y >= fy - 1; y--) {
            int s = g.get(x, y, z);
            if (s == 0 || x == bx && y == by && z == bz) continue;
            if (StateInfo.scaffolding[s]) {
                if (y == fy ? up < 0.1 || up > 0.2 : up > 0.05) continue;   // (it stands on the tray of a hanging piece, or on the top)
                if (pieceHeld(x, y, z, true, bx, by, bz)) return false;
                any = true;
            } else if (!StateInfo.walkThrough[s] && !Nav.narrowTop(s) && Math.abs(y - fy + StateInfo.colTop[s] / 16.0 - up) < 0.05) return false;
        }
        if (!any) return false;
        int d = 0;
        for (; d * 16 <= nav.maxFall16; d++) {
            int y = fy - 1 - d;
            if (!g.in(fx, y, fz) || !(g.passable(fx, y, fz) || StateInfo.scaffolding[g.get(fx, y, fz)] || fx == bx && y == by && fz == bz)) break;
        }
        return d * 16 > nav.maxFall16;
    }
    private boolean piece(int x, int y, int z, boolean gone, int bx, int by, int bz) { return !(gone && x == bx && y == by && z == bz) && g.in(x, y, z) && StateInfo.scaffolding[g.get(x, y, z)]; }
    /** (MCB_PIECEHOLD) Does something hold this piece of scaffolding, by the game's rule (ScaffoldingBlock.getDistance, once all has come to rest): down through pieces for nothing, sideways one
     *  each and six at most, to a piece on a full top. gone: with the block at (bx,by,bz) taken away. */
    boolean pieceHeld(int x, int y, int z, boolean gone, int bx, int by, int bz) {
        java.util.ArrayList<int[]> now = new java.util.ArrayList<>();
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        now.add(new int[] {x, y, z});
        for (int far = 0; far < 7; far++) {
            java.util.ArrayList<int[]> next = new java.util.ArrayList<>();
            for (int[] p : now) {
                int a = p[0], b = p[1], e = p[2];
                while (seen.add(Grid.outKey(a, b, e))) {
                    if (far < 6) for (int d = 0; d < 4; d++) if (piece(a + DXH[d], b, e + DZH[d], gone, bx, by, bz)) next.add(new int[] {a + DXH[d], b, e + DZH[d]});
                    if (!piece(a, b - 1, e, gone, bx, by, bz)) { if (!(gone && a == bx && b - 1 == by && e == bz) && StateInfo.sturdyTop[g.get(a, b - 1, e)]) return true; break; }
                    b--;
                }
            }
            now = next;
        }
        return false;
    }
    /** (MCB_PIECEHOLD) the tick a piece of scaffolding last went */
    long pieceGone = -1000;

    /** (MCB_PIECEHOLD) In the air, or on pieces that hang on nothing any more: does what it is about to break carry what it comes down on, over a drop that hurts? (In the simulator it took the
     *  hold from its own two pieces, began to break the block under them while they went, and fell through it: 30 blocks. And in the middle of a jump it broke the foot of the pieces it had
     *  jumped from: 48 blocks.) */
    private boolean landsOn(int x, int y, int z) {
        double px = c.x(), pz = c.z(), up = c.y() - cy();
        int fy = cy(), x0 = (int) Math.floor(px - 0.3), x1 = (int) Math.floor(px + 0.3), z0 = (int) Math.floor(pz - 0.3), z1 = (int) Math.floor(pz + 0.3);
        for (int a = x0; a <= x1; a++) for (int b = z0; b <= z1; b++) {
            int s = g.get(a, fy, b);
            if (StateInfo.fluid[s] || StateInfo.climbable[s] && !StateInfo.scaffolding[s]) return false;
            if (StateInfo.scaffolding[s]) { if (pieceHeld(a, fy, b, true, x, y, z)) return false; }
            else if (s != 0 && !StateInfo.walkThrough[s] && StateInfo.colTop[s] > 0 && up > StateInfo.colTop[s] / 16.0 - 0.05) return false;
        }
        int most = nav.maxFall16 + fallSlack16;
        return (fy - 1 - floorBelow(x0, x1, z0, z1, true, x, y, z)) * 16 > most && (fy - 1 - floorBelow(x0, x1, z0, z1, false, x, y, z)) * 16 <= most;
    }
    private int floorBelow(int x0, int x1, int z0, int z1, boolean gone, int x, int y, int z) {
        int fy = cy(), best = fy - 40;
        for (int a = x0; a <= x1; a++) for (int b = z0; b <= z1; b++) for (int yy = fy - 1; yy > best; yy--) {
            int s = g.get(a, yy, b);
            if (s == 0 || gone && a == x && yy == y && b == z) continue;
            if (StateInfo.fluid[s] || StateInfo.climbable[s] && !StateInfo.scaffolding[s]
                || (StateInfo.scaffolding[s] ? pieceHeld(a, yy, b, gone, x, y, z) : !StateInfo.walkThrough[s] && !Nav.narrowTop(s))) { best = yy; break; }
        }
        return best;
    }

    /** Vanilla scaffolding distance of the piece at (px,py,pz) with the block at (bx,by,bz) gone: worked level by level
     *  from the ground up over the 17x17 columns around it (below first, then the level's neighbours to a fixed point). */
    int scaffoldDistanceWithout(int px, int py, int pz, int bx, int by, int bz) {
        final int R = 8, W = 2 * R + 1;
        int y0 = py;
        for (int dx = -R; dx <= R; dx++) for (int dz = -R; dz <= R; dz++) {
            int yy = py;
            while (yy > g.y0 && g.in(px + dx, yy, pz + dz) && StateInfo.scaffolding[g.get(px + dx, yy, pz + dz)]) yy--;
            y0 = Math.min(y0, yy + 1);
        }
        int[] below = new int[W * W], cur = new int[W * W];
        java.util.Arrays.fill(below, -1);   // -1: no scaffolding below
        for (int y = y0; y <= py; y++) {
            for (int dx = -R; dx <= R; dx++) for (int dz = -R; dz <= R; dz++) {
                int x = px + dx, z = pz + dz, k = (dx + R) * W + (dz + R);
                boolean gone = x == bx && y == by && z == bz;
                int s = gone || !g.in(x, y, z) ? 0 : g.get(x, y, z);
                if (!StateInfo.scaffolding[s]) { cur[k] = -1; continue; }
                int b = below[k];
                boolean belowGone = x == bx && y - 1 == by && z == bz;
                int sb = belowGone ? 0 : g.get(x, y - 1, z);
                if (b >= 0) cur[k] = b;
                else if (StateInfo.scaffolding[sb]) cur[k] = 7;   // (a piece below that falls: no support)
                else cur[k] = !belowGone && StateInfo.sturdyTop[sb] ? 0 : 7;
            }
            for (boolean changed = true; changed; ) {
                changed = false;
                for (int k = 0; k < W * W; k++) {
                    if (cur[k] <= 0) continue;
                    int i = k / W, j = k % W, best = cur[k];
                    if (i > 0 && cur[k - W] >= 0) best = Math.min(best, cur[k - W] + 1);
                    if (i < W - 1 && cur[k + W] >= 0) best = Math.min(best, cur[k + W] + 1);
                    if (j > 0 && cur[k - 1] >= 0) best = Math.min(best, cur[k - 1] + 1);
                    if (j < W - 1 && cur[k + 1] >= 0) best = Math.min(best, cur[k + 1] + 1);
                    if (best < cur[k]) { cur[k] = best; changed = true; }
                }
            }
            for (int k = 0; k < W * W; k++) below[k] = cur[k] >= 7 ? -1 : cur[k];   // (a piece at 7 falls: nothing above stands on it)
            if (y == y0 - 1) break;
        }
        int v = cur[R * W + R];
        return v < 0 ? 7 : v;
    }

    /** STEP_OFF: more fall allowed for one break (Scaffolds.undoRopeImpl) */
    int fallSlack16;
    /** ({@link Rules#fallDamage}) Would breaking (x,y,z) - with a scaffolding column, everything of it above too -
     *  take away all that carries the bot, over a drop that hurts? */
    static final boolean FOOT_SIDE = Sw.env("MCB_FOOTSIDE") != null;
    /** MCB_THINCATCH: a cobweb ends a fall (the game forgets it there; the next begins below it), and a pane or bars under the middle of the body carry it. Without it the fall was counted past
     *  both, down to the next whole floor: the search planned the drop onto them, the break was refused, and the bot asked again to the end (fbaaa74e, course 204). */
    static final boolean THIN_CATCH = Sw.env("MCB_THINCATCH") != null;
    @Override protected boolean dangerousBreak(int x, int y, int z) {
        if (!rules.fallDamage) return false;
        if (PIECE_HOLD && (!c.onGround() || ticks - Math.max(pieceGone, brokeAt) <= 100) && landsOn(x, y, z)) { hangBreaks++; return true; }
        if (!c.onGround()) return false;
        if (hangBreak(x, y, z)) { hangBreaks++; return true; }
        int fx = cx(), fy = cy(), fz = cz();
        boolean tower = StateInfo.scaffolding[g.get(x, y, z)];
        int top = y;
        if (tower) while (top < fy + 2 && g.isTower(x, top + 1, z)) top++;
        final int topF = top;
        java.util.function.IntPredicate goneAt = yy -> yy == y || (tower && yy > y && yy <= topF);
        double px = c.x(), pz = c.z();
        boolean touched = false, kept = false;
        for (int bx = (int) Math.floor(px - 0.3); bx <= (int) Math.floor(px + 0.3); bx++)
            for (int bz = (int) Math.floor(pz - 0.3); bz <= (int) Math.floor(pz + 0.3); bz++)
                for (int yy = fy - 1; yy <= fy; yy++) {
                    int s = g.get(bx, yy, bz);
                    if (s == 0 || (StateInfo.walkThrough[s] && !StateInfo.scaffolding[s])) continue;
                    if (yy == fy && StateInfo.colTop[s] <= 0) continue;
                    // FOOTFIX: a scaffolding piece the feet are inside holds nothing (its top is above the feet; from inside
                    // it is no floor): 5294622b stood on a moss block inside a piece and broke the moss
                    if (yy == fy && StateInfo.scaffolding[s] && c.y() - fy < 0.05) continue;
                    // MCB_FOOTSIDE: a block at the height of the feet carries the body only from its top. One that reaches higher stands
                    // beside it: the pane in whose corner the bot was squeezed in counted as its floor, the pane below (narrow) did not,
                    // and it was not allowed to break its way out (fbaaa74e in the simulator: there to the end)
                    if (yy == fy && FOOT_SIDE && c.y() - fy < StateInfo.colTop[s] / 16.0 - 0.05) continue;
                    // HANGBREAK: a narrow top (a lantern - maybe hanging from the very block -, chain, end rod) is no footing (32ce05ce)
                    if (Nav.narrowTop(s) && !(bx == x && bz == z && goneAt.test(yy))) continue;
                    if (bx == x && bz == z && goneAt.test(yy)) touched = true; else kept = true;
                }
        if (!touched || kept) return false;
        int ty = fy - 1, from = fy;
        boolean over = THIN_CATCH && Math.abs(px - fx - 0.5) < 0.3 && Math.abs(pz - fz - 0.5) < 0.3;
        while (ty > fy - 40) {
            int s = g.get(fx, ty, fz);
            boolean gone = fx == x && fz == z && goneAt.test(ty);
            if (!gone && THIN_CATCH && StateInfo.cobweb[s]) from = ty;   // (and below the web it falls from there: the body sinks through it)
            if (!gone && over && Nav.thinTop(s)) break;
            // (caught on the way by a ladder; MCB_PIECEHOLD: a real one. A closed trapdoor, a rung only once it is opened, passed for one: it dug the block from under itself, 36 blocks, dead. 5e9c9036)
            if (!gone && s != 0 && StateInfo.rung[s] != 0 && (StateInfo.climbable[s] || !PIECE_HOLD)) return false;
            // (scaffolding is no catch: a player falling onto it from above lands on its top and takes the damage)
            if (!gone && s != 0 && (!StateInfo.walkThrough[s] || StateInfo.scaffolding[s]) && !Nav.narrowTop(s)) break;
            ty--;
        }
        return (from - (ty + 1)) * 16 > nav.maxFall16 + fallSlack16;
    }

    /** ({@link Rules#ownBlocksOnly}) Inside the build box (never a supply container), or one of the bot's own
     *  temporary blocks. */
    /** (survmid, MCB_TREEFELL) the natural logs of the tree being felled: may be broken outside the box too. */
    protected it.unimi.dsi.fastutil.ints.IntOpenHashSet treeAllow;

    private static final boolean HOT_STAND = Sw.env("MCB_HOTFLOOR") != null, DECAY_STAND = Sw.env("MCB_DECAYSTAND") != null;
    private static boolean[] shaky;
    /** A floor not to stand on for long: magma (MCB_HOTFLOOR; sneaking helps on the way over it only), and natural leaves cut off from their log
     *  (MCB_DECAYSTAND): they decay, and what stood on them falls. */
    static boolean shaky(int s) {
        if (shaky == null) {
            boolean[] b = new boolean[StateInfo.N];
            for (int i = 0; i < b.length; i++) b[i] = HOT_STAND && StateInfo.hot[i]
                || DECAY_STAND && StateInfo.leaves[i] && StateInfo.name(i).contains("distance=7") && StateInfo.name(i).contains("persistent=false");
            shaky = b;
        }
        return shaky[s];
    }
    @Override protected boolean mayBreak(int x, int y, int z) {
        if (bdOwned(x, y, z)) return true;   // (MCB_BLOCKDOWN: a block the descend put there itself)
        if (!rules.ownBlocksOnly) return true;
        if (isSupplyChest(x, y, z)) return false;
        if (g.inBox(x, y, z)) return true;
        if (quarryAllow >= 0 && g.in(x, y, z) && g.idx(x, y, z) == quarryAllow) return true;   // (hugefix: QUARRY)
        if (treeAllow != null && g.in(x, y, z) && treeAllow.contains(g.idx(x, y, z))) return true;   // (survmid: TREEFELL, the felled tree's logs)
        if (pitAllow != null && pitAllow[0] == x && pitAllow[1] == y && pitAllow[2] == z && y < g.oy && (naturalGround(g.get(x, y, z)) || pitIce && StateInfo.ice[g.get(x, y, z)] || StateInfo.walkThrough[g.get(x, y, z)] && !StateInfo.water[g.get(x, y, z)] && !StateInfo.hazard[g.get(x, y, z)])) return true;   // (a plant in the feet cell too)   // (survmid: PITESCAPE)
        if (untrapAllow >= 0 && g.in(x, y, z) && g.idx(x, y, z) == untrapAllow) return true;   // (despawn: UNTRAP step-down, one natural leaf/plant cell)
        if (levelAllow >= 0 && g.in(x, y, z) && g.idx(x, y, z) == levelAllow) return true;   // (despawn: LEVELGAP, a plant in a dip cell)
        // (SNOWDIG) powder snow in the way may be broken anywhere (it drops nothing; the judge looks only at the box)
        if (Nav.SNOW_DIG && StateInfo.powder[g.get(x, y, z)]) return true;
        if (ringPlants && ringPlant(x, y, z)) return true;
        return g.in(x, y, z) && scaffold.contains(g.idx(x, y, z));
    }

    /** A fern or grass in the ring just round the box may be broken: a replaceable
     *  plant beside the target takes the click (and the glass) instead of the cell, "click on .. would give air at 4,0,0". On only
     *  during {@link Builder#clearRingPlants}. */
    boolean ringPlants;
    /** The loose ground plants of worldgen. Not vines, glow lichen or snow layers (put up or laid as decoration), nor anything
     *  else a click would replace. */
    static final java.util.Set<String> RING_PLANTS = java.util.Set.of("short_grass", "tall_grass", "fern", "large_fern",
        "dead_bush", "short_dry_grass", "tall_dry_grass", "bush");
    /** A cell of the ring holding one of {@link #RING_PLANTS}. */
    public boolean ringPlant(int x, int y, int z) {
        if (!g.in(x, y, z) || g.inBox(x, y, z)) return false;
        if (x < g.ox - 1 || x > g.ox + g.sx || z < g.oz - 1 || z > g.oz + g.sz || y < g.oy || y > g.oy + g.sy) return false;
        int w = g.get(x, y, z);
        return w != 0 && RING_PLANTS.contains(StateInfo.blockName[w]) && !scaffold.contains(g.idx(x, y, z));
    }
    /** (hugefix: QUARRY) the one ground cell outside the box that may be broken now. */
    int quarryAllow = -1;
    /** (despawn: MCB_UNTRAP) the one natural leaf / plant cell under the bot's feet that its step-down may break now. */
    int untrapAllow = -1;
    /** (survmid) MCB_PITESCAPE: the one cell over the bot's head it may break while climbing out of a pit below the floor. */
    int[] pitAllow;
    /** (MCB_BREATHE) That cell may be ice too: the way up out of a frozen lake. */
    boolean pitIce;
    /** (survmid) Natural ground a pit can be made of (as the quarry digs): never something a player could have built. */
    static boolean naturalGround(int s) {
        if (s == 0) return false;
        String n = StateInfo.name(s);
        int k = n.indexOf('['); if (k >= 0) n = n.substring(0, k);
        n = n.replace("minecraft:", "");
        return n.equals("dirt") || n.equals("coarse_dirt") || n.equals("rooted_dirt") || n.equals("grass_block") || n.equals("podzol") || n.equals("mycelium")
            || n.equals("mud") || n.equals("clay") || n.equals("sand") || n.equals("red_sand") || n.equals("gravel") || n.equals("stone") || n.equals("deepslate")
            || n.equals("granite") || n.equals("diorite") || n.equals("andesite") || n.equals("tuff") || n.equals("calcite") || n.equals("sandstone") || n.equals("red_sandstone")
            || n.equals("terracotta") || n.endsWith("_terracotta") && !n.contains("glazed") || n.equals("moss_block") || n.equals("snow_block") || n.equals("snow")
            || n.endsWith("_leaves") || n.endsWith("_ore") || n.equals("leaf_litter") || n.equals("moss_carpet") || n.equals("dripstone_block") || n.equals("pointed_dripstone");
    }
    /** (despawn: MCB_LEVELGAP) the one dip cell under the floor whose plant may be broken now (it is to be filled). */
    int levelAllow = -1;

    int col(int x, int z) { return (z - g.z0) * g.nx + (x - g.x0); }

    boolean restocking;
    /** (huge round 2: the all-kinds cheat) hands the bot 64 of a build block it lacks; true if it has it now. */
    static final int GIVE_COST = Integer.parseInt(System.getenv().getOrDefault("MCB_GIVE_COST", "0"));
    boolean cheatGive(int item) {
        if (!Cheat.ALL_KINDS || Cheat.giver == null || !Ckpt.armed(ticks) || item == scaffoldItem || item == towerItem || item == mcb.build.ItemInfo.AIR) return false;
        Cheat.giver.accept(item); Cheat.given++;
        // (MCB_GIVE_COST=K) a fetch from storage at hand is not free: K ticks standing still (place, open, take, break)
        for (int k = 0; k < GIVE_COST; k++) { c.releaseKeys(); tick(); }
        return count(item) > 0;
    }
    public long strayScreens;
    /** Ticks spent per kind of activity (the innermost one counts). */
    public final TreeMap<String, Long> tickUse = new TreeMap<>();
    /** (descent experiment) ticks that took the bot lower, per activity. */
    public final TreeMap<String, Long> downUse = new TreeMap<>();
    { Gap.tickUse = tickUse; Gap.extra = () -> ";sS=" + this.nSelf + ";sN=" + this.nNatural + ";sL=" + this.nLean + ";sP=" + this.nPillarStance + ";mP=" + this.nPillarMoves + (((Moves) this).lowPillars > 0 ? ";mPl=" + ((Moves) this).lowPillars : "") + (((Moves) this).lowSteps > 0 ? ";mBl=" + ((Moves) this).lowSteps : "") + ";mB=" + this.nBridgeMoves + ";tw=" + this.nTowerBlocks + ";rt=" + this.routesTravelled + ";rs=" + this.routeSteps + ";trap=" + this.trapsAvoided; }
    String activity = "place";
    String enter(String a) { String old = activity; activity = a; if ("travel".equals(a)) travelFor = old; return old; }
    private String travelFor = "";
    @Override protected String fallTag() { return (mainDone ? "eg_" : "") + activity + ("travel".equals(activity) ? "<" + travelFor : ""); }
    /** (scaffold experiment) counters of the scaffold behaviours, "name:n," each (for the run's row). */
    public String scafCounters() { StringBuilder d = new StringBuilder(); downUse.forEach((k, v) -> d.append("dn_").append(k.replace(' ', '_')).append(':').append(v).append(','));
        fallsBy.forEach((k, v) -> d.append("fall_").append(k.replace(' ', '_')).append(':').append(v).append(','));
        bouncesBy.forEach((k, v) -> d.append("bnc_").append(k.replace(' ', '_')).append(':').append(v).append(',')); return descentCounters() + d + "anyfaceClicks:" + anyfaceClicks + ",anyfaceBreaks:" + anyfaceBreaks + ",anyfaceUses:" + anyfaceUses + "," + scafExtra() + climbStats() + (CATCH ? catchCounters() : "") + deathCounters(); }
    String deathCounters() { return rules.fallDamage ? "hotSneaks:" + hotSneaks + ",safetyPauses:" + safetyPauses + ",pauses40:" + pauses40 + ",pauses39only:" + pauses39only + ",pauses39onlyHurt:" + pauses39onlyHurt + "," : ""; }   // (deaths experiment: overridden in Moves)
    String scafExtra() { return ""; }   // (overridden in Builder)

    /** MCB_LAVAOUT, or null */
    final LavaOut lavaOut = LavaOut.ON ? new LavaOut(this) : null;

    /** (MCB_REPLAY) the activity last reported to Trace.sink */
    private String tracedActivity;
    @Override public void tick() {
        super.tick();
        if (Trace.sink != null && !activity.equals(tracedActivity)) { tracedActivity = activity; Trace.sink.activity(ticks, activity); }
        tickUse.merge(activity, 1L, Long::sum);
        climbTick();
        if (wentDown) downUse.merge(activity, 1L, Long::sum);
        Ckpt.act = activity; Ckpt.botX = cx(); Ckpt.botY = cy(); Ckpt.botZ = cz(); Ckpt.botTick = ticks;
        if (Ckpt.active()) Ckpt.tick((Builder) this);   // (huge experiment) timeline / checkpoint / resume
        if (restocking) tickUse.merge(activity.equals("travel") ? "travel_restock" : "in_restock", 1L, Long::sum);   // (huge: subsets, not extra ticks)
        if (Cheat.ANY && Ckpt.armed(ticks)) {
            if (Cheat.freeActivity(activity)) { freed++; if (Cheat.FREE_UP && (activity.equals("pillar") || activity.equals("bridge") || activity.equals("tower"))) freedUp++; else freedDown++; }
            else if (Cheat.FREE_RESTOCK && restocking) { freed++; Cheat.freedRestock++; }
            else if (Cheat.FREE_TRAVEL && activity.equals("travel")) { freed++; Cheat.freedTravel++; }
        }
        if (!restocking && c.screenOpen() && !inventoryOpenByMe) {
            // a click opened some block's screen (a chest, a hopper ...): close it again, or the bot stands frozen
            strayScreens++;
            if (verbose && strayScreens < 10) { log("UNEXPECTED SCREEN " + c.menuName() + " lastHit=" + (c.lastHit() == null ? "none" : StateInfo.name(g.get(c.lastHit().x, c.lastHit().y, c.lastHit().z)))); new Exception().printStackTrace(System.out); }
            c.closeScreen();
            super.tick();
        }
        if (lavaOut != null) lavaOut.hook();
        webHook();
        if (wallLimitMs > 0 && (ticks & 63) == 0 && System.currentTimeMillis() - wallStart > wallLimitMs) throw new OutOfTime();
    }

    int failLogs, trapLogs, digLogs, tunnelLogs, clickDbgLogs, tryLogs;
    boolean fail(String why) { if (verbose && failLogs++ < 60) log("FAIL " + why); return false; }

    void log(String m) { if (verbose) System.out.println("[t" + ticks + " @" + (cx() - g.ox) + "," + (cy() - g.oy) + "," + (cz() - g.oz) + "] " + m); }
    String rel(int x, int y, int z) { return (x - g.ox) + "," + (y - g.oy) + "," + (z - g.oz); }

    @Override protected void onBlockChange(int x, int y, int z, int state) {
        int before = g.in(x, y, z) ? g.cur[g.idx(x, y, z)] : 0;
        super.onBlockChange(x, y, z, state);
        if (!g.in(x, y, z)) return;
        if (LavaOut.NEAR && lavaOut != null && StateInfo.lava[state] && !StateInfo.lava[before]) lavaOut.comes(x, y, z, state);
        if (StateInfo.scaffolding[before] && !StateInfo.scaffolding[state]) pieceGone = ticks;
        if (Trace2.ON) {   // (huge: Trace2) target cells that came right / went wrong in the bot's picture
            int ti = g.idx(x, y, z), t = g.tgt[ti];
            if (t != 0 && !StateInfo.secondary[t]) {
                boolean was = matches(before, t), now = matches(g.cur[ti], t);
                if (was != now) Trace2.cell((Builder) this, now ? '+' : '-', ti, state);
            }
        }
        if (WATCH != null && x - g.ox == WATCH[0] && y - g.oy == WATCH[1] && z - g.oz == WATCH[2]) {
            log("WATCH " + rel(x, y, z) + " -> " + StateInfo.name(state) + " by " + StackWalker.getInstance().walk(st -> st.skip(3).limit(7).map(f -> f.getMethodName()).toList()) + " lastHit=" + (c.lastHit() == null ? "none" : rel(c.lastHit().x, c.lastHit().y, c.lastHit().z)));
        }
        int i = g.idx(x, y, z);
        if (!g.inBox(x, y, z)) noteOutside(i, before, state);
        if (StateInfo.technical[state] && pistonFaces(x, y, z)) { machineLive = true; if (g.tgt[i] != 0) pushedInto.set(i); }
        if (!StateInfo.air[state] && !mainDone && doorWaiters.containsKey(i)) doorEvents.add(i);
        // (a temporary block that stood in water leaves the water, not air)
        if (StateInfo.plainFluid(state) && scaffold.remove(i)) { lastTempGone = ticks; if (Trace.sink != null) Trace.sink.temp(ticks, x, y, z, false); scaffoldInColumn[col(x, z)]--; scaffoldRemoved++; churnGone.put(i, ticks); }
        // the remembered way out (see wayOut): gone when anything was taken away, or something now stands in it
        worldEdits++;   // (THOUGHT_WAY: a world-in-thought is the same only while nothing really changes)
        if (exitValid && (StateInfo.air[state] || exitCells.contains(i))) exitValid = false;
        if (StateInfo.air[state] && scaffold.contains(i)) lastTempGone = ticks;   // (PICKUP: its drop is about to land)
        if (StateInfo.air[state]) { if (scaffold.remove(i)) { if (Trace.sink != null) Trace.sink.temp(ticks, x, y, z, false); scaffoldInColumn[col(x, z)]--; scaffoldRemoved++; churnGone.put(i, ticks); } }
        else if (!groundTurned(x, y, z, before, state) && appeared.size() < 100000) appeared.add(i);
        // a finished cell that changed again (toggled by a stray click, lost its support ...) is looked at once more
        if (g.tgt[i] != 0 && colNext != null && g.inBox(x, y, z) && colNext[col(x, z)] > y && changedAgain.size() < 100000) changedAgain.add(i);
    }

    /** Outside the box, grass that turned to dirt (water ran over it) or dirt that grass spread onto: the same ground as before, not a block
     *  that came there. Beside a spring the clean-up took such cells for the bot's own temporary blocks and dug the bank away, minutes on end
     *  (seen at a spring). In the box the ground is cleared as before; so is one that is on the clean-up's list already. */
    boolean groundTurned(int x, int y, int z, int before, int now) {
        return !g.inBox(x, y, z) && (isBlock(before, "dirt") && isBlock(now, "grass_block") || isBlock(before, "grass_block") && isBlock(now, "dirt"));
    }
    private static boolean isBlock(int state, String name) { return state != 0 && name.equals(StateInfo.blockName[state]); }

    /** The last plain way found from the bot to the chests: the cells stood in, and every cell the body passes through. */
    final IntOpenHashSet exitNodes = new IntOpenHashSet(), exitCells = new IntOpenHashSet();
    long worldEdits;
    boolean exitValid;
    final it.unimi.dsi.fastutil.ints.IntArrayList doorEvents = new it.unimi.dsi.fastutil.ints.IntArrayList();
    final it.unimi.dsi.fastutil.ints.IntArrayList changedAgain = new it.unimi.dsi.fastutil.ints.IntArrayList();
    boolean watched(int x, int y, int z) { return WATCH != null && x - g.ox == WATCH[0] && y - g.oy == WATCH[1] && z - g.oz == WATCH[2]; }
    static final int[] WATCH = System.getenv("MCB_WATCH") == null ? null : java.util.Arrays.stream(System.getenv("MCB_WATCH").split(",")).mapToInt(Integer::parseInt).toArray();

    @Override protected void catchPlaced(int x, int y, int z) { if (g.in(x, y, z)) addScaffold(x, y, z); }

    void addScaffold(int x, int y, int z) {
        // (survmid) PITESCAPE/STRANDHOLD climb out from below the grid: a block placed outside it is not tracked (its
        // index would be negative or another cell's; crashes 5716d071 in cleanupImpl and reclaimLoose)
        if ((Moves.PIT_ESCAPE || Builder.STRAND_HOLD || pitClimbingNow()) && !g.in(x, y, z)) return;
        if (scaffold.add(g.idx(x, y, z))) { if (Trace.sink != null) Trace.sink.temp(ticks, x, y, z, true); scaffoldInColumn[col(x, z)]++; scaffoldPlaced++; scafLog.add(g.idx(x, y, z)); putUp(g.idx(x, y, z)); if (scaffold.size() > scaffoldPeak) scaffoldPeak = scaffold.size(); churnNote(g.idx(x, y, z)); }
    }

    // (frugal experiment, diagnostics; read by the headless runner) where temporary pieces come from: purpose (the first
    // planner frame above the move that put the piece down) x activity; how often a cell is scaffolded again, and how soon
    // after it was taken down; and, each time goTo takes the rope down, how far the next stance is from the rope's end
    public final java.util.TreeMap<String, Long> churnBy = new java.util.TreeMap<>(), churnUd = new java.util.TreeMap<>();
    final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap churnCount = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
    final it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap churnGone = new it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap();
    public long churnRepeat, churnSoon, churnSoon2k, keepUsed;
    long ropeStartTarget = -1;
    static final java.util.Set<String> PLUMBING = java.util.Set.of("addScaffold", "churnNote", "pillar", "pillarImpl", "bridge", "bridgeImpl", "tower", "towerImpl",
            "travel", "travelImpl", "follow", "wing", "placeHelper", "goTo", "route", "routePlan");
    void churnNote(int i) {
        java.util.List<String> fr = StackWalker.getInstance().walk(st -> st.filter(f -> f.getClassName().startsWith("mcb.bot")).limit(14).map(StackWalker.StackFrame::getMethodName).toList());
        String why = "?";
        for (String f : fr) if (!PLUMBING.contains(f)) { why = f; break; }
        churnBy.merge(why + "/" + activity, 1L, Long::sum);
        if (rope.isEmpty()) ropeStartTarget = placed - scaffoldPlaced;
        if (churnCount.addTo(i, 1) > 0) churnRepeat++;
        if (churnGone.containsKey(i)) { long dt = ticks - churnGone.get(i); if (dt <= 600) churnSoon++; else if (dt <= 2400) churnSoon2k++; }
    }
    static String bin(int v, int[] edges) { int k = 0; while (k < edges.length && v > edges[k]) k++; return k == 0 ? "<=" + edges[0] : k == edges.length ? ">" + edges[k - 1] : "" + edges[k]; }
    /** goTo is about to take the rope down for stance st (weights: pieces on the rope) */
    void churnUndo(int[] top, Stance st) {
        int dh = Math.max(Math.abs(st.x - top[4]), Math.abs(st.z - top[6])), dy = st.y - top[5], n = rope.size();
        long cells = ropeStartTarget < 0 ? -1 : (placed - scaffoldPlaced) - ropeStartTarget;
        churnUd.merge("h" + bin(dh, new int[] {0, 1, 2, 4, 8}) + "y" + bin(dy, new int[] {-3, -1, 0, 2}), (long) n, Long::sum);
        churnUd.merge("n" + bin(n, new int[] {1, 3, 7, 15}), (long) n, Long::sum);
        churnUd.merge("c" + bin((int) cells, new int[] {0, 1, 3, 7}), (long) n, Long::sum);
        boolean on = cx() == top[4] && cy() == top[5] && cz() == top[6];
        churnUd.merge("k" + (st.cap ? "cap" : st.column > 0 ? "col" : st.lean >= 0 ? "lean" : "nat") + (on ? "On" : "Off") + (top[0] == Nav.PILLAR ? "P" : "B"), (long) n, Long::sum);
    }
    public String churnStats() {
        StringBuilder sb = new StringBuilder("keep=" + keepUsed + ";orph=" + ropeOrphaned + "/" + ropeUndone + ";rep=" + churnRepeat + ";soon600=" + churnSoon + ";soon2400=" + churnSoon2k + ";cells=" + churnCount.size() + ";cby=");
        churnBy.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue())).limit(14).forEach(e -> sb.append(e.getKey()).append(':').append(e.getValue()).append(','));
        sb.append(";ud=");
        churnUd.forEach((k, v) -> sb.append(k).append(':').append(v).append(','));
        return sb.toString();
    }


    // (climb experiment, diagnostics only) where the climbing goes. Ascent per activity; climb episodes found with a
    // 1-block hysteresis (trough -> peak); per climb of 2+ blocks: target cells placed from trough to the next drop,
    // and whether a climb within 3 columns reached about the same height before (a re-climb); step-ups = landings on
    // ground exactly one block higher than the last landing, while not on a temporary column.
    public final java.util.TreeMap<String, Double> ascBy = new java.util.TreeMap<>();
    double clLastY = Double.NaN, clMin, clMax; boolean clUp = true; long clCells0; int clMaxX, clMaxZ; String clAct = "";
    int clLandY = Integer.MIN_VALUE; double clAscEg, clAsc, clRe, clReMax;
    public long clStepUps, clStepUpsTravel;
    final long[] clN = new long[5]; final double[] clM = new double[5]; final long[] clGainN = new long[4]; final double[] clGainM = new double[4];
    final it.unimi.dsi.fastutil.ints.IntArrayList clPeaks = new it.unimi.dsi.fastutil.ints.IntArrayList();
    final java.util.TreeMap<String, Double> clByAct = new java.util.TreeMap<>();
    long egScafAtMainC() { return mainDone ? egScafAtMain0() : scaffoldPlaced; }
    long egScafAtMain0() { return 0; }
    long tgtPlaced() { return placed - scaffoldPlaced; }
    void climbTick() {
        double y = c.y();
        if (Double.isNaN(clLastY)) { clLastY = y; clMin = clMax = y; clCells0 = tgtPlaced(); return; }
        double dy = y - clLastY;
        if (dy > 1e-6) { clAsc += dy; ascBy.merge(activity, dy, Double::sum); if (mainDone) clAscEg += dy; }
        clLastY = y;
        if (c.onGround()) {
            int fy = cy();
            if (clLandY != Integer.MIN_VALUE && fy == clLandY + 1 && !g.isTower(cx(), fy - 1, cz()) && !(g.in(cx(), fy - 1, cz()) && scaffold.contains(g.idx(cx(), fy - 1, cz())))) { clStepUps++; if (activity.equals("travel")) clStepUpsTravel++; }
            clLandY = fy;
        }
        if (clUp) {
            if (y > clMax) { clMax = y; clMaxX = cx(); clMaxZ = cz(); clAct = activity; }
            if (y <= clMax - 1.0) {
                double gain = clMax - clMin;
                if (gain >= 1.5) {
                    long cells = tgtPlaced() - clCells0;
                    int b = cells == 0 ? 0 : cells <= 2 ? 1 : cells <= 8 ? 2 : cells <= 32 ? 3 : 4;
                    clN[b]++; clM[b] += gain;
                    int gb = gain < 4 ? 0 : gain < 8 ? 1 : gain < 16 ? 2 : 3;
                    clGainN[gb]++; clGainM[gb] += gain;
                    clByAct.merge(clAct, gain, Double::sum);
                    int py = (int) Math.floor(clMax + 1e-4);
                    boolean re = false;
                    for (int k = clPeaks.size() - 3, n = 0; k >= 0 && n < 400 && !re; k -= 3, n++)
                        if (Math.abs(clPeaks.getInt(k) - clMaxX) <= 3 && Math.abs(clPeaks.getInt(k + 2) - clMaxZ) <= 3 && clPeaks.getInt(k + 1) >= py - 1) re = true;
                    if (re) clRe += gain;
                    clPeaks.add(clMaxX); clPeaks.add(py); clPeaks.add(clMaxZ);
                }
                clUp = false; clMin = y;
            }
        } else {
            if (y < clMin) clMin = y;
            if (y >= clMin + 1.0) { clUp = true; clMax = y; clMaxX = cx(); clMaxZ = cz(); clAct = activity; clCells0 = tgtPlaced(); }
        }
    }
    public String climbStats() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("ascent:%.0f,stepUps:%d,stepUpsTravel:%d,reclimbM:%.0f,", clAsc, clStepUps, clStepUpsTravel, clRe));
        String[] cb = {"c0", "c1_2", "c3_8", "c9_32", "c33p"};
        for (int k = 0; k < 5; k++) sb.append("climbs_").append(cb[k]).append(':').append(clN[k]).append('/').append(String.format("%.0f", clM[k])).append(',');
        String[] gb = {"g2_3", "g4_7", "g8_15", "g16p"};
        for (int k = 0; k < 4; k++) sb.append("climbs_").append(gb[k]).append(':').append(clGainN[k]).append('/').append(String.format("%.0f", clGainM[k])).append(',');
        sb.append(String.format("ascEg:%.0f,putOffMain:%d,mainTicks:%d,tempAtMain:%d,tempPlaced:%d,", clAscEg, putOffAtMain, mainTicksAt, egScafAtMainC(), scaffoldPlaced));
        deferReasons.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(5).forEach(e -> sb.append("defer_").append(e.getKey().replaceAll("[^A-Za-z0-9]+", "_")).append(':').append(e.getValue()).append(','));
        ascBy.forEach((k, v) -> sb.append("asc_").append(k.replace(' ', '_')).append(':').append(String.format("%.0f", v)).append(','));
        clByAct.forEach((k, v) -> sb.append("peakAct_").append(k.replace(' ', '_')).append(':').append(String.format("%.0f", v)).append(','));
        if (this instanceof Supplies s && s.unpaidRefused > 0) sb.append("unpaidRefused:").append(s.unpaidRefused).append(',');
        if (lends > 0) sb.append("lends:").append(lends).append(",lentBlocks:").append(lentBlocks).append(',');
        return sb.toString();
    }

    /** Scaffolding is a quick-to-break block; a stray target block may take far longer to break by hand. */
    int breakTicks(int state) {
        float h = StateInfo.destroyTime[state];
        if (h < 0) return -1;
        return (int) Math.min(6000, 20 + h * (StateInfo.needsTool[state] ? 100 : 30) * 1.2f);
    }

    static final class Spec {
        boolean placeable;
        int item;
        int first;        // the state the first click must produce
        char[] table;     // placement table, or null if any click that places the item will do
        boolean multi;    // needs further clicks on itself after the first (double slab, several snow layers ...)
        int content = ItemInfo.NONE;   // potted plant: the plant to put into the pot after placing it (else NONE)
        boolean chest;    // halves of a double chest: which neighbour it joins is decided when the second half goes in
        int tool;         // (MCB_TOOLWORK) farmland / dirt path: placed as `first` (dirt), then this tool (StateInfo.tool numbering) is used on it
    }

    final Spec[] specs = new Spec[StateInfo.N];

    Spec spec(int state) {
        Spec s = specs[state];
        if (s != null) return s;
        s = new Spec();
        specs[state] = s;
        s.item = StateInfo.item[state];
        if (s.item == ItemInfo.AIR || StateInfo.itemCount[state] == 0) return s;
        int first = state;
        if (StateInfo.itemCount[state] > 1) {
            s.multi = true;
            first = StateInfo.firstState[state];
        }
        s.content = StateInfo.contentItem[state];
        if (s.content != ItemInfo.NONE) first = StateInfo.defaultState("flower_pot");
        if (StateInfo.workTool != null && StateInfo.workTool[state] != 0) { s.tool = StateInfo.workTool[state]; first = StateInfo.firstState[state]; }
        s.first = first;
        s.chest = StateInfo.chest[state];
        char[] t = oracle.table(s.item);
        if (StateInfo.manyFaces(state)) t = faceTable(t, state);
        int want = StateInfo.loose[s.first];
        boolean any = false, all = true;
        for (char e : t) {
            if (e != 0 && StateInfo.loose[e] == want) any = true; else all = false;
        }
        s.placeable = any;
        s.table = all ? null : t;
        if (StateInfo.bamboo[state]) { s.placeable = true; s.table = null; }   // (see shootFor)
        // (MCB_COUNTDECOR) the probe has no water, so cane places nowhere there; beside the build's water it does
        if (StateInfo.COUNT_DECOR && mcb.build.Target.FLUIDS && "block.minecraft.sugar_cane".equals(StateInfo.descriptionId[state])) { s.placeable = true; s.table = null; }
        return s;
    }

    /** MCB_CANEWAIT: sugar cane is not clicked before it could stand: on cane, or on ground with water beside it (a source, a
     *  stream or a waterlogged block, SugarCaneBlock.canSurvive). It waits without a click and is taken up again once the water is
     *  there; a build whose water never came clicked 6,549 times for its 75 canes (d426c142). */
    static boolean CANE_WAIT = Sw.env("MCB_CANEWAIT") != null && mcb.build.Target.FLUIDS;   // (without MCB_FLUIDS cane is not placed at all)
    static final String NO_WATER = "no water beside it";
    /** Canes found waiting and not taken up again since. */
    final IntOpenHashSet caneWaited = new IntOpenHashSet();

    static boolean isCane(int state) { return "block.minecraft.sugar_cane".equals(StateInfo.descriptionId[state]); }

    boolean waitsForWater(int x, int y, int z, int t) {
        if (!CANE_WAIT || !StateInfo.COUNT_DECOR || !isCane(t)) return false;
        int below = g.get(x, y - 1, z);
        if (isCane(below)) return false;
        if (StateInfo.replaceable[below]) return true;
        for (int d = 0; d < 4; d++) {
            int s = g.get(x + DXH[d], y - 1, z + DZH[d]);
            if (holdsWater(s) || "frosted_ice".equals(StateInfo.blockName[s])) return false;
        }
        return true;
    }
    /** Water itself, a waterlogged block, or a plant that only grows in it (StateInfo.water is true for the first alone). */
    private static boolean holdsWater(int s) { return StateInfo.water[s] || StateInfo.dewater[s] != s || StateInfo.fluid[s] && !StateInfo.lava[s]; }
    boolean waitsForWater(int i) { return waitsForWater(g.xOf(i), g.yOf(i), g.zOf(i), g.tgt[i]); }

    /** The put-off canes that waited and can stand now, lowest first; each is given once for every time it waited. */
    int[] canesReady() {
        if (caneWaited.isEmpty()) return new int[0];
        it.unimi.dsi.fastutil.ints.IntArrayList l = new it.unimi.dsi.fastutil.ints.IntArrayList();
        for (int i : caneWaited.toIntArray()) {
            if (needs(i) && waitsForWater(i)) continue;
            caneWaited.remove(i);
            if (needs(i) && deferred.contains(i)) l.add(i);
        }
        int[] a = l.toIntArray();
        java.util.Arrays.sort(a);   // (the index goes by height first)
        return a;
    }

    /** (MCB_MULTIFACE) The table for the first face of a state of several: a click that gives any one of them counts as giving the state (which one: by what stands). */
    private static char[] faceTable(char[] t, int state) {
        char[] r = new char[t.length];
        for (int k = 0; k < t.length; k++) if (t[k] != 0 && StateInfo.block[t[k]] == StateInfo.block[state] && (StateInfo.faces[t[k]] & ~StateInfo.faces[state]) == 0) r[k] = (char) state;
        return r;
    }

    /** (gathered builds) grass in a dirt cell is done: the builder's grass cells are dirt cells then, and
     *  grass gets onto them while it works. */
    public boolean grassForDirt;

    boolean matches(int world, int target) {
        if (world == 0) return false;
        if (grassForDirt && mcb.build.Judge.grassOnDirt(target, world)) return true;
        if (StateInfo.canon[world] == StateInfo.canon[target]) return true;
        // bamboo goes in as a shoot; the shoot turns into bamboo when the next piece is put on top of it
        if (shootFor(world, target)) return true;
        // a chest half that waits for (or has found) its other half
        return StateInfo.loose[world] == StateInfo.loose[target] && StateInfo.chest[target];
    }

    /** For a chest cell: the exact state to produce now - joined with its partner if that is there, single otherwise. */
    int chestWant(int x, int y, int z, int t) {
        int type = StateInfo.chestType[t];
        if (type == 0) return t;   // (single)
        int dir = StateInfo.chestLink[t];
        int p = g.get(x + Hit.DX[dir], y, z + Hit.DZ[dir]);
        if (p != 0 && StateInfo.block[p] == StateInfo.block[t]
            && StateInfo.chestFacing[p] == StateInfo.chestFacing[t]
            && StateInfo.chestType[p] != type) return t;
        return StateInfo.chestSingle[t];
    }

    boolean needs(int i) {
        int t = g.tgt[i];
        return t != 0 && !skipped.get(i) && !matches(g.cur[i], t) && !StateInfo.secondary[t] && (mine == null || mine.test(i)) && !(GRASS_DIRT && grassDirtHere && grassOk(i));
    }

    /** (survival3) MCB_GRASSDIRT: the judge's rule of 2026-12-06 ("accept dirt") in the bot's picture: a grass cell
     *  under a target block that kills grass is done with dirt in it (and that dirt is no stray). */
    static final boolean GRASS_DIRT = Sw.env("MCB_GRASSDIRT") != null;
    /** Whether this build goes by it (the client: when the build asks for it). */
    public boolean grassDirtHere = Sw.survival() || Sw.given("MCB_GRASSDIRT");
    boolean grassOk(int i) {
        int t = g.tgt[i], w = g.cur[i];
        if (t == 0 || w == 0 || StateInfo.killsGrass == null) return false;
        if (gGrass < 0) { gGrass = StateInfo.block[StateInfo.defaultState("grass_block")]; gDirt = StateInfo.block[StateInfo.defaultState("dirt")]; }
        if (StateInfo.block[t] != gGrass || (StateInfo.block[w] != gGrass && StateInfo.block[w] != gDirt)) return false;
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
        if (!g.inBox(x, y + 1, z)) return false;
        return StateInfo.killsGrass[g.tgt[g.idx(x, y + 1, z)]];
    }
    private static int gGrass = -1, gDirt = -1;

    /** (multibot) The cells this bot is to build (by grid index; null: all). Others' cells count as done for it. */
    public java.util.function.IntPredicate mine;
    /** (multibot) A partner's temporary block stands in this cell (left alone unless it is in a target cell of mine). */
    public java.util.function.IntPredicate teamTemp;
    /** (multibot) Partners draw on the same chests: take only what the own share needs, and exactly that. */
    public boolean sharedSupply;
    /** (multibot) Chest slots a partner draws on too (after work was handed over): taken from exactly, like sharedSupply. */
    public final java.util.Set<mcb.build.Site.Stock> exactStacks = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    /** (multibot) Is a temporary block of this bot's own in cell i? */
    public boolean ownsTemp(int i) { return scaffold.contains(i); }

    /** (MCB_REPLAY) the reason given to the last skip() call */
    String lastSkipWhy = "";
    void skip(int i, String why) {
        lastSkipWhy = why;
        if (skipped.get(i)) return;
        if (Trace.sink != null) Trace.sink.event(ticks, "skip", g.xOf(i), g.yOf(i), g.zOf(i), why);
        skipped.set(i);
        skippedCells++;
        skipReasons.merge(why, 1, Integer::sum);
        if (verbose && skippedCells < 60) log("skip " + rel(g.xOf(i), g.yOf(i), g.zOf(i)) + " " + StateInfo.name(g.tgt[i]) + ": " + why);
    }

    static final int NONE = Integer.MAX_VALUE;
    int[] colNext;                 // per column: y of its lowest cell still to do, or NONE
    final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap blocked = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
    final IntOpenHashSet deferred = new IntOpenHashSet();
    final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap tries = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
    static final int PLACED = 0, DEFER = 1, SKIP = 2;

    boolean lateToo = true;
    /** Set once every column has been gone through: what is left are the cells that were put off. */
    boolean mainDone;

    final java.util.HashSet<Integer> carried = new java.util.HashSet<>();

    public long escapes;

    public long helped;
    public long fromInside;
    public long chained;
    public long fromClose;
    public long pits;
    /** Set by placeHelper: the helper that carries the helper (or -1). */
    int helperBase = -1;
    /** Set while a block lent for a click is being taken away again (that one always goes). */
    boolean mustRemove;

    /** False during the main part of the build: no stance that cannot be left again, no block that shuts the bot in. */
    boolean acceptTraps;
    public long trapsAvoided, trapChecks, trapSearches;

    public long towersRescued;

    public long misplaced;

    /** Cells outside the box into which a block came while the bot was there: they held nothing, a fluid or a plant that a click replaces. What
     *  stood there before and only changed its state (leaves whose distance changed, a crop, a door, a bank's grass) is the world's or the player's. */
    final IntOpenHashSet cameOutside = new IntOpenHashSet();
    void noteOutside(int i, int before, int now) {
        if (StateInfo.air[now]) cameOutside.remove(i);
        else if (before == 0 || StateInfo.air[before] || StateInfo.replaceable[before]) cameOutside.add(i);
    }
    private boolean[] ownItems;
    /** A stray outside the box can be the bot's own: it came there, and it is a block of the build, scaffolding or a loose block. */
    boolean ownOutside(int i) {
        if (!cameOutside.contains(i)) return false;
        if (ownItems == null) {
            boolean[] own = new boolean[mcb.build.ItemInfo.name.length];
            for (char t : g.tgt) if (t != 0) own[StateInfo.item[t]] = true;
            for (int s : looseStates) own[StateInfo.item[s]] = true;
            if (towerItem >= 0) own[towerItem] = true;
            own[0] = false;
            ownItems = own;
        }
        int it = StateInfo.item[g.cur[i]];
        return it == scaffoldItem || ownItems[it];
    }
    /** Cells where a block appeared since the last look (from the server's block updates). */
    final IntArrayList appeared = new IntArrayList();
    public long strays;

    /** Same block as far as judging goes (a filled cauldron counts as a cauldron ...). */
    static boolean sameKind(int a, int b) {
        return StateInfo.block[StateInfo.canon[a]] == StateInfo.block[StateInfo.canon[b]];
    }

    /** A block of a supply container: in the depot, a chest north of the build; otherwise any block of a registered
     *  container (both halves of a double chest). */
    boolean isSupplyChest(int x, int y, int z) {
        if (!depot) return supplyBlocks.contains(mcb.game.Pos.pack(x, y, z));
        return z < g.oz - 2 && StateInfo.chest[g.get(x, y, z)];
    }
    final it.unimi.dsi.fastutil.longs.LongOpenHashSet supplyBlocks = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

    /** Blocks that turn into one another by themselves and need not be told apart here. */
    /** Is the world block the bamboo shoot that stands in for a piece of bamboo in the target? */
    static boolean shootFor(int world, int target) {
        return StateInfo.bamboo[target] && StateInfo.bambooShoot[world];
    }

    static boolean sameFamily(int a, int b) {
        if (shootFor(a, b) || shootFor(b, a)) return true;
        String na = StateInfo.descriptionId[a], nb = StateInfo.descriptionId[b];
        return na.replace("wall_", "").equals(nb.replace("wall_", "")) || na.replace("_plant", "").equals(nb.replace("_plant", ""));
    }

    /** While planning where to stand for a further click on a block already there: the wanted final state (else 0). */
    int planTopUp;
    /** (MCB_TOOLWORK) While planning where to stand to use a tool on a block already there: the tool's item id (else NONE). */
    int planWork = ItemInfo.NONE;

    static final class Stance {
        int x, y, z;       // the cell to stand in
        int lean = -1;     // 0..3: sneak to the edge towards DXH/DZH[lean] before clicking
        boolean moss;      // to be reached with loose blocks only (no scaffolding column: it will be leant from)
        int column;        // height of the temporary column the stance stands on (0 = none)
        int effort;        // the extra effort (Nav.extraEffort) the way to it was found with: the walk there searches as far
        boolean cap;       // stands on one loose block put on top of a scaffolding column
        int cost;
    }

    static final int[] DXH = {1, -1, 0, 0}, DZH = {0, 0, 1, -1};
    // offsets around a cell, nearest first
    static final int[][] RING;
    static {
        List<int[]> l = new ArrayList<>();
        for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) if (dx * dx + dz * dz <= 17) l.add(new int[] {dx, dz});
        l.sort((a, b) -> (a[0] * a[0] + a[1] * a[1]) - (b[0] * b[0] + b[1] * b[1]));
        RING = l.toArray(new int[0][]);
    }

    /**
     * Where to stand to place (or, with breaking=true, to break) cell (x,y,z). Tries places that exist first,
     * then leaning over the edge of a neighbouring block, then a temporary pillar next to the cell.
     */
    int dbgStand, dbgClick, dbgNav, dbgPillar, dbgPillarClick;

    int layerNow;
    /** Destinations that could not be reached from (about) where the bot is now; forgotten when it moves or builds. */
    final IntOpenHashSet unreachable = new IntOpenHashSet();

    public long unstuck;

    public long mined;
    /** During the last clean-up rounds: scaffolding that got walled in may be reached by breaking through the build. */
    boolean forceMine;
    /** Counts cells in a row for which places to stand existed but none could be reached: the bot is shut in. */
    int shutIn;

    /** The clearing pass also looks for lower columns under a block it can't reach otherwise, and may stand them where the target
     *  comes later ({@code -Dmcb.clearLow=off}: as before). */
    static final boolean CLEAR_LOW = !"off".equals(System.getProperty("mcb.clearLow"));
    /** Set by {@link Builder#clearCell} while it plans a stance and goes there. */
    boolean clearingCell;

    /** Temporary blocks may go where the target has nothing, or where its turn has not come yet (they are removed before it does). */
    /** (idea-fluids) while set: cells where no temporary block may go (the wet cells of the pour phase) */
    java.util.function.IntPredicate tempBan;
    final boolean scaffoldOk(int x, int y, int z) {
        if (!g.in(x, y, z) || !haveScaffold || noScaffoldNav || noPutUp) return false;
        if (tempBan != null && tempBan.test(g.idx(x, y, z))) return false;
        if (stripClosed(x, z) || pistonFaces(x, y, z)) return false;
        if (g.tgt[g.idx(x, y, z)] == 0 || (brokenOut.contains(g.idx(x, y, z)) && g.cur[g.idx(x, y, z)] == 0)) return true;
        if (!g.inBox(x, y, z)) return false;
        if (helperInWanted) return true;
        // (no order of work yet: the clear before the build. Nothing of the target is due, so its columns may stand on the floor-to-be)
        if (colNext == null) return CLEAR_LOW && clearingCell;
        // (relaxNext: also in the column's next cell itself. Only for ways out and for routes that cannot be had
        // otherwise - the way off a spot may be a pillar there (f20cfe46); as a general rule it put loose blocks
        // next to observers and pistons and cost three small redstone builds their pass.)
        return layerNow == Integer.MAX_VALUE || y > colNext[col(x, z)] || (relaxNext && y == colNext[col(x, z)]);
    }

    /**
     * Is this the cell a piston (standing, or still to come) pushes into? A temporary block there gets shoved along
     * with whatever is behind it when the piston fires - or makes it fire. (From the earlier attempt's notes: keeping
     * its helper blocks out of these cells was one of the few things that helped with redstone machines.)
     */
    boolean pistonFaces(int x, int y, int z) {
        if (pushCells == null) {
            // (pistons only ever stand where the target has them: worked out once)
            pushCells = new BitSet(g.tgt.length);
            for (int i = 0; i < g.tgt.length; i++) {
                int st = g.tgt[i];
                if (st == 0 || !StateInfo.pistonBase[st]) continue;
                anyPiston = true;
                int f = StateInfo.facing[st];
                int px = g.xOf(i) + Hit.DX[f], py = g.yOf(i) + Hit.DY[f], pz = g.zOf(i) + Hit.DZ[f];
                if (g.in(px, py, pz)) pushCells.set(g.idx(px, py, pz));
            }
        }
        return pushCells.get(g.idx(x, y, z));
    }

    private BitSet pushCells;
    private boolean anyPiston;
    /** Does the build contain a piston anywhere? (Then it is a machine, and temporary blocks are used sparingly.) */
    boolean hasPistons() { pistonFaces(g.ox, g.oy, g.oz); return anyPiston; }

    /**
     * Which side a door's hinge goes on is forced by what stands beside it when it is placed (a full block on one
     * side only puts the hinge there; a door beside it puts the hinge on the far side). Where the target shows the
     * hinge on the other side, the door has to go in BEFORE whatever would force it: those cells wait for the door.
     * Map: waiting cell -> the door's lower cell.
     */
    private it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap afterDoor;
    /** placed cell -> cells that were waiting for it (to be tried again at once). */
    final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<int[]> doorWaiters = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();
    /** door (lower cell) -> the full blocks beside it that have to stand first. */
    private final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<it.unimi.dsi.fastutil.ints.IntArrayList> doorNeeds = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();

    private static final boolean TRACE_DOORS = System.getenv("MCB_TRACE") != null;

    private void findDoorOrder() {
        afterDoor = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
        afterDoor.defaultReturnValue(-1);
        for (int i = 0; i < g.tgt.length; i++) {
            int t = g.tgt[i];
            if (t == 0 || !StateInfo.door[t]) continue;
            if (!StateInfo.doorLower[t]) continue;
            int facing = StateInfo.doorFacing[t];
            boolean wantRight = StateInfo.doorHingeRight[t];
            int left = Hit.counterClockwise(facing), right = Hit.clockwise(facing);
            int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
            int[] l = {cellOrMinus(x + Hit.DX[left], y, z + Hit.DZ[left]), cellOrMinus(x + Hit.DX[left], y + 1, z + Hit.DZ[left])};
            int[] r = {cellOrMinus(x + Hit.DX[right], y, z + Hit.DZ[right]), cellOrMinus(x + Hit.DX[right], y + 1, z + Hit.DZ[right])};
            int balance = 0;
            for (int c2 : l) if (c2 >= 0 && StateInfo.fullCube[g.tgt[c2]]) balance--;
            for (int c2 : r) if (c2 >= 0 && StateInfo.fullCube[g.tgt[c2]]) balance++;
            boolean leftDoor = l[0] >= 0 && lowerDoor(g.tgt[l[0]]), rightDoor = r[0] >= 0 && lowerDoor(g.tgt[r[0]]);
            boolean forcedRight = (leftDoor && !rightDoor) || balance > 0;
            boolean forcedLeft = !forcedRight && ((rightDoor && !leftDoor) || balance < 0);
            if (!(wantRight ? forcedLeft : forcedRight)) {
                // the finished surroundings give the right hinge (or leave the choice to the click): then the door
                // waits until they ARE finished - half of them could force the other side
                for (int c2 : new int[] {l[0], l[1], r[0], r[1]}) {
                    if (c2 < 0 || !StateInfo.fullCube[g.tgt[c2]]) continue;
                    doorNeeds.computeIfAbsent(i, k -> new it.unimi.dsi.fastutil.ints.IntArrayList()).add(c2);
                    int[] old = doorWaiters.get(c2);
                    int[] now = old == null ? new int[] {i} : java.util.Arrays.copyOf(old, old.length + 1);
                    if (old != null) now[old.length] = i;
                    doorWaiters.put(c2, now);
                }
                continue;
            }
            // the side that forces the wrong hinge waits: its full blocks, or the door on the other side
            it.unimi.dsi.fastutil.ints.IntArrayList wait = new it.unimi.dsi.fastutil.ints.IntArrayList();
            int[] side = wantRight ? l : r;
            for (int c2 : side) if (c2 >= 0 && StateInfo.fullCube[g.tgt[c2]]) wait.add(c2);
            int otherDoor = wantRight ? r[0] : l[0];
            if (otherDoor >= 0 && lowerDoor(g.tgt[otherDoor]) && !(wantRight ? leftDoor : rightDoor)) wait.add(otherDoor);
            for (int k = 0; k < wait.size(); k++) if (afterDoor.get(wait.getInt(k)) < 0 && afterDoor.get(i) != wait.getInt(k)) afterDoor.put(wait.getInt(k), i);
            if (TRACE_DOORS && verbose) log("door " + rel(x, y, z) + " " + StateInfo.name(t) + " balance=" + balance + " forced " + (forcedLeft ? "left" : "right") + ": " + wait.size() + " cells wait for it");
            doorWaiters.put(i, wait.toIntArray());
        }
        moreOrder(afterDoor);
    }

    private int cellOrMinus(int x, int y, int z) { return g.in(x, y, z) ? g.idx(x, y, z) : -1; }

    private static boolean lowerDoor(int t) {
        return t != 0 && StateInfo.door[t] && StateInfo.doorLower[t];
    }

    /** Must this cell still wait for a door beside it to go in first? (Not any more once traps are accepted: by then the door has had its chances.) */
    boolean waitsForDoor(int cell) {
        if (afterDoor == null) findDoorOrder();
        if ((afterDoor.isEmpty() && doorNeeds.isEmpty()) || acceptTraps) return false;
        int door = afterDoor.get(cell);
        if (door >= 0 && needs(door)) return true;
        it.unimi.dsi.fastutil.ints.IntArrayList pre = doorNeeds.get(cell);
        if (pre != null) for (int k = 0; k < pre.size(); k++) if (needs(pre.getInt(k))) return true;
        return false;
    }

    /** Cells in front of a piston's face into which that piston has been seen to push while the build was going on. */
    final BitSet pushedInto = new BitSet();
    /** Set once any piston of the build has fired: from then on nothing more is put in front of pistons until the end. */
    boolean machineLive;

    /**
     * Cells that go in after everything else: iron doors, TNT, and whatever stands in front of a piston that has
     * fired during the build (while the circuit around a piston is half built it may be powered when the finished
     * one is not, and shoves the block away again and again). In a build whose pistons keep still, their cells are
     * built in the normal order - later they may be walled in.
     */
    boolean isLate(int cell) {
        int t = g.tgt[cell];
        return t != 0 && (StateInfo.late[t] || pushedInto.get(cell) || isCobweb(t) || (machineLive && pistonFaces(g.xOf(cell), g.yOf(cell), g.zOf(cell))));
    }

    /** set once the end game's first clean-up is over */
    boolean websToo;
    /** (revision "weblate") Cobwebs are late blocks and wait until the first clean-up is over: the bot cannot move in them. */
    static boolean isCobweb(int state) { return StateInfo.cobweb[state]; }

    /** Cells of the build that the bot itself broke open (to get out of somewhere); they are put back at the end. */
    final IntOpenHashSet brokenOut = new IntOpenHashSet();

    /** False once the bot carries no scaffolding and cannot get more: it then plans without temporary blocks. */
    boolean haveScaffold = true;
    /** Set while looking for a route that must do without new scaffolding (the bot carries too little). */
    boolean noScaffoldNav;
    /** Like noScaffoldNav, but not touched by the errands that set and clear that one for themselves (MCB_ENDMEND: "ban" in the last mend pass, "tidy" and "ban" in the turns). */
    boolean noPutUp;
    /** The pass over put-off cells looks only at cells the bot broke out itself (the mending pass at the very end). */
    boolean mendOnly;
    /** Cells put back by the mending pass after the last clean-up turns. */
    public long mended;
    /** Set for the one try a cell gets before the main pass puts it off: the helper on a second helper is allowed. */
    boolean helperChainNow;
    /** Cells that went in on that try. */
    public long orphans;
    /** Sides of the cell in hand that have had their helper block (bits by direction), and the side of the last one. */
    int helperSkip, helperDir = -1;
    /** Cells placed by the fine search with a helper block standing. */
    public long helpedClose;
    /** Ways found by an enclosed bot on its last try (Moves.enclosed). */
    public long pocketWays;
    /** Scaffold pieces the clean-up does not go for at the moment (it still breaks them where it comes by), or null. */
    it.unimi.dsi.fastutil.ints.IntOpenHashSet leaveAlone;
    /** Every scaffolding piece in the order it was put up. */
    final it.unimi.dsi.fastutil.ints.IntArrayList scafLog = new it.unimi.dsi.fastutil.ints.IntArrayList();
    public long forcedWorse, tidied;

    int inDepot(int it) { int n = 0; for (Site.Stock st : stock) if (st.item == it && st.count > 0) n += st.count; return n; }

    /** (Client mod sites, several loose kinds) Out of the loose block in use - none carried, and none in the containers
     *  or no way to them: go on with another kind the target does not use, one carried first, else one in the
     *  containers. True if it changed. */
    boolean switchLoose() {
        if (looseStates.length < 2 || count(scaffoldItem) > 0 || (!stranded && inDepot(scaffoldItem) > 0)) return false;
        int best = -1;
        for (int pass = 0; pass < 2 && best < 0; pass++)
            for (int st : looseStates) {
                int it = StateInfo.item[st];
                if (it == scaffoldItem) continue;
                if (pass == 0 ? count(it) > 0 : (!stranded && inDepot(it) > 0)) { best = st; break; }
            }
        if (best < 0) return false;
        log("loose blocks: " + StateInfo.name(scaffoldState) + " ran out, going on with " + StateInfo.name(best));
        scaffoldState = best;
        scaffoldItem = StateInfo.item[best];
        looseSwitches++;
        unreachable.clear();
        return true;
    }
    public long looseSwitches;

    /** MCB_LENDBLOCK: no container can be reached and the loose blocks do not get the bot there - it may bridge with plain
     *  blocks the build uses as well (dirt, netherrack, cobblestone), borrowed out of its own bag. Survival (registered
     *  containers) only. They are scaffolding like any other, so the clean-up takes them away again. */
    static final boolean LEND_BLOCK = Sw.env("MCB_LENDBLOCK") != null;
    /** MCB_LENDDOWN: blockDown from a strand may borrow in the same way when the loose blocks are used up. What it lays
     *  it breaks again; what stays is a temporary block like any other. */
    static final boolean LEND_DOWN = LEND_BLOCK && Sw.env("MCB_LENDDOWN") != null;
    /** MCB_STRANDDOWN: a trip of the clean-up that ends stranded, lend() refusing, may end in blockDown as a strand
     *  during the build does (strandHold), once per cell stood on. */
    static final boolean STRAND_DOWN = Sw.env("MCB_STRANDDOWN") != null;
    /** The last trip that ended stranded did so with lend() refusing. */
    boolean lendRefused;
    /** The borrowed state while lending (else 0), and the loose state to go back to. */
    int lentState, lentBack;
    public long lends, lentBlocks;

    /** The state to borrow for a way that takes `moves` loose blocks, or 0: none while another loose kind is carried or
     *  the loose blocks do; else a full block of the loose list that the build uses too (so it is not one of
     *  looseStates), that the bot gets back with its tools, and of which alone the bag holds enough for the rest of the
     *  way - the one carried most. */
    static int lendState(int[] looseStates, int loose, java.util.function.IntUnaryOperator count, boolean pickaxe, int moves) {
        int have = count.applyAsInt(loose);
        if (looseStates.length == 0 || moves <= have) return 0;
        for (int st : looseStates) if (StateInfo.item[st] != loose && count.applyAsInt(StateInfo.item[st]) > 0) return 0;
        int best = 0, most = 0;
        next:
        for (String b : Site.LOOSE) {
            int st = StateInfo.defaultState(b);
            for (int l : looseStates) if (l == st) continue next;
            int n = count.applyAsInt(StateInfo.item[st]);
            if (!StateInfo.fullCube[st] || StateInfo.gravity[st] || (StateInfo.needsTool[st] && !pickaxe) || have + n < moves || n <= most) continue;
            best = st; most = n;
        }
        return best;
    }

    /** The plain block lendState would look at: of the loose list, used by the build, full and got back with the tools,
     *  the one carried most (however few), or 0. */
    static int plainKind(int[] looseStates, java.util.function.IntUnaryOperator count, boolean pickaxe) {
        int best = 0, most = 0;
        next:
        for (String b : Site.LOOSE) {
            int st = StateInfo.defaultState(b);
            for (int l : looseStates) if (l == st) continue next;
            int n = count.applyAsInt(StateInfo.item[st]);
            if (!StateInfo.fullCube[st] || StateInfo.gravity[st] || (StateInfo.needsTool[st] && !pickaxe) || n <= most) continue;
            best = st; most = n;
        }
        return best;
    }

    /** Which condition of lendState says no, or "" if none does. For the trace only. */
    static String lendWhy(int[] looseStates, int loose, java.util.function.IntUnaryOperator count, boolean pickaxe, int moves) {
        int have = count.applyAsInt(loose);
        if (looseStates.length == 0) return "no loose kind";
        if (moves <= have) return "the loose blocks cover the bridges";
        for (int st : looseStates) if (StateInfo.item[st] != loose && count.applyAsInt(StateInfo.item[st]) > 0) return "another loose kind is carried";
        int best = plainKind(looseStates, count, pickaxe);
        if (best == 0) return "no plain kind in the bag";
        return have + count.applyAsInt(StateInfo.item[best]) < moves ? "no single plain kind is enough" : "";
    }

    /** MCB_LENDNO_DEEP (diagnosis, off by default): a lend() whose search found no way searches once more with five times
     *  the node limit and writes what that found into the "lendno" event. Nothing is walked on it. */
    static final boolean LENDNO_DEEP = Sw.env("MCB_LENDNO_DEEP") != null;
    /** The stand cells and reasons a "lendno" has been written for: one event each. */
    final java.util.Set<String> lendNoSeen = new java.util.HashSet<>();

    /** The loose blocks are used up on a way counted with the borrowed ones: on with those. */
    void lendNext() {
        if (lentState == 0 || scaffoldState == lentState || count(scaffoldItem) > 0 || count(StateInfo.item[lentState]) == 0) return;
        log("lending: " + StateInfo.name(scaffoldState) + " ran out, bridging with " + StateInfo.name(lentState));
        scaffoldState = lentState;
        scaffoldItem = StateInfo.item[lentState];
    }

    /** At a container (or the way failed after all): the bag's build blocks are build blocks again. */
    void lendEnd() {
        if (lentState == 0) return;
        log("lending ends: " + StateInfo.name(lentState));
        scaffoldState = lentBack;
        scaffoldItem = StateInfo.item[lentBack];
        lentState = 0;
        unreachable.clear();
    }

    void checkScaffold() {
        switchLoose();
        boolean have = count(scaffoldItem) > 0;
        if (!have && !stranded) for (Site.Stock st : stock) if (st.item == scaffoldItem && st.count > 0) { have = true; break; }
        if (have != haveScaffold) { haveScaffold = have; unreachable.clear(); log(have ? "scaffolding available again" : "out of scaffolding"); }
        boolean tw = count(towerItem) > 0;
        if (!tw && !stranded) for (Site.Stock st : stock) if (st.item == towerItem && st.count > 0) { tw = true; break; }
        if (tw != haveTower) { haveTower = tw; unreachable.clear(); }
    }

    boolean haveTower = true;
    /** Set while only walking and climbing are wanted (taking the rope in). */
    boolean towersOff;

    /** Where a scaffolding column may stand: wherever the target has nothing. (It may be built over: it comes down from its foot.) */
    /** (default3 12-11, "no way to place" C6) MCB_TOWERSTRIP: towers and loose pillars are kept out of the columns next to
     *  a registered supply container (within 1 block, any height) instead of the whole strip north of the box
     *  (z < oz-1). That strip closed every pillar move, so a bot in a pit there (its own harvest shaft, big8 c914dd17 at
     *  z -8) could not climb out with 191 blocks: every route from the pit ended after 3 nodes. Depot: as before (its
     *  chests are north of the build and not registered). Off by default. */
    static final boolean TOWER_STRIP = Sw.env("MCB_TOWERSTRIP") != null;
    private it.unimi.dsi.fastutil.longs.LongOpenHashSet stripCols; private int stripColsN = -1;
    final boolean stripClosed(int x, int z) {
        if (!TOWER_STRIP || depot) return z < g.oz - 1;
        if (stripColsN != supplyBlocks.size()) {   // (containers registered or moved: the closed columns again)
            stripColsN = supplyBlocks.size();
            stripCols = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
            for (long p : supplyBlocks) { int cx = mcb.game.Pos.x(p), cz = mcb.game.Pos.z(p); for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) stripCols.add(((long) (cx + dx) << 32) ^ ((cz + dz) & 0xffffffffL)); }
        }
        return stripCols.contains(((long) x << 32) ^ (z & 0xffffffffL));
    }

    final boolean towerOk(int x, int y, int z) {
        if (!g.in(x, y, z) || !haveTower || noScaffoldNav || noPutUp || towersOff) return false;
        if (tempBan != null && tempBan.test(g.idx(x, y, z))) return false;
        if (stripClosed(x, z)) return false;   // (not among the supply chests: a column there gets in the way of opening them)
        if (pistonFaces(x, y, z)) return false;
        int i = g.idx(x, y, z);
        return g.tgt[i] == 0 || (brokenOut.contains(i) && g.cur[i] == 0);   // (a cell the bot broke its way out through may be borrowed until it is mended)
    }

    /** (MCB_CLEANFREE, the client) From the clean-up on the last four loose blocks stay in the bag: with them the bot gets down from anywhere (Body.blockDown), without
     *  them it stays up there for good. */
    boolean keepsLoose() { return Finish.CLEANFREE && !depot && (cleaning || mainDone); }

    boolean shortOfScaffold() {
        int lent = lentState != 0 && scaffoldState != lentState ? count(StateInfo.item[lentState]) : 0;
        int keep = keepsLoose() ? 4 : 0;
        return (nav.scaffoldMoves > 0 && count(scaffoldItem) + lent - keep < nav.scaffoldMoves) || nav.towerMoves > count(towerItem);
    }

    boolean leaning;

    /**
     * The scaffolding the bot is "hanging on": the pillar and bridge blocks it placed to get where it is, in order.
     * Each entry: {move, from x,y,z, to x,y,z, scaffold cell}. Before the bot goes anywhere else it takes them
     * away again in reverse order, so temporary blocks never pile up behind it.
     */
    final ArrayList<int[]> rope = new ArrayList<>();
    /** TOWER_SERVE (revision "hungtower"): the bot's own way stays up while it walks off from its top (Scaffolds.towerServe). */
    boolean keepRope;
    public long ropeUndone, ropeOrphaned;

    /** The item the next placement needs (so it can be taken in hand before the bot leans out over an edge). */
    int wantHeld = ItemInfo.NONE;

    public long gatesPassed;

    final int[] one = new int[3];
    static final boolean TRACE = System.getenv("MCB_TRACE") != null;

    public long nTowerBlocks, roped;

    /* WALK_WAY (revision "walkway", Rust `rev().walk_way`): in the main pass of a build (WINGS, scaffold experiment: every
     * build's, not only one behind its pace), from the top of a scaffolding column the bot puts a piece out sideways and
     * walks on it (Nav.WING, Moves.wing). Up to Nav.WING_LEN pieces in a row hang on one column, the bottom of a hanging
     * piece counts as a thin floor (Grid.hangFloor), and the clean-up leaves hanging pieces to the last, tries each once
     * and does not wait out a column whose top stays up (Scaffolds). Only the first round: Rust `walkdown` (wing_recs,
     * wings_down) is left out. */
    /** STILT (scaffold experiment): see Nav.STILT; also a block of the build under a walkway piece resets the count. */
    public long nStilts, stiltFails;
    /** WALK_WAY: pieces put out sideways from a column's top (Rust n_wings; not in the result file, as in Rust). */
    public long nWings;
    /** WALK_WAY: a piece of a walkway was left hanging for the clean-up (Rust wings_hang). */
    boolean wingsHang;
    /** WALK_WAY: hanging pieces the clean-up has tried (cell, with bit 30 for a round that may break through; Rust hang_tried). */
    final IntOpenHashSet hangTried = new IntOpenHashSet();

    /* COVER_TOUR (revision "covertour", Rust `rev().cover_tour`, cover.rs): in the main pass of a build behind its pace,
     * before the next cell is picked the bot walks (nothing new put up) to the spot within four blocks that serves the
     * most cells now under its own rules, and places them there (Builder.coverTour). */
    /** COVER_TOUR: spots a tour step went to and placed nothing from (or could not get to), until the tick given (Rust cover_dud). */
    final it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap coverDud = new it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap();
    /** COVER_TOUR: tour steps set out on, target cells their sweeps placed, steps that placed nothing (Rust cover_moves,
     *  cover_placed, cover_fails; in the result file once a step was made, as in Rust). */
    public long coverMoves, coverPlaced, coverFails;
    /** COVER_TOUR: target cells placed by sweepHere so far (Rust cover_swept; counted always, read by a tour step). */
    long coverSwept;
    /** COVER_TOUR: on the way to a tour step's spot (MCB_TOUROUT, MCB_WALKPLACE). */
    boolean coverGoing;
    /** (MCB_WALKPLACE) The cell being worked on, -1: none. (MCB_LOADSIM, MCB_CHESTTOUR) The cell a trip to the chests is for, -1: none. */
    int cellNow = -1, fetchCell = -1;

    /** WALK_WAY (Rust `Bot::set_hang_floor`): switches Grid.hangFloor; what the searches remember of the world as it was is
     *  dropped (the kept searches, unreachable). */
    void setHangFloor(boolean on) {
        if (g.hangFloor == on) return;
        g.hangFloor = on;
        nav.dropKept();
        unreachable.clear();
    }

    /** A scaffolding column that a block would shut in is being taken down first (Scaffolds.rescueTowers). */
    boolean rescuing;
    /** MCB_KEEPEXIT: see Scaffolds.exitGoes and Moves.goesDownForGood. */
    static final boolean KEEP_EXIT = Sw.env("MCB_KEEPEXIT") != null;
    /** True during the final clean-up: every trip up is taken down again before the next one. */
    boolean cleaning;

    public int scaffoldLeft() { return scaffold.size(); }

    int mustFetch = ItemInfo.NONE;
    /** Set when the bot could not get to the chests; it then works with what it has. */
    boolean stranded;
    long strandedTick;

    public String inventorySummary() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 36; i++) { Stack st = c.inventorySlot(i); if (!st.isEmpty()) sb.append(i).append(':').append(st.getItem()).append('x').append(st.getCount()).append(' '); }
        return sb.toString();
    }

    public long nSelf, nNatural, nLean, nPillarStance, nPillarMoves, nBridgeMoves, nDigMoves, buildTicks, buildWallMs;

    /** Why the cell in hand was last put off (for the statistics). */
    String deferWhy = "?";
    final java.util.TreeMap<String, Integer> deferReasons = new java.util.TreeMap<>();
    final java.util.TreeMap<String, Integer> blockedWhy = new java.util.TreeMap<>();
    /** State of the run when the main building was over: ticks, how they were spent, cells put off (by reason). */
    String mainStats = "";
    void noteMainDone(int deferredCells) {
        mainTicksAt = ticks; putOffAtMain = deferredCells; scaffoldAtMain = scaffold.size();
        mainStats = " MAIN ticks=" + ticks + " by=" + tickUse + " putOff=" + deferredCells + " why=" + deferReasons + " triedInVain=" + blockedWhy + " scaffoldStanding=" + scaffold.size() + " placed=" + placed + " plans=" + plans + " routes=" + routesTravelled + " routeSteps=" + routeSteps;
    }
    long routesTravelled, routeSteps;
    abstract long stubsLeft();
    abstract long exitUnknownCount();
    abstract long exitJoinedCount();
    abstract long relaxedCount();
    abstract long retreatCount();
    abstract long shutCount();
    abstract long unsafeCount();

    /** Counters for the result file (one column, key=value;...): what happened to the bot, apart from the verdict. */
    public String metrics() {
        return "died=" + (died ? 1 : 0) + ";hurt=" + hurts + ";retreats=" + retreatCount() + ";shutEpisodes=" + shutEpisodes + ";firstShut=" + firstShut
            + ";exitSamples=" + exitSamples[2] + "/" + exitSamples[1] + "/" + exitSamples[0] + ";stubs=" + stubsLeft() + ";alreadyShut=" + shutCount() + ";exitUnknown=" + exitUnknownCount() + ";exitJoined=" + exitJoinedCount()
            + ";mainTicks=" + mainTicksAt + ";putOff=" + putOffAtMain + ";scaffoldAtMain=" + scaffoldAtMain + ";relaxedRoutes=" + relaxedCount() + ";unstuck=" + unstuck + ";mined=" + mined + ";trapsAvoided=" + trapsAvoided
            + ";fromInside=" + fromInside + ";chained=" + chained + ";fromClose=" + fromClose + ";pits=" + pits + ";forcedWorse=" + forcedWorse + ";tidied=" + tidied + ";mended=" + mended + ";orphans=" + orphans + ";helpedClose=" + helpedClose + ";pocketWays=" + pocketWays
            + (coverMoves > 0 ? ";coverMoves=" + coverMoves + ";coverPlaced=" + coverPlaced + ";coverFails=" + coverFails : "");
    }
    /** The invariant monitor (see Builder.monitorExit): times the bot was found with no way back to the chests, and when first. */
    long shutEpisodes, firstShut;
    final long[] exitSamples = new long[3];
    public long mainTicksAt, putOffAtMain, scaffoldAtMain;

    public String navStats() { return "ticksBy=" + tickUse + mainStats + " alreadyShut=" + shutCount() + " hurt=" + hurts + " retreats=" + retreatCount() + (hurtAt == null ? "" : " first at " + hurtAt) + " END stubs=" + stubsLeft() + " unsafeSpots=" + unsafeCount() + " routes=" + routesTravelled + " routeSteps=" + routeSteps + " helped=" + helped + " fromInside=" + fromInside + " chained=" + chained + " fromClose=" + fromClose + " pits=" + pits + " escapes=" + escapes + " mined=" + mined + " strays=" + strays + " misplaced=" + misplaced + " traps avoided/checks/searches=" + trapsAvoided + "/" + trapChecks + "/" + trapSearches + " towerBlocks=" + nTowerBlocks + " roped=" + roped + " rescued=" + towersRescued + " gates=" + gatesPassed + " rope undone/orphaned=" + ropeUndone + "/" + ropeOrphaned + " stances self/natural/lean/pillar=" + nSelf + "/" + nNatural + "/" + nLean + "/" + nPillarStance + " moves pillar/bridge/dig=" + nPillarMoves + "/" + nBridgeMoves + "/" + nDigMoves
        + " buildTicks=" + buildTicks + " buildWall=" + buildWallMs + "ms " + "searches=" + nav.searches + " expanded=" + nav.totalExpanded + " sweeps/repeats/repeatExpanded=" + sweepStats() + " plans=" + plans + " planFails=" + planFails + " predictions=" + oracle.predictions; }

    // ------------------------------------------------------------------ provided by the classes built on this one
    // Moves
    abstract boolean escapeFromHalfFloor();
    abstract int exits(int x, int y, int z);
    abstract boolean wayOut(int x, int y, int z);
    abstract boolean wayOut(int x, int y, int z, boolean breaking);
    abstract boolean sealsIn(int x, int y, int z, int t);
    abstract String sweepStats();
    /** During the clean-up: the cells about to be taken away (a column from one block up, or one loose block), or null. */
    int[] goingAway;
    abstract boolean safeAfterRemoval(int sx, int sy, int sz);
    abstract int exitLevel(int x, int y, int z);
    /** Set while a search may put temporary blocks into a column's next cell (see scaffoldOk). */
    boolean relaxNext;
    /** The temporary block that lends a face to the placement in hand (see placeHelper), or -1. */
    int helperCell = -1;
    /** Set when a block was not placed because it would have shut the bot in where it stood. */
    boolean sealRefused;
    /** While planning where to stand for a block of this state: no spot that the block would shut in (0 = any spot). */
    int avoidSeal;
    abstract boolean search(int x, int y, int z, int maxExpand);
    abstract int spare(int it);
    abstract void spent(int state);
    abstract boolean unstick();
    abstract void guardHealth();
    /** Something wants the bot away from its work now (a creeper near a gathered build): what goes on from one spot breaks off. */
    boolean comeAway() { return false; }
    /** (survival) Called at the start of every route search (Builder: the night trip). */
    void careHook() { }
    static boolean AFLOAT = Sw.env("MCB_AFLOAT") != null;   // (not final: the unit tests set it)
    /** (MCB_AFLOAT) No way leads out of the water the bot floats in: 0 a block under its feet, 1 the water at its feet shut out. True: look for a way again. */
    boolean offTheWater(int step) { return false; }
    abstract int mineTicks(int x, int y, int z);
    abstract boolean route(int x, int y, int z, int maxExpand);
    abstract boolean goTo(Stance st);
    abstract boolean restockWorthwhile();
    abstract boolean isContainerHere(int x, int y, int z);
    abstract boolean quarryCheck(int need);
    /** (QUARRY_HILL) Digs up to n of this loose block from the ground round the site; how many it got. */
    abstract long harvestLoose(int item, int n);
    abstract void boundCheck();
    abstract void dropWatch();
    abstract boolean lean(int x, int y, int z, int dir);
    abstract boolean leanImpl(int x, int y, int z, int dir);
    abstract void endLean();
    abstract boolean travel();
    abstract boolean travelImpl();
    abstract boolean passGate(int ax, int ay, int az, int bx, int by, int bz);
    abstract boolean toggle(int x, int y, int z);
    abstract void takeDownBehind(int x, int z);
    abstract boolean centre(int x, int y, int z);
    abstract boolean tower(int x, int y, int z, int toY);
    abstract boolean towerImpl(int x, int y, int z, int toY);
    abstract boolean pillar(int x, int y, int z);
    abstract boolean pillarImpl(int x, int y, int z);
    abstract boolean bridge(int px, int py, int pz, int x, int z);
    abstract boolean bridgeImpl(int px, int py, int pz, int x, int z);
    abstract boolean digDown(int x, int y, int z, int targetY);
    abstract boolean digDownImpl(int x, int y, int z, int targetY);
    abstract boolean tunnelTo(int x, int y, int z);
    // Placing
    abstract boolean faceWorks(Spec sp, int face);
    abstract int placeHelper(int x, int y, int z, Spec sp);
    abstract boolean placeFromInside(int x, int y, int z, int t, Spec sp);
    abstract boolean placeClose(int x, int y, int z, int t, Spec sp);
    abstract int surroundings(int i);
    abstract boolean placeFromHere(int x, int y, int z, int t, Spec sp);
    abstract boolean tryPlace(int x, int y, int z, int t, Spec sp);
    abstract void fillPot(int x, int y, int z, int t, Spec sp);
    abstract boolean aimAtBlock(int x, int y, int z);
    abstract void adjust(int x, int y, int z, int t);
    abstract boolean topUp(int x, int y, int z, int t, Spec sp);
    abstract boolean topUpVisible(int x, int y, int z, int t, Spec sp, double ex, double ey, double ez);
    abstract boolean topUpClick(int x, int y, int z, int t, Spec sp, int now);
    abstract boolean topUpTry(int x, int y, int z, int t, Spec sp, int now, float yaw, float pitch);
    abstract boolean selfPlaceable(int x, int y, int z, Spec sp);
    abstract boolean selfPlace(int x, int y, int z, int t, Spec sp);
    abstract void sweepHere();
    // Stances
    abstract Stance planStance(int x, int y, int z, Spec sp, boolean breaking);
    // Scaffolds
    abstract boolean rescueTowers(int x, int y, int z, int t);
    abstract int towerShutOff(int x, int y, int z, int t);
    abstract void undoRope();
    abstract boolean thrifty();
    abstract boolean pickupMode();
    abstract boolean finiteSupply();
    abstract int looseCarried();
    /** PICKUP: when a temporary piece of the bot's last went (broken, by it or anything else). */
    long lastTempGone = Long.MIN_VALUE / 2;
    public long thriftCollects;
    abstract boolean collectDrops();
    abstract boolean collectFresh();
    abstract void undoRopeImpl();
    abstract void undoPick();
    abstract boolean breakUnderfoot(int sx, int sy, int sz, int bx, int by, int bz);
    abstract boolean clearBelow(int x, int y, int z);
    abstract boolean looseBelow(int x, int y, int z);
    abstract boolean removeScaffold(int i);

    /** MCB_SHORTCOL. While the clean-up tries for one piece: its height above the ground around it, else -1. */
    int climbRise = -1;
    /** How high above its ground the bot stood when the blocks ran out under that try (-1: they did not), and whether the try was
     *  refused a way of more blocks than the note below. */
    int ranRise = -1;
    boolean climbRefused;
    /** MCB_SHORTCOL, a try under the note below: only ways whose blocks the bot holds are walked. */
    boolean heldOnly;
    /** The last climb of the clean-up that ran out and broke nothing: the blocks it had (-1: none so far) and how high it came. */
    int noteBlocks = -1, noteRise;

    /** The first cell standing on the ground under (x, y, z): the bot's temporary blocks count as air. */
    int surfaceUnder(int x, int y, int z) {
        int yy = y - 1;
        while (yy >= g.y0 && (g.get(x, yy, z) == 0 || g.in(x, yy, z) && scaffold.contains(g.idx(x, yy, z)))) yy--;
        return yy + 1;
    }

    /** MCB_SHORTCOL: the blocks have just run out under a climb for a piece. */
    void ranOut() {
        if (climbRise >= 0 && !restocking) ranRise = Math.max(ranRise, cy() - surfaceUnder(cx(), cy(), cz()));
    }
    abstract boolean removeScaffoldImpl(int i);
    abstract boolean removeTower(int i);
    abstract boolean breakTowerBlock(int x, int y, int z);
    abstract void cleanup();
    /** (survmid) a pit escape is climbing now (Moves.pitClimbing): pieces outside the grid are not tracked. */
    boolean pitClimbingNow() { return false; }
    abstract void cleanupImpl();
    abstract void sweepScaffold();
    // Supplies
    abstract int missingNow(Map<Integer, Integer> need, int it);
    abstract void restock(int fromLayer);
    abstract void restock0(int fromLayer);
    abstract void restock0Impl(int fromLayer);
    // Finish (the rules for the end of a large build)
    /** (MCB_KEEPWAYS) All that is not a way up has been had or has failed in this clean-up. */
    boolean waysReleased;
    /** (MCB_MAINFREE) Cells of the main programme for which no way was found since everything was last tried. */
    int noWayCells;
    abstract void noteWays(IntOpenHashSet hopeless);
    abstract void noWays();
    abstract boolean keepsWay(int x, int y, int z);
    abstract boolean dropsIntoLava(int x, int y, int z);
    abstract boolean lavaBeside(int x, int y, int z);
    abstract void cleanStarts();
    abstract boolean lookedEnough();
    abstract boolean shutInHere();
    abstract boolean freeItself();
    abstract boolean cleanFree(boolean vain);
    abstract void sweepStarts();
    abstract boolean sweepLeaves(int x, int y, int z);
    abstract int freeHelper(int x, int y, int z, Spec sp);
    abstract void outOfSqueeze();
    /** (MCB_EYEWEB) */
    abstract boolean webOffEyes();
    abstract boolean webOff(int x, int y, int z);
    abstract boolean putTemp(int x, int y, int z);
    abstract void noMoreDiggingHere(int[] path, int i);
    /** (MCB_WEDGED) A walk has failed. */
    abstract void wedged();
    /** (Finish; MCB_STUCKIN) The first step of a way failed after some ticks, with the feet in a cell where nobody can stand. */
    abstract void hopOut();
    // LessWalking
    abstract boolean loadAhead(Map<Integer, Integer> need, int slotsUsed, int capacity);
    abstract int fetchForLastTries(Map<Integer, Integer> need, int slotsUsed);
    abstract void lastTries(int[] cells, int k);
    abstract void chestTour(java.util.List<Site.Stock> todo);
    // Fail (large builds that fail)
    /** (MCB_SCARCE) What a piece of scaffolding and a loose block cost a way more than PEN_TOWER and PEN_LOOSE. */
    int dearerTower, dearerLoose;
    final int towerPrice() { return Tune.PEN_TOWER + dearerTower; }
    final int loosePrice() { return Tune.PEN_LOOSE + dearerLoose; }
    /** The same in the last rounds of the clean-up. */
    final int thriftyTower() { return dearerTower == 0 ? Tune.THR_TOWER : Math.max(Tune.THR_TOWER, towerPrice()); }
    final int thriftyLoose() { return dearerLoose == 0 ? Tune.THR_LOOSE : Math.max(Tune.THR_LOOSE, loosePrice()); }
    /** (MCB_RODORDER, MCB_SIGNORDER) The helper block may go into a cell that is wanted itself. */
    boolean helperInWanted;
    /** (MCB_SANDCHAIN) The cell worked on carries sand: a helper on a second helper is allowed now, pistons or not. */
    boolean chainHere;
    /** (MCB_BREAKWORTH) Finished cells the bot has broken out so far. */
    long brokeN;
    /** The cell of the build that the bot has just broken out is put back at the end. */
    final void brokeOut(int cell) { brokeN++; deferred.add(cell); brokenOut.add(cell); }
    abstract void scarceLook();
    abstract boolean navSearch(int sx, int sy, int sz, int x, int y, int z, int max, Nav.CellRule rule);
    abstract boolean helperAnywhere(int t);
    abstract void moreOrder(it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap after);
    abstract boolean carriesSand(int cell);
    abstract void webSink();
    abstract void webHook();
    abstract boolean underWeb();
    abstract boolean floodsIn(int x, int y, int z);
    abstract boolean dropsWith(int x, int y, int z, int px, int py, int pz);
    abstract boolean letsLavaIn(int x, int y, int z, int px, int py, int pz);
    abstract boolean lavaOver(int x, int y, int z);
    abstract void noteLoose(IntOpenHashSet hopeless);
    abstract void putUp(int cell);
    abstract boolean ownWaits(int cell);
    abstract boolean ownNow();
    abstract void cleanBegins();
    abstract void cleanOver();
    abstract boolean worthOut();
    abstract boolean cleanHeldBack();
    abstract boolean walkedOut();
    abstract void wentAway();
    abstract boolean againPays(int failed);
    abstract boolean backTooOften(int cell);
    abstract boolean tooShortFor(int cell);
    abstract void newPlan();
    abstract void columnsBegin();
    abstract boolean unsafeEnough();
    abstract boolean noColumnHere(boolean breaking);
    abstract boolean tallGo(int[] gone);
    // Builder
    public abstract void run();
    abstract void deferredPass(boolean traps);
    abstract boolean anyDeferred();
    abstract boolean timeShort();
    abstract boolean behindPace();
    abstract void phase(String what);
    abstract int scanColumn(int x, int fromY, int z);
    abstract boolean eligible(int x, int z);
    abstract void setNext(int x, int z, int y);
    abstract int pickNext();
    abstract void work(int i);
    abstract int doCell(int i);
    abstract int attempt(int x, int y, int z, int t, Spec sp, boolean mayEscape);
    abstract void reconcile();
}
