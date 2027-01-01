package mcb.bot;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.game.Client;
import mcb.game.Oracle;

/**
 * Large builds that fail (after {@link Finish}): rules found in the simulator (gs-build/src/fail.rs) on builds that ran out of temporary blocks or of time, each behind
 * its own switch and off unless asked for (the set as it was measured: Sw.java, docs/SWITCHES.md). The classes below call them through the declarations in BuildState.
 */
abstract class Fail extends LessWalking {
    Fail(Client c, Grid g, Site site, Oracle oracle, Rules rules) { super(c, g, site, oracle, rules); }

    // (not final: the unit tests set them)
    static boolean DRYCLIMB = on("MCB_DRYCLIMB"), HOLDSME = on("MCB_HOLDSME"), KEEPWALKS = on("MCB_KEEPWALKS"), LAVALATE = on("MCB_LAVALATE"), LOOSEFIRST = on("MCB_LOOSEFIRST"), OWNLAST = on("MCB_OWNLAST");
    static boolean RODORDER = on("MCB_RODORDER"), SIGNORDER = on("MCB_SIGNORDER"), SANDCHAIN = on("MCB_SANDCHAIN"), WEBSINK = on("MCB_WEBSINK"), DRYDIG = on("MCB_DRYDIG");
    static int CLEANEST = Sw.envInt("MCB_CLEANEST", 0), CLEANWING = Sw.envInt("MCB_CLEANWING", 0), CLEANWORTH = Sw.envInt("MCB_CLEANWORTH", 0), WHILEFULL = Sw.envInt("MCB_WHILEFULL", 0), ENOUGH = Sw.envInt("MCB_ENOUGH", 0), AGAIN = Sw.envInt("MCB_AGAIN", 0);
    static int BACKMAX = Sw.envInt("MCB_BACKMAX", 0), COLTRIES = Sw.envInt("MCB_COLTRIES", 0), UNSAFEMAX = Sw.envInt("MCB_UNSAFEMAX", 0), BREAKWORTH = Sw.envInt("MCB_BREAKWORTH", 0), BREAKFULL = Sw.envInt("MCB_BREAKFULL", 0), TALLGO = Sw.envInt("MCB_TALLGO", 0);
    /** MCB_SCARCE=from,to,tower,loose,up (null: off) */
    static int[] SCARCE = five(Sw.env("MCB_SCARCE"));
    private static boolean on(String name) { return Sw.env(name) != null; }
    static int[] five(String v) {
        if (v == null) return null;
        String[] s = v.split(",");
        if (s.length != 5) throw new IllegalArgumentException("MCB_SCARCE=from,to,tower,loose,up, not " + v);
        int[] n = new int[5];
        for (int k = 0; k < 5; k++) n[k] = Integer.parseInt(s[k].trim());
        return n;
    }

    // ---- MCB_SCARCE
    private static final int LOOK_EVERY = 2000;
    private long lookAt;
    /** The most there was of the loose blocks and of the scaffolding. */
    private final int[] most = new int[2];
    /**
     * What there is of the loose blocks (0) and of the scaffolding (1). In the depot: carried and in the chests; what is broken there is gone. With containers of the player's what is
     * broken drops and is picked up again: there the pieces that stand count too, so that only what is lost makes the rest dearer and not what is just in use; and of the loose blocks
     * all kinds count that the bot may go on with (switchLoose).
     */
    private int supply(int k) {
        if (depot || k == 0 && looseStates.length == 0) { int it = k == 0 ? scaffoldItem : towerItem; return count(it) + inDepot(it); }
        int n = 0;
        if (k == 1) n = count(towerItem) + inDepot(towerItem);
        else for (int s : looseStates) n += count(StateInfo.item[s]) + inDepot(StateInfo.item[s]);
        for (int i : scaffold) if (StateInfo.scaffolding[g.cur[i]] == (k == 1)) n++;
        return n;
    }
    /** A container of the player's could not be read (no way there, it did not open): nobody knows how much there is. */
    private boolean supplyUnknown() {
        if (!depot) for (Site.Stock s : stock) if (s.unread) return true;
        return false;
    }
    /** The further the supplies of temporary blocks have gone down, the dearer a piece is to the route search. (Not for as long as the supply is unknown.) */
    @Override void scarceLook() {
        if (SCARCE == null && WHILEFULL <= 0 || ticks < lookAt) return;
        lookAt = ticks + LOOK_EVERY;
        int u = 0;
        if (!supplyUnknown()) for (int k = 0; k < 2; k++) {
            int have = supply(k);
            most[k] = Math.max(most[k], have);
            // (either may take the other's place in a way: the scarcer one counts for both)
            u = Math.max(u, 100 - (int) (have * 100L / Math.max(1, most[k])));
        }
        if (SCARCE == null) return;
        int from = SCARCE[0], to = SCARCE[1], share = Math.min(10, Math.max(0, u - from) * 10 / Math.max(1, to - from));
        int tower = SCARCE[2] * share / 10, loose = SCARCE[3] * share / 10;
        nav.hUp = share > 0 ? SCARCE[4] : 0;
        if (tower == dearerTower && loose == dearerLoose) return;
        dearerTower = tower; dearerLoose = loose;
        nav.towerPenalty = towerPrice(); nav.scaffoldPenalty = loosePrice();
        if (verbose) log("temporary blocks: " + u + " % used: a piece of scaffolding costs a way " + nav.towerPenalty + ", a loose block " + nav.scaffoldPenalty);
    }

