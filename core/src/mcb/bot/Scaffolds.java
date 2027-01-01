package mcb.bot;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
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
 * Upkeep of temporary blocks: taking in the "rope" of loose blocks, taking down scaffolding columns (from the
 * foot), rescuing columns that are about to be closed in, and the clean-up at the end.
 */
abstract class Scaffolds extends Stances {
    Scaffolds(Client c, Grid g, Site site, Oracle oracle, Rules rules) { super(c, g, site, oracle, rules); }

    /**
     * Before a block goes in: scaffolding columns near it that would be left in a closed-off pocket (the last
     * block of a roof over a room with a column still in it) are taken down first. True if the bot went to do that.
     */
    boolean rescueTowers(int x, int y, int z, int t) {
        int found = towerShutOff(x, y, z, t);
        if (found < 0) return false;
        if (climbSweeping) return true;   // (CLIMB_SWEEP: not in the middle of a climb - the cell waits)
        rescuing = true;
        try {
            if (verbose) log("column at " + rel(g.xOf(found), g.yOf(found), g.zOf(found)) + " would be closed in by " + rel(x, y, z) + ": taking it down first");
            if (removeScaffold(found)) towersRescued++; else rescueFailed.add(found);
        } finally { rescuing = false; }
        return true;
    }

    /** The foot of a scaffolding column that the block would leave in a closed-off pocket, or -1. */
    int towerShutOff(int x, int y, int z, int t) {
        if (StateInfo.walkThrough[t] || cleaning || rescuing || !g.inBox(x, y, z)) return -1;
        int found = -1;
        int i = g.idx(x, y, z);
        char old = g.cur[i];
        g.cur[i] = (char) t;
        Site.Stock first = stock.get(0);
        int ax = standX(first), ay = standY(first), az = standZ(first);
        Nav.MineRule keep = nav.mine;
        nav.mine = null;
        boolean nsn = noScaffoldNav;
        if (coverGoing && TOUROUT) noScaffoldNav = false;   // (as in sealsIn)
        towersOff = true;
        outer:
        for (int dz = -Tune.RESCUE_R; dz <= Tune.RESCUE_R; dz++) for (int dx = -Tune.RESCUE_R; dx <= Tune.RESCUE_R; dx++) {
            int qx = x + dx, qz = z + dz;
            if (!g.in(qx, y, qz) || scaffoldInColumn[col(qx, qz)] == 0) continue;
            for (int qy = Math.max(g.y0 + 1, y - Tune.RESCUE_DOWN); qy <= y + 2; qy++) {
                int q = g.idx(qx, qy, qz);
                if (!scaffold.contains(q) || !g.isTower(qx, qy, qz)) continue;
                if (scaffold.contains(g.idx(qx, qy - 1, qz)) && g.isTower(qx, qy - 1, qz)) continue;   // not the foot
                if (bodyIn(qx, qy, qz) || (cx() == qx && cz() == qz)) continue;                           // the bot's own column: see sealsIn
                if (rescueFailed.contains(q)) continue;
                towersOff = false;
                boolean usableWas = witnessUsable;
                witnessUsable = exitValid && !exitCells.contains(i);
                boolean open;
                try { open = wayOut(qx, qy, qz); } finally { witnessUsable = usableWas; }
                towersOff = true;
                if (!open) { found = q; break outer; }
            }
        }
        towersOff = false;
        nav.mine = keep;
        noScaffoldNav = nsn;
        g.cur[i] = old;
        return found;
    }

    final IntOpenHashSet rescueFailed = new IntOpenHashSet();

    /** STEP_OFF in progress (no nested step-off: see undoRopeImpl). */
    boolean steppingOff;

    /** (MCB_ROPEEXIT, on by default) A way of its own that the bot had to climb back to (ROPE_OUT, HUNG_BACK) is taken up
     *  from the far end, toward where it was laid from, which is then not where the bot came up. Where that start has no way
     *  to the chests once the way is gone (walking and dropping, nothing new put down), and here there is one, the way
     *  stays standing, out of the rope list, for the clean-up (wood5k 10115: it took up its bridge to the wall it could
     *  not get down from and stood there 14 up). A search that ran out of its limit says nothing: taken down as before. */
    static final boolean ROPE_EXIT = Sw.env("MCB_ROPEEXIT") != null;
    /** MCB_ROPEPIT (main part): the way of its own that led out of a pit stays standing where the pit has no other way out. Taken down, the bot stood at the bottom again and put up the
     *  same pieces for the next cell (366f6710: 58 times). */
    static final boolean ROPE_PIT = Sw.env("MCB_ROPEPIT") != null;
    public long ropeExits, ropeExitPieces;

    private boolean ropeCutsWayOut() {
        int[] first = null;
        for (int[] r : rope) if (scaffold.contains(r[7])) { first = r; break; }
        if (first == null || !plainWayOut(cx(), cy(), cz())) return false;
        char[] was = new char[rope.size()];
        for (int k = 0; k < was.length; k++) { int i = rope.get(k)[7]; was[k] = g.cur[i]; if (scaffold.contains(i)) g.cur[i] = 0; }
        boolean usableWas = witnessUsable, learnWas = witnessLearn;
        witnessUsable = false;   // (a remembered way may have stood on it)
        witnessLearn = false;
        try {
            int x = first[1], y = first[2], z = first[3];
            while (y > g.y0 && g.stand16(x, y, z) < 0 && g.passable(x, y, z)) y--;
            return g.stand16(x, y, z) >= 0 && !plainWayOut(x, y, z) && nav.exhausted;
        } finally {
            witnessUsable = usableWas; witnessLearn = learnWas;
            for (int k = was.length - 1; k >= 0; k--) g.cur[rope.get(k)[7]] = was[k];
        }
    }

    void undoRope() {
        String old = enter("undo");
        towersOff = true;
        int had = rope.size();
        try { undoRopeImpl(); } finally { activity = old; towersOff = false; }
        // THRIFT: what fell from the pieces it broke from a distance lies close by
        if (had > 0 && pickupMode()) { if (collectFresh()) thriftCollects++; }
        else if (had > 0 && thrifty() && collectDrops()) thriftCollects++;
    }

