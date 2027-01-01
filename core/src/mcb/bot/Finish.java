package mcb.bot;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.game.Client;
import mcb.game.Oracle;

/**
 * The end of a large build: rules found in the simulator (gs-build/src/finish.rs) on builds of 100,000 blocks and more, each behind its own switch and off
 * unless asked for (the set to try: Sw.java). The classes below call them through the declarations in BuildState.
 */
abstract class Finish extends Supplies {
    Finish(Client c, Grid g, Site site, Oracle oracle, Rules rules) { super(c, g, site, oracle, rules); }

    // (not final: the unit tests set them)
    static int KEEPWAYS = number("MCB_KEEPWAYS", 8), MAINFREE = number("MCB_MAINFREE", 8), LASTMEND = number("MCB_LASTMEND", 4), LASTLOOK = number("MCB_LASTLOOK", 16), HOMELOOK = number("MCB_HOMELOOK", 64), FARLOOK = number("MCB_FARLOOK", 16);
    static boolean SWEEPLAVA = Sw.env("MCB_SWEEPLAVA") != null, CLEANFREE = Sw.env("MCB_CLEANFREE") != null, FOOTING = Sw.env("MCB_FOOTING") != null;
    static boolean FIRSTSTEP = Sw.env("MCB_FIRSTSTEP") != null, BACKFIRST = Sw.env("MCB_BACKFIRST") != null, SANDSTRING = Sw.env("MCB_SANDSTRING") != null, CHESTWAY = Sw.env("MCB_CHESTWAY") != null;
    /** A switch with a number: 0 = off, `one` for a plain 1. */
    private static int number(String name, int one) {
        int n = Sw.env(name) == null ? 0 : Sw.envInt(name, 1);
        return n == 1 ? one : n;
    }

    // Builder
    abstract long[] egMark();
    abstract boolean egStageEnd(String name, long[] m);
    abstract long egNeed();
    abstract int brokenToMend();
    abstract boolean blockDownStrand();

    // ---- MCB_KEEPWAYS (n: columns of n pieces and more)
    /** MCB_WAYSFOR: a piece that is not gone for any more, taken away too often and there again (backTooOften) or too high for the blocks left (MCB_SHORTCOL), needs no way, either. One such
     *  piece high up kept every long column to the end of the clean-up, and it ended with 12,000 pieces standing that nobody had tried (799e020a). */
    static boolean WAYSFOR = Sw.env("MCB_WAYSFOR") != null;
    /** How high up the clean-up still has to go (MIN_VALUE: no way is kept). */
    private int wayTop = Integer.MIN_VALUE;

    /**
     * In the clean-up a long scaffolding column that stands on something is a way up. It stays for as long as something is left to take down that it leads to, and goes, from its
     * foot, when nothing is. With the time running short none is kept: what the clean-up has not come to by the end stays, and long columns are the most pieces for the least time.
     * Once all that is not a way up has been had or has failed (`waysReleased`), what failed holds no way any more; a way whose foot is high up still holds those that lead there.
     */
    @Override void noteWays(IntOpenHashSet hopeless) {
        wayTop = Integer.MIN_VALUE;
        if (KEEPWAYS == 0 || timeShort()) return;
        int layer = g.nx * g.nz;
        for (int i : scaffold) {
            int y = g.yOf(i);
            if (y <= wayTop || ownWaits(i) || waysReleased && hopeless.contains(i) || leaveAlone != null && leaveAlone.contains(i)) continue;
            // (a piece of a column counts by its foot, one that hangs comes down with its column)
            if (StateInfo.scaffolding[g.cur[i]] && (Grid.scafDistance(g.cur[i]) != 0 || i >= layer && scaffold.contains(i - layer) && StateInfo.scaffolding[g.cur[i - layer]])) continue;
            if (WAYSFOR && (backTooOften(i) || !shortAt.isEmpty() && tooShortFor(i))) continue;
            wayTop = y;
        }
    }
    @Override void noWays() { wayTop = Integer.MIN_VALUE; }

    /** Is (x,y,z) a piece of a column that the clean-up still climbs by? */
    @Override boolean keepsWay(int x, int y, int z) {
        if (wayTop == Integer.MIN_VALUE || !g.isTower(x, y, z)) return false;
        int low = y, top = y;
        while (g.isTower(x, low - 1, z)) low--;
        while (g.isTower(x, top + 1, z)) top++;
        // (from its foot the bot reaches six up)
        return top - low + 1 >= KEEPWAYS && wayTop > low + 6 && Grid.scafDistance(g.get(x, low, z)) == 0;
    }