    // ---- MCB_CLEANEST (percent), and the lower estimate of MCB_SCARCE
    /**
     * The builder's searches. The estimate of a way up is the price of new blocks all the way, so a search from the ground went straight up with a pillar of its own and never looked at
     * the column three steps away. In the clean-up the way to go is looked for with less than that first (MCB_CLEANEST); when that search breaks off for its size, with the usual estimate.
     * MCB_SCARCE's lower estimate takes more steps, too. Where they ran out, once more with the usual one, but only for what is left after the main stage: until then a cell may wait, and
     * the ways found so take more pieces. (And for the last try before a cell is put off, helperChainNow.) Not for the clean-up.
     */
    @Override boolean navSearch(int sx, int sy, int sz, int x, int y, int z, int max, Nav.CellRule rule) {
        int was = nav.hUp;
        if (cleaning && rule != null && CLEANEST > 0) {
            boolean ok;
            nav.hUp = CLEANEST;
            try { ok = nav.search(sx, sy, sz, x, y, z, max, rule); } finally { nav.hUp = was; }
            if (ok || nav.exhausted) return ok;
        }
        boolean ok = nav.search(sx, sy, sz, x, y, z, max, rule);
        if (ok || nav.exhausted || was == 0 || !(mainDone || helperChainNow) || cleaning) return ok;
        nav.hUp = 0;
        try { return nav.search(sx, sy, sz, x, y, z, max, rule); } finally { nav.hUp = was; }
    }