    /** UNDO_PICK (hugefix): taking its way down, before the bot leaves a level by a pillar of its rope it
     *  walks (no new blocks) for its own drops lying on that level within UNDO_PICK_R - what fell there while it
     *  worked and took bridges in. Once the pillar is gone they lie out of reach (most despawned pieces lie on the
     *  build's upper floors). Then it walks back to the rope and goes on. */
    static final int UNDO_PICK_R = Integer.parseInt(System.getenv().getOrDefault("MCB_UNDOPICK_R", "24"));
    public long undoPicks, undoPickGot;
    void undoRopeImpl() {
        endLean();
        int lastKind = -1;
        if (ROPE_PIT && !rope.isEmpty() && !cleaning && !mainDone && ropeCutsWayOut()) { ropeExits++; ropeExitPieces += rope.size(); ropeOrphaned += rope.size(); rope.clear(); }
        while (!rope.isEmpty()) {
            int[] e = rope.get(rope.size() - 1);
            int cell = e[7];
            if (!scaffold.contains(cell)) { rope.remove(rope.size() - 1); continue; }
            if (e[0] == Nav.PILLAR && lastKind != Nav.PILLAR) undoPick();
            lastKind = e[0];
            int bx = g.xOf(cell), by = g.yOf(cell), bz = g.zOf(cell);
            // get to the far end of this piece (walking or dropping only)
            boolean there = cx() == e[4] && cy() == e[5] && cz() == e[6] && c.onGround();
            // ROPE_FAR: in a build that is behind its pace (Builder.behindPace), the bot does not walk back while it
            // builds for pieces of its own way (pillar, bridge) that lie 6 or more blocks behind it: they stand as
            // ordinary scaffolding and go with the clean-up, or when the bot next passes. (Walking back for them was up
            // to a third of all ticks of builds that ran out of time; applied to every build it cost as many as it won.)
            // ROPE_OUT (client sites): a way with pieces outside the box is taken down now - left
            // standing, they fail the bench run, are of no use as a way up into the build, and from the ground later (the
            // clean-up) they are the dearest of all to climb for
            boolean out = !depot && !cleaning && ropeOutside()
                    && Math.abs(cx() - e[4]) + Math.abs(cy() - e[5]) + Math.abs(cz() - e[6]) <= ROPE_OUT_D;
            // (KEEP_NEAR with KEEP_BACK, with PICKUP: with a finite supply the bot walks back for its way as before ROPE_FAR -
            // a kept rope left behind is a whole way for the clean-up to climb for; ROPE_OUT_FARTOO: a way outside the box
            // is taken down however far back it is)
            if (!pickupMode() && !out && !there && !cleaning && !mainDone && behindPace() && Math.abs(cx() - e[4]) + Math.abs(cy() - e[5]) + Math.abs(cz() - e[6]) >= Tune.ROPE_FAR) {
                ropeOrphaned += rope.size();
                rope.clear();
                break;
            }
            boolean climbedBack = false;
            if (!there) {
                nav.startH = c.onGround() ? Math.max(0, Math.min(15, (int) Math.round((c.y() - cy()) * 16))) : -1;
                there = navSearch(cx(), cy(), cz(), e[4], e[5], e[6], ropeStays > 0 ? ROPE_STAY_BACK_N : Tune.ROPE_BUDGET, null) && travel();
                // HUNG_BACK (revision "hungtower"): in the clean-up of a build behind its pace the walk back to the top of the
                // bot's own way failed - it dropped off it, or what it stood on went. Instead of giving the whole way up
                // (it would hang there for the clean-up to re-scaffold for), the bot climbs back to it.
                if (!there && cleaning && !noScaffoldNav && c.onGround()
                        && hungWorth(rope.size(), Math.max(1, e[5] - g.oy)) && behindPace()) {
                    there = hungWayBack(e[4], e[5], e[6]);
                    climbedBack = there;
                }
                // ROPE_OUT: the same climb back in the main pass, from where the bot is now (close by, mostly)
                if (out && !there && !noScaffoldNav && c.onGround() && !g.inBox(bx, by, bz) && by - g.oy >= ROPE_OUT_H) {
                    ropeOutClimbs++;
                    there = hungWayBack(e[4], e[5], e[6]);
                    if (there) ropeOutBack++;
                    climbedBack = there;
                }
            }
            if (climbedBack && ROPE_EXIT && ropeCutsWayOut()) {
                ropeExits++; ropeExitPieces += rope.size(); ropeOrphaned += rope.size();
                int[] a = rope.get(0);
                String why = rope.size() + " pieces of its own way left standing: no way on from their start " + rel(a[1], a[2], a[3]) + " without them";
                log("rope: " + why);
                if (Trace.sink != null) Trace.sink.event(ticks, "rope_exit", a[1], a[2], a[3], why);
                rope.clear();
                break;
            }
            boolean ok = false;
            if (there) {
                if (e[0] == Nav.PILLAR) {
                    ok = breakUnderfoot(e[4], e[5], e[6], bx, by, bz);
                } else {
                    one[0] = e[1]; one[1] = e[2]; one[2] = e[3];
                    if (g.stand16(e[1], e[2], e[3]) >= 0 && follow(one, 0, 1)) {
                        settle();
                        var eye = c.eye();
                        ok = findBreak(bx, by, bz, eye.x, eye.y, eye.z, click) && breakBlock(bx, by, bz, click.ax, click.ay, click.az, Math.max(80, breakTicks(g.get(bx, by, bz))));
                    }
                    // SAFE_UNDO (climb experiment): the way back was built over and the piece hangs high over the ground, with
                    // more of the rope still to come: from another stand beside it (often the very cell just built), not by
                    // breaking it under the feet and falling to the ground with the older pillar left standing
                    if (!ok && scaffold.contains(cell) && cx() == bx && cy() == by + 1 && cz() == bz && c.onGround()
                            && rope.size() > 1 && airBelow(bx, by, bz) > Tune.UNDO_AIR) { ok = undoFromBeside(bx, by, bz); if (ok) safeUndos++; else safeUndoFails++; }
                    // the way back was built over: take the piece away from under the feet instead
                    if (!ok && scaffold.contains(cell) && cx() == bx && cy() == by + 1 && cz() == bz && c.onGround()) {
                        // NO_STRAND: not the bridge end under its own feet when that drops the bot where it has no way back; the
                        // rest of the way stays standing, as ordinary scaffolding for the clean-up
                        if (strandsWithout(cell)) { noStrandKept++; break; }
                        ok = breakUnderfoot(bx, by + 1, bz, bx, by, bz);
                    }
                }
            }
            if (!ok && scaffold.contains(cell) && c.onGround()) {
                if (cx() == bx && cy() == by + 1 && cz() == bz && strandsWithout(cell)) { noStrandKept++; break; }
                // out of the way but perhaps still within reach from here
                settle();
                if (KEEP_EXIT && exitGoes(cell)) { noStrandKept++; break; }
                var eye = c.eye();
                ok = findBreak(bx, by, bz, eye.x, eye.y, eye.z, click) && breakBlock(bx, by, bz, click.ax, click.ay, click.az, Math.max(80, breakTicks(g.get(bx, by, bz))));
                if (ok) { for (int n = 0; n < 60 && !c.onGround(); n++) tick(); settle(); }
            }
            // STEP_OFF: the piece is the one the bot stands on, the stance its way
            // came from is gone (built over or broken out) and taking it from under the feet would be a fall the rules
            // forbid. Left so, it is orphaned where it is (a bridge piece hung inside a glass shaft that is then closed
            // again: no later clean-up gets back to it). Instead the bot steps off to any stance it can walk to without
            // putting anything new up and takes the piece from beside it, as the clean-up does.
            // (not from inside another step-off: removeScaffold -> tunnelTo -> undoRope came back here for the same piece
            // without end, a StackOverflowError that also broke the next builds of the process; int2, 081651c2 client)
            if (!ok && !steppingOff && scaffold.contains(cell) && c.onGround() && cx() == bx && cy() == by + 1 && cz() == bz && !rope.isEmpty()) {
                boolean nsn = noScaffoldNav, kr = keepRope;
                noScaffoldNav = true;
                keepRope = true;
                steppingOff = true;
                stepOffTries++;
                try { ok = removeScaffold(cell); } finally { noScaffoldNav = nsn; keepRope = kr; steppingOff = false; }
                // ... and where no stance is left to take it from (a one-piece island), one block more of fall than the
                // rules allow, at (nearly) full health in a peaceful world: about one point of damage, instead of a piece
                // left for good. NO_STRAND still holds: not where the bot would have no way back.
                if (!ok && scaffold.contains(cell) && c.onGround() && cx() == bx && cy() == by + 1 && cz() == bz && c.health() >= 18
                        && !strandsWithout(cell)
                        // STEPSAFE (deaths experiment): the real client pauses on any damage and on any fall it
                        // predicts to hurt (mcbc Safety, > 3.9 blocks); the extra block is taken only where the catch covers it
                        && !stepSafeRefuses()) {
                    fallSlack16 = STEP_OFF_FALL16;
                    try { ok = breakUnderfoot(bx, by + 1, bz, bx, by, bz); } finally { fallSlack16 = 0; }
                    if (ok) stepOffFalls++;
                }
                if (ok) stepOffs++;
                if (verbose) log("rope: step off to take down " + rel(bx, by, bz) + ": " + ok + " now at " + rel(cx(), cy(), cz()));
            }
            if (!ok && scaffold.contains(cell)) { if (verbose) log("rope: could not take down " + rel(bx, by, bz) + " kind=" + e[0] + " pieces=" + rope.size() + " there=" + there + " end=" + rel(e[4], e[5], e[6]) + " navExpanded=" + nav.expanded + " exhausted=" + nav.exhausted); break; }
            ropeUndone++;
            // the entry itself, not the last one: a nested take-down above (removeScaffold -> tunnelTo -> undoRope) can have
            // emptied or changed the rope already (rope.remove(size-1) on an empty rope: IndexOutOfBoundsException, int2 client)
            ropeTaken(rope, e);
        }
        if (!rope.isEmpty()) { ropeOrphaned += rope.size(); rope.clear(); }   // could not be undone now: the final clean-up gets them
    }

    public long safeUndos, safeUndoFails;
    int airBelow(int x, int y, int z) { int d = 0; for (int yy = y - 1; yy >= g.y0 && g.passable(x, yy, z) && d < 64; yy--) d++; return d; }
    /** SAFE_UNDO: walks (no temporary blocks) to a stand next to the piece at (bx,by,bz) and breaks it from there. */
    boolean undoFromBeside(int bx, int by, int bz) {
        int pieceIdx = g.idx(bx, by, bz);
        for (int dyy : new int[] {1, 2, 0}) for (int[] o : RING) {
            if (Math.abs(o[0]) > 1 || Math.abs(o[1]) > 1 || (o[0] == 0 && o[1] == 0)) continue;
            int nx = bx + o[0], ny = by + dyy, nz = bz + o[1];
            if (!g.in(nx, ny, nz) || g.stand16(nx, ny, nz) < 0) continue;
            if (g.in(nx, ny - 1, nz) && g.idx(nx, ny - 1, nz) == pieceIdx) continue;
            nav.startH = c.onGround() ? Math.max(0, Math.min(15, (int) Math.round((c.y() - cy()) * 16))) : -1;
            boolean on = nav.towersOn; nav.towersOn = false;
            boolean found;
            try { found = navSearch(cx(), cy(), cz(), nx, ny, nz, Tune.UNDO_BUDGET, null); } finally { nav.towersOn = on; }
            if (!found) continue;
            // the way must not lead over the piece itself
            boolean over = false;
            for (int k = 1; k < nav.length && !over; k++) over = nav.path[3 * k] == bx && nav.path[3 * k + 2] == bz && nav.path[3 * k + 1] == by + 1;
            if (over || !travel()) continue;
            settle();
            var eye = c.eye();
            if (findBreak(bx, by, bz, eye.x, eye.y, eye.z, click) && breakBlock(bx, by, bz, click.ax, click.ay, click.az, Math.max(80, breakTicks(g.get(bx, by, bz))))) return true;
        }
        return false;
    }

    /** HUNG_BACK (revision "hungtower", taken 2026-11-20 on the owner's direction): the way back to the
     *  top of the bot's own way (the rope) is lost - no plain walk leads back up. The bot climbs back to it, with a climbing
     *  column or loose blocks as the search finds best (6000 expansions), and takes the rope down from the top as usual.
     *  What it put up for the climb back is not part of the rope: a column is taken down behind it as it steps off (as in
     *  the clean-up's other walks); loose blocks stand on what the bot stood on. */
    boolean hungWayBack(int x, int y, int z) {
        int n0 = rope.size();
        boolean tw = towersOff, on = nav.towersOn;
        towersOff = false;
        nav.towersOn = haveTower;
        nav.startH = Math.max(0, Math.min(15, (int) Math.round((c.y() - cy()) * 16)));
        String old = enter("own pillar: climbing back to it");
        boolean found;
        try { found = navSearch(cx(), cy(), cz(), x, y, z, Tune.HUNG_BACK, this::scaffoldOk); } finally { activity = old; }
        boolean ok = found && count(scaffoldItem) >= nav.scaffoldMoves && count(towerItem) >= nav.towerMoves && travel();
        towersOff = tw;
        nav.towersOn = on;
        // (what the climb put on the rope is not kept: it stands as ordinary scaffolding, for the clean-up)
        ropeOrphaned += ropeDropSince(rope, n0);
        return ok && cx() == x && cy() == y && cz() == z && c.onGround();
    }