    // ---- MCB_SWEEPLAVA
    /** For the two places that break pieces from where the bot stands without asking (sweepScaffold, takeDownBehind): with this piece gone, does the walkway piece the bot stands
     *  on go too, over lava? (breakTowerBlock and the stances look at that: MCB_LAVA_HANG.) */
    @Override boolean dropsIntoLava(int x, int y, int z) { return SWEEPLAVA && g.isTower(x, y, z) && g.hangsOverLava(cx(), cy(), cz(), x, y, z); }
    /** Lava over (x,y,z) or beside it: with that block broken it runs in on the bot. */
    @Override boolean lavaBeside(int x, int y, int z) {
        return SWEEPLAVA && (StateInfo.lava[g.get(x, y + 1, z)] || StateInfo.lava[g.get(x + 1, y, z)] || StateInfo.lava[g.get(x - 1, y, z)] || StateInfo.lava[g.get(x, y, z + 1)] || StateInfo.lava[g.get(x, y, z - 1)]);
    }

    // ---- MCB_CLEANFREE, MCB_MAINFREE
    /** Ticks to wait for scaffolding that has lost its hold to come down (a piece looks after itself a tick or two after its neighbour). */
    private static final int FREE_WAIT = 10;
    private long freeAsked = -1, freeMark = -1;
    /** The clean-up tries in a row that failed without a tick passing, and those of them that found no route; the pieces standing when the bot last went home for them. */
    private int vainTries, lostTries, cleanMark;
    public long freedItself;
    /** Where the bot stood when freeItself failed last, the pieces standing then, and whether it might break through the build. */
    private int vainAt = -1, vainLeft;
    private boolean vainAll;

    @Override void cleanStarts() { cleanMark = Integer.MAX_VALUE; vainTries = lostTries = 0; }
    /** (MCB_LASTLOOK) 24 pieces in a row for nothing: that was it. */
    @Override boolean lookedEnough() { return nav.far > 1 && vainTries >= 24; }

    /**
     * MCB_CLEANFREE. A clean-up try failed without a tick passing. Is that because the bot cannot get away from where it stands (every place it gets to was looked at, 64 at most,
     * and the way to the chests is not among them)? Then every other try fails as well, and the whole rest was given up as hopeless. Asked once a place and tick.
     */
    @Override boolean shutInHere() {
        if (!CLEANFREE || freeAsked == ticks) return false;
        freeAsked = ticks;
        return !wayHome() && enclosed();
    }

    /**
     * MCB_MAINFREE (n: cells). In the main programme everything that may go next was tried from here in vain, and n of those cells or more only because no way to them was found. A
     * search ends after so many steps: what counts is where it starts (and whether the bot can get away from there at all). They were put off "until everything else stands" all the
     * same, thousands within a tick or two, the columns went on above them, and the build closed over them. So, once for as long as nothing gets placed: back to the chests (out of
     * where it stands, if need be), and everything is tried again from there.
     */
    boolean mainFree(long cellsPlaced) {
        int n = noWayCells;
        noWayCells = 0;
        if (MAINFREE == 0 || n < MAINFREE || freeMark == cellsPlaced) return false;
        freeMark = cellsPlaced;
        int all = blocked.size();
        if (atHome()) return false;
        boolean ok = goHome();
        if (verbose) log("nothing left to try but " + all + " blocked cells, no way to " + n + " of them: back at the chests " + ok);
        if (!ok) return false;
        stranded = false;
        blocked.clear(); unreachable.clear(); badStand.clear();
        if (HOMELOOK != 0) { homeLook = cellsPlaced + HOMELOOK; nav.far = 16; }
        return true;
    }

    /** (MCB_HOMELOOK) Until so many cells are placed the searches may be long (-1: not now). */
    private long homeLook = -1;
    /**
     * MCB_HOMELOOK (n: cells). Sent home by mainFree, the bot tries everything from there, and most of it is far away now: a search that ends after so many steps does not get round
     * a large building (aea5f17c: 5,900 blocks put off within a tick for "no way", with 40 good spots each, and built over). So from the return home until n cells are placed every
     * search may take 16 times the steps, as in the last look (MCB_LASTLOOK).
     */
    void homeLookOver(long cellsPlaced) {
        if (homeLook >= 0 && (mainDone || cellsPlaced >= homeLook)) { homeLook = -1; nav.far = 0; }
    }