    // ---- MCB_RODORDER, MCB_SIGNORDER
    static boolean endRod(int s) { return s != 0 && StateInfo.blockName[s].endsWith("end_rod"); }
    static boolean sideSign(int s) { return s != 0 && StateInfo.blockName[s].endsWith("wall_hanging_sign"); }
    private static final String[] FACING = {"=down]", "=up]", "=north]", "=south]", "=west]", "=east]"};
    /** For these the helper block may stand in a cell that is wanted, too (it is taken away again at once). */
    @Override boolean helperAnywhere(int t) { return RODORDER && endRod(t) || SIGNORDER && sideSign(t); }
    @Override void moreOrder(Int2IntOpenHashMap after) {
        if (RODORDER) rodOrder(after);
        if (SIGNORDER) signOrder(after);
    }
    /**
     * An end rod faces the way of the face that is clicked, but one put on the front of a rod that faces that way comes out turned round. So in a row of rods that all face the same way
     * the foremost goes in first, onto a helper block in the cell behind it, and every rod waits for the one in front of it. For the same reason two rods back to back need a helper in the
     * cell of one of them.
     */
    private void rodOrder(Int2IntOpenHashMap after) {
        for (int i = 0; i < g.tgt.length; i++) {
            int s = g.tgt[i];
            if (!endRod(s)) continue;
            String name = StateInfo.name(s);
            int d = 0;
            while (d < 6 && !name.endsWith(FACING[d])) d++;
            if (d == 6) continue;
            int x = g.xOf(i) + DX[d], y = g.yOf(i) + DY[d], z = g.zOf(i) + DZ[d];
            if (!g.in(x, y, z)) continue;
            int front = g.idx(x, y, z);
            if (g.tgt[front] != s) continue;
            after.put(i, front);
            doorWaiters.put(front, new int[] {i});
        }
    }
    /**
     * A hanging sign on a wall goes in only beside a full block, but once there it stays. Where neither side of it is to be one, it goes in first, against a helper block in the cell of
     * the block that comes beside it, and that block waits for it.
     */
    private void signOrder(Int2IntOpenHashMap after) {
        for (int i = 0; i < g.tgt.length; i++) {
            int s = g.tgt[i];
            if (!sideSign(s)) continue;
            String name = StateInfo.name(s);
            boolean alongX = name.contains("facing=north") || name.contains("facing=south"), held = false;
            int x = g.xOf(i), y = g.yOf(i), z = g.zOf(i), wait = -1;
            for (int k = -1; k <= 1; k += 2) {
                int a = alongX ? x + k : x, b = alongX ? z : z + k;
                if (!g.in(a, y, b)) continue;
                int c = g.idx(a, y, b), t = g.tgt[c];
                if (t == 0) continue;
                held |= StateInfo.fullCube[t] || sideSign(t);
                if (wait < 0 && after.get(c) < 0) wait = c;
            }
            if (held || wait < 0) continue;
            after.put(wait, i);
            int[] old = doorWaiters.get(i);
            int[] now = old == null ? new int[1] : java.util.Arrays.copyOf(old, old.length + 1);
            now[now.length - 1] = wait;
            doorWaiters.put(i, now);
        }
    }

    // ---- MCB_SANDCHAIN
    /**
     * A cell that found no face to click is put off to the end, in a build with pistons without a try with a helper on a second helper. The sand or gravel on top of it waits for it, the
     * storey above does not and closes it in: such a cell gets the try at once, pistons or not.
     */
    @Override boolean carriesSand(int i) {
        int up = i + g.nx * g.nz;
        return SANDCHAIN && up < g.tgt.length && g.tgt[up] != 0 && StateInfo.gravity[g.tgt[up]];
    }

    // ---- MCB_WEBSINK
    /**
     * A jump that ends with the head in a cobweb leaves the body hanging there: it sinks by a few hundredths of a block a tick, no step from there succeeds in its time, and every new
     * route begins with a jump that lifts it again. Before a step the bot lets go of the keys until it stands or is out of the web.
     */
    @Override void webSink() {
        if (!WEBSINK || c.onGround() || !webAt(c.y())) return;
        c.releaseKeys();
        for (int n = 0; n < 400 && !c.onGround() && webAt(c.y()); n++) tick();
    }
    // ---- MCB_WEBSTAND
    /**
     * Below the web the sinking body falls freely, and that is a fall like any other (fbaaa74e in the simulator, course 304: 32 blocks, dead). Once it has hung in one for a second, and the
     * drop below would hurt, a temporary block goes in just below the web, or in the place of the web under the feet. From every tick: the body sinks through whatever the bot is busy with.
     */
    static final boolean WEBSTAND = on("MCB_WEBSTAND");
    private boolean webBusy;
    private int webTicks;
    long webStands;
    @Override void webHook() {
        if (!WEBSTAND || webBusy) return;
        if (c.onGround() || !rules.fallDamage || !webAt(c.y())) { webTicks = 0; return; }
        if (++webTicks % 20 != 0 || c.screenOpen() || StateInfo.rung[g.get(cx(), cy(), cz())] != 0 || g.isTower(cx(), cy(), cz())) return;
        webBusy = true;
        try { webStand(); } finally { webBusy = false; }
    }
    private void webStand() {
        int x = cx(), y = cy(), z = cz(), yy = y - 1, from = y;
        for (; yy > y - 40; yy--) {
            int s = g.get(x, yy, z);
            if (StateInfo.cobweb[s]) from = yy;
            else if (s != 0 && (StateInfo.fluid[s] || StateInfo.rung[s] != 0 || (!StateInfo.walkThrough[s] || StateInfo.scaffolding[s]) && !Nav.thinFloor(s))) break;
        }
        if ((from - (yy + 1)) * 16 <= nav.maxFall16) return;
        c.holdAttack(false);
        c.holdUse(false);
        c.releaseKeys();
        boolean ok = false;
        for (int k = 1; k <= 3 && !ok; k++) ok = cy() == y && putTemp(x, from - k, z);
        if (!ok && StateInfo.cobweb[g.get(x, y - 1, z)] && webOff(x, y - 1, z)) ok = cy() == y && putTemp(x, y - 1, z);
        if (ok) webStands++;
        if (verbose) log((ok ? "a block" : "NO BLOCK") + " for the feet in a cobweb at " + rel(x, y, z));
    }
    /** A jump from here ends with the head in a web. */
    @Override boolean underWeb() { return WEBSINK && (webAt(c.y()) || webAt(c.y() + 1.25)); }
    private boolean webAt(double py) {
        for (int k = 0; k < 4; k++) {
            int x = (int) Math.floor(c.x() + ((k & 1) == 0 ? -0.299 : 0.299)), z = (int) Math.floor(c.z() + ((k & 2) == 0 ? -0.299 : 0.299));
            for (int y = (int) Math.floor(py); y <= (int) Math.floor(py + 1.799); y++) if (g.in(x, y, z) && StateInfo.cobweb[g.get(x, y, z)]) return true;
        }
        return false;
    }