    /** The rope take-down's bookkeeping for the piece of entry e just taken down: removes that entry itself (by identity),
     *  wherever it now is, and nothing if a nested take-down already removed it or emptied the rope. Returns whether it was
     *  still there. (Unit tests: core/test/mcb/bot/RopeListTest.) */
    static boolean ropeTaken(List<int[]> rope, int[] e) { return rope.remove(e); }

    /** Drops the entries put on the rope since it had n0 (none if a nested take-down shrank it below n0 meanwhile);
     *  returns how many it dropped. */
    static int ropeDropSince(List<int[]> rope, int n0) {
        int n = rope.size() - n0;
        if (n <= 0) return 0;
        rope.subList(n0, rope.size()).clear();
        return n;
    }

    /** HUNG_BACK: is a lost rope of n pieces whose top stands h above the floor of the build worth the climb back? */
    static boolean hungWorth(long n, long h) { return n * h >= Tune.HUNG_WORTH; }

    boolean breakUnderfoot(int sx, int sy, int sz, int bx, int by, int bz) {
        long t0 = ticks;
        boolean ok = centre(sx, sy, sz);
        ok = ok && breakBlock(bx, by, bz, bx + 0.5, by + 1, bz + 0.5, Math.max(80, breakTicks(g.get(bx, by, bz))));
        // FASTUNDO: the next piece of the pillar lies right under the one just broken: attack stays held on it through
        // the fall, as a player digging down holds the button - the client's 5-tick pause after a break runs out in the air
        boolean chain = FASTUNDO && ok && g.in(bx, by - 1, bz) && scaffold.contains(g.idx(bx, by - 1, bz)) && !g.isTower(bx, by - 1, bz) && !dangerousBreak(bx, by - 1, bz);
        if (chain) { lookAt(bx + 0.5, by, bz + 0.5); c.holdAttack(true); fastUndos++; }
        for (int n = 0; n < 200 && !c.onGround(); n++) { if (chain) lookAt(bx + 0.5, by, bz + 0.5); tick(); }
        if (chain) c.holdAttack(false);
        settle();
        ufPieces++; ufTicks += ticks - t0;
        return ok;
    }
    public long ufPieces, ufTicks;
    /** FASTUNDO (MCB_FASTUNDO; descent experiment): see breakUnderfoot. */
    static final boolean FASTUNDO = Sw.env("MCB_FASTUNDO") != null;
    public long fastUndos;

    /** Before a block goes in: take away scaffolding in the same column that it would roof over. */
    /** Returns false if scaffolding stays under the cell that could not be taken away now. */
    boolean clearBelow(int x, int y, int z) {
        if (scaffoldInColumn[col(x, z)] == 0) return true;
        for (int yy = y - 1; yy >= g.y0; yy--) {
            int i = g.idx(x, yy, z);
            if (scaffold.contains(i)) { if (g.isTower(x, yy, z)) return true; if (!removeScaffold(i)) return false; }
            else if (g.cur[i] != 0) return true;
        }
        return true;
    }

    /** Is there a loose scaffold block (not a column) in the open space under the cell? */
    boolean looseBelow(int x, int y, int z) {
        for (int yy = y - 1; yy >= g.y0; yy--) {
            int i = g.idx(x, yy, z);
            if (scaffold.contains(i)) return !g.isTower(x, yy, z);
            if (g.cur[i] != 0) return false;
        }
        return false;
    }