    private int farVain;
    private long farDue, farGap;
    /**
     * MCB_FARLOOK (n: times the steps). There are good places for the click, and no way to any of them was found. A search ends after 400 steps and 80 for every block of the distance,
     * and that is not enough for a tower of 50 at the other end of a large build (3bf37404: from the chests no way to the lowest open block of a pillar, and the 498 above it hang
     * from that one). So: once more with long searches. Eight in a row for nothing: a pause, longer every time, up to ten minutes.
     */
    boolean farLookDue() {
        if (FARLOOK == 0 || nav.far > 1 || sealRefused || dbgNav > 0 || dbgClick + dbgPillarClick == 0) return false;
        if (farVain >= 8) { if (ticks < farDue) return false; farVain = 0; }
        return true;
    }
    void farLooked(boolean found) {
        if (found) { farVain = 0; farGap = 0; }
        else if (++farVain == 8) { farGap = Math.max(600, Math.min(12000, farGap * 2)); farDue = ticks + farGap; }
    }

    private boolean atHome() {
        Site.Stock h = home();
        return Math.max(Math.abs(cx() - standX(h)), Math.abs(cz() - standZ(h))) <= 2 && cy() == standY(h);
    }
    /** To the chests, out of where the bot stands if need be. (A way that looks open and is not - between glass panes - fails at the step: that step is remembered, and the next
     *  search takes another.) */
    private boolean goHome() {
        for (int k = 0; k < 8; k++) {
            if (!wayHome() && !(freeItself() && wayHome())) break;
            if (travel()) return true;
        }
        return false;
    }
    static final boolean OUTWAYS = Sw.env("MCB_OUTWAYS") != null;
    /**
     * MCB_OUTWAYS. No way home for the main programme means that everything left is put off, tens of thousands of blocks, and the build closes over them. The search for it ended after 400
     * steps and 80 for every block of the distance, and it was not allowed to put temporary blocks where blocks of the build are still to come: a bot without scaffolding behind walls of its
     * own stood there with 75 loose blocks in the bag. So once more with 16 times the steps, then with blocks anywhere as well (they go when the cell's turn comes).
     */
    private boolean wayHomeAtAnyPrice(int x, int y, int z) {
        if (!OUTWAYS || mainDone || cleaning) return false;
        int far = nav.far;
        boolean wanted = helperInWanted, sure = nav.exhausted, ok = false;
        try {
            for (int k = sure ? 1 : 0; k < 2 && !ok; k++) {
                nav.far = 16; helperInWanted = k > 0 || wanted;
                unreachable.clear();
                ok = search(x, y, z, 20000);
                if (ok && shortOfScaffold()) {
                    boolean nsn = noScaffoldNav;
                    noScaffoldNav = true;
                    try { ok = search(x, y, z, 20000); } finally { noScaffoldNav = nsn; }
                }
                if (verbose) log("way home, " + (k > 0 ? "blocks anywhere" : "a long search") + ": " + ok);
            }
        } finally { nav.far = far; helperInWanted = wanted; }
        return ok;
    }
    private boolean wayHome() {
        Site.Stock s = home();
        unreachable.clear();
        boolean ok = search(standX(s), standY(s), standZ(s), 20000);
        if (!ok) return wayHomeAtAnyPrice(standX(s), standY(s), standZ(s));
        // (the client: not a way that takes more loose blocks than are carried; the few left are what gets it down)
        if (depot || !shortOfScaffold()) return ok;
        boolean nsn = noScaffoldNav;
        noScaffoldNav = true;
        try { return search(standX(s), standY(s), standZ(s), 20000); } finally { noScaffoldNav = nsn; }
    }

    /**
     * MCB_CLEANFREE, too: no tick passes, and no route was found to 40 pieces. The bot can get away, but its searches end before they get anywhere from here: from the chests once
     * more; again only when fewer stand than the last time. (A stance without a way back does not count: that does not depend on where the bot is.) True: it is there, and everything
     * is to be tried again.
     */
    @Override boolean cleanFree(boolean vain) {
        if (vain) { vainTries++; if (dbgNav > 0) lostTries++; } else vainTries = lostTries = 0;
        if (!CLEANFREE || lostTries < 40 || scaffold.size() >= cleanMark || atHome()) return false;
        vainTries = lostTries = 0;
        cleanMark = scaffold.size();
        boolean ok = goHome();
        if (verbose) log("clean-up: no way to anything from here with " + scaffold.size() + " standing: back at the chests " + ok);
        if (ok) { unreachable.clear(); badStand.clear(); }
        return ok;
    }