    // ---- MCB_DRYDIG
    /**
     * A way broken through the bank of a pool in the clean-up runs full: the steps in it fail, the next way is broken beside it, and in the end the water stands where dozens of cells are
     * to be mended. In the clean-up no finished cell with water beside or over it is broken (a bot that is shut in may).
     */
    @Override boolean floodsIn(int x, int y, int z) {
        if (!DRYDIG || !cleaning || desperate && pocket || g.tgt[g.idx(x, y, z)] == 0) return false;
        for (int d = 1; d < 6; d++) if (g.in(x + DX[d], y + DY[d], z + DZ[d]) && StateInfo.water[g.get(x + DX[d], y + DY[d], z + DZ[d])]) return true;
        return false;
    }

    // ---- MCB_HOLDSME
    // ---- MCB_LAVAWALL (off): own blocks can be all that holds lava back
    static boolean LAVAWALL = on("MCB_LAVAWALL");
    static boolean CALMCLEAN = on("MCB_CALMCLEAN");
    /**
     * The bot, standing at (x,y,z), takes away its block (px,py,pz), and if it is of a column all of that above it: does lava run in at its own level or higher?
     * In its own column it comes down with it: what counts is the level of that block. (b3a9ed3f, lost clicks: down in a shaft of the volcano it took away the column between itself and the lava, and climbed up into it; from five cells away the lava cut off its way out.)
     */
    @Override boolean letsLavaIn(int x, int y, int z, int px, int py, int pz) {
        if (!LAVAWALL) return false;
        if (x == px && z == pz) y = Math.min(y, py);
        boolean column = g.isTower(px, py, pz);
        for (int b = py; ; b++) {
            if (b >= y) for (int d = 1; d < 6; d++) if (StateInfo.lava[g.get(px + DX[d], b + DY[d], pz + DZ[d])]) return true;
            if (!column || !g.in(px, b + 1, pz) || !g.isTower(px, b + 1, pz)) return false;
        }
    }
    /** Up a column to level y: would the feet or the head be in lava there? */
    @Override boolean lavaOver(int x, int y, int z) { return LAVAWALL && (StateInfo.lava[g.get(x, y, z)] || StateInfo.lava[g.get(x, y + 1, z)]); }