    /** MCB_UNTRAP (despawn, off by default): the end-game clean-up gave every piece up because no route works from where
     *  the bot stands (q0e3 diagnostics: d8aebac9 in a 1x1 pit two below the floor with its own loose blocks at head
     *  level, 98b3ec71 on tree-top leaves outside the box, 5716d071 ten below the floor; chests full, not 'stranded',
     *  99 % of the time left). Before giving up, at most UNTRAP_MAX times a run: below the floor, survmid's pit escape
     *  (Moves.pitEscapeAny: break over the head, pillar up); then its own temporary blocks next to its feet and head cell
     *  are broken (pitEscape goes straight up only), and the clean-up tries the given-up pieces once more. */
    static final boolean UNTRAP = Sw.env("MCB_UNTRAP") != null;
    static final int UNTRAP_MAX = Sw.envInt("MCB_UNTRAP_MAX", 3);
    public long untrapTries, untrapPits, untrapBroken, untrapSteps;
    /** (variance 12-11) MCB_EGESCAPE (with MCB_UNTRAP): the untrap's water step. With MCB_FLUIDS a cell with the feet in
     *  water is no stand (Grid.stand16, noWade), so a bot left in shallow water at the end game (seen:
     *  in a pond two below the floor, outside the box, dry land one step up) has no start for any route, and the pit
     *  escape cannot pillar there ("pillar did not lift (feet cell water)"). First: FLOOD_SEAL's unstrand (seal the water
     *  round it with loose blocks, the feet cell drains), then the pit escape / step-down / own blocks as before. */
    static final boolean EG_ESCAPE = Sw.env("MCB_EGESCAPE") != null;
    public long egEscapeWater, egEscapeWaterOk;
    /** Builder: FLOOD_SEAL's unstrand (Supplies/Builder hold it); here a no-op. */
    boolean untrapUnstrand() { return false; }
    /** MCB_EGESCAPE: out of water onto a dry stand within 2 cells (feet level or one up), the nearest first: face it,
     *  hold forward + jump (swimming climbs a one-block bank), at most 80 ticks per target. True once the bot stands
     *  on a cell that is a stand (Grid.stand16 >= 0) with dry feet. */
    boolean wadeOut() {
        int x0 = cx(), y0 = cy(), z0 = cz();
        java.util.ArrayList<int[]> tg = new java.util.ArrayList<>();
        for (int dy = 0; dy <= 1; dy++) for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) {
            if (dx == 0 && dz == 0) continue;
            int x = x0 + dx, y = y0 + dy, z = z0 + dz;
            if (!g.in(x, y, z) || !g.in(x, y + 1, z) || StateInfo.water[g.get(x, y, z)] || g.stand16(x, y, z) < 0) continue;
            tg.add(new int[] {x, y, z, dx * dx + dz * dz + dy});
        }
        tg.sort((a, b) -> a[3] - b[3]);
        try {
            for (int k = 0; k < tg.size() && k < 4 && !c.dead(); k++) {
                int[] t = tg.get(k);
                for (int i = 0; i < 80 && !c.dead(); i++) {
                    if (c.onGround() && !StateInfo.water[g.get(cx(), cy(), cz())] && g.stand16(cx(), cy(), cz()) >= 0) { c.releaseKeys(); settle(); if (verbose) log("EGESCAPE waded out to " + rel(cx(), cy(), cz())); return true; }
                    double dx = t[0] + 0.5 - c.x(), dz = t[2] + 0.5 - c.z();
                    c.look(yawTo(dx, dz), 0f);
                    c.keys(true, false, false, false, true, false, false);
                    tick();
                }
                c.releaseKeys();
            }
        } finally { c.releaseKeys(); }
        return false;
    }
    boolean untrap(int goal) {
        untrapTries++;
        int x0 = cx(), y0 = cy(), z0 = cz();
        boolean moved = false;
        if (EG_ESCAPE && StateInfo.water[g.get(cx(), cy(), cz())]) {
            egEscapeWater++;
            boolean dry = untrapUnstrand() || wadeOut();
            if (dry) { egEscapeWaterOk++; moved = true; }
            if (Trace.sink != null) Trace.sink.event(ticks, "egescape", cx(), cy(), cz(), "in water at " + rel(cx(), cy(), cz()) + (dry ? ": drained" : ": still in water"));
            if (verbose) log("EGESCAPE water at " + rel(x0, y0, z0) + (dry ? " drained" : " still wet"));
        }
        if (!moved && cy() < g.oy && pitEscapeAny(g.xOf(goal), g.yOf(goal), g.zOf(goal))) { untrapPits++; moved = true; }
        // (a pillar from below the grid's bottom can leave out-of-grid indices in the record: q0e3 5716d071 s1 crashed in
        // the clean-up loop on g.cur[-339]; such pieces cannot be taken down by the clean-up anyway)
        scaffold.removeIf((int i) -> i < 0 || i >= g.cur.length);
        // STEP-DOWN: up on natural leaves outside the footprint (q0e3 98b3ec71 s4: tree-top leaves at y 9, z -3; route
        // searches expand 3 nodes): break the leaf / plant under the feet and drop, level by level, until natural ground is
        // under it; only short drops (a support within 3 cells), never into water/lava/a hazard, never ground or a chest
        if (!moved && cy() >= g.oy && !g.inBox(cx(), cy(), cz())) {
            for (int k = 0; k < 16 && !c.dead(); k++) {
                int x = cx(), y = cy() - 1, z = cz();
                if (!g.in(x, y, z) || g.inBox(x, y, z)) break;
                int sb = g.get(x, y, z);
                boolean leaf = sb != 0 && StateInfo.blockName[sb] != null && StateInfo.blockName[sb].endsWith("leaves") && StateInfo.name[sb].contains("persistent=false");
                boolean plant = sb != 0 && StateInfo.walkThrough[sb] && !StateInfo.water[sb] && !StateInfo.lava[sb] && !StateInfo.scaffolding[sb];
                if (!leaf && !plant) break;   // ground (or anything else) under the feet: done
                int d = 1;
                while (d <= 3 && g.in(x, y - d, z) && (g.get(x, y - d, z) == 0 || StateInfo.air[g.get(x, y - d, z)])) d++;
                if (d > 3 || !g.in(x, y - d, z)) break;
                int land = g.get(x, y - d, z);
                if (StateInfo.water[land] || StateInfo.lava[land] || StateInfo.hazard[land]) break;
                untrapAllow = g.idx(x, y, z);
                boolean ok;
                try { var e = c.eye(); ok = findBreak(x, y, z, e.x, e.y, e.z, click) && breakBlock(x, y, z, click.ax, click.ay, click.az, Math.max(40, breakTicks(sb) * 2)); }
                finally { untrapAllow = -1; }
                if (!ok) break;
                settle();
                untrapSteps++; moved = true;
            }
        }
        // own temporary blocks beside the feet and head cells (4 sides), the head-level ones first
        int broken = 0;
        for (int dy = 1; dy >= 0; dy--) for (int d = 0; d < 4; d++) {
            int x = cx() + DXH[d], y = cy() + dy, z = cz() + DZH[d];
            if (!g.in(x, y, z)) continue;
            int i = g.idx(x, y, z);
            if (!scaffold.contains(i) || g.tgt[i] != 0 && matches(g.cur[i], g.tgt[i])) continue;
            var e = c.eye();
            if (findBreak(x, y, z, e.x, e.y, e.z, click) && breakBlock(x, y, z, click.ax, click.ay, click.az, Math.max(40, breakTicks(g.get(x, y, z)) * 2))) broken++;
        }
        untrapBroken += broken;
        if (!c.onGround()) settle();
        if (Trace.sink != null) Trace.sink.event(ticks, "untrap", cx(), cy(), cz(), "from " + rel(x0, y0, z0) + (moved ? ", moved (pit escape / step-down " + untrapSteps + ")" : "") + ", " + broken + " own blocks broken");
        if (verbose) log("UNTRAP from " + rel(x0, y0, z0) + " to " + rel(cx(), cy(), cz()) + (moved ? " (pit escape)" : "") + ", broke " + broken);
        return moved || broken > 0 || cx() != x0 || cy() != y0 || cz() != z0;
    }

    boolean removeScaffold(int i) {
        String old = enter("unscaffold");
        boolean ok;
        try { ok = removeScaffoldImpl(i); } finally { activity = old; }
        // PICKUP: what the taking down dropped lies close by
        if (ok && pickupMode()) collectFresh();
        return ok;
    }

    long keptForExit;

    /** NO_STRAND (revision "nostrand", taken 2026-11-20 on the owner's direction): see strandsWithout. */
    long noStrandKept;
    /** STEP_OFF: see undoRopeImpl */
    public long stepOffTries, stepOffs, stepOffFalls;
    /** STEPSAFE (deaths experiment): see the STEP_OFF one-block-more fall. */
    public long stepSafeRefused;
    private boolean stepSafeRefuses() {
        if (CATCH && c.count(mcb.build.ItemInfo.SCAFFOLDING) > 0) return false;
        stepSafeRefused++;
        return true;
    }
    static final int STEP_OFF_FALL16 = Integer.parseInt(System.getenv().getOrDefault("MCB_STEPOFF_FALL16", "16"));

    /** NO_STRAND: with the temporary block in cell (the one the bot stands on) gone in thought: would the bot come down where it
     *  has no way back to the chests, while it has one now? (The test of X_KEEP in removeScaffoldImpl, for one block.) */
    boolean strandsWithout(int cell) {
        char was = g.cur[cell];
        g.cur[cell] = 0;
        boolean open;
        boolean usableWas = witnessUsable, learnWas = witnessLearn;
        witnessUsable = false;   // (a remembered way may have stood on it)
        witnessLearn = false;
        try {
            int ty = cy();
            while (ty > g.y0 && g.stand16(cx(), ty, cz()) < 0 && g.passable(cx(), ty, cz())) ty--;
            open = g.stand16(cx(), ty, cz()) >= 0 && wayOut(cx(), ty, cz());
        } finally { witnessUsable = usableWas; witnessLearn = learnWas; g.cur[cell] = was; }
        return !open && wayOut(cx(), cy(), cz());
    }

    /** MCB_KEEPEXIT: does the bot lose its way out where it stands when this piece goes, and with it all that hangs on it? Over its own walkway it had come to a row of half slabs under the
     *  roof, took the walkway away from there, and nothing can be put up from a half slab: it stood there to the end (5367a524, 8,505 blocks missing). A helper block (mustRemove) stays as
     *  well then, for the clean-up. */
    boolean exitGoes(int cell) {
        int at = g.idx(cx(), cy(), cz()), gx = g.xOf(cell), gy = g.yOf(cell), gz = g.zOf(cell);
        var cells = new it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet();
        cells.add(cell);
        if (StateInfo.scaffolding[g.cur[cell]]) {
            var todo = new it.unimi.dsi.fastutil.ints.IntArrayList();
            var seen = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
            todo.add(cell); seen.add(cell);
            while (!todo.isEmpty() && seen.size() <= 200) {
                int p = todo.popInt(), x = g.xOf(p), y = g.yOf(p), z = g.zOf(p);
                for (int d = 0; d < 6; d++) {
                    int a = x + DX[d], b = y + DY[d], e = z + DZ[d];
                    if (!g.in(a, b, e) || !StateInfo.scaffolding[g.get(a, b, e)] || !seen.add(g.idx(a, b, e)) || pieceHeld(a, b, e, true, gx, gy, gz)) continue;
                    cells.add(g.idx(a, b, e));
                    todo.add(g.idx(a, b, e));
                }
            }
        }
        if (exitValid && exitNodes.contains(at)) {
            // (the remembered way holds the cells of the body, not the floor under them)
            boolean touches = false;
            for (int k : cells) if (exitCells.contains(k) || g.in(g.xOf(k), g.yOf(k) + 1, g.zOf(k)) && exitCells.contains(g.idx(g.xOf(k), g.yOf(k) + 1, g.zOf(k)))) { touches = true; break; }
            if (!touches) return false;
        }
        int[] gone = cells.toIntArray();
        char[] was = new char[gone.length];
        for (int k = 0; k < gone.length; k++) { was[k] = g.cur[gone[k]]; g.cur[gone[k]] = 0; }
        boolean open, usableWas = witnessUsable, learnWas = witnessLearn;
        witnessUsable = false;   // (a remembered way may have stood on it)
        witnessLearn = false;
        try {
            int ty = cy();
            while (ty > g.y0 && g.stand16(cx(), ty, cz()) < 0 && g.passable(cx(), ty, cz())) ty--;
            open = g.stand16(cx(), ty, cz()) >= 0 && wayOut(cx(), ty, cz());
        } finally { witnessUsable = usableWas; witnessLearn = learnWas; for (int k = 0; k < gone.length; k++) g.cur[gone[k]] = was[k]; }
        return !open && wayOut(cx(), cy(), cz());
    }

    /** TOP_BAD (int2 2026-12-06; acts only where falls hurt): see removeScaffoldImpl. Found with the client
     *  shortage check: with BOUND the clean-up chose to stand on a lone loose block 15 up, its break was refused
     *  (fall damage), and the same stance was chosen again on every try: the block was left behind.
     *  TOP_BAD v3: the way to the other stance places nothing (see removeScaffoldImpl). (Tried and dropped: TOP_BAD in
     *  the clean-up only. Rope take-downs while building then fell more: client dev130 x3, runs hurt 91 -> 120, 31 hurts
     *  in undo against 3; no build won by it.) */
    public long topBad;
    private static final boolean KEEP_PANES = Sw.env("MCB_KEEPPANES") != null;
    /** MCB_KEEPPANES: ways with a loose block of its own, taken so as not to break finished glass. */
    public long panesKept;
    boolean topMarked;
    final it.unimi.dsi.fastutil.ints.IntOpenHashSet topRefused = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    boolean removeScaffoldImpl(int i) {
        checkScaffold();
        // while building: a temporary block (or column) that is the bot's only way out of where it stands stays for
        // now - what wanted its place is put off
        if (!cleaning && !mustRemove && !acceptTraps && !forceMine && !rescuing && c.onGround() && scaffold.contains(i) && g.stand16(cx(), cy(), cz()) >= 0) {
            int x0 = g.xOf(i), y0 = g.yOf(i), z0 = g.zOf(i);
            if (Math.abs(x0 - cx()) <= 6 && Math.abs(z0 - cz()) <= 6) {
                int top = y0;
                if (g.isTower(x0, y0, z0)) while (g.isTower(x0, top + 1, z0)) top++;
                int[] cells = columnCells(x0, y0, top, z0);
                char[] was = new char[cells.length];
                for (int k = 0; k < cells.length; k++) { was[k] = g.cur[cells[k]]; g.cur[cells[k]] = 0; }
                boolean open;
                boolean usableWas = witnessUsable, learnWas = witnessLearn;
                witnessUsable = false;   // (cells are gone in thought: a remembered way may have stood on them)
                witnessLearn = false;
                try {
                    int ty = cy();
                    while (ty > g.y0 && g.stand16(cx(), ty, cz()) < 0 && g.passable(cx(), ty, cz())) ty--;
                    open = g.stand16(cx(), ty, cz()) >= 0 && wayOut(cx(), ty, cz());
                } finally { witnessUsable = usableWas; witnessLearn = learnWas; for (int k = 0; k < cells.length; k++) g.cur[cells[k]] = was[k]; }
                if (!open && wayOut(cx(), cy(), cz())) { keptForExit++; trapsAvoided++; return false; }
            }
        }
        if (StateInfo.scaffolding[g.cur[i]]) return removeTower(i);
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
        boolean careful = cleaning && !forceMine && !acceptTraps && c.onGround() && plainWayOut(cx(), cy(), cz());
        if (careful) goingAway = new int[] {i};
        boolean topWas = topMarked;   // (a nested take-down has its own)
        topMarked = false;
        try {
        for (int attempt = 0; attempt < 3; attempt++) {
            if (!scaffold.contains(i)) return true;
            if (!c.onGround()) settle();
            var e = c.eye();
            boolean hereOk = goingAway == null || safeAfterRemoval(cx(), cy(), cz());
            // NO_STRAND: not from on top of the block when the bot would come down where it has no way back to the chests
            // (the X_KEEP test above is skipped for a bot that has just dropped onto the block and for a helper block lent
            // for a click, mustRemove): from beside it, or not at all
            if (hereOk && c.onGround() && cx() == x && cy() == y + 1 && cz() == z && strandsWithout(i)) { hereOk = false; noStrandKept++; }
            if (hereOk && c.onGround() && dropsWith(cx(), cy(), cz(), x, y, z)) hereOk = false;   // (MCB_HOLDSME)
            if (hereOk && letsLavaIn(cx(), cy(), cz(), x, y, z)) hereOk = false;   // (MCB_LAVAWALL)
            if (hereOk && KEEP_EXIT && goingAway == null && !forceMine && !acceptTraps && c.onGround() && exitGoes(i)) { hereOk = false; noStrandKept++; }
            if (!hereOk) { unsafeSpots++; badStand.add(g.idx(cx(), cy(), cz())); }
            if (hereOk && findBreak(x, y, z, e.x, e.y, e.z, click)) {
                if (breakBlock(x, y, z, click.ax, click.ay, click.az, Math.max(80, breakTicks(g.get(x, y, z))))) { settle(); return true; }
                // TOP_BAD: the break was refused because the bot stands on the block over a drop that hurts (client): this
                // stand is no good for it, so the next stance is another (beside it), not the same one three times
                // (only from the second refusal of the same block on: a first refusal mostly sorts itself out more cheaply,
                // spire in tools/client-check.sh took 9,750 -> 15,666 ticks when every first refusal moved the stance)
                if (c.onGround() && cx() == x && cy() == y + 1 && cz() == z && dangerousBreak(x, y, z) && !topRefused.add(i)) { badStand.add(g.idx(cx(), cy(), cz())); topBad++; topMarked = true; }
            }
            Stance st = planStance(x, y, z, null, true);
            if (st == null) {
                if (TRACE && verbose && cleaning && dbgNav == 0 && aroundLogs++ < 4) {
                    StringBuilder sb = new StringBuilder("nothing reached; around the bot (y+3 .. y-1; rows z-1..z+1, cols x-1..x+1):");
                    for (int dy = 3; dy >= -1; dy--) { sb.append(" | y").append(dy >= 0 ? "+" : "").append(dy).append(':'); for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) { int q = g.get(cx() + dx, cy() + dy, cz() + dz); sb.append(' ').append(StateInfo.name(q).replaceAll("\\[.*", "")).append(g.in(cx() + dx, cy() + dy, cz() + dz) && scaffold.contains(g.idx(cx() + dx, cy() + dy, cz() + dz)) ? "*" : "").append(g.target(cx() + dx, cy() + dy, cz() + dz) != 0 && q == 0 ? "(t)" : ""); } }
                    sb.append(" exitLevel=").append(exitLevel(cx(), cy(), cz())).append(" expanded=").append(lastExitExpanded).append(" towersOff=").append(towersOff).append(" haveTower=").append(haveTower).append(" towerOk above=").append(towerOk(cx(), cy(), cz())).append(" scaffoldOk=").append(scaffoldOk(cx(), cy(), cz()));
                    log(sb.toString());
                }
                if (TRACE && verbose && cleaning) log("no stance to break " + rel(x, y, z) + ": standable=" + dbgStand + " seen=" + dbgClick + " reached=" + dbgNav + " unsafe=" + dbgUnsafe + " columns=" + dbgPillar + " seen=" + dbgPillarClick + " badStand=" + badStand.size() + " loose/scaffolding=" + count(scaffoldItem) + "/" + count(towerItem));
                if (!forceMine || !tunnelTo(x, y, z)) return false;
                continue;
            }
            // TOP_BAD v3: the way to the other stance places nothing. A bridge step there put a new loose block under the
            // bot over the same drop, refused in turn: d5b7fc0a (client) bridged 22 blocks out into the air that way and
            // was stranded (424 cells never placed); without a plain way the block stays for later
            boolean nsnWas = noScaffoldNav;
            if (topMarked) noScaffoldNav = true;
            boolean went = false;
            try {
                // MCB_KEEPPANES: placing nothing, the way in from a lone block outside a wall went through the window beside it, and glass is lost
                // (two panes for one dirt, and none left to put back: the build ended short of glass). So where breaking through is allowed: a way that
                // spares such panes, then one that does with a loose block of its own (a step aside, in through the wall), then any.
                if (KEEP_PANES && topMarked && forceMine && !nsnWas) {
                    keepPanes = true;
                    paneInWay = false;
                    try {
                        went = goTo(st);
                        if (!went && paneInWay) { noScaffoldNav = false; unreachable.clear(); went = goTo(st); if (went) panesKept++; }
                    } finally { keepPanes = false; noScaffoldNav = true; }
                    if (!went && paneInWay) unreachable.clear();
                    if (!went && paneInWay) went = goTo(st);
                } else went = goTo(st);
            } finally { noScaffoldNav = nsnWas; }
            if (!went) { if (TRACE && verbose && cleaning) log("could not go to " + rel(st.x, st.y, st.z) + " to break " + rel(x, y, z)); badStand.add(g.idx(st.x, st.y, st.z)); replans++; }
        }
        return !scaffold.contains(i);
        } finally { if (careful) goingAway = null; topMarked = topWas; }
    }

    /**
     * Takes down a scaffolding column: breaks its lowest block (everything above a broken block comes down by
     * itself), or failing that the given block.
     */
    boolean removeTower(int i) {
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
        if (TRACE && verbose) log("removeTower " + rel(x, y, z) + (cleaning ? " (cleanup)" : " (build)") + " by " + StackWalker.getInstance().walk(st -> st.skip(2).limit(3).map(f -> f.getMethodName()).toList()));
        int low = y;
        while (g.in(x, low - 1, z) && scaffold.contains(g.idx(x, low - 1, z)) && g.isTower(x, low - 1, z)) low--;
        // (careful while the bot is free to walk away: it stays so. Where it could only get out with new scaffolding
        // anyway, it clears what is in there with it first.)
        boolean careful = cleaning && !forceMine && !acceptTraps && c.onGround() && plainWayOut(cx(), cy(), cz());
        if (!careful) {
            if (breakTowerBlock(x, low, z) && !scaffold.contains(i)) return true;
            if (!scaffold.contains(i)) return true;
            if (low != y) breakTowerBlock(x, y, z);
            return !scaffold.contains(i);
        }
        // the clean-up proper: only from where the bot can get away again once the column is gone - a column that is
        // the only way out of the room it stands in is taken from outside, top down as far as can be reached (what
        // stays is left for the rounds that may break through walls)
        int top = y;
        while (g.isTower(x, top + 1, z)) top++;
        try {
            goingAway = columnCells(x, low, top, z);
            if (breakTowerBlock(x, low, z) && !scaffold.contains(i)) return true;
            if (!scaffold.contains(g.idx(x, low, z))) return !scaffold.contains(i);
            for (int yy = Math.max(low + 1, top - 4); yy <= top; yy += 2) {
                if (!scaffold.contains(g.idx(x, yy, z)) || !g.isTower(x, yy, z)) break;
                goingAway = columnCells(x, yy, top, z);
                if (breakTowerBlock(x, yy, z) && !scaffold.contains(g.idx(x, yy, z))) { stubs++; break; }
            }
        } finally { goingAway = null; }
        return !scaffold.contains(i);
    }

    /** HANGGUARD (microint): see breakTowerBlock. Client sites only (falls hurt there). */
    public long hangGuards;

    /** Is the bot on a hanging scaffolding piece (nothing solid under its own column) within 7 of the column at x,z,
     *  above the broken block, with more than 3 levels of air below it? */
    boolean hangsNear(int x, int y, int z) {
        int fx = cx(), fy = cy() - 1, fz = cz();
        if (g.in(fx, fy + 1, fz) && Grid.hangPiece(g.get(fx, fy + 1, fz))) fy++;   // (inside a hanging piece, on its bottom)
        if (!g.in(fx, fy, fz) || !StateInfo.scaffolding[g.get(fx, fy, fz)]) return false;
        if (fx == x && fz == z) return false;   // (on the column itself: safeAfterRemoval's case)
        if (Math.max(Math.abs(fx - x), Math.abs(fz - z)) > 7 || fy < y) return false;
        int yy = fy;
        while (g.in(fx, yy - 1, fz) && StateInfo.scaffolding[g.get(fx, yy - 1, fz)]) yy--;
        if (!g.in(fx, yy - 1, fz) || g.get(fx, yy - 1, fz) != 0) return false;   // (own column stands on something)
        int air = 0;
        while (g.in(fx, yy - 1 - air, fz) && g.passable(fx, yy - 1 - air, fz) && air < 5) air++;
        return air > 3;
    }

    long stubs, unsafeSpots;
    int aroundLogs;
    long stubsLeft() { return stubs; }
    long unsafeCount() { return unsafeSpots; }

    int[] columnCells(int x, int from, int to, int z) {
        int[] cells = new int[to - from + 1];
        for (int yy = from; yy <= to; yy++) cells[yy - from] = g.idx(x, yy, z);
        return cells;
    }

    boolean breakTowerBlock(int x, int y, int z) {
        int i = g.idx(x, y, z);
        for (int attempt = 0; attempt < 3; attempt++) {
            if (!scaffold.contains(i)) return true;
            if (!c.onGround()) settle();
            var e = c.eye();
            boolean hereOk = goingAway == null || safeAfterRemoval(cx(), cy(), cz());
            // (no NO_STRAND test here: the sim's break_tower_block has none - D, f616ac36)
            // HANGGUARD (microint): not while standing on a scaffolding piece that hangs (no column of its own down to a
            // solid block) near this column, high enough for the fall to hurt - the column's fall takes the piece along
            if (hereOk && !depot && c.onGround() && hangsNear(x, y, z)) { hereOk = false; hangGuards++; }
            // LAVA_HANG: nor from a piece over lava that this column may hold up, however low: the bot took down the ends of its own
            // bridge over the lava it had poured and came down in it
            if (hereOk && Grid.LAVA_HANG && g.hangsOverLava(cx(), cy(), cz(), x, y, z)) { hereOk = false; hangGuards++; }
            if (hereOk && c.onGround() && dropsWith(cx(), cy(), cz(), x, y, z)) hereOk = false;   // (MCB_HOLDSME)
            if (hereOk && letsLavaIn(cx(), cy(), cz(), x, y, z)) hereOk = false;   // (MCB_LAVAWALL)
            if (hereOk && KEEP_EXIT && goingAway == null && !forceMine && !acceptTraps && c.onGround() && exitGoes(i)) { hereOk = false; noStrandKept++; }
            if (!hereOk) { unsafeSpots++; badStand.add(g.idx(cx(), cy(), cz())); }
            if (hereOk && findBreak(x, y, z, e.x, e.y, e.z, click)) {
                int top = y;
                while (g.isTower(x, top + 1, z)) top++;
                if (breakBlock(x, y, z, click.ax, click.ay, click.az, 40)) {
                    // wait for the rest to come down (WALK_WAY: a top that hangs on a walkway stays up - the wait ends when
                    // nothing of the column has gone for 6 ticks)
                    int last = -1, still = 0;
                    for (int n = 0; n < 30 + 3 * (top - y) && g.isTower(x, top, z) && top > y; ) {
                        tick(); n++;
                        if (wingsHang) {
                            int k = 0;
                            for (int yy = y + 1; yy <= top; yy++) if (g.isTower(x, yy, z)) k++;
                            if (k == last) { still++; if (still >= 6) break; } else { still = 0; last = k; }
                        }
                    }
                    if (!c.onGround()) settle();
                    return true;
                }
            }
            Stance st = planStance(x, y, z, null, true);
            if (st == null) {
                boolean tunnelled = false;
                if (forceMine) { boolean towerWas = forTower; forTower = true; try { tunnelled = tunnelTo(x, y, z); } finally { forTower = towerWas; } }   // (DEAR_BREAK: for the foot of a tower)
                if (!tunnelled) return false;
                continue;
            }
            if (!goTo(st)) { badStand.add(g.idx(st.x, st.y, st.z)); replans++; }
        }
        return !scaffold.contains(i);
    }

    /** CLEAN_FOOT: -Dmcb.cleanFoot=off. */
    static final boolean CLEAN_FOOT = !"off".equals(System.getProperty("mcb.cleanFoot"));
    static final int CLEAN_FOOT_D = Tune.FOOT_D, CLEAN_FOOT_MAX = Tune.FOOT_MAX;
    public long footWalks;
    /** MCB_FOOTTRAP: see walkToFoot. (Not final: the unit tests set it.) */
    static boolean FOOTTRAP = Sw.env("MCB_FOOTTRAP") != null;
    private boolean footFirst;

    /**
     * CLEAN_FOOT: the clean-up could not get at piece i and stands far from it: walks to the ground below it, true when there. From the chests of a
     * wide site the route search spends all its steps on the ground around before it climbs a column of its own at the other end (seen: a
     * hanging way of 29 pieces, 90 blocks off, 52 places for a column and "no route" to each).
     */
    boolean walkToFoot(int i) {
        if (!CLEAN_FOOT || noScaffoldNav || footWalks >= CLEAN_FOOT_MAX || !scaffold.contains(i) || !c.onGround()) return false;
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i);
        if (Math.abs(x - cx()) + Math.abs(z - cz()) < CLEAN_FOOT_D) return false;
        int[] f = footBelow(g, x, y, z);
        if (f == null) return false;
        // (MCB_FOOTTRAP) not down a drop with no way back: into a basin with a rim of two blocks the bot walked, and stayed there (5dddab1c)
        if (FOOTTRAP && !forceMine && !wayOut(f[0], f[1], f[2])) return false;
        footWalks++;
        boolean old = noScaffoldNav, there;
        noScaffoldNav = true;
        try { there = search(f[0], f[1], f[2], Tune.FOOT_BUDGET) && travel(); } finally { noScaffoldNav = old; }
        // (the place by the chests can be a hole of the quarry: no way out of it without a block under the feet)
        // The bot does not go back for it before its next way (undoRope): that led it 90 blocks back and into the hole again, at every
        // piece. It stays an ordinary temporary block, for the clean-up when it is there next.
        if (!there && c.onGround()) {
            int had = rope.size();
            there = search(f[0], f[1], f[2], Tune.FOOT_BUDGET) && travel();
            if (there) while (rope.size() > had) { rope.remove(rope.size() - 1); ropeOrphaned++; }
        }
        if (verbose) log("cleanup: walked to " + rel(f[0], f[1], f[2]) + " below " + rel(x, y, z) + (there ? "" : ": not reached"));
        return there;
    }

    /** The highest piece below i, at most 3 blocks beside it, that is not in done; -1: none. */
    private int lowerPiece(int i, IntOpenHashSet done) {
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i), best = -1;
        for (int k : scaffold)
            if (g.yOf(k) < y && Math.abs(g.xOf(k) - x) <= 3 && Math.abs(g.zOf(k) - z) <= 3 && !done.contains(k) && (leaveAlone == null || !leaveAlone.contains(k))
                && (best < 0 || g.yOf(k) > g.yOf(best))) best = k;
        return best;
    }

    /** (MCB_SHORTCOL; tests set it) The clean-up remembers a climb that ran out of blocks and broke nothing, and does not make it
     *  again (glass5k 10037: 67 climbs of 57 dirt to y 60, 134,000 ticks, nothing taken). The climbs themselves are as before: from the
     *  top of one the bot breaks whatever is in reach. */
    static boolean SHORTCOL = Sw.env("MCB_SHORTCOL") != null;
    /** MCB_SHORTCOL: pieces given up, with the blocks of the climb that failed: asked again only when there are more. */
    final Int2IntOpenHashMap shortAt = new Int2IntOpenHashMap();
    /** (MCB_SHORTCOL) Given up for want of blocks, and no more of them since. */
    @Override boolean tooShortFor(int i) { return shortAt.containsKey(i) && allColumnBlocks() <= shortAt.get(i); }
    public long shortFailed, shortGiven;

    private int columnBlocks() { return count(scaffoldItem) + (haveTower ? count(towerItem) : 0); }
    private int allColumnBlocks() { return columnBlocks() + inDepot(scaffoldItem) + (haveTower ? inDepot(towerItem) : 0); }

    /** How high piece i is above the ground around it: of the columns beside it that are open up to it, the highest ground counts. */
    int pieceRise(int i) {
        int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i), rise = Integer.MAX_VALUE;
        for (int[] o : RING) {
            if (o[0] * o[0] + o[1] * o[1] > 8 || !g.in(x + o[0], y - 1, z + o[1]) || g.get(x + o[0], y - 1, z + o[1]) != 0) continue;
            rise = Math.min(rise, y - surfaceUnder(x + o[0], y, z + o[1]));
        }
        return rise == Integer.MAX_VALUE ? 0 : rise;
    }

    /** One piece; from the ground below it (atFoot) no column is planned that takes more blocks than the bot carries. */
    private boolean removeFrom(int i, boolean atFoot) {
        columnMax = atFoot ? count(scaffoldItem) - 2 + (haveTower ? count(towerItem) : 0) : Integer.MAX_VALUE;
        if (!SHORTCOL) {
            try { return removeScaffold(i); } finally { columnMax = Integer.MAX_VALUE; }
        }
        int rise = pieceRise(i), had = columnBlocks();
        // no column of the blocks that failed reaches a piece 7 or more above where they took the bot (eye 1.6, reach 4.5): with no
        // more of them, bag and containers together, this one gets no way that wants more blocks than the bot holds
        heldOnly = noteBlocks >= 0 && rise >= noteRise + 7 && allColumnBlocks() <= noteBlocks;
        IntOpenHashSet were = new IntOpenHashSet(scaffold);
        climbRise = rise;
        ranRise = -1;
        boolean ok;
        try { ok = removeScaffold(i); } finally { columnMax = Integer.MAX_VALUE; climbRise = -1; heldOnly = false; }
        // (a climb that got its piece, or any other on the way, is no failure)
        if (!ok && ranRise >= 0 && scaffold.containsAll(were)) {
            noteBlocks = Math.max(had, ranRise);
            noteRise = ranRise;
            shortFailed++;
        }
        return ok;
    }

    /** The nearest cell beside column (x, z) to stand in, on the first thing below height y; null: none within 3 blocks. */
    static int[] footBelow(Grid g, int x, int y, int z) {
        int[] best = null;
        int bestD = Integer.MAX_VALUE;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            int d = dx * dx + dz * dz;
            if (d == 0 || d >= bestD || !g.in(x + dx, y, z + dz)) continue;
            int yy = y;
            while (yy > g.y0 && g.stand16(x + dx, yy, z + dz) < 0 && g.passable(x + dx, yy, z + dz)) yy--;
            if (g.stand16(x + dx, yy, z + dz) < 0) continue;
            best = new int[] {x + dx, yy, z + dz};
            bestD = d;
        }
        return best;
    }

    int cleanupLogs;
    long lastCleanupRestock = -100000;

    /** MCB_STRANDDOWN (Builder): stranded up high in the clean-up. */
    void downFromCleanup() { }

    void cleanup() {
        String old = enter("cleanup");
        try {
            cleanupImpl();
            // MCB_DOWNNOW: much is left, and it stands high up: down with loose blocks, and once more (b0d224b2, 3bf37404: cut off some 100 up, all of it out of reach)
            for (int n = 0; n < 4 && scaffold.size() >= 20 && downNow(); n++) { unreachable.clear(); cleanupImpl(); }
        } finally { activity = old; }
    }

    /** (MCB_DOWNNOW) see Supplies. */
    abstract boolean downNow();
    void cleanupImpl() {
        phase("clean-up" + (forceMine ? " (breaking through allowed)" : ""));
        badStand.clear();
        comesBack.clear();   // (going round in circles is judged afresh in every clean-up)
        IntOpenHashSet hopeless = new IntOpenHashSet();
        int guard = 0;
        int least = scaffold.size(), sinceLeast = 0;
        boolean progress = false;
        cleaning = true;
        waysReleased = false;
        cleanStarts();
        nav.climbH = 0;
        footFirst = false;
        cleanBegins();
        try {
        while ((scaffold.size() > hopeless.size() || worthOut()) && guard++ < 100000) {
            if (cleanHeldBack()) { hopeless.clear(); progress = false; waysReleased = false; }   // (MCB_BREAKWORTH, MCB_CLEANWORTH)
            // going round in circles (taking one block away at the price of leaving others) is not progress
            // (counted in pieces taken away, not in tries: what cannot be done now costs nothing and is set aside)
            if (scaffold.size() < least) { least = scaffold.size(); sinceLeast = 0; }
            else if (lookedEnough()) break;
            else if (sinceLeast > Tune.CLEAN_STALL + least / Tune.CLEAN_STALL_DIV) { if (verbose) log("cleanup: no progress for " + sinceLeast + " rounds with " + scaffold.size() + " left (force=" + forceMine + ")"); break; }
            // the clean-up uses scaffolding up too (what is broken drops nothing): fetch more when it runs low - also
            // after having been cut off from the chests for a while (that was then; the bot has moved since)
            if ((count(scaffoldItem) < Tune.CLEAN_LOW || count(towerItem) < Tune.CLEAN_LOW) && (inDepot(scaffoldItem) > 0 || inDepot(towerItem) > 0) && ticks - lastCleanupRestock > Tune.CLEAN_RS_WAIT && rope.isEmpty() && c.onGround()) {
                lastCleanupRestock = ticks;
                stranded = false;
                restock(g.oy + g.sy);
                checkScaffold();
            }
            // CLEAN_CHECK (client sites): what is carried and in the containers is looked at
            // every round - with the chests empty the restock above never runs, and the clean-up went on planning
            // columns of scaffolding it no longer had (none left; the loose blocks it carried would have done)
            else if (!depot) checkScaffold();
            // MAGMA_SNEAK (revision "magmasneak"): the clean-up walks the same floors as the main pass: hurt, it steps aside and
            // recovers as it does there before going on to the next piece
            guardHealth();
            downFromCleanup();
            scarceLook();
            // highest first: pillars come down from the top
            int best = -1, bestY = Integer.MIN_VALUE;
            long bestD = Long.MAX_VALUE;
            int bx = cx(), bz = cz();
            boolean bestTower = true;
            // NEAR_CLEAN (revision "nearclean"): in a build that is behind its pace, or past half its time, the next piece
            // is not the highest one wherever it stands but the cheapest in blocks to walk plus NEAR_CLEAN_W blocks for
            // every level it lies below the highest - still from the top down, but region by region.
            boolean nearFirst = ticks * 2 > maxTicks || behindPace();
            IntArrayList pool = nearFirst ? new IntArrayList() : null;
            noteWays(hopeless);
            noteLoose(hopeless);
            int kept = 0;   // (columns left standing as ways up: MCB_KEEPWAYS)
            for (int i : scaffold) {
                if (hopeless.contains(i) || (leaveAlone != null && leaveAlone.contains(i)) || ownWaits(i)) continue;
                if (!shortAt.isEmpty() && tooShortFor(i)) continue;
                // taken away several times and there again each time: getting to it costs as much as it removes
                if (backTooOften(i)) continue;
                boolean tw = StateInfo.scaffolding[g.cur[i]];
                if (tw && !bestTower) continue;
                // columns are taken by the foot - and the ones standing highest up first, while the lower ones are
                // still there to climb
                if (tw && i >= g.nx * g.nz && scaffold.contains(i - g.nx * g.nz) && StateInfo.scaffolding[g.cur[i - g.nx * g.nz]]) continue;
                // WALK_WAY: a piece that hangs on a column through its neighbours comes down with that column: it is not
                // climbed for while a piece that stands on something is left to try
                if (tw && wingsHang && Grid.scafDistance(g.cur[i]) != 0) continue;
                int y = g.yOf(i);
                if (tw && keepsWay(g.xOf(i), y, g.zOf(i))) { kept++; continue; }
                long d = Math.abs(g.xOf(i) - bx) + Math.abs(g.zOf(i) - bz);
                if (nearFirst) pool.add(i);
                if ((bestTower && !tw) || y > bestY || (y == bestY && d < bestD)) { best = i; bestY = y; bestD = d; bestTower = tw; }
            }
            if (best < 0 && kept > 0 && !waysReleased) {
                // (MCB_KEEPWAYS) only the ways up are left, and what could not be had: that once more, then the ways up
                if (progress && !hopeless.isEmpty() && againPays(hopeless.size())) { hopeless.clear(); progress = false; continue; }
                waysReleased = true;
                continue;
            }
            if (best < 0 && wingsHang) {
                // WALK_WAY: nothing else - the hanging pieces themselves, highest first
                for (int i : scaffold) {
                    if (hopeless.contains(i) || (leaveAlone != null && leaveAlone.contains(i))) continue;
                if (!shortAt.isEmpty() && tooShortFor(i)) continue;
                    if (backTooOften(i)) continue;
                    if (!StateInfo.scaffolding[g.cur[i]] || Grid.scafDistance(g.cur[i]) == 0) continue;
                    // (each of them once, and once more when the bot may break through: a try on one mostly fails - the
                    // bot is up there with it, and taking it away would cut its way down)
                    if (hangTried.contains(i | (forceMine ? 1 : 0) << 30)) continue;
                    int y = g.yOf(i);
                    long d = Math.abs(g.xOf(i) - bx) + Math.abs(g.zOf(i) - bz);
                    if (y > bestY || (y == bestY && d < bestD)) { best = i; bestY = y; bestD = d; bestTower = true; }
                }
            }
            if (nearFirst && best >= 0) {
                // (the highest of the kind that goes first is bestY; plain pieces still go before columns)
                long cost = bestD;
                for (int k = 0; k < pool.size(); k++) {
                    int i = pool.getInt(k);
                    if (StateInfo.scaffolding[g.cur[i]] != bestTower) continue;
                    long c = Math.abs(g.xOf(i) - bx) + Math.abs(g.zOf(i) - bz) + (long) NEAR_CLEAN_W * (bestY - g.yOf(i));
                    if (c < cost) { cost = c; best = i; }
                }
            }
            if (best < 0) {
                // everything else has had its turn: what could not be done before may be possible now that the rest is gone
                if (progress && !hopeless.isEmpty() && againPays(hopeless.size())) { hopeless.clear(); progress = false; waysReleased = false; continue; }
                if (ownNow()) { hopeless.clear(); waysReleased = false; continue; }   // (MCB_OWNLAST)
                // UNTRAP (despawn): every piece left failed from where the bot stands: get it out first, then once more
                if (UNTRAP && !hopeless.isEmpty() && untrapTries < UNTRAP_MAX && untrap(hopeless.iterator().nextInt())) { hopeless.clear(); progress = false; continue; }
                if (verbose) log("cleanup: nothing more to try with " + scaffold.size() + " left, " + hopeless.size() + " given up (force=" + forceMine + ")");
                break;
            }
            int before = scaffold.size();
            long t0 = ticks, pm = nPillarMoves, dm = nDigMoves;
            int logTry = scafLog.size();
            if (wingsHang && StateInfo.scaffolding[g.cur[best]] && Grid.scafDistance(g.cur[best]) != 0) hangTried.add(best | (forceMine ? 1 : 0) << 30);
            // CLEAN_FOOT: from afar first, until that has failed once (each such failure is a search of 20,000 steps for some 50 places)
            boolean atFoot = footFirst && walkToFoot(best);
            climbRefused = false;
            ranRise = -1;
            boolean okRemove = removeFrom(best, atFoot);
            if (!okRemove && !atFoot && !footFirst && walkToFoot(best)) { footFirst = atFoot = true; okRemove = removeFrom(best, true); }
            if (!okRemove && !atFoot && ticks == t0 && walkedOut()) { if (verbose) log("cleanup: nothing more to be had by walking"); break; }
            // (MCB_CLEANFREE)
            if (!okRemove && !atFoot && ticks == t0 && shutInHere() && freeItself()) continue;
            if (cleanFree(!okRemove && ticks == t0)) { hopeless.clear(); continue; }
            // (the rest of that column from here, highest first: the way back and here again costs more than all of these)
            while (!okRemove && atFoot) {
                hopeless.add(best); badStand.clear();
                int low = lowerPiece(best, hopeless);
                if (low < 0) break;
                best = low;
                okRemove = removeFrom(best, true);
            }
            // MCB_SHORTCOL: a longer way refused, or run out, too high for the blocks noted, and no container has more: given up, one line each
            if (SHORTCOL && !okRemove && (climbRefused || ranRise >= 0) && noteBlocks >= 0 && scaffold.contains(best) && allColumnBlocks() <= noteBlocks) {
                int rise = pieceRise(best);
                if (rise >= noteRise + 7 && !shortAt.containsKey(best)) {
                    shortGiven++;
                    String why = "clean-up: " + rise + " above the ground, and a climb with " + noteBlocks + " blocks ran out at " + noteRise;
                    log(why + ": " + rel(g.xOf(best), g.yOf(best), g.zOf(best)) + " is left standing");
                    if (Trace.sink != null) Trace.sink.event(ticks, "temp_left", g.xOf(best), g.yOf(best), g.zOf(best), why);
                    skipReasons.merge("temporary block too high for the blocks left", 1, Integer::sum);
                    shortAt.put(best, noteBlocks);
                }
            }
            if (okRemove) comesBack.addTo(best, 1);
            if (okRemove) sweepScaffold();
            // TOWER_SERVE (revision "hungtower"): a try that put up a column or a long way (6+ pieces): what it reaches goes
            // while the bot is still up there, before its own way comes down
            if (scafLog.size() - logTry >= Tune.SERVE_MIN && behindPace()) towerServe(logTry, hopeless);
            undoRope();
            if (verbose && (cleanupLogs++ < 60 || TRACE)) log("cleanup " + rel(g.xOf(best), g.yOf(best), g.zOf(best)) + (okRemove ? " ok" : " FAILED") + " ticks=" + (ticks - t0) + " pillars=" + (nPillarMoves - pm) + " digs=" + (nDigMoves - dm) + " left=" + scaffold.size());
            if (!okRemove) { hopeless.add(best); badStand.clear(); }
            else if (scaffold.size() < before) { progress = true; wentAway(); }
            else { hopeless.add(best); sinceLeast++; }
            if (okRemove && scaffold.size() >= least) sinceLeast++;
        }
        downFromCleanup();   // (the trip that stranded may have been the last round's, or the loop never ran)
        } finally {
            cleaning = false;
            cleanOver();
            noWays();
            nav.climbH = climbHNow();
        }
    }

    /** TOWER_SERVE (revision "hungtower", taken 2026-11-20 on the owner's direction): a clean-up
     *  try put up a column or a long way of its own (6+ pieces, since `from` in scafLog) to get at one piece. While the bot is
     *  still up there it takes every other piece within reach of a place the try's way let it stand (the top of every piece
     *  it put up, every level of its climbing columns, where it stands) or a 4-block walk beyond that: the nearest first,
     *  with nothing new put up and nothing of the build broken, and its own way (pillar, bridges) kept up meanwhile
     *  (keepRope) - it comes down after, the bot walking back to its top as usual; at most 48 tries. */
    int towerServe(int from, IntOpenHashSet hopeless) {
        IntOpenHashSet own = new IntOpenHashSet();
        for (int k = from; k < scafLog.size(); k++) own.add(scafLog.getInt(k));
        ArrayList<int[]> stands = new ArrayList<>();
        stands.add(new int[] {cx(), cy(), cz()});
        // (in the order the pieces were put up, each once, as the sim does: the nearest-first pick keeps the first on equal cost)
        IntOpenHashSet ownSeen = new IntOpenHashSet();
        for (int k = from; k < scafLog.size(); k++) {
            int ci = scafLog.getInt(k);
            if (!ownSeen.add(ci)) continue;
            if (!scaffold.contains(ci)) continue;
            int x = g.xOf(ci), y = g.yOf(ci), z = g.zOf(ci);
            if (StateInfo.scaffolding[g.cur[ci]]) stands.add(new int[] {x, y, z});
            if (!g.in(x, y + 1, z) || !own.contains(g.idx(x, y + 1, z))) stands.add(new int[] {x, y + 1, z});
        }
        final int w = Tune.SERVE_W, max = Tune.SERVE_MAX;
        // (the columns the bot's own way stands in, and the one it stands in, are not touched: they are its way down)
        java.util.HashSet<Long> wayCols = new java.util.HashSet<>();
        for (int[] r : rope) wayCols.add(((long) r[4] << 32) ^ (r[6] & 0xffffffffL));
        wayCols.add(((long) cx() << 32) ^ (cz() & 0xffffffffL));
        IntArrayList cand = new IntArrayList();
        IntOpenHashSet seen = new IntOpenHashSet();
        for (int[] s : stands) for (int dy = -4; dy <= 5; dy++) for (int dz = -(4 + w); dz <= 4 + w; dz++) for (int dx = -(4 + w); dx <= 4 + w; dx++) {
            int qx = s[0] + dx, qy = s[1] + dy, qz = s[2] + dz;
            if (!g.in(qx, qy, qz)) continue;
            int q = g.idx(qx, qy, qz);
            if (!scaffold.contains(q) || own.contains(q) || !seen.add(q)) continue;
            if (wayCols.contains(((long) qx << 32) ^ (qz & 0xffffffffL)) || hopeless.contains(q) || (leaveAlone != null && leaveAlone.contains(q))) continue;
            if (backTooOften(q)) continue;
            if (keepsWay(qx, qy, qz)) continue;
            cand.add(q);
        }
        if (cand.isEmpty()) return 0;
        boolean nsn = noScaffoldNav, force = forceMine, keep = keepRope;
        noScaffoldNav = true;
        forceMine = false;
        keepRope = true;
        int served = 0, tries = 0;
        int had = scaffold.size();
        try {
            while (tries < max && !timeShort()) {
                int bx = cx(), by = cy(), bz = cz();
                int best = -1;
                long bestC = Long.MAX_VALUE;
                for (int k = 0; k < cand.size(); k++) {
                    int q = cand.getInt(k);
                    if (!scaffold.contains(q)) continue;
                    long cc = Math.abs(g.xOf(q) - bx) + Math.abs(g.zOf(q) - bz) + (long) Tune.SERVE_UP * Math.abs(g.yOf(q) - by);
                    if (cc < bestC) { bestC = cc; best = q; }
                }
                if (best < 0) break;
                tries++;
                cand.rem(best);
                if (removeScaffold(best)) {
                    comesBack.addTo(best, 1);
                    sweepScaffold();
                    served++;
                }
                if (!c.onGround()) settle();
            }
        } finally {
            noScaffoldNav = nsn;
            forceMine = force;
            keepRope = keep;
        }
        if (verbose) log("hungtower: " + (scafLog.size() - from) + " pieces put up for the try, " + tries + " tries from up there, " + served + " taken, " + (had - scaffold.size()) + " standing fewer");
        return served;
    }

    final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap comesBack = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
    /** NEAR_CLEAN (revision "nearclean", taken 2026-11-19 on the owner's direction): see cleanupImpl. */
    static final int NEAR_CLEAN_W = System.getenv("MCB_NEARCLEAN_W") != null ? Integer.parseInt(System.getenv("MCB_NEARCLEAN_W")) : 4;
    /** CLEAN_CHECK, ROPE_OUT: see cleanup and undoRopeImpl. ROPE_OUT applies once ROPE_OUT_N (MCB_ROPEOUT_N, default 1)
     *  pieces of the rope stand outside the box; ROPE_OUT_FARTOO: such a way is taken down even when ROPE_FAR would
     *  leave it, however far back it is. */
    public long ropeOutClimbs, ropeOutBack;

    /** ROPE_OUT: does a piece of the bot's own way (the rope) stand outside the box, ROPE_OUT_H (MCB_ROPEOUT_H, default
     *  8) or more above its floor? (Lower ones the clean-up takes from the ground, cheaply.) */
    static final int ROPE_OUT_D = Integer.parseInt(System.getenv().getOrDefault("MCB_ROPEOUT_D", "1000"));
    static final int ROPE_OUT_H = Integer.parseInt(System.getenv().getOrDefault("MCB_ROPEOUT_H", "8"));
    static final int ROPE_OUT_N = Integer.parseInt(System.getenv().getOrDefault("MCB_ROPEOUT_N", "1"));
    boolean ropeOutside() {
        int n = 0;
        for (int[] r : rope) if (scaffold.contains(r[7]) && g.yOf(r[7]) - g.oy >= ROPE_OUT_H && !g.inBox(g.xOf(r[7]), g.yOf(r[7]), g.zOf(r[7]))) n++;
        return n >= ROPE_OUT_N;
    }

    @Override String deathCounters() { return super.deathCounters() + "stepSafeRefused:" + stepSafeRefused + ",stepOffFalls:" + stepOffFalls + ",ropeExits:" + ropeExits + "/" + ropeExitPieces + ","; }
    /** Breaks every scaffold block within reach of where the bot stands, except the one it stands on. */
    void sweepScaffold() {
        boolean again = true;
        sweepStarts();   // (MCB_CLEANFREE in the client: not what the bot's way down is made of)
        while (again) {
            again = false;
            if (!c.onGround()) settle();
            int x = cx(), y = cy(), z = cz();
            var e = c.eye();
            for (int dy = 5; dy >= -4 && !again; dy--) for (int dz = -4; dz <= 4 && !again; dz++) for (int dx = -4; dx <= 4 && !again; dx++) {
                int tx = x + dx, ty = y + dy, tz = z + dz;
                if (!g.in(tx, ty, tz) || (dx == 0 && dz == 0 && dy == -1)) continue;
                int si = g.idx(tx, ty, tz);
                if (!scaffold.contains(si)) continue;
                boolean mine = false;
                for (int[] r : rope) if (r[7] == si) { mine = true; break; }
                if (mine) continue;
                if (keepsWay(tx, ty, tz) || dropsIntoLava(tx, ty, tz) || dropsWith(x, y, z, tx, ty, tz) || letsLavaIn(x, y, z, tx, ty, tz)) continue;
                // (MCB_KEEPEXIT: nor in passing. e3395b99: on a fence 42 up it swept away the walkway it had come on)
                if (KEEP_EXIT && !forceMine && !acceptTraps && c.onGround() && findBreak(tx, ty, tz, e.x, e.y, e.z, click) && exitGoes(si)) { noStrandKept++; continue; }
                if (findBreak(tx, ty, tz, e.x, e.y, e.z, click) && !sweepLeaves(tx, ty, tz) && breakBlock(tx, ty, tz, click.ax, click.ay, click.az, Math.max(80, breakTicks(g.get(tx, ty, tz))))) again = true;
            }
        }
    }
}