    /**
     * Shut in, and out. Mostly the bot stands on a walkway piece whose column it has just broken: the piece falls a few ticks later, but none passes while try after try fails. So
     * first some ticks; then the steps that failed once are forgotten; then the way is broken through the build. True: it has a way now.
     * (In the client not a second time from the same place with as many pieces standing: no deadline ends it there, and a bot that hung 31 up over nothing stood still for 64,000
     * ticks, ten for each piece it could not get to. The depot asks each time, as the simulator does.)
     */
    @Override boolean freeItself() {
        int here = g.in(cx(), cy(), cz()) ? g.idx(cx(), cy(), cz()) : -2;
        boolean all = !forceMine && !mendOnly;
        if (!depot && here == vainAt && scaffold.size() == vainLeft && (vainAll || !all)) return false;
        freedItself++;
        for (int k = 0; k < FREE_WAIT; k++) tick();
        settle();
        badStand.clear();
        String how = "waited";
        boolean ok = wayHome();
        if (!ok) {
            how = "steps forgotten";
            nav.blockedEdges.clear(); looseBlocked.clear(); looseFails.clear();
            lastUnstick = Long.MIN_VALUE / 2;
            ok = wayHome();
        }
        if (!ok && !forceMine && !mendOnly) {
            how = "through the build";
            Site.Stock s = home();
            unreachable.clear();
            forceMine = true;
            // (the client: a step down through the floor that is refused because the fall would hurt is remembered, and the next search takes another)
            try {
                for (int k = 0; k < (depot ? 1 : 8) && !ok; k++) {
                    int known = nav.blockedEdges.size();
                    ok = route(standX(s), standY(s), standZ(s), 20000) && travel();
                    if (!ok && nav.blockedEdges.size() == known) break;
                }
            } finally { forceMine = false; }
        }
        // (the client) hung up over nothing with loose blocks in the bag: down on them, one laid under the other
        if (!ok && !depot && BLOCK_DOWN && c.onGround() && cy() > g.oy && blockDownStrand()) {
            how = "down on loose blocks";
            ok = wayHome();
        }
        if (ok) stranded = false;
        vainAt = ok ? -1 : here;
        vainLeft = scaffold.size();
        vainAll = all;
        unreachable.clear();
        if (verbose) log("shut in, " + how + ": free " + ok);
        return ok;
    }

    /** Pieces the sweep now going on has left for the bot's way down, and where that way was asked from ({x, y, z}; null: nothing is asked). */
    private final IntOpenHashSet sweepLeft = new IntOpenHashSet();
    private int[] sweepFrom;

    /**
     * MCB_CLEANFREE where falls hurt (the client). The sweep takes every piece within reach of where the bot stands, and never asked which of them the bot had come by: 31 up it
     * took the column it had climbed, stood on the one piece left over and never moved again (e497ae11, 1,446 pieces left standing). So what cuts the way back to the chests
     * stays; the clean-up takes it later, from below. Asked from where the bot stands, or from the foot of its own way (the rope), which it comes down by.
     */
    @Override void sweepStarts() {
        sweepLeft.clear();
        sweepFrom = null;
        if (!CLEANFREE || depot || !c.onGround()) return;
        int[] r = rope.isEmpty() ? null : rope.get(0);
        if (plainWayOut(cx(), cy(), cz())) sweepFrom = new int[] {cx(), cy(), cz()};
        else if (r != null && plainWayOut(r[1], r[2], r[3])) sweepFrom = new int[] {r[1], r[2], r[3]};
    }
    @Override boolean sweepLeaves(int x, int y, int z) {
        if (sweepFrom == null) return false;
        int i = g.idx(x, y, z);
        if (sweepLeft.contains(i)) return true;
        int[] was = goingAway;
        goingAway = comesDownWith(x, y, z);
        boolean ok;
        try {
            ok = goingAway != null && safeAfterRemoval(sweepFrom[0], sweepFrom[1], sweepFrom[2]);
            if (ok) for (int q : goingAway) if (q == g.idx(cx(), cy() - 1, cz())) ok = false;   // (what the bot stands on does not fall from under it)
        } finally { goingAway = was; }
        if (!ok) { sweepLeft.add(i); sweptAround++; }
        return !ok;
    }
    public long sweptAround;