    /**
     * The bot, standing at (x,y,z) on scaffolding, takes away its own block (px,py,pz): does what carries it come down with that block, and it with it, more than three blocks deep? The
     * scaffolding it stands on hangs on a column, and that column may stand on the loose block that is to go, or be the very column.
     */
    @Override boolean dropsWith(int x, int y, int z, int px, int py, int pz) {
        if (!HOLDSME) return false;
        int a = x, b = g.isTower(x, y, z) ? y : y - 1, cc = z;
        if (!g.isTower(a, b, cc)) return false;
        IntArrayList chain = new IntArrayList();
        boolean hit = false;
        for (int n = 0; n < 400; n++) {
            if (a == px && b == py && cc == pz) { hit = true; break; }
            if (!g.isTower(a, b, cc)) break;
            if (g.in(a, b, cc)) chain.add(g.idx(a, b, cc));
            int d = Grid.scafDistance(g.get(a, b, cc));
            if (d == 0 || g.isTower(a, b - 1, cc) && Grid.scafDistance(g.get(a, b - 1, cc)) <= d) { b--; continue; }
            int k = nearer(a, b, cc, d);
            if (k < 0) break;
            a += DX[k]; cc += DZ[k];
        }
        if (!hit) return false;
        int deep = 0;
        for (; deep <= 4; deep++) {
            int low = y - 1 - deep;
            if (!g.in(x, low, z) || !(g.passable(x, low, z) || x == px && low == py && z == pz || chain.contains(g.idx(x, low, z)))) break;
        }
        return deep > 3;
    }
    /** The side on which the piece stands that the one at (x,y,z), d steps from its column, hangs on; or -1. */
    private int nearer(int x, int y, int z, int d) {
        for (int k = 2; k < 6; k++) if (g.isTower(x + DX[k], y, z + DZ[k]) && Grid.scafDistance(g.get(x + DX[k], y, z + DZ[k])) < d) return k;
        return -1;
    }

    // ---- MCB_KEEPWALKS, MCB_LOOSEFIRST
    /** A loose piece is left to take down, all scaffolding stays. */
    private boolean looseLeft;
    /**
     * MCB_LOOSEFIRST. In the clean-up the loose pieces go first, the highest first. As long as one of them is left that has not failed, all the scaffolding stays: the columns and the
     * walkways between them are the ways to it, and a column goes in one hit at its foot afterwards anyway. With the time running short nothing is kept.
     */
    @Override void noteLoose(IntOpenHashSet hopeless) {
        looseLeft = false;
        if (!LOOSEFIRST || timeShort()) return;
        for (int i : scaffold) if (!StateInfo.scaffolding[g.cur[i]] && !hopeless.contains(i) && !(leaveAlone != null && leaveAlone.contains(i)) && !ownWaits(i) && !backTooOften(i)) { looseLeft = true; return; }
    }
    @Override void noWays() { super.noWays(); looseLeft = false; }
    /**
     * MCB_KEEPWALKS. A way up is a column with the walkways that hang on it: asked is the piece of the column that carries the scaffolding piece (x,y,z). Without it the clean-up took the
     * walkways down in passing, and what they led to was cut off.
     */
    @Override boolean keepsWay(int x, int y, int z) {
        if (looseLeft && g.isTower(x, y, z)) return true;
        if (KEEPWALKS) for (int n = 0; n < 400; n++) {
            int d = Grid.scafDistance(g.get(x, y, z));
            if (d == 0) break;
            if (g.isTower(x, y - 1, z) && Grid.scafDistance(g.get(x, y - 1, z)) <= d) { y--; continue; }
            int k = nearer(x, y, z, d);
            if (k < 0) break;
            x += DX[k]; z += DZ[k];
        }
        return super.keepsWay(x, y, z);
    }

    // ---- MCB_OWNLAST
    /** The pieces this clean-up has put up itself, with its turn then: 1 while there is anything else to take down, 2 when only they are left. */
    private final Int2IntOpenHashMap own = new Int2IntOpenHashMap();
    private boolean ownOn;
    private int ownTurn;
    @Override void putUp(int i) { if (ownOn) own.put(i, ownTurn); }
    /**
     * A trip of the clean-up mostly leaves a piece or two of its own way standing, and taking those down first, as the highest loose ones, took another trip that left others: it went on
     * like that until the chests were empty, with thousands of the other pieces still there. What the clean-up put up itself comes last, each piece once.
     */
    @Override boolean ownWaits(int i) { return ownOn && own.get(i) >= ownTurn && !StateInfo.scaffolding[g.cur[i]]; }
    /** Nothing else is left: now they have their turn. (False: they have had it, or there are none.) */
    @Override boolean ownNow() {
        if (!ownOn || ownTurn > 1) return false;
        for (int i : scaffold) if (ownWaits(i)) { ownTurn = 2; return true; }
        return false;
    }

    // ---- MCB_CLEANWORTH, MCB_ENOUGH, MCB_BREAKWORTH: when a clean-up ends
    /** Pieces put up and pieces standing when it was last looked at; how often a clean-up has been ended for it. */
    private long worthPut, worthStood;
    private int worthEnds;
    /** Finished cells broken out, and pieces standing, when this clean-up began. */
    private long brokeWas, stoodWas;
    /** This clean-up only walks (by these rules, not because its caller wants it). */
    private boolean walkOnly, walkingWas;
    /** Tries that took something away since what failed was last tried again. */
    private int goneN;

    /** A clean-up begins ({@link #cleanOver} ends it). */
    @Override void cleanBegins() {
        ownOn = OWNLAST; own.clear(); ownTurn = 1;
        walkingWas = noScaffoldNav;
        // MCB_ENOUGH (n). The scaffolding has run out in the chests and n clean-ups were not worth it: what goes up now is a pillar of loose blocks for every lone piece, and those have to be
        // broken one by one from another pillar. The clean-ups that follow take only what can be had by walking.
        if (ENOUGH > 0 && worthEnds >= ENOUGH && count(towerItem) + inDepot(towerItem) < Tune.CLEAN_LOW) noScaffoldNav = walkOnly = true;
        worthBegin();
        // MCB_CALMCLEAN. shutIn counts cells in a row that no way led to. It is only counted while cells are placed, so three from the last of them let the whole clean-up break through the
        // build, the careful one as well: hundreds of panes of glass, and no face left to put them back from. A clean-up begins with none.
        if (CALMCLEAN) shutIn = 0;
        brokeWas = brokeN; stoodWas = scaffold.size();
    }
    @Override void cleanOver() { noScaffoldNav = walkingWas; walkOnly = ownOn = false; }
    private void worthBegin() { worthPut = scaffoldPlaced; worthStood = scaffold.size(); }
    /**
     * MCB_WHILEFULL (percent). The rules that end a clean-up (MCB_CLEANWORTH, MCB_BREAKWORTH) are for builds that run out of temporary blocks. As long as more than this part of the most
     * there was is left of both kinds they do not hold: they left pieces standing, and the pillars begun for them, with 40,000 still in the chests.
     */
    private boolean stillFull() {
        return WHILEFULL > 0 && supply(0) * 100L > (long) most[0] * WHILEFULL && supply(1) * 100L > (long) most[1] * WHILEFULL;
    }
    private long worthLimit() { return CLEANWORTH >> Math.min(4, worthEnds); }
    /** Every piece left has failed, but the limit has been reached as well: the round without new pieces is still to come. */
    @Override boolean worthOut() {
        long n = worthLimit(), put = scaffoldPlaced - worthPut, took = worthStood - scaffold.size();
        return n > 0 && !noScaffoldNav && put >= n && took * 10 < put && !stillFull();
    }
    /** Before every round: true when the clean-up has just been held back, and what failed is to be tried again under the new rule. */
    @Override boolean cleanHeldBack() {
        boolean breaks = breaksTooMuch(), worth = notWorthIt();
        return breaks || worth;
    }
    /**
     * MCB_BREAKWORTH (n). A clean-up that breaks through the build ends when four times the holes it has made are n more than the pieces gone since it began: a hole costs a trip to mend
     * it, new pieces for that trip, and the way through is broken again on the next. (More pieces than at the beginning do not count here: the pillar of a single trip is fifty of them, and
     * it still comes down.) "Ends" means that nothing more is broken: the pillar it stands on still comes down.
     * (shutIn too: it is only counted while cells are placed, and three from the last of them let a whole clean-up break through, the careful one as well.)
     * MCB_BREAKFULL (n): with full chests, where MCB_WHILEFULL lets the rule rest, it holds with this n: holes are missing blocks, however many pieces are left. (799e020a: a million ticks of
     * breaking through, 311 holes, and as many pieces stood as before.)
     */
    private boolean breaksTooMuch() {
        if (BREAKWORTH <= 0 || brokeWas == Long.MAX_VALUE) return false;   // (has ended already)
        long broke = brokeN - brokeWas, took = stoodWas - scaffold.size();
        boolean full = stillFull();
        if (full && BREAKFULL <= 0 || broke * 4 < Math.max(0, took) + (full ? BREAKFULL : BREAKWORTH)) return false;
        if (verbose) log("cleanup: breaking through is not worth it: " + broke + " cells broken out, " + took + " pieces fewer");
        forceMine = false; shutIn = 0; brokeWas = Long.MAX_VALUE;
        return true;
    }
    /**
     * MCB_CLEANWORTH (n). A lone piece left high up costs a pillar of its own from the ground, and such a trip often leaves more standing than it takes. The clean-up ends when the last n
     * pieces it put up took away less than a tenth of that, or when far more stands than before; the next ones get half as many each time. "Ends" means that it puts up nothing new any
     * more: what can be had by walking still goes, the ways up among it.
     */
    private boolean notWorthIt() {
        long n = worthLimit(), put = scaffoldPlaced - worthPut, took = worthStood - scaffold.size();
        if (n <= 0 || noScaffoldNav) return false;
        if (put >= n && took * 10 >= put) { worthBegin(); return false; }
        if (put < n && -took < n / 4 + worthStood / 4) return false;
        if (stillFull()) return false;
        worthEnds++;
        if (verbose) log("cleanup: not worth it: " + put + " pieces put up, " + took + " fewer standing: only walking from here on");
        noScaffoldNav = walkOnly = true;
        return true;
    }
    /** Only walking, and no way on from here - with new pieces there is one: nothing is broken for it. */
    @Override boolean walkedOut() { return walkOnly && shutInHere(); }