    /** Piece (x,y,z) and the scaffolding that falls when it is broken: what stands on it or hangs on it and finds no other hold within 6 pieces. Null: too many to say. */
    int[] comesDownWith(int x, int y, int z) {
        it.unimi.dsi.fastutil.ints.Int2IntLinkedOpenHashMap dist = new it.unimi.dsi.fastutil.ints.Int2IntLinkedOpenHashMap();
        dist.defaultReturnValue(-1);
        java.util.ArrayDeque<int[]> todo = new java.util.ArrayDeque<>();
        dist.put(g.idx(x, y, z), 7);
        todo.add(new int[] {x, y, z});
        while (!todo.isEmpty()) {
            int[] p = todo.poll();
            boolean first = p[0] == x && p[1] == y && p[2] == z;
            int d = StateInfo.scaffolding[g.get(p[0], p[1], p[2])] ? Grid.scafDistance(g.get(p[0], p[1], p[2])) : -1;
            for (int k = 0; k < 5; k++) {
                int nx = k == 4 ? p[0] : p[0] + DXH[k], ny = k == 4 ? p[1] + 1 : p[1], nz = k == 4 ? p[2] : p[2] + DZH[k];
                if (!g.isTower(nx, ny, nz) || k < 4 && (d < 0 || Grid.scafDistance(g.get(nx, ny, nz)) <= d)) continue;
                int q = g.idx(nx, ny, nz);
                if (dist.get(q) >= 0) continue;
                if (dist.size() >= 400) return null;
                dist.put(q, 7);
                todo.add(new int[] {nx, ny, nz});
            }
            if (first && d < 0 && dist.size() == 1) return new int[] {g.idx(x, y, z)};   // (a loose block with nothing on it)
        }
        // which of them find another hold: the distances once more, as the game counts them
        int gone = g.idx(x, y, z);
        for (boolean again = true; again; ) {
            again = false;
            for (int q : dist.keySet().toIntArray()) {
                if (q == gone) continue;
                int qx = g.xOf(q), qy = g.yOf(q), qz = g.zOf(q), below = g.in(qx, qy - 1, qz) ? g.idx(qx, qy - 1, qz) : -1, d = 7;
                if (below >= 0 && below != gone) {
                    if (g.isTower(qx, qy - 1, qz)) d = held(dist, below);
                    else if (StateInfo.sturdyTop[g.cur[below]]) d = 0;
                }
                for (int k = 0; k < 4; k++) {
                    int nx = qx + DXH[k], nz = qz + DZH[k];
                    if (g.isTower(nx, qy, nz) && g.idx(nx, qy, nz) != gone) d = Math.min(d, held(dist, g.idx(nx, qy, nz)) + 1);
                }
                if (d < dist.get(q)) { dist.put(q, d); again = true; }
            }
        }
        it.unimi.dsi.fastutil.ints.IntArrayList down = new it.unimi.dsi.fastutil.ints.IntArrayList();
        for (int q : dist.keySet().toIntArray()) if (q == gone || dist.get(q) >= 7) down.add(q);
        return down.toIntArray();
    }
    private int held(it.unimi.dsi.fastutil.ints.Int2IntLinkedOpenHashMap dist, int i) {
        int d = dist.get(i);
        return d >= 0 ? d : Grid.scafDistance(g.cur[i]);
    }

    // ---- MCB_FOOTING
    /** What attempt() says when no stance gives a click. */
    private static final String NO_FACE = "no face to click from anywhere";
    /** Footings laid in a row that the cell did not go in by. */
    int footingsVain;

    /**
     * A part of the build that hangs free is begun from a column beside or below it, and a column stands on nothing that has no full top: with a carpet all over the floor below
     * there was no way to begin, and the whole part was missing. A loose block goes on top of a carpet: on that one the column can stand. (Only where no column at all was
     * possible.) True: one lies there now.
     */
    boolean footing(int x, int y, int z) {
        if (!NO_FACE.equals(deferWhy) || dbgPillar > 0 || !haveScaffold || footingsVain >= 12) return false;   // (twelve in a row for nothing: not in this build)
        Spec sp = spec(scaffoldState);
        int tries = 0;
        for (int[] o : RING) {
            int r2 = o[0] * o[0] + o[1] * o[1];
            if (r2 == 0) continue;
            if (r2 > 8 || tries >= 3) break;
            int qx = x + o[0], qz = z + o[1], base = y - 1;
            while (g.in(qx, base, qz) && g.get(qx, base, qz) == 0 && scaffoldOk(qx, base, qz)) base--;
            if (base == y - 1 || !g.in(qx, base, qz) || y - base > columnMax) continue;
            int floor = g.get(qx, base, qz);
            if (floor == 0 || StateInfo.fluid[floor] || StateInfo.scaffolding[floor] || StateInfo.replaceable[floor] || StateInfo.sturdyTop[floor] || !Ray.hasOutline(floor)) continue;
            tries++;
            if (attempt(qx, base + 1, qz, scaffoldState, sp, false) == PLACED) {
                addScaffold(qx, base + 1, qz);
                if (verbose) log("a footing at " + rel(qx, base + 1, qz) + " for " + rel(x, y, z));
                return true;
            }
        }
        deferWhy = NO_FACE;
        return false;
    }