    // ---- MCB_AGAIN, MCB_BACKMAX: what is tried again
    @Override void wentAway() { goneN++; }
    /**
     * What failed is tried again after anything else has gone: with a hundred such pieces a hundred tries for every single success, each with all its searches.
     * MCB_AGAIN (n): only when the pieces that went since then are at least a nth of them.
     */
    @Override boolean againPays(int failed) {
        if (AGAIN > 0 && (long) goneN * AGAIN < failed) return false;
        goneN = 0;
        return true;
    }
    /**
     * Taken away several times and there again each time: getting to it costs as much as it removes. Where the bot may break through, this had no limit, and it went up for the same
     * piece 171 times; MCB_BACKMAX (n): there after n times.
     */
    @Override boolean backTooOften(int i) {
        int most = forceMine ? BACKMAX : Tune.COMES_BACK;
        return most > 0 && comesBack.get(i) >= most;
    }

    // ---- MCB_UNSAFEMAX, MCB_COLTRIES: when the planning of a stand gives up; MCB_TALLGO
    private int colFails;
    @Override void newPlan() { colFails = 0; unsafeBefore = 0; }
    static boolean COLSAFE = Sw.env("MCB_COLSAFE") != null;
    /** (MCB_COLSAFE) dbgUnsafe when the places for a column begin */
    private int unsafeBefore;
    @Override void columnsBegin() { if (COLSAFE) unsafeBefore = dbgUnsafe; }
    /** MCB_UNSAFEMAX (n). When so many places round the piece have turned out to have no plain way home, the ones a step further have none, either: each costs a search of the whole
     *  budget, and one try with sixty of them takes a second of computing. MCB_COLSAFE: only the feet of columns count. The places on the build that turned out unsafe before them
     *  (up to 13) had used the number up, and the first unsafe foot ended the planning. */
    @Override boolean unsafeEnough() { return UNSAFEMAX > 0 && dbgUnsafe - unsafeBefore >= UNSAFEMAX; }
    /** MCB_COLTRIES (n). In the clean-up, places for a column of its own that no way was found to, in this planning: after n of them the rest is not looked at (each costs a search of the
     *  whole budget, and there can be seventy round one piece). */
    @Override boolean noColumnHere(boolean breaking) { return ++colFails >= COLTRIES && COLTRIES > 0 && breaking && cleaning && !forceMine; }
    /** MCB_TALLGO (n). The clean-up leaves a column standing when there would be no way to walk home without it, or none that the search finds with its budget. For a column of n pieces
     *  and more a way home that needs a few new ones is good enough. */
    @Override boolean tallGo(int[] gone) { return TALLGO > 0 && gone.length >= TALLGO && !noScaffoldNav; }
}