    /** An upright log or the like that hangs free, and nothing within two cells that a helper block could be put against: a helper on the side of a column that is put up for it, as
     *  any other free part is begun. (placeHelper's last stage; the cell of the helper, or -1.) */
    @Override int freeHelper(int x, int y, int z, Spec sp) {
        if (!FOOTING) return -1;
        Spec ss = spec(scaffoldState);
        for (int d = 0, tries = 0; d < 6 && tries < 2; d++) {
            int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
            if (!g.in(nx, ny, nz) || ny < g.oy || g.get(nx, ny, nz) != 0 || !scaffoldOk(nx, ny, nz) || !faceWorks(sp, OPP[d], x, y, z)) continue;
            long t0 = ticks;
            if (attempt(nx, ny, nz, scaffoldState, ss, false) != PLACED) {
                if (ticks != t0) tries++;   // (what cannot be done costs nothing)
                continue;
            }
            addScaffold(nx, ny, nz);
            return g.idx(nx, ny, nz);
        }
        return -1;
    }

    // ---- MCB_FIRSTSTEP
    private long squeezedTick = -1;
    /**
     * The very first step of a way failed before a tick passed, and the bot stands on the ground in a cell where nobody can: squeezed in beside a post or a pane of the build. The
     * search does not see that (it offers a column, or a way down, through that cell), so it was never taken for stuck, and thousands of cells were tried from there and put off
     * within the tick. (Once a tick.)
     */
    @Override void outOfSqueeze() {
        if (!squeezedIn()) return;
        squeezedTick = ticks;
        lastUnstick = Long.MIN_VALUE / 2;
        boolean out = unstick();
        if (verbose) log("squeezed in at " + rel(cx(), cy(), cz()) + ": out " + out);
    }
    static final boolean EYEWEB = Sw.env("MCB_EYEWEB") != null;
    /** (MCB_EYEWEB) cobwebs taken from the bot's eyes */
    public long eyeWebs;
    /**
     * MCB_EYEWEB: the bot's eyes are in a cobweb (or in another block without collision that a look hits): whatever it looks at, it sees that. Out it comes, and is put back later.
     */
    @Override boolean webOffEyes() {
        if (!EYEWEB || !c.onGround()) return false;
        var e = c.eye();
        int x = (int) Math.floor(e.x), y = (int) Math.floor(e.y), z = (int) Math.floor(e.z);
        if (!g.in(x, y, z)) return false;
        int s = g.get(x, y, z);
        if (s == 0 || !StateInfo.noCollision[s] || StateInfo.fluid[s] || Ray.outline(s).length == 0) return false;
        return webOff(x, y, z);
    }
    @Override boolean webOff(int x, int y, int z) {
        var e = c.eye();
        int s = g.get(x, y, z), bt = breakTicks(s);
        if (bt < 0 || bt > 1500 || !findBreak(x, y, z, e.x, e.y, e.z, click) || !breakBlock(x, y, z, click.ax, click.ay, click.az, bt + 40)) return false;
        int ci = g.idx(x, y, z);
        if (!scaffold.contains(ci)) { mined++; spent(s); if (g.tgt[ci] != 0) brokeOut(ci); }
        settle();
        eyeWebs++;
        if (verbose) log("took " + StateInfo.name(s) + " from the eyes at " + rel(x, y, z));
        return true;
    }
    /** (MCB_EYEWEB) A step that digs has failed: the next way goes without it, as after a walk that failed. (Before, the same way was found again and again, without a tick in between.) */
    @Override void noMoreDiggingHere(int[] path, int i) {
        if (!EYEWEB) return;
        if (g.in(path[i * 3 - 3], path[i * 3 - 2], path[i * 3 - 1]) && g.in(path[i * 3], path[i * 3 + 1], path[i * 3 + 2]))
            nav.blockedEdges.add(Nav.edge(g.idx(path[i * 3 - 3], path[i * 3 - 2], path[i * 3 - 1]), g.idx(path[i * 3], path[i * 3 + 1], path[i * 3 + 2])));
        unreachable.clear();
    }
    static final boolean WEDGED = Sw.env("MCB_WEDGED") != null;
    private double wedgeX = Double.NaN, wedgeY, wedgeZ;
    private int wedgeN;
    /** (MCB_WEDGED) blocks taken out because they held the body */
    public long wedgeOut;
    /**
     * MCB_WEDGED: the third walk in a row has failed with the body on exactly the same spot. In a corner between fences (those a level below stand half a block into this one) no way begins,
     * whichever is looked for: 5d4aa1cc stood there for 6.7 M ticks, to the end, with 40,555 of its pieces up. What holds the body on its way to the middle of its cell comes out, if it is
     * thin and quickly broken, and is put back later like everything the bot breaks out.
     */
    @Override void wedged() {
        if (!WEDGED || !c.onGround()) return;
        boolean same = Math.abs(c.x() - wedgeX) < 1e-3 && Math.abs(c.y() - wedgeY) < 1e-3 && Math.abs(c.z() - wedgeZ) < 1e-3;
        wedgeX = c.x(); wedgeY = c.y(); wedgeZ = c.z();
        wedgeN = same ? wedgeN + 1 : 1;
        if (wedgeN < 3) return;
        wedgeN = 0;
        int x0 = cx(), y0 = cy(), z0 = cz();
        for (int n = 0; n < 6; n++) {
            int ci = holdsBody(x0, y0, z0);
            if (ci < 0) break;
            int x = g.xOf(ci), y = g.yOf(ci), z = g.zOf(ci), s = g.cur[ci];
            if (!breakBlock(x, y, z, click.ax, click.ay, click.az, breakTicks(s) + 40)) break;
            if (!scaffold.contains(ci)) { mined++; spent(s); if (g.tgt[ci] != 0) brokeOut(ci); }
            settle();
            wedgeOut++;
            if (verbose) log("wedged: took out " + StateInfo.name(s) + " at " + rel(x, y, z));
        }
        middle(x0, z0);
        nav.blockedEdges.clear();
        unreachable.clear();
        unstuck++;
    }
    /** (MCB_WEDGED) A thin block, quickly broken and in sight (`click` is at it), that the body runs into on its way to the middle of column (x0,z0), along x or along z; -1: none. */
    private int holdsBody(int x0, int y0, int z0) {
        double px = c.x(), py = c.y(), pz = c.z();
        for (int k = 0; k < 2; k++) {
            double dx = k == 0 ? x0 + 0.5 - px : 0, dz = k == 1 ? z0 + 0.5 - pz : 0;
            if (Math.abs(dx) + Math.abs(dz) < 0.05) continue;
            // (the room the body goes through)
            double ax = px - 0.3 + Math.min(dx, 0) + 1e-4, bx = px + 0.3 + Math.max(dx, 0) - 1e-4, az = pz - 0.3 + Math.min(dz, 0) + 1e-4, bz = pz + 0.3 + Math.max(dz, 0) - 1e-4;
            for (int y = y0 + 1; y >= y0 - 1; y--) for (int z = (int) Math.floor(az); z <= (int) Math.floor(bz); z++) for (int x = (int) Math.floor(ax); x <= (int) Math.floor(bx); x++) {
                if (!g.in(x, y, z)) continue;
                int s = g.get(x, y, z);
                if (s == 0 || StateInfo.noCollision[s] || StateInfo.fullCube[s] || StateInfo.walkThrough[s]) continue;
                int bt = breakTicks(s);
                if (bt < 0 || bt > 200) continue;
                String name = StateInfo.name(s);
                double tall = name.contains("fence") || name.contains("_wall") ? 0.5 : 0;   // (their collision is half a block higher than their outline)
                float[] b = Ray.outline(s);
                boolean hit = false;
                for (int i = 0; i < b.length && !hit; i += 6)
                    hit = x + (double) b[i] <= bx && x + (double) b[i + 3] >= ax && z + (double) b[i + 2] <= bz && z + (double) b[i + 5] >= az
                            && y + (double) b[i + 1] <= py + 1.8 - 1e-4 && y + (double) b[i + 4] + tall >= py + 1e-4;
                if (!hit) continue;
                var e = c.eye();
                if (findBreak(x, y, z, e.x, e.y, e.z, click)) return g.idx(x, y, z);
            }
        }
        return -1;
    }
    private boolean squeezedIn() {
        int x = cx(), y = cy(), z = cz();
        return FIRSTSTEP && squeezedTick != ticks && c.onGround() && g.in(x, y, z) && g.stand16(x, y, z) < 0;
    }
    /**
     * MCB_STUCKIN (with MCB_FIRSTSTEP; Rust 64be06d9): where the first step failed only after some ticks of pushing, the feet in a cauldron or on its rim beside a closed door: a jump and
     * a push towards the neighbouring cell the way went to. (The door was opened and shut in turn 3,692 times, and the bot never moved.) No more than that: beside panes the hop leads
     * nowhere, and breaking out as well cost cb699599 the build.
     */
    static boolean STUCKIN = Sw.env("MCB_STUCKIN") != null;
    long hopsOut;
    @Override void hopOut() { if (STUCKIN && squeezedIn()) hopTo(tPath[3], tPath[4], tPath[5]); }
    /** True: it stands in a cell that is a place to stand. Not towards a drop that hurts. */
    boolean hopTo(int x, int y, int z) {
        int fx = cx(), fy = cy(), fz = cz();
        if (Math.abs(x - fx) + Math.abs(z - fz) != 1 || rules.fallDamage && Strides.harmfulDrop(g, x, y, z)) return false;
        hopsOut++;
        for (int n = 0; n < 20; n++) {
            double dx = x + 0.5 - c.x(), dz = z + 0.5 - c.z();
            if (n > 0 && c.onGround() && (cx() != fx || cy() != fy || cz() != fz) && g.stand16(cx(), cy(), cz()) >= 0) break;
            c.look(yawTo(dx, dz), 0);
            c.keys(Math.sqrt(dx * dx + dz * dz) > 0.1, false, false, false, n < 2, false, false);
            tick();
        }
        settle();
        boolean ok = c.onGround() && g.in(cx(), cy(), cz()) && g.stand16(cx(), cy(), cz()) >= 0;
        if (verbose) log("hop from " + rel(fx, fy, fz) + " to " + rel(cx(), cy(), cz()) + ": " + ok);
        return ok;
    }

    // ---- MCB_BACKFIRST
    /** The clock ended the main programme (mainLoop). */
    boolean cutShort;
    /** The end game broke off after its first clean-up, for repair to have the time; the last one was such a rest and is not broken off again. */
    boolean endCut, endCutLast;
    /**
     * The clock ended the main programme, and the first clean-up took less time than was kept for it: the build goes on now (repair), and the rounds for the last pieces, which can
     * take hundreds of thousands of ticks, come after that. (Asked again after each such part; the last end game is always a full one.) Never without a time limit.
     */
    boolean backFirst() {
        boolean cut = cutShort;
        cutShort = false;
        endCut = BACKFIRST && cut && !endCutLast && maxTicks + freed - ticks > 150000 + Builder.TS_PER * scaffold.size();
        return endCut;
    }

    // ---- MCB_LASTLOOK, MCB_LASTMEND
    /** The last of the end game; `stood`: the temporary pieces standing before it. */
    void lastTurns() {
        int stood = scaffold.size();
        if (LASTLOOK != 0) lastLook();
        if (LASTMEND != 0) lastMend(stood);
        if (LASTFAR) lastFar();
    }

    /**
     * MCB_LASTLOOK (n: times the steps). A search for a way ends after 400 steps and 80 for every block of the distance, and in a large building with many rooms that is often
     * before it has got anywhere: "no way". For the few pieces and cells left at the very end the searches may be long.
     */
    private void lastLook() {
        int cells = deferred.size();
        if (timeShort() || scaffold.isEmpty() && (cells == 0 || cells > 64)) return;
        long[] m = egMark();
        unreachable.clear();
        badStand.clear();
        vainTries = lostTries = 0;
        nav.far = LASTLOOK;
        try {
            if (!scaffold.isEmpty()) { cleanup(); undoRope(); reconcile(); }
            if (cells <= 64 && anyDeferred()) mendRound();
        } finally { nav.far = 0; }
        egStageEnd("egL", m);
    }

    /**
     * MCB_LASTMEND (n: rounds). The last turns of the end game break through the build to get at what stands behind it, and are followed by a single pass that may put nothing up: a
     * hole high up in a wall stays. So, for as long as it leaves less to do than before: the cells the bot broke out itself, with temporary blocks allowed, then a clean-up that
     * breaks nothing. What that leaves standing is worse than a hole: a last clean-up may break through for it.
     */
    private void lastMend(int stood) {
        for (int k = 0; k < LASTMEND; k++) {
            if (brokenToMend() == 0 || timeShort()) break;
            long[] m = egMark();
            unreachable.clear();
            badStand.clear();
            mendOnly = true;
            try { mendRound(); } finally { mendOnly = false; }
            egStageEnd("egM", m);
            if (egNeed() + scaffold.size() >= m[1] + m[2]) break;
        }
        if (scaffold.size() > stood) {
            unreachable.clear();
            badStand.clear();
            forceMine = true;
            try { cleanup(); } finally { forceMine = false; }
            undoRope();
            reconcile();
        }
    }
    /** MCB_LASTFAR: whether what stands after the last mending gets a clean-up with long searches. */
    static final boolean LASTFAR = Sw.env("MCB_LASTFAR") != null;
    /**
     * MCB_LASTFAR. What stands after the last mending is what that put up, and its clean-up searched no further than any other: once more with the long searches of the last look, breaking
     * nothing.
     */
    private void lastFar() {
        if (timeShort() || scaffold.isEmpty()) return;
        long[] m = egMark();
        unreachable.clear();
        badStand.clear();
        nav.far = LASTLOOK == 0 ? 16 : LASTLOOK;
        try { cleanup(); undoRope(); reconcile(); } finally { nav.far = 0; }
        egStageEnd("egF", m);
    }
    private void mendRound() {
        deferredPass(false);
        undoRope();
        reconcile();
        cleanup();
        undoRope();
        reconcile();
    }
}
