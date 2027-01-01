package mcb.bot;

import mcb.build.ItemInfo;
import mcb.game.Hit;
import mcb.game.Vec3;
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
 * Putting a block into a cell from where the bot stands: choosing the click, checking it against the game's own
 * rules, further clicks (second slab half, opening a trapdoor, filling a pot), helper blocks for cells with
 * nothing to click on.
 */
abstract class Placing extends Moves {
    Placing(Client c, Grid g, Site site, Oracle oracle, Rules rules) { super(c, g, site, oracle, rules); }

    /** Does clicking the given face of a neighbour ever give the wanted state? */
    boolean faceWorks(Spec sp, int face) { return faceWorks(sp, face, Integer.MIN_VALUE, 0, 0); }
    /** (GATE_PLACE: for the cell (x,y,z); x = MIN_VALUE: no cell) */
    boolean faceWorks(Spec sp, int face, int x, int y, int z) {
        if (sp.table == null) return true;
        int want = StateInfo.loose[sp.first];
        int from = Oracle.index(face, 0, 0, 0, false), to = Oracle.index(face, 3, Oracle.NYAW - 1, Oracle.NPITCH - 1, true);
        for (int k = from; k <= to; k++) { int e = sp.table[k]; if (e != 0 && StateInfo.loose[e] == want && gateOk(e, sp.first, x, y, z)) return true; }
        return false;
    }

    /**
     * Puts a scaffold block into an empty neighbouring cell of (x,y,z) whose face would let the wanted block be
     * placed. Returns that cell's index, or -1. Blocks that must rest on something real are not given a helper.
     */
    /** HELP_EARLY (reach experiment, MCB_HELPEARLY=<mask>): bit 1 = in a build with pistons too, a cell with nothing to
     *  click on gets its chained helper (a helper resting on a second one) when the main pass has nothing else left
     *  to do, not only once everything else stands. (Temporary blocks never go into a cell a piston pushes into:
     *  scaffoldOk.) */
    static final int HELP_EARLY = Sw.env("MCB_HELPEARLY") == null ? 0 : Integer.parseInt(Sw.env("MCB_HELPEARLY"));
    /** FREE_LOOK (MCB_FREELOOK=1: parts whose state the look's pitch decides - dropper, dispenser, observer, piston ...;
     *  =2: any state the look decides, stairs and furnaces too; =3: as 1 but only as a last resort, once the main pass is
     *  over, so every real look gets its chance first and the part keeps its place in the order; =4: as 1 but only
     *  pistons wait for the end of the main pass; =5: as 1 but a piston waits for the end of the end game (one more put-off pass
     *  then, if a piston is still missing) - a piston placed while the sand it pushes is still to come sets the machine running). See Body.freeLook and
     *  Builder.attempt. */
    static final int FREE_LOOK = Sw.env("MCB_FREELOOK") == null ? 0 : "2".equals(Sw.env("MCB_FREELOOK")) ? 2 : "3".equals(Sw.env("MCB_FREELOOK")) ? 3 : "4".equals(Sw.env("MCB_FREELOOK")) ? 4 : "5".equals(Sw.env("MCB_FREELOOK")) ? 5 : 1;
    static final boolean FREE_LOOK_LOG = System.getenv("MCB_FREELOOK_LOG") != null;
    public final java.util.TreeMap<String, Integer> freeLookKinds = new java.util.TreeMap<>();
    private final java.util.HashMap<Integer, Integer> lookDec = new java.util.HashMap<>();
    /** 0 = the click's face alone decides the state; 1 = the look's direction does; 2 = its pitch does (a part that can
     *  face up or down by the look). */
    int lookDecides(Spec sp) {
        if (sp.table == null) return 0;
        Integer known = lookDec.get(sp.first);
        if (known != null) return known;
        int want = StateInfo.loose[sp.first], dec = 0;
        for (int f = 0; f < 6 && dec < 2; f++) for (int q = 0; q < 4 && dec < 2; q++) for (int sn = 0; sn < 2 && dec < 2; sn++) {
            int yes = 0, no = 0;
            for (int yc = 0; yc < Oracle.NYAW && dec < 2; yc++) {
                int py = 0, pn = 0;
                for (int pc = 0; pc < Oracle.NPITCH; pc++) { int e = sp.table[Oracle.index(f, q, yc, pc, sn == 1)]; if (e != 0 && StateInfo.loose[e] == want) py++; else pn++; }
                yes += py; no += pn;
                if (py > 0 && pn > 0) dec = 2;
            }
            if (dec < 2 && yes > 0 && no > 0) dec = 1;
        }
        lookDec.put(sp.first, dec);
        return dec;
    }

    int placeHelper(int x, int y, int z, Spec sp) {
        if (!haveScaffold || count(scaffoldItem) == 0 || !oracle.floats(sp.first)) return -1;
        Spec ss = spec(scaffoldState);
        helperBase = -1;
        boolean direct = false;
        for (int d = 0; d < 6; d++) {
            if ((helperSkip & (1 << d)) != 0) continue;   // (that side has had its helper: see doCell)
            int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
            if (!g.in(nx, ny, nz) || ny < g.oy || g.get(nx, ny, nz) != 0 || !scaffoldOk(nx, ny, nz)) continue;
            if (!faceWorks(sp, OPP[d], x, y, z)) continue;
            // the helper itself needs something to be placed against
            boolean anchored = false;
            for (int e = 0; e < 6 && !anchored; e++) {
                int ax = nx + DX[e], ay = ny + DY[e], az = nz + DZ[e];
                if (ax == x && ay == y && az == z) continue;
                int w = g.get(ax, ay, az);
                anchored = w != 0 && !StateInfo.replaceable[w] && Ray.hasOutline(w);
            }
            if (!anchored) continue;
            direct = true;
            if (attempt(nx, ny, nz, scaffoldState, ss, false) == PLACED) {
                addScaffold(nx, ny, nz);
                helperDir = d;
                return g.idx(nx, ny, nz);
            }
        }
        // (Only once everything else stands: before that, most such cells get a neighbour in time, and trying this
        // for each of them changed the course of three builds in four.)
        helperDir = -1;
        if (direct || !(mainDone || helperChainNow) || count(scaffoldItem) < 2 || (!mainDone && hasPistons() && (HELP_EARLY & 1) == 0 && !chainHere)) return -1;   // (in machines only once everything else stands: before that a block too many sets them off)
        // Nothing beside the cell that a helper could be put against (a log that must stand upright, out on a
        // branch with nothing under or over it): a second helper, one step further, to carry the first.
        int tries = 0;
        for (int d = 0; d < 6 && tries < 3; d++) {
            int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
            if (!g.in(nx, ny, nz) || ny < g.oy || g.get(nx, ny, nz) != 0 || !scaffoldOk(nx, ny, nz) || !faceWorks(sp, OPP[d], x, y, z)) continue;
            for (int e = 0; e < 6 && tries < 3; e++) {
                int bx = nx + DX[e], by = ny + DY[e], bz = nz + DZ[e];
                if ((bx == x && by == y && bz == z) || !g.in(bx, by, bz) || by < g.oy || g.get(bx, by, bz) != 0 || !scaffoldOk(bx, by, bz)) continue;
                boolean anchored = false;
                for (int f = 0; f < 6 && !anchored; f++) {
                    int ax = bx + DX[f], ay = by + DY[f], az = bz + DZ[f];
                    if ((ax == x && ay == y && az == z) || (ax == nx && ay == ny && az == nz)) continue;
                    int w = g.get(ax, ay, az);
                    anchored = w != 0 && !StateInfo.replaceable[w] && Ray.hasOutline(w);
                }
                if (!anchored) continue;
                tries++;
                if (attempt(bx, by, bz, scaffoldState, ss, false) != PLACED) continue;
                addScaffold(bx, by, bz);
                if (attempt(nx, ny, nz, scaffoldState, ss, false) == PLACED) {
                    addScaffold(nx, ny, nz);
                    helperBase = g.idx(bx, by, bz);
                    return g.idx(nx, ny, nz);
                }
                mustRemove = true;
                try { removeScaffold(g.idx(bx, by, bz)); } finally { mustRemove = false; }
            }
        }
        return tries == 0 ? freeHelper(x, y, z, sp) : -1;
    }

    /** Is this state one of the bot's own temporary pieces (a loose block, scaffolding)? */
    boolean isTempState(int want) {
        if (StateInfo.scaffolding[want]) return true;
        if (StateInfo.loose[want] == StateInfo.loose[scaffoldState]) return true;
        for (int ls : looseStates) if (StateInfo.loose[ls] == StateInfo.loose[want]) return true;
        return false;
    }

    private static final double[][] AIR_PTS = {{0.5, 0.5, 0.5}, {0.1, 0.5, 0.5}, {0.9, 0.5, 0.5}, {0.5, 0.1, 0.5}, {0.5, 0.9, 0.5}, {0.5, 0.5, 0.1}, {0.5, 0.5, 0.9}};
    private static final int[] AIR_FACES = {1, 0, 2, 3, 4, 5};

    /** (cheat ladder: air-scaf-only / air-target-only / air) The block goes into the empty cell with no face to click:
     *  the cell must be within reach (nearest point), able to take the state where it is (the game's own rules, asked
     *  with the click that would do it), not hold the bot's body, and - without the sight cheat - in view. */
    @Override protected boolean airClick(int x, int y, int z, int want, double ex, double ey, double ez, boolean sneak, Click out) {
        boolean temp = isTempState(want);
        if (temp ? !Cheat.AIR_SCAF : !Cheat.AIR_TARGET) return false;
        if (!g.in(x, y, z) || y < g.oy) return false;
        int w = g.get(x, y, z);
        if (w != 0 && !StateInfo.replaceable[w]) return false;
        int fx = (int) Math.floor(ex), fz = (int) Math.floor(ez), fy = (int) Math.floor(ey - 1.62 + 0.001);
        if (x == fx && z == fz && (y == fy || y == fy + 1)) return false;   // (the bot's own body is there)
        double qx = Math.max(x, Math.min(x + 1, ex)), qy = Math.max(y, Math.min(y + 1, ey)), qz = Math.max(z, Math.min(z + 1, ez));
        double dist = Math.sqrt((qx - ex) * (qx - ex) + (qy - ey) * (qy - ey) + (qz - ez) * (qz - ez));
        if (dist > reach - 0.05) return false;
        if (!Cheat.SIGHT) {
            boolean vis = false;
            for (double[] pt : AIR_PTS) {
                double px = x + pt[0], py = y + pt[1], pz = z + pt[2];
                double len = Math.sqrt((px - ex) * (px - ex) + (py - ey) * (py - ey) + (pz - ez) * (pz - ez));
                if (len < 1e-6 || len > reach) continue;
                if (!ray.cast(g, ex, ey, ez, px, py, pz, len - 0.01)) { vis = true; break; }
            }
            if (!vis) return false;
        }
        double dx = x + 0.5 - ex, dy = y + 0.5 - ey, dz = z + 0.5 - ez, hd = Math.sqrt(dx * dx + dz * dz);
        float yaw = hd < 1e-6 ? 0f : yawTo(dx, dz);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, hd));
        int it = StateInfo.item[want];
        int wantCanon = StateInfo.loose[want];
        for (int face : AIR_FACES) {
            if (!oracle.floats(want)) {   // (a block that needs something to stand on: not on the bot's own scaffolding, and the game says whether it can)
                int bx = x + DX[OPP[face]], by = y + DY[OPP[face]], bz = z + DZ[OPP[face]];
                if (g.in(bx, by, bz) && scaffold.contains(g.idx(bx, by, bz))) continue;
            }
            Hit h = new Hit(x + 0.5, y + 0.5, z + 0.5, face, x, y, z, false);
            int pred = oracle.predict(it, h, yaw, pitch, sneak);
            if (pred == 0 || StateInfo.loose[pred] != wantCanon || oracle.placedX != x || oracle.placedY != y || oracle.placedZ != z) continue;
            out.nx = x; out.ny = y; out.nz = z; out.face = face; out.ax = x + 0.5; out.ay = y + 0.5; out.az = z + 0.5; out.yaw = yaw; out.pitch = pitch;
            out.air = true; out.forced = false;
            return true;
        }
        return false;
    }

    /** (default3 12-14, straggler repair) MCB_EXACTSELF (off): exactClick answers from the placement table, without asking
     *  the game, when the only thing in the cell may be the bot's own body: from the stance it is planned for, the
     *  body is not there. Counter exactSelf. */
    static final boolean EXACT_SELF = Sw.env("MCB_EXACTSELF") != null;
    public long exactSelf;
    @Override protected boolean exactClick(int x, int y, int z, int want, int nx, int ny, int nz, int face, double ax, double ay, double az, float yaw, float pitch, boolean sneak) {
        int it = StateInfo.item[want];
        if (it == ItemInfo.AIR) return true;
        // (a block that is only imagined there - a column still to be put up - cannot be asked about: the table has to do)
        int believed = g.get(nx, ny, nz);
        if (believed == 0 || c.blockAt(nx, ny, nz) != believed) return true;
        // (EXACT_SELF) the bot's own body in the cell (it stands there now; the click is planned from another stance): the
        // game would refuse the block for the body that is in the way, and every stance looks bad - the bot never moves
        // off (a4fe10w0: a carpet over the wire it stood on). The table answers; the click itself is checked when made.
        // (v2) only once the main programme is over (the put-off passes and the end game: the stragglers); during the build
        // it changed most depot rows and cost two exact whole builds
        if (EXACT_SELF && mainDone && bodyIn(x, y, z)) { exactSelf++; return true; }
        Hit hit = new Hit(ax, ay, az, face, nx, ny, nz, false);
        int pred = oracle.predict(it, hit, yaw, pitch, sneak);
        return pred != 0 && (StateInfo.loose[pred] == StateInfo.loose[want] || addsFace(pred, want, x, y, z)) && gateOk(pred, want, x, y, z) && oracle.placedX == x && oracle.placedY == y && oracle.placedZ == z;
    }

    /** SEAL_GROUND (reach experiment, MCB_SEALGROUND): placeFromHere asks sealsIn only once the bot stands. b2fd8aad: the
     *  bot, on a floor of trapdoors, placed a redstone torch that opened them; for the two ticks of its fall the next
     *  block of the sweep - the head room of its only jump out - passed the check unasked, and the bot spent the rest of
     *  the run in a 7-cell corridor (12,374 cells missing). */
    static final boolean SEAL_GROUND = Sw.env("MCB_SEALGROUND") != null;
    boolean placeFromHere(int x, int y, int z, int t, Spec sp) {
        // SEAL_GROUND: sealsIn answers "no" for a bot off the ground (it cannot say where the bot will stand) - and the
        // block then went in two ticks later, once the bot had landed. The bot lands first.
        if (SEAL_GROUND && !c.onGround()) settle();
        if (sealsIn(x, y, z, sp.first)) { sealRefused = true; if (watched(x, y, z)) log("WATCH placeFromHere: would shut the bot in"); return false; }
        if (rescueTowers(x, y, z, sp.first)) { if (watched(x, y, z)) log("WATCH placeFromHere: columns rescued first"); return false; }
        if (watched(x, y, z)) log("WATCH placeFromHere from " + rel(cx(), cy(), cz()) + " sneaking=" + c.sneaking() + " leaning=" + leaning);
        // (MCB_WALKPLACE) still running out: what can be clicked from here at once does not wait for the bot to stand still
        if (Strides.WALKPLACE && !mainDone && c.onGround() && hspeed() > 0.003 && !leaning && !c.sneaking() && !holdSneak && !onTower() && inHotbar(sp.item) && hold(sp.item, false)) {
            c.releaseKeys();
            if (tryPlace(x, y, z, t, sp)) return true;
        }
        if (!c.onGround() || hspeed() > 0.003) settle();
        // get the item into the hand first: fetching it from the inventory screen lets go of all keys
        if (!hold(sp.item, !leaning && !c.sneaking())) return false;
        if (tryPlace(x, y, z, t, sp)) return true;
        if (leaning || c.sneaking()) return false;
        // against blocks that react to a click (chests, doors ...) one has to sneak; that also lowers the eyes
        boolean wanted = false;
        for (int d = 0; d < 6 && !wanted; d++) wanted = StateInfo.interactive[g.get(x + DX[d], y + DY[d], z + DZ[d])];
        if (!wanted || onTower()) return false;   // (sneaking on scaffolding means sinking through it)
        c.keys(false, false, false, false, false, true, false);
        tick(); tick();
        boolean ok = tryPlace(x, y, z, t, sp);
        c.releaseKeys();
        tick();
        return ok;
    }

    boolean tryPlace(int x, int y, int z, int t, Spec sp) {
        var e = c.eye();
        boolean sneak = c.sneaking();
        boolean needsSupport = !oracle.floats(sp.first);
        for (int d = 0; d < 6; d++) {
            // something that has to sit on or hang from a block must not be put on scaffolding: it would fall off with it
            if (needsSupport && g.in(x + DX[d], y + DY[d], z + DZ[d]) && scaffold.contains(g.idx(x + DX[d], y + DY[d], z + DZ[d]))) continue;
            if (!findClick(x, y, z, sp.first, sp.table, e.x, e.y, e.z, sneak, 1 << d, click)) continue;
            if (!hold(sp.item, !leaning && !sneak)) return false;
            // what would really happen? (the bot's picture can be off for odd shapes; the rules decide)
            boolean force = click.air || click.forced;   // (cheat ladder: a click at the cell itself, or through a wall)
            Hit hit = force ? new Hit(click.ax, click.ay, click.az, click.face, click.nx, click.ny, click.nz, false) : oracle.pick(c, click.yaw, click.pitch);
            if (hit == null || hit.x != click.nx || hit.y != click.ny || hit.z != click.nz
                || hit.face != click.face) {
                if (verbose && (tryLogs++ < 40 || watched(x, y, z))) log("tryPlace " + rel(x, y, z) + ": aimed at " + rel(click.nx, click.ny, click.nz) + " face " + click.face + " but the crosshair is on " + (hit == null ? "nothing" : rel(hit.x, hit.y, hit.z) + " face " + hit.faceName()));
                continue;
            }
            int pred = oracle.predict(sp.item, hit, click.yaw, click.pitch, sneak);
            if (pred == 0 || (StateInfo.loose[pred] != StateInfo.loose[sp.first] && !shootFor(pred, sp.first) && !addsFace(pred, sp.first, x, y, z)) || !gateOk(pred, sp.first, x, y, z) || oracle.placedX != x || oracle.placedY != y || oracle.placedZ != z) {
                if (verbose && (tryLogs++ < 40 || watched(x, y, z))) log("tryPlace " + rel(x, y, z) + ": click on " + rel(click.nx, click.ny, click.nz) + " face " + click.face + " would give " + StateInfo.name(pred) + " at " + rel(oracle.placedX, oracle.placedY, oracle.placedZ) + ", wanted " + StateInfo.name(sp.first) + " yaw=" + click.yaw + " pitch=" + click.pitch + " sneak=" + sneak);
                continue;
            }
            if (sp.chest && StateInfo.canon[pred] != StateInfo.canon[chestWant(x, y, z, t)]) continue;
            c.look(click.yaw, click.pitch);
            boolean freeClick = click.free;
            if (force && ANYFACE && !click.air) anyfaceClicks++;
            if (force) { c.forceHit(hit); if (ANYFACE && !click.air) { } else if (click.air) { if (isTempState(sp.first)) Cheat.airScaf++; else Cheat.airTarget++; } else Cheat.sightClicks++; }
            c.clickUse();
            if (sneak) c.sneak(true);
            tick();
            int now = g.get(x, y, z);
            if (now == 0 || placeInto(now)) { failedClicks++; continue; }
            placed++;
            if (freeClick) {
                freeLookClicks++;
                freeLookKinds.merge(StateInfo.blockName[sp.first], 1, Integer::sum);
                if (Trace.sink != null) Trace.sink.event(ticks, "free_look", x, y, z, StateInfo.name(sp.first));
                if (FREE_LOOK_LOG) System.out.println("FREELOOK " + rel(x, y, z) + " " + StateInfo.name(sp.first) + " from " + rel(cx(), cy(), cz()) + " yaw=" + click.yaw + " pitch=" + click.pitch + " face=" + click.face + " t=" + ticks);
            }
            if (!sameKind(now, t) && StateInfo.loose[now] != StateInfo.loose[sp.first] && !shootFor(now, t)) {
                // not what was meant to go here (should not happen): take it out again
                misplaced++;
                log("MISPLACED " + StateInfo.name(now) + " in " + rel(x, y, z) + " wanted " + StateInfo.name(t) + " held=" + heldItem() + " predicted=" + StateInfo.name(pred));
                var e2 = c.eye();
                if (findBreak(x, y, z, e2.x, e2.y, e2.z, click)) breakBlock(x, y, z, click.ax, click.ay, click.az, 400);
                return false;
            }
            if (sp.multi && !matches(now, t)) topUp(x, y, z, t, sp);
            if (sp.content != ItemInfo.NONE) fillPot(x, y, z, t, sp);
            if (!matches(g.get(x, y, z), t) && StateInfo.loose[g.get(x, y, z)] == StateInfo.loose[t]) adjust(x, y, z, t);
            if (sp.tool != 0) workSoil(x, y, z, t, sp, false);   // (TOOLWORK: the dirt just placed is tilled / flattened at once)
            return true;   // (a block is there; if it is not finished yet, doCell comes back to it)
        }
        return false;
    }

    /** Uses the plant on the empty pot just placed. */
    void fillPot(int x, int y, int z, int t, Spec sp) {
        if (verbose) log("fillPot " + rel(x, y, z) + " have " + count(sp.content) + " of " + sp.content + " now=" + StateInfo.name(g.get(x, y, z)));
        if (matches(g.get(x, y, z), t) || count(sp.content) == 0) return;
        boolean wasSneak = c.sneaking();
        if (!hold(sp.content)) return;
        if (c.sneaking()) { c.releaseKeys(); tick(); tick(); }
        for (int attempt = 0; attempt < 3 && !matches(g.get(x, y, z), t); attempt++) {
            if (!c.onGround()) settle();
            if (!aimAtBlock(x, y, z)) {
                // not in view from here: somewhere it is
                if (leaning) break;
                Stance st = planStance(x, y, z, null, true);
                if (st == null || !goTo(st)) break;
                if (!hold(sp.content) || !aimAtBlock(x, y, z)) { badStand.add(g.idx(st.x, st.y, st.z)); continue; }
            }
            c.clickUse();
            tick();
            if (verbose) log("fillPot clicked; now=" + StateInfo.name(g.get(x, y, z)) + " hit=" + (c.lastHit() == null ? null : c.lastHit().pos()));
        }
        if (wasSneak) { c.keys(false, false, false, false, false, true, false); tick(); tick(); }
    }

    /**
     * Turns the view to some point of block (x,y,z) that the crosshair really rests on from where the bot stands
     * (asked of the game itself: thin shapes are easily hidden behind their neighbours). False if there is none in reach.
     */
    boolean aimAtBlock(int x, int y, int z) {
        int s = g.get(x, y, z);
        if (s == 0) return false;
        float[] b = Ray.outline(s);
        var e = c.eye();
        // ANYFACE: a use-click (a door, a repeater, a pot ...) needs the block in reach, not in view: the point of its
        // first box nearest the eye, sent as a forced hit with the next click (not for gates that must face a way)
        if (ANYFACE && aimDirs == 0xF && b.length >= 6) {
            double px = Math.max(x + b[0] + 0.01, Math.min(x + b[3] - 0.01, e.x)), py = Math.max(y + b[1] + 0.01, Math.min(y + b[4] - 0.01, e.y)), pz = Math.max(z + b[2] + 0.01, Math.min(z + b[5] - 0.01, e.z));
            double dx = px - e.x, dy = py - e.y, dz = pz - e.z, dist = Math.sqrt(dx * dx + dy * dy + dz * dz), hd = Math.sqrt(dx * dx + dz * dz);
            if (dist <= 4.45) {
                float yaw = hd < 1e-6 ? c.yaw() : yawTo(dx, dz), pitch = dist < 1e-6 ? c.pitch() : (float) -Math.toDegrees(Math.atan2(dy, hd));
                c.look(yaw, pitch);
                Hit h = forcedBreakHit(x, y, z, px, py, pz);
                c.forceHit(h);
                anyfaceUses++;
                return true;
            }
        }
        for (int k = 0; k < b.length; k += 6) {
            double x0 = x + b[k], y0 = y + b[k + 1], z0 = z + b[k + 2], x1 = x + b[k + 3], y1 = y + b[k + 4], z1 = z + b[k + 5];
            double mx = (x0 + x1) / 2, my = (y0 + y1) / 2, mz = (z0 + z1) / 2;
            double[][] pts = {{mx, my, mz}, {mx, y1 - 0.01, mz}, {mx, y0 + 0.01, mz}, {x0 + 0.01, my, mz}, {x1 - 0.01, my, mz}, {mx, my, z0 + 0.01}, {mx, my, z1 - 0.01},
                {x0 + 0.1, my, z0 + 0.1}, {x1 - 0.1, my, z0 + 0.1}, {x0 + 0.1, my, z1 - 0.1}, {x1 - 0.1, my, z1 - 0.1}};
            for (double[] pt : pts) {
                double dx = pt[0] - e.x, dy = pt[1] - e.y, dz = pt[2] - e.z;
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz), hd = Math.sqrt(dx * dx + dz * dz);
                if (dist > 4.45 || dist < 1e-6) continue;
                float yaw = hd < 1e-6 ? c.yaw() : yawTo(dx, dz), pitch = (float) -Math.toDegrees(Math.atan2(dy, hd));
                if (aimDirs != 0xF && !yawOk(yaw)) continue;
                Hit hit = oracle.pick(c, yaw, pitch);
                if (hit != null && hit.x == x && hit.y == y && hit.z == z) { c.look(yaw, pitch); return true; }
            }
        }
        // GATE_FACE: points lined up with an allowed direction, at the eye's own x (or z) where the box allows it
        if (aimDirs != 0xF) for (int k = 0; k < b.length; k += 6) {
            double x0 = x + b[k], y0 = y + b[k + 1], z0 = z + b[k + 2], x1 = x + b[k + 3], y1 = y + b[k + 4], z1 = z + b[k + 5];
            for (int d = 0; d < 4; d++) {
                if ((aimDirs >> d & 1) == 0) continue;
                // (2D values: 0 south +z, 1 west -x, 2 north -z, 3 east +x)
                int sx = d == 3 ? 1 : d == 1 ? -1 : 0, sz = d == 0 ? 1 : d == 2 ? -1 : 0;
                double px, pz;
                if (sx != 0) {
                    pz = Math.max(z0 + 0.01, Math.min(z1 - 0.01, e.z));
                    px = sx > 0 ? (x0 > e.x ? x0 + 0.005 : x1 - 0.005) : (x1 < e.x ? x1 - 0.005 : x0 + 0.005);
                } else {
                    px = Math.max(x0 + 0.01, Math.min(x1 - 0.01, e.x));
                    pz = sz > 0 ? (z0 > e.z ? z0 + 0.005 : z1 - 0.005) : (z1 < e.z ? z1 - 0.005 : z0 + 0.005);
                }
                for (double py : new double[] {(y0 + y1) / 2, y1 - 0.01, y0 + 0.01}) {
                    double dx = px - e.x, dy = py - e.y, dz = pz - e.z;
                    double dist = Math.sqrt(dx * dx + dy * dy + dz * dz), hd = Math.sqrt(dx * dx + dz * dz);
                    if (dist > 4.45 || hd < 1e-6) continue;
                    float yaw = yawTo(dx, dz), pitch = (float) -Math.toDegrees(Math.atan2(dy, hd));
                    if (!yawOk(yaw)) continue;
                    Hit hit = oracle.pick(c, yaw, pitch);
                    if (hit != null && hit.x == x && hit.y == y && hit.z == z) { c.look(yaw, pitch); return true; }
                }
            }
        }
        // AIM_GRID: none of those points in view - a thin part (a closed trapdoor in the
        // top half of its cell, a fence gate) may still show a strip of a face: a 3 x 3 grid on every face of every box
        // (first the way the bot looks now: right after a placement that is the ray of the placing click)
        Hit now = aimDirs != 0xF && !yawOk(c.yaw()) ? null : oracle.pick(c, c.yaw(), c.pitch());
        if (now != null && now.x == x && now.y == y && now.z == z) { aimGrid++; return true; }
        for (int k = 0; k < b.length; k += 6) {
            double[] lo = {x + b[k], y + b[k + 1], z + b[k + 2]}, hi = {x + b[k + 3], y + b[k + 4], z + b[k + 5]};
            for (int axis = 0; axis < 3; axis++) for (int side = 0; side < 2; side++) for (int u = 0; u < 3; u++) for (int v = 0; v < 3; v++) {
                double[] pt = new double[3];
                int a1 = (axis + 1) % 3, a2 = (axis + 2) % 3;
                pt[axis] = side == 0 ? lo[axis] + 0.005 : hi[axis] - 0.005;
                pt[a1] = lo[a1] + (hi[a1] - lo[a1]) * (0.15 + 0.35 * u);
                pt[a2] = lo[a2] + (hi[a2] - lo[a2]) * (0.15 + 0.35 * v);
                double dx = pt[0] - e.x, dy = pt[1] - e.y, dz = pt[2] - e.z;
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz), hd = Math.sqrt(dx * dx + dz * dz);
                if (dist > 4.45 || dist < 1e-6) continue;
                float yaw = hd < 1e-6 ? c.yaw() : yawTo(dx, dz), pitch = (float) -Math.toDegrees(Math.atan2(dy, hd));
                if (aimDirs != 0xF && !yawOk(yaw)) continue;
                Hit hit = oracle.pick(c, yaw, pitch);
                if (hit != null && hit.x == x && hit.y == y && hit.z == z) { c.look(yaw, pitch); aimGrid++; return true; }
            }
        }
        return false;
    }
    public long aimGrid;

    /** GATE_FACE: a closed fence gate opens away from the player, and vanilla turns it
     *  round first when the player looks at its back (FenceGateBlock: facing == the player's direction's opposite ->
     *  facing = the player's direction). A gate to be opened is clicked only with a look whose direction keeps (or
     *  makes) the target's facing; aimDirs holds the directions allowed (bit = Direction's 2D value: 0 south, 1 west,
     *  2 north, 3 east), and planStance looks for a spot on the right side. */
    int aimDirs = 0xF;
    private static int[] gateFacing;
    /** The facing of a fence gate state (2D value), -1 if none. */
    static int gateDir(int s) {
        if (gateFacing == null || gateFacing.length != StateInfo.name.length) { int[] f = new int[StateInfo.name.length]; java.util.Arrays.fill(f, -2); gateFacing = f; }
        int v = gateFacing[s];
        if (v == -2) {
            String n = StateInfo.name[s];
            v = !StateInfo.fenceGate[s] ? -1 : n.contains("facing=south") ? 0 : n.contains("facing=west") ? 1 : n.contains("facing=north") ? 2 : n.contains("facing=east") ? 3 : -1;
            gateFacing[s] = v;
        }
        return v;
    }
    /** The look directions a click on `now` may have on the way to `t` (0xF: any). */
    static int gateDirs(int now, int t) {
        if (!StateInfo.fenceGate[now] || !StateInfo.fenceGate[t]) return 0xF;
        // (an open gate closes with its facing kept; a closed gate that is to stay closed is not clicked)
        if (!StateInfo.closedGate[now] || StateInfo.closedGate[t]) return 0xF;
        int ft = gateDir(t), fn = gateDir(now);
        if (ft < 0 || fn < 0) return 0xF;
        if (fn == ft) return 0xF & ~(1 << ((ft + 2) & 3));
        if (fn == ((ft + 2) & 3)) return 1 << ft;
        return 0xF;   // (turned sideways: no click turns it back)
    }
    /** aimAtBlock for a click that is to turn `x,y,z` into `t` (gateDirs). */
    boolean aimGate(int x, int y, int z, int t) {
        aimDirs = gateDirs(g.get(x, y, z), t);
        try { return aimAtBlock(x, y, z); } finally { aimDirs = 0xF; }
    }
    static int dirOfYaw(double yaw) { return (int) Math.floor(yaw / 90.0 + 0.5) & 3; }
    /** The look keeps clear of the boundary between two directions by a degree. */
    boolean yawOk(double yaw) { return (aimDirs >> dirOfYaw(yaw - 1) & 1) != 0 && (aimDirs >> dirOfYaw(yaw + 1) & 1) != 0; }
    /** For planStance: could a look from (ex, ez) at the middle of cell (x, z) be allowed? */
    boolean stanceDirOk(int x, int z, double ex, double ez) {
        if (aimDirs == 0xF) return true;
        double dx = x + 0.5 - ex, dz = z + 0.5 - ez;
        return Math.abs(dx) + Math.abs(dz) < 1e-6 || yawOk(yawTo(dx, dz));
    }

    /** MCB_SETAGAIN (off). A placed block is clicked until it is set the way it should be (a trapdoor open, a repeater's delay). A click without an answer ended that, so one lost click left the
     *  trapdoor shut, and a cell placed by a sweep was not come back to. With this, up to three more clicks, and a
     *  cell that still is not right (the trapdoor cannot be seen from there) is among those looked at again in the end. */
    static boolean SET_AGAIN = Sw.env("MCB_SETAGAIN") != null;
    /** (MCB_HIGHSTEP) Does the bot stand on the block in (x,y,z), or in its cell, high up, and would nothing hold it any more once that is t (a trapdoor opened)? */
    private boolean carries(int x, int y, int z, int t) {
        return rules.fallDamage && StateInfo.walkThrough[t] && !StateInfo.walkThrough[g.get(x, y, z)] && (y == cy() - 1 || y == cy())
            && c.x() + 0.3 > x && c.x() - 0.3 < x + 1 && c.z() + 0.3 > z && c.z() - 0.3 < z + 1 && Strides.harmfulDrop(g, x, y - 1, z);
    }
    /** Right-clicks a placed block until its click-settable properties match (repeater delay, open trapdoor ...). */
    void adjust(int x, int y, int z, int t) {
        if (StateInfo.chest[t]) return; // halves join by themselves
        if (bodyIn(x, y, z) && !StateInfo.walkThrough[t]) return;   // (not while standing in it: a gate would close around the bot)
        if (HIGHSTEP && carries(x, y, z, t)) { highSteps++; if (g.inBox(x, y, z)) changedAgain.add(g.idx(x, y, z)); return; }
        boolean wasSneak = c.sneaking();
        if (wasSneak) { c.releaseKeys(); tick(); tick(); }
        int again = SET_AGAIN ? 3 : 0;
        for (int n = 0; n < 26; n++) {
            int now = g.get(x, y, z);
            if (now == 0 || matches(now, t) || StateInfo.loose[now] != StateInfo.loose[t]) break;
            var e = c.eye();
            if (!aimGate(x, y, z, t)) { if (TRACE && verbose && failLogs++ < 300) log("adjust " + rel(x, y, z) + " " + StateInfo.name(now) + ": not in view from " + String.format("%.2f,%.2f,%.2f", e.x - g.ox, e.y - g.oy, e.z - g.oz)); break; }
            c.clickUse();
            tick();
            // (a note block changes on the server only: a further click before the answer to this one would go past the wanted note)
            for (int w = 1; w < c.answerTicks(c.ownServer() ? 2 : 12) && g.get(x, y, z) == now; w++) tick();
            if (g.get(x, y, z) == now) {
                if (TRACE && verbose && failLogs++ < 300) log("adjust " + rel(x, y, z) + " " + StateInfo.name(now) + ": click did nothing; hit=" + (c.lastHit() == null ? "none" : rel(c.lastHit().x, c.lastHit().y, c.lastHit().z) + " " + c.lastHit().faceName()) + " held=" + heldItem() + " sneaking=" + c.sneaking() + " screen=" + c.screenOpen());
                if (again-- == 0) break; }
        }
        // ... and when it still is not right (not in view from here), the cell is looked at once more in the end: a sweep does not come back to it
        if (SET_AGAIN && g.inBox(x, y, z) && g.tgt[g.idx(x, y, z)] == t && g.get(x, y, z) != 0 && !matches(g.get(x, y, z), t)) changedAgain.add(g.idx(x, y, z));
    }

    // ------------------------------------------------------------------ TOOLWORK (MCB_TOOLWORK: in the client only for builds that ask for it)
    /** TOOLWORK: farmland and dirt paths are not placed from an item (theirs are creative-only, impossible on a survival
     *  server): the cell is built as dirt (StateInfo.workTool, Spec.tool) and a hoe / shovel is then used on the dirt
     *  (any face but the bottom, air above: the game's rule, asked of the oracle) right after it goes in, before anything
     *  is put on top; a cell found as dirt later (farmland that dried out or was trampled, a use that failed) is worked
     *  from a stance (doCell0). The tool is the survival kit's or one the chests hand out with the bill of materials; it
     *  wears down by the server's own rules. No tool: the cell stays dirt (counted, logged). */
    static final boolean TOOLWORK = Sw.env("MCB_TOOLWORK") != null;
    public long workUses, workDone, workNoTool, workNoStance, workFailed, workCropsAfter;

    /** Could the block in (x,y,z) be turned into t by using a tool of kind sp.tool on it (by its block, before aiming)? */
    boolean workable(int w, int t, Spec sp) {
        return TOOLWORK && sp.tool != 0 && StateInfo.workBase(w, sp.tool);
    }

    /** For planStance: could a use of `tool` from the eye at (ex,ey,ez) turn the block in (x,y,z) into its target? */
    boolean workVisible(int x, int y, int z, int tool, double ex, double ey, double ez) {
        int now = g.get(x, y, z), t = g.tgt[g.idx(x, y, z)];
        if (now == 0 || t == 0) return false;
        Hit h = workHit(x, y, z, tool, t, ex, ey, ez);
        return h != null;
    }

    /** A hit on a face of (x,y,z) other than the bottom, in reach from the eye (in view too without ANYFACE), on which a use
     *  of `tool` gives t (the oracle); the top first. Null if none. */
    Hit workHit(int x, int y, int z, int tool, int t, double ex, double ey, double ez) {
        int now = g.get(x, y, z);
        double top = y + (StateInfo.anyTop[now] == 0 ? 1.0 : StateInfo.anyTop[now] / 16.0);
        // the top (9 points), then the four sides (their middles, upper half): never the bottom (the game refuses it)
        for (int k = 0; k < 13; k++) {
            double ax, ay, az; int face;
            if (k < 9) { ax = x + 0.5 + (k % 3 - 1) * 0.35; az = z + 0.5 + (k / 3 - 1) * 0.35; ay = top - 0.001; face = Hit.UP; }
            else { face = 2 + (k - 9); ax = x + 0.5 + Hit.DX[face] * 0.499; az = z + 0.5 + Hit.DZ[face] * 0.499; ay = y + 0.7 * (top - y); }
            if (k >= 9 && g.get(x + Hit.DX[face], y, z + Hit.DZ[face]) != 0 && !StateInfo.replaceable[g.get(x + Hit.DX[face], y, z + Hit.DZ[face])]) continue;
            double dx = ax - ex, dy = ay - ey, dz = az - ez;
            if (Math.sqrt(dx * dx + dy * dy + dz * dz) > reach - 0.1) continue;
            if (k < 9 && ey < top && !ANYFACE) continue;
            if (!ANYFACE && (!ray.cast(g, ex, ey, ez, ax + dx * 0.01, ay + dy * 0.01, az + dz * 0.01, reach) || ray.hx != x || ray.hy != y || ray.hz != z || ray.face != face)) continue;
            Hit hit = new Hit(ax, ay, az, face, x, y, z, false);
            int pred = oracle.predictUse(tool, hit);
            if (pred < 0) pred = sameKindWork(now, t) ? t : 0;   // (an oracle that cannot tell: by the block names)
            if (pred != 0 && StateInfo.block[pred] == StateInfo.block[t]) return hit;
        }
        return null;
    }
    private boolean sameKindWork(int now, int t) { return workable(now, t, spec(t)); }

    /** One use of the tool on (x,y,z) from where the bot stands; true if the block turned into t's block. */
    boolean workClick(int x, int y, int z, int t, int tool) {
        if (!c.onGround() || hspeed() > 0.003) settle();
        var e = c.eye();
        Hit hit = workHit(x, y, z, tool, t, e.x, e.y, e.z);
        if (hit == null) { if (verbose && failLogs++ < 300) log("toolwork " + rel(x, y, z) + ": no hit from " + String.format("%.2f,%.2f,%.2f", e.x - g.ox, e.y - g.oy, e.z - g.oz)); return false; }
        double dx = hit.px - e.x, dy = hit.py - e.y, dz = hit.pz - e.z, hd = Math.sqrt(dx * dx + dz * dz);
        float yaw = hd < 1e-6 ? c.yaw() : yawTo(dx, dz), pitch = (float) -Math.toDegrees(Math.atan2(dy, hd));
        if (!ANYFACE) { Hit seen = oracle.pick(c, yaw, pitch); if (seen == null || seen.x != x || seen.y != y || seen.z != z || seen.face == Hit.DOWN) return false; }
        if (!hold(tool)) {   /* (the slot change shows in heldItem only next tick; the click goes with it) */ if (verbose && failLogs++ < 300) log("toolwork " + rel(x, y, z) + ": hold " + ItemInfo.name(tool) + " failed, held " + ItemInfo.name(heldItem())); return false; }
        c.look(yaw, pitch);
        if (ANYFACE) { c.forceHit(hit); anyfaceUses++; }
        int before = g.get(x, y, z);
        c.clickUse();
        workUses++;
        tick();
        // (a client sees the change when the server's answer comes: without the wait every cell was clicked again, or put off)
        for (int w = 0; w < c.answerTicks(12) && g.get(x, y, z) == before; w++) tick();
        int now = g.get(x, y, z);
        if (verbose && failLogs++ < 300 && now == before) log("toolwork " + rel(x, y, z) + ": use did nothing: hit " + hit + " held " + ItemInfo.name(heldItem()) + " above " + StateInfo.name(g.get(x, y + 1, z)) + " pred " + oracle.predictUse(tool, hit));
        return now != before && StateInfo.block[now] == StateInfo.block[t];
    }

    /** TOOLWORK: turns the dirt in (x,y,z) into t (farmland / dirt path) with the tool, from here or from a stance found
     *  for it. True when done. */
    boolean workSoil(int x, int y, int z, int t, Spec sp, boolean mayMove) {
        if (!TOOLWORK || sp.tool == 0) return false;
        int now = g.get(x, y, z);
        if (matches(now, t)) return true;
        if (!workable(now, t, sp)) return false;
        if (!g.passable(x, y + 1, z) || (g.get(x, y + 1, z) != 0 && !StateInfo.air[g.get(x, y + 1, z)])) return false;   // (the game wants air above)
        int tool = workToolItem(sp.tool);
        if (tool == ItemInfo.NONE) { workNoTool++; if (verbose && failLogs++ < 300) log("toolwork " + rel(x, y, z) + ": no " + (sp.tool == 4 ? "hoe" : "shovel")); return false; }
        boolean wasSneak = c.sneaking();
        try {
            for (int attempt = 0; attempt < 3; attempt++) {
                if (workClick(x, y, z, t, tool)) { workDone++; afterWork(x, y, z); return true; }
                if (matches(g.get(x, y, z), t)) { workDone++; return true; }
                if (!mayMove || leaning) break;
                planWork = tool;
                Stance st;
                try { st = planStance(x, y, z, sp, true); } finally { planWork = ItemInfo.NONE; }
                if (st == null) { workNoStance++; if (verbose && failLogs++ < 300) log("toolwork " + rel(x, y, z) + ": no stance"); break; }
                if (!goTo(st)) { badStand.add(g.idx(st.x, st.y, st.z)); continue; }
            }
        } finally { if (wasSneak && !c.sneaking()) { c.keys(false, false, false, false, false, true, false); tick(); } }
        workFailed++;
        if (verbose && failLogs++ < 300) log("toolwork " + rel(x, y, z) + ": failed, now " + StateInfo.name(g.get(x, y, z)));
        return false;
    }

    /** TOOLWORK: right after tilling, the crop or stem the target has on the farmland goes in from where the bot stands
     *  (tilled farmland with no water near and nothing planted dries back to dirt at its next random tick). */
    void afterWork(int x, int y, int z) {
        if (!g.in(x, y + 1, z)) return;
        int ta = g.tgt[g.idx(x, y + 1, z)];
        if (ta == 0 || g.get(x, y + 1, z) != 0 || !StateInfo.decorative(ta)) return;
        Spec sa = spec(ta);
        if (!sa.placeable || count(sa.item) == 0) return;
        if (placeFromHere(x, y + 1, z, ta, sa)) workCropsAfter++;
    }

    // ---- MCB_MULTIFACE: vines, glow lichen and the like with several faces in one cell, a click each

    /** Is state st, in cell (x,y,z), the plant there with one more of the faces of `want` (and none it does not have)? Not a face that only a temporary
     *  block holds: it goes when that block does. */
    boolean addsFace(int st, int want, int x, int y, int z) {
        if (st == 0 || !StateInfo.manyFaces(want) || StateInfo.block[st] != StateInfo.block[want]) return false;
        int had = facesAt(x, y, z, want), f = StateInfo.faces[st], add = f & ~had;
        if ((f & ~StateInfo.faces[want]) != 0 || (had & ~f) != 0 || add == 0) return false;
        for (int d = 0; d < 6; d++) {
            int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
            if ((add >> d & 1) != 0 && g.in(nx, ny, nz) && scaffold.contains(g.idx(nx, ny, nz)) && !(d > 1 && StateInfo.facesHang[want] && (facesAt(x, y + 1, z, want) >> d & 1) != 0)) return false;
        }
        return true;
    }

    /** The faces of the plant in (x,y,z), 0 if it is another block than `plant`. */
    int facesAt(int x, int y, int z, int plant) { int s = g.get(x, y, z); return s != 0 && StateInfo.block[s] == StateInfo.block[plant] ? StateInfo.faces[s] : 0; }

    private static final float[] FACE_YAW = {0, 0, 180, 0, 90, -90}, FACE_PITCH = {90, -90, 0, 0, 0, 0};
    /** The faces the plant in (x,y,z) still lacks and the game would add as things stand (asked with a click on the plant itself, looking straight at that side). */
    int openFaces(int x, int y, int z, int t, Spec sp) {
        int lacks = StateInfo.faces[t] & ~facesAt(x, y, z, t), open = 0;
        for (int d = 0; d < 6; d++) {
            if ((lacks >> d & 1) == 0) continue;
            int pred = oracle.predict(sp.item, new Hit(x + 0.5, y + 0.5, z + 0.5, OPP[d], x, y, z, false), FACE_YAW[d], FACE_PITCH[d], false);
            if (addsFace(pred, t, x, y, z) && (StateInfo.faces[pred] >> d & 1) != 0 && oracle.placedX == x && oracle.placedY == y && oracle.placedZ == z) open |= 1 << d;
        }
        return open;
    }

    /** Is there a face the plant in (x,y,z) lacks whose hold is still to come: a block of the build beside it, or the plant above it hangs from? */
    boolean faceToCome(int x, int y, int z, int t) {
        int lacks = StateInfo.faces[t] & ~facesAt(x, y, z, t);
        for (int d = 0; d < 6; d++) {
            if ((lacks >> d & 1) == 0) continue;
            if (toCome(x + DX[d], y + DY[d], z + DZ[d])) return true;
            if (d > 1 && StateInfo.facesHang[t] && toCome(x, y + 1, z)) {
                int a = g.tgt[g.idx(x, y + 1, z)];
                if (StateInfo.block[a] == StateInfo.block[t] && (StateInfo.faces[a] >> d & 1) != 0) return true;
            }
        }
        return false;
    }
    /** (a partner's cells too: not needs()) */
    private boolean toCome(int x, int y, int z) {
        if (!g.inBox(x, y, z)) return false;
        int i = g.idx(x, y, z);
        return g.tgt[i] != 0 && !skipped.get(i) && !matches(g.cur[i], g.tgt[i]);
    }

    private static final double[][] ON_FACE = {{0, 0}, {0.35, 0.35}, {-0.35, 0.35}, {0.35, -0.35}, {-0.35, -0.35}};
    /** A click from the given eye position that adds a face to the plant in (x,y,z), into `click`: on the block that face goes on, or on the plant itself where
     *  it is in sight, looking so that the game takes that side (a face that hangs from the plant above, a wall that reacts to clicks). */
    boolean findFaceClick(int x, int y, int z, int t, Spec sp, double ex, double ey, double ez, boolean sneak) {
        int open = openFaces(x, y, z, t, sp);
        for (int d = 0; d < 6 && open != 0; d++) {
            if ((open >> d & 1) == 0 || !findClick(x, y, z, t, null, ex, ey, ez, sneak, 1 << d, click)) continue;
            if (addsHere(x, y, z, t, sp, sneak)) return true;
        }
        int now = g.get(x, y, z), has = facesAt(x, y, z, t);
        for (int d = 0; d < 6 && open != 0; d++) if ((has >> d & 1) != 0) for (double[] o : ON_FACE) {
            double ax = x + 0.5 + (DX[d] != 0 ? 0.46 * DX[d] : o[0]), ay = y + 0.5 + (DY[d] != 0 ? 0.46 * DY[d] : o[1]), az = z + 0.5 + (DZ[d] != 0 ? 0.46 * DZ[d] : DX[d] != 0 ? o[0] : o[1]);
            if (!ray.cast(g, ex, ey, ez, ax, ay, az, reach - 0.1) || ray.hx != x || ray.hy != y || ray.hz != z || g.get(x, y, z) != now) continue;
            double dx = ax - ex, dy = ay - ey, dz = az - ez, hd = Math.sqrt(dx * dx + dz * dz);
            click.nx = x; click.ny = y; click.nz = z; click.face = ray.face; click.ax = ray.px; click.ay = ray.py; click.az = ray.pz;
            click.yaw = hd < 1e-6 ? 0f : yawTo(dx, dz); click.pitch = (float) -Math.toDegrees(Math.atan2(dy, hd));
            if (addsHere(x, y, z, t, sp, sneak)) return true;
        }
        return false;
    }
    private boolean addsHere(int x, int y, int z, int t, Spec sp, boolean sneak) {
        int pred = oracle.predict(sp.item, new Hit(click.ax, click.ay, click.az, click.face, click.nx, click.ny, click.nz, false), click.yaw, click.pitch, sneak);
        return addsFace(pred, t, x, y, z) && oracle.placedX == x && oracle.placedY == y && oracle.placedZ == z;
    }

    /** Further clicks on a block already there until it has the wanted count (second slab half, more snow layers, a vine's other faces ...). */
    boolean topUp(int x, int y, int z, int t, Spec sp) {
        for (int n = 0; n < 8; n++) {
            int now = g.get(x, y, z);
            if (matches(now, t)) return true;
            if (now == 0 || count(sp.item) == 0 || !hold(sp.item)) return false;
            if (StateInfo.manyFaces(t) && openFaces(x, y, z, t, sp) == 0) return false;   // (nothing to hold another face as yet: no search for a stand)
            if (topUpClick(x, y, z, t, sp, now)) continue;
            // not from here: look for a place from which the top of the block can be seen
            planTopUp = t;
            Stance st;
            try { st = planStance(x, y, z, sp, true); } finally { planTopUp = 0; }
            if (st == null || !goTo(st)) { if (TRACE && verbose && failLogs++ < 300) log("topUp " + rel(x, y, z) + ": " + (st == null ? "no stance" : "stance " + rel(st.x, st.y, st.z) + " not reached")); return false; }
            if (!hold(sp.item) || !topUpClick(x, y, z, t, sp, now)) { if (TRACE && verbose && failLogs++ < 300) log("topUp " + rel(x, y, z) + ": no click from stance " + rel(st.x, st.y, st.z) + " eye=" + String.format("%.2f,%.2f,%.2f", c.eye().x - g.ox, c.eye().y - g.oy, c.eye().z - g.oz)); return false; }
        }
        return matches(g.get(x, y, z), t);
    }

    /** Could a click from the given eye position add to the block in (x,y,z) (second slab half, another snow layer ...)? */
    boolean topUpVisible(int x, int y, int z, int t, Spec sp, double ex, double ey, double ez) {
        int now = g.get(x, y, z);
        if (now == 0) return false;
        if (StateInfo.manyFaces(t)) return findFaceClick(x, y, z, t, sp, ex, ey, ez, false);
        // 1. on the block itself, from above
        double ay = y + (StateInfo.anyTop[now] == 0 ? 0.1 : StateInfo.anyTop[now] / 16.0);
        if (ey > ay + 0.05 || ANYFACE) {
            for (int k = 0; k < 9; k++) {
                double ax = x + 0.5 + (k % 3 - 1) * 0.3, az = z + 0.5 + (k / 3 - 1) * 0.3;
                double dx = ax - ex, dy = ay - ey, dz = az - ez, hd = Math.sqrt(dx * dx + dz * dz);
                if (Math.sqrt(dx * dx + dy * dy + dz * dz) > reach - 0.1) continue;
                if (!ANYFACE && (!ray.cast(g, ex, ey, ez, ax + dx * 0.01, ay + dy * 0.01, az + dz * 0.01, reach) || ray.hx != x || ray.hy != y || ray.hz != z || ray.face != 1)) continue;
                float yaw = hd < 1e-6 ? 0f : yawTo(dx, dz), pitch = (float) -Math.toDegrees(Math.atan2(dy, hd));
                Hit hit = new Hit(ax, ay, az, Hit.UP, x, y, z, false);
                int pred = oracle.predict(sp.item, hit, yaw, pitch, false);
                if (pred != 0 && pred != now && StateInfo.block[pred] == StateInfo.block[t] && oracle.placedX == x && oracle.placedY == y && oracle.placedZ == z) return true;
            }
        }
        // 2. on a neighbour's face that looks into the cell
        for (int d = 0; d < 6; d++) {
            if (!findClick(x, y, z, t, null, ex, ey, ez, false, 1 << d, click)) continue;
            Hit hit = new Hit(click.ax, click.ay, click.az, click.face, click.nx, click.ny, click.nz, false);
            int pred = oracle.predict(sp.item, hit, click.yaw, click.pitch, false);
            if (pred != 0 && pred != now && StateInfo.block[pred] == StateInfo.block[t] && oracle.placedX == x && oracle.placedY == y && oracle.placedZ == z) return true;
        }
        return false;
    }

    boolean topUpClick(int x, int y, int z, int t, Spec sp, int now) {
        if (!c.onGround() || hspeed() > 0.003) settle();
        var e = c.eye();
        if (StateInfo.manyFaces(t))
            return findFaceClick(x, y, z, t, sp, e.x, e.y, e.z, c.sneaking())
                && topUpTry(x, y, z, t, sp, now, click.yaw, click.pitch, ANYFACE ? new Hit(click.ax, click.ay, click.az, click.face, click.nx, click.ny, click.nz, false) : null);
        // 1. on the block itself
        for (int k = 0; k < 9; k++) {
            double ax = x + 0.5 + (k % 3 - 1) * 0.3, az = z + 0.5 + (k / 3 - 1) * 0.3, ay = y + StateInfo.anyTop[now] / 16.0;
            if (StateInfo.anyTop[now] == 0) ay = y + 0.1;
            double dx = ax - e.x, dy = ay - e.y, dz = az - e.z, hd = Math.sqrt(dx * dx + dz * dz);
            if (Math.sqrt(dx * dx + dy * dy + dz * dz) > reach - 0.1) continue;
            float yaw = hd < 1e-6 ? c.yaw() : yawTo(dx, dz), pitch = (float) -Math.toDegrees(Math.atan2(dy, hd));
            if (topUpTry(x, y, z, t, sp, now, yaw, pitch, ANYFACE ? new Hit(ax, ay, az, Hit.UP, x, y, z, false) : null)) return true;
        }
        // 2. on a neighbour's face that looks into the cell (how a second slab half goes in from the side)
        for (int d = 0; d < 6; d++) {
            if (!findClick(x, y, z, t, null, e.x, e.y, e.z, c.sneaking(), 1 << d, click)) continue;
            if (topUpTry(x, y, z, t, sp, now, click.yaw, click.pitch, ANYFACE ? new Hit(click.ax, click.ay, click.az, click.face, click.nx, click.ny, click.nz, false) : null)) return true;
        }
        return false;
    }

    boolean topUpTry(int x, int y, int z, int t, Spec sp, int now, float yaw, float pitch) { return topUpTry(x, y, z, t, sp, now, yaw, pitch, null); }
    /** (ANYFACE: forced = the hit to make whatever the crosshair rests on) */
    boolean topUpTry(int x, int y, int z, int t, Spec sp, int now, float yaw, float pitch, Hit forced) {
        Hit hit = forced != null ? forced : oracle.pick(c, yaw, pitch);
        if (hit == null) return false;
        if (StateInfo.interactive[g.get(hit.x, hit.y, hit.z)] && !c.sneaking()) return false;
        int pred = oracle.predict(sp.item, hit, yaw, pitch, c.sneaking());
        if (pred == 0 || pred == now || oracle.placedX != x || oracle.placedY != y || oracle.placedZ != z) return false;
        if (StateInfo.block[pred] != StateInfo.block[t] || (StateInfo.manyFaces(t) && !addsFace(pred, t, x, y, z))) return false;
        c.look(yaw, pitch);
        if (forced != null) { c.forceHit(forced); anyfaceClicks++; }
        c.clickUse();
        if (c.sneaking()) c.sneak(true);
        tick();
        if (g.get(x, y, z) == now) return false;
        placed++;
        return true;
    }

    boolean selfPlaceable(int x, int y, int z, Spec sp) {
        // only for blocks one ends up standing on: anything thinner would leave the bot standing inside it
        if (!StateInfo.fullCube[sp.first] || sp.multi) return false;
        if (g.stand16(x, y, z) != 0 || !g.passable(x, y + 2, z)) return false;
        int below = g.get(x, y - 1, z);
        if (!Ray.fullOutline(below) || StateInfo.interactive[below] || StateInfo.replaceable[below]) return false;
        if (sp.table == null) return true;
        for (int yc = 0; yc < Oracle.NYAW; yc++) {
            boolean ok = true;
            for (int q = 0; q < 4 && ok; q++) {
                int st = sp.table[Oracle.index(1, q, yc, Oracle.pitchClass(90), false)];
                if (st == 0 || StateInfo.loose[st] != StateInfo.loose[sp.first]) ok = false;
            }
            if (ok) return true;
        }
        return false;
    }

    /** MINE_BUDGET (client sites): the bot that puts the block of cell (x,y,z) under its own feet stands on top of it -
     *  on a column of the build it has raised that way, perhaps with no way down but breaking the column (pillars: the
     *  column tops at the roof, the ropes taken down, the bot dug down through nine blocks of quartz with two to spare,
     *  three times). Only with a way back to the chests from up there, or one that breaks no more than is spare. */
    boolean selfWayDown(int x, int y, int z) {
        int ti = g.idx(x, y, z);
        char was = g.cur[ti];
        g.cur[ti] = g.tgt[ti];
        boolean usableWas = witnessUsable;
        witnessUsable = exitValid && !exitCells.contains(ti);
        boolean open;
        try { open = wayOut(x, y + 1, z) || (wayOut(x, y + 1, z, true) && !wayOutOver); }
        finally { witnessUsable = usableWas; g.cur[ti] = was; }
        if (!open) selfDeclined++;
        return open;
    }

    /** The bot stands in the cell: jump and place the block underfoot, if the block can be placed looking straight down. */
    boolean selfPlace(int x, int y, int z, int t, Spec sp) {
        if (!StateInfo.fullCube[sp.first] || sp.multi) return false;
        if (cy() != y || g.stand16(x, y, z) != 0 || !g.passable(x, y + 2, z)) return false;
        int below = g.get(x, y - 1, z);
        if (!Ray.fullOutline(below) || StateInfo.interactive[below] || StateInfo.replaceable[below]) return false;
        if (!depot && !selfWayDown(x, y, z)) return false;
        // which way to face? (for blocks that take their direction from the player)
        float yaw = c.yaw();
        if (sp.table != null) {
            int found = -1;
            for (int yc = 0; yc < Oracle.NYAW && found < 0; yc++) {
                boolean ok = true;
                for (int q = 0; q < 4 && ok; q++) {
                    int st = sp.table[Oracle.index(1, q, yc, Oracle.pitchClass(90), false)];
                    if (st == 0 || StateInfo.loose[st] != StateInfo.loose[sp.first]) ok = false;
                }
                if (ok) found = yc;
            }
            if (found < 0) return false;
            yaw = Oracle.yawCentre(found);
        }
        if (!hold(sp.item) || !centre(x, y, z)) return false;
        settle();
        double y0 = c.y();
        c.look(yaw, 90);
        c.keys(false, false, false, false, true, false, false);
        boolean ok = false;
        for (int n = 0; n < 14; n++) {
            if (!ok && c.y() >= y0 + 1.0 && g.get(x, y, z) == 0) {
                Hit hit = oracle.pick(c, yaw, 90);
                if (hit != null && hit.x == x && hit.y == y - 1 && hit.z == z) {
                    int pred = oracle.predict(sp.item, hit, yaw, 90, false);
                    if (pred != 0 && StateInfo.loose[pred] == StateInfo.loose[sp.first]) c.clickUse();
                }
            }
            tick();
            if (n == 0) c.jump(false);
            if (g.get(x, y, z) != 0) ok = true;
            if (c.onGround() && n > 2) break;
        }
        c.releaseKeys();
        if (ok) {
            placed++;
            settle();
            if (sp.multi) topUp(x, y, z, t, sp);
            if (!matches(g.get(x, y, z), t) && StateInfo.loose[g.get(x, y, z)] == StateInfo.loose[t]) adjust(x, y, z, t);
            if (sp.tool != 0) workSoil(x, y, z, t, sp, false);   // (TOOLWORK: the dirt just placed is tilled / flattened at once)
        }
        return ok && g.get(x, y, z) != 0;
    }

    private static final double[] INSIDE = {0.5, 0.3, 0.7, 0.12, 0.88, 0.04, 0.96};

    /**
     * Could the bot stand in the middle of this cell while the block goes in around it? A thin thing at the edge of
     * its cell - a door flat against a wall, a ladder, an open trapdoor - or anything one can walk through.
     */
    boolean insidePlaceable(int x, int y, int z, Spec sp) {
        if (sp.multi || sp.chest || sp.content != ItemInfo.NONE || StateInfo.fullCube[sp.first]) return false;
        if (g.stand16(x, y, z) < 0) return false;
        if (StateInfo.walkThrough[sp.first]) return true;
        float[] b = Ray.outline(sp.first);
        for (int k = 0; k < b.length; k += 6)
            if (b[k] < 0.805 && b[k + 3] > 0.195 && b[k + 2] < 0.805 && b[k + 5] > 0.195) return false;   // (the body is 0.6 wide)
        return true;
    }

    /** Is there a click that gives the wanted state for a bot standing in the middle of the cell? (Asked before going there.) */
    private boolean insideClick(int x, int y, int z, Spec sp) {
        double ex = x + 0.5, ey = y + g.stand16(x, y, z) / 16.0 + 1.62, ez = z + 0.5;
        for (int d = 0; d < 6; d++) {
            int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
            int s = g.get(nx, ny, nz);
            if (s == 0 || StateInfo.replaceable[s] || StateInfo.interactive[s]) continue;
            for (double u : INSIDE) for (double v : INSIDE) {
                double ax = x + 0.5 + 0.5 * DX[d], ay = y + 0.5 + 0.5 * DY[d], az = z + 0.5 + 0.5 * DZ[d];
                if (DX[d] != 0) { ay = y + u; az = z + v; } else if (DY[d] != 0) { ax = x + u; az = z + v; } else { ax = x + u; ay = y + v; }
                double dx = ax - ex, dy = ay - ey, dz = az - ez, hd = Math.sqrt(dx * dx + dz * dz);
                if (hd < 1e-6 || Math.sqrt(dx * dx + dy * dy + dz * dz) > reach - 0.05) continue;
                if (!ray.cast(g, ex, ey, ez, ax + dx * 0.01, ay + dy * 0.01, az + dz * 0.01, reach) || ray.hx != nx || ray.hy != ny || ray.hz != nz || ray.face != OPP[d]) continue;
                float yaw = yawTo(dx, dz), pitch = (float) -Math.toDegrees(Math.atan2(dy, hd));
                int it = sp.item;
                Hit hit = new Hit(ax, ay, az, OPP[d], nx, ny, nz, false);
                int pred = oracle.predict(it, hit, yaw, pitch, false);
                if (pred != 0 && StateInfo.loose[pred] == StateInfo.loose[sp.first] && gateOk(pred, sp.first, x, y, z) && oracle.placedX == x && oracle.placedY == y && oracle.placedZ == z) return true;
            }
        }
        return false;
    }

    /**
     * The last way of placing something: from inside its own cell. Where a door stands flat against a wall, the
     * side one would normally place it from is that wall; the same click (looking at the wall, on the floor) can
     * only be made standing where the door goes. Every click is put to the rules first, as everywhere else.
     */
    boolean placeFromInside(int x, int y, int z, int t, Spec sp) {
        if (!insidePlaceable(x, y, z, sp) || !insideClick(x, y, z, sp)) return false;
        if (sealsIn(x, y, z, sp.first)) { sealRefused = true; return false; }
        if (!(cx() == x && cy() == y && cz() == z && c.onGround())) {
            endLean();
            if (!rope.isEmpty()) undoRope();
            if (!route(x, y, z, 20000) || !travel()) return false;
        }
        if (!(cx() == x && cy() == y && cz() == z) || !centre(x, y, z)) return false;
        settle();
        if (!hold(sp.item)) return false;
        boolean needsSupport = !oracle.floats(sp.first);
        var e = c.eye();
        for (int d = 0; d < 6; d++) {
            int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
            int s = g.get(nx, ny, nz);
            if (s == 0 || StateInfo.replaceable[s] || StateInfo.interactive[s]) continue;
            if (needsSupport && g.in(nx, ny, nz) && scaffold.contains(g.idx(nx, ny, nz))) continue;
            for (double u : INSIDE) for (double v : INSIDE) {
                // a point on the side of the neighbour that looks into the cell
                double ax = x + 0.5 + 0.5 * DX[d], ay = y + 0.5 + 0.5 * DY[d], az = z + 0.5 + 0.5 * DZ[d];
                if (DX[d] != 0) { ay = y + u; az = z + v; } else if (DY[d] != 0) { ax = x + u; az = z + v; } else { ax = x + u; ay = y + v; }
                double dx = ax - e.x, dy = ay - e.y, dz = az - e.z, hd = Math.sqrt(dx * dx + dz * dz);
                if (Math.sqrt(dx * dx + dy * dy + dz * dz) > reach - 0.05) continue;
                float yaw = hd < 1e-6 ? c.yaw() : yawTo(dx, dz), pitch = (float) -Math.toDegrees(Math.atan2(dy, hd));
                Hit hit = oracle.pick(c, yaw, pitch);
                if (hit == null || hit.x != nx || hit.y != ny || hit.z != nz || hit.face != OPP[d]) continue;
                int pred = oracle.predict(sp.item, hit, yaw, pitch, false);
                if (pred == 0 || StateInfo.loose[pred] != StateInfo.loose[sp.first] || !gateOk(pred, sp.first, x, y, z) || oracle.placedX != x || oracle.placedY != y || oracle.placedZ != z) continue;
                c.look(yaw, pitch);
                c.clickUse();
                tick();
                int now = g.get(x, y, z);
                if (now == 0) { failedClicks++; continue; }
                placed++;
                if (!sameKind(now, t) && StateInfo.loose[now] != StateInfo.loose[sp.first]) {
                    misplaced++;
                    log("MISPLACED " + StateInfo.name(now) + " in " + rel(x, y, z) + " wanted " + StateInfo.name(t) + " (from inside) predicted=" + StateInfo.name(pred));
                    return false;
                }
                if (!matches(g.get(x, y, z), t) && StateInfo.loose[g.get(x, y, z)] == StateInfo.loose[t]) adjust(x, y, z, t);
                if (sp.tool != 0) workSoil(x, y, z, t, sp, false);   // (TOOLWORK: the dirt just placed is tilled / flattened at once)
                return true;
            }
        }
        return false;
    }

    private static final double[] NEAR = {0, -0.19, 0.19};
    private final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap closeFailed = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
    private double closeX, closeZ;
    private boolean closeSneak;
    private int closeSx, closeSy, closeSz;
    private boolean closePit;
    public long crouchPlaced;

    /**
     * Is there a spot right beside the cell - not just the middle of a block, and sneaking or not - from which some
     * click gives the wanted state? This is the fine-grained search for things that take their direction from the
     * view and want it steep (an observer looking up, a dropper or piston pointing down, when the cell is low and
     * the eyes are almost level with it). Result in closeSx.. / closeX, closeZ / closeSneak.
     */
    /** The fine search is made afresh for the cell (its surroundings have a helper block now). */
    void forgetCloseFailed(int cell) { closeFailed.remove(cell); }

    /** MCB_CROUCH (off): a spot whose head room only a sneaking body fits (Grid.stand16Crouch)
     *  is taken by the close placement when no ordinary spot gives the click; the bot walks in sneaking from the open side and out again.
     *  Only where the caller sets crouchHere for the build. */
    static final boolean CROUCH = Sw.env("MCB_CROUCH") != null;
    public boolean crouchHere;
    private boolean closeCrouch;
    private int[] closePath;

    private boolean planClose(int x, int y, int z, Spec sp) {
        closeCrouch = false;
        if (planClose0(x, y, z, sp)) return true;
        return CROUCH && crouchHere && planCrouch(x, y, z, sp);
    }

    /** The crouch pass of planClose: spots standable only sneaking, with a way in from an ordinary stand. */
    private boolean planCrouch(int x, int y, int z, Spec sp) {
        int nCr = 0, nAim = 0, nEnt = 0;
        for (int sy = y + 1; sy >= y - 3; sy--) for (int ox = -2; ox <= 2; ox++) for (int oz = -2; oz <= 2; oz++) {
            if (ox == 0 && oz == 0) continue;
            int sx = x + ox, sz = z + oz;
            if (g.stand16(sx, sy, sz) >= 0) continue;   // (the ordinary pass had it)
            int h = g.stand16Crouch(sx, sy, sz);
            if (h < 0 || g.isTower(sx, sy - 1, sz) || badStand.contains(g.idx(sx, sy, sz))) continue;
            nCr++;
            for (double px : NEAR) for (double pz : NEAR) {
                double ex = sx + 0.5 + px, ey = sy + h / 16.0 + 1.27, ez = sz + 0.5 + pz;
                if (!closeAim(x, y, z, sp, ex, ey, ez, true, false)) continue;
                nAim++;
                if (verbose && crouchLogs < 30 && px == 0 && pz == 0) {
                    StringBuilder sb = new StringBuilder("crouch spot " + rel(sx, sy, sz) + " h=" + h + " nbrs:");
                    for (int d = 0; d < 4; d++) { int nx = sx + DXH[d], nz = sz + DZH[d]; sb.append(" [" + rel(nx, sy, nz) + " st=" + g.stand16(nx, sy, nz) + " cr=" + g.stand16Crouch(nx, sy, nz) + " " + StateInfo.name(g.get(nx, sy, nz)).replaceAll("\\[.*", "") + "/" + StateInfo.name(g.get(nx, sy + 1, nz)).replaceAll("\\[.*", "") + "/" + StateInfo.name(g.get(nx, sy - 1, nz)).replaceAll("\\[.*", "") + "]"); }
                    log(sb.toString());
                }
                int[] path = crouchEntry(sx, sy, sz, h);
                if (path == null) continue;
                nEnt++;
                closeSx = sx; closeSy = sy; closeSz = sz; closeX = ex; closeZ = ez; closeSneak = true; closePit = false;
                closeCrouch = true; closePath = path;
                return true;
            }
        }
        if (verbose && crouchLogs++ < 30) log("crouch plan for " + rel(x, y, z) + ": crouch spots " + nCr + ", with a click " + nAim + ", with a way in " + nEnt + " ");
        return false;
    }
    private int crouchLogs;

    /** Cells (x,y,z triples) from an ordinary stand E (first) to the crouch spot (last): same level, same floor height,
     *  through cells only a sneaking body fits; null if there is none within 14 cells. */
    private int[] crouchEntry(int sx, int sy, int sz, int h) {
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        java.util.HashMap<Long, long[]> from = new java.util.HashMap<>();
        long k0 = ((long) sx << 40) ^ ((long) sz & 0xFFFFFFFFL);
        from.put(k0, new long[] {Long.MIN_VALUE, sx, sz});
        q.add(new int[] {sx, sz, 0});
        while (!q.isEmpty()) {
            int[] cur = q.poll();
            if (cur[2] >= 14) continue;
            for (int d = 0; d < 4; d++) {
                int nx = cur[0] + DXH[d], nz = cur[1] + DZH[d];
                long k = ((long) nx << 40) ^ ((long) nz & 0xFFFFFFFFL);
                if (from.containsKey(k)) continue;
                if (g.stand16(nx, sy, nz) >= 0 && Math.abs(g.stand16(nx, sy, nz) - h) <= 8 && !g.isTower(nx, sy - 1, nz) && !badStand.contains(g.idx(nx, sy, nz))) {
                    // an ordinary stand beside the crouch cell cur: the way in starts here
                    java.util.ArrayList<int[]> cells = new java.util.ArrayList<>();
                    cells.add(new int[] {nx, sy, nz});
                    int cx0 = cur[0], cz0 = cur[1];
                    while (true) {
                        cells.add(new int[] {cx0, sy, cz0});
                        long[] f = from.get(((long) cx0 << 40) ^ ((long) cz0 & 0xFFFFFFFFL));
                        if (f[0] == Long.MIN_VALUE) break;
                        cx0 = (int) (f[0] >> 32); cz0 = (int) f[0];
                    }
                    // cells run from E towards the start of the search: the spot is where the search began, so reverse the tail
                    int n = cells.size();
                    int[] out = new int[3 * n];
                    out[0] = cells.get(0)[0]; out[1] = sy; out[2] = cells.get(0)[2];
                    for (int i = 1; i < n; i++) { int[] c2 = cells.get(i); out[3 * i] = c2[0]; out[3 * i + 1] = sy; out[3 * i + 2] = c2[2]; }
                    return out;
                }
                if (g.stand16Crouch(nx, sy, nz) >= 0 && Math.abs(g.stand16Crouch(nx, sy, nz) - h) <= 8) { from.put(k, new long[] {((long) cur[0] << 32) | (cur[1] & 0xFFFFFFFFL), nx, nz}); q.add(new int[] {nx, nz, cur[2] + 1}); }
            }
        }
        return null;
    }

    /** At the crouch spot: the last tenths of a block to the planned eye place, sneaking, then the click. */
    private boolean closeAimAt(int x, int y, int z, int t, Spec sp, int sx, int sy, int sz) {
        if (!hold(sp.item)) return false;
        for (int n = 0; n < 40; n++) {
            double dx = closeX - c.x(), dz = closeZ - c.z(), dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.05) break;
            c.look(yawTo(dx, dz), c.pitch());
            c.keys(hspeed() < dist, false, false, false, false, true, false);
            tick();
        }
        c.keys(false, false, false, false, false, true, false);
        for (int n = 0; n < 6 && (hspeed() > 0.003 || !c.sneaking()); n++) tick();
        tick();
        var e = c.eye();
        return cx() == sx && cy() == sy && cz() == sz && closeAim(x, y, z, sp, e.x, e.y, e.z, c.sneaking(), true);
    }

    /** Sneak-walk to the middle of cell (tx,ty,tz); true when the body is in it. */
    private boolean sneakTo(int tx, int ty, int tz) {
        double gx = tx + 0.5, gz = tz + 0.5;
        for (int n = 0; n < 90; n++) {
            double dx = gx - c.x(), dz = gz - c.z(), dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.07) break;
            c.look(yawTo(dx, dz), c.pitch());
            c.keys(hspeed() < dist, false, false, false, false, true, false);
            tick();
        }
        c.keys(false, false, false, false, false, true, false);
        for (int n = 0; n < 6 && hspeed() > 0.003; n++) tick();
        return cx() == tx && cy() == ty && cz() == tz;
    }

    private boolean planClose0(int x, int y, int z, Spec sp) {
        closePit = false;
        // (from two below the cell's level up to one above it, and from up to two blocks away: also the things that
        // take their direction from a level view - an observer or dropper whose back is built up)
        for (int sy = y + 1; sy >= y - 3; sy--) for (int ox = -2; ox <= 2; ox++) for (int oz = -2; oz <= 2; oz++) {
            if (ox == 0 && oz == 0) continue;
            int sx = x + ox, sz = z + oz;
            int h = g.stand16(sx, sy, sz);
            if (h < 0 || g.isTower(sx, sy - 1, sz) || badStand.contains(g.idx(sx, sy, sz))) continue;
            for (int sn = 0; sn < 2; sn++) for (double px : NEAR) for (double pz : NEAR) {
                double ex = sx + 0.5 + px, ey = sy + h / 16.0 + (sn == 1 ? 1.27 : 1.62), ez = sz + 0.5 + pz;
                if (closeAim(x, y, z, sp, ex, ey, ez, sn == 1, false)) {
                    closeSx = sx; closeSy = sy; closeSz = sz; closeX = sx + 0.5 + px; closeZ = sz + 0.5 + pz; closeSneak = sn == 1;
                    return true;
                }
            }
        }
        // A cell on the ground: the eyes are above it wherever the bot stands. What a player does then is dig a
        // hole beside it and look up from in there. (One block of the ground, where nothing is to be built.)
        if (y != g.oy) return false;
        for (int ox = -1; ox <= 1; ox++) for (int oz = -1; oz <= 1; oz++) {
            if (ox == 0 && oz == 0) continue;
            int sx = x + ox, sz = z + oz, sy = g.oy - 1;
            if (!g.in(sx, sy, sz) || sz < g.oz - 1 || g.get(sx, sy, sz) != g.groundState || g.get(sx, sy + 1, sz) != 0 || g.get(sx, sy + 2, sz) != 0) continue;
            if (g.target(sx, sy + 1, sz) != 0 || g.stand16(sx, sy + 1, sz) != 0) continue;
            int pi = g.idx(sx, sy, sz);
            g.cur[pi] = 0;
            try {
                for (int sn = 0; sn < 2; sn++) for (double px : NEAR) for (double pz : NEAR) {
                    double ex = sx + 0.5 + px, ey = sy + (sn == 1 ? 1.27 : 1.62), ez = sz + 0.5 + pz;
                    if (closeAim(x, y, z, sp, ex, ey, ez, sn == 1, false)) {
                        closeSx = sx; closeSy = sy; closeSz = sz; closeX = sx + 0.5 + px; closeZ = sz + 0.5 + pz; closeSneak = sn == 1;
                        closePit = true;
                        return true;
                    }
                }
            } finally { g.cur[pi] = (char) g.groundState; }
        }
        return false;
    }

    /** One eye position against every face around the cell; with act, the click is made (through the game's own ray cast). */
    private boolean closeAim(int x, int y, int z, Spec sp, double ex, double ey, double ez, boolean sneak, boolean act) {
        for (int d = 0; d < 6; d++) {
            int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
            int s = g.get(nx, ny, nz);
            if (s == 0 || StateInfo.replaceable[s] || (StateInfo.interactive[s] && !sneak)) continue;
            if (g.in(nx, ny, nz) && scaffold.contains(g.idx(nx, ny, nz)) && !oracle.floats(sp.first)) continue;
            // the face looks into the cell: the eye has to be on that side of it
            double side = DX[d] != 0 ? (x + 0.5 + 0.5 * DX[d] - ex) * DX[d] : DY[d] != 0 ? (y + 0.5 + 0.5 * DY[d] - ey) * DY[d] : (z + 0.5 + 0.5 * DZ[d] - ez) * DZ[d];
            if (side < 0.02) continue;
            for (double u : INSIDE) for (double v : INSIDE) {
                double ax = x + 0.5 + 0.5 * DX[d], ay = y + 0.5 + 0.5 * DY[d], az = z + 0.5 + 0.5 * DZ[d];
                if (DX[d] != 0) { ay = y + u; az = z + v; } else if (DY[d] != 0) { ax = x + u; az = z + v; } else { ax = x + u; ay = y + v; }
                double dx = ax - ex, dy = ay - ey, dz = az - ez, hd = Math.sqrt(dx * dx + dz * dz);
                if (hd < 1e-6 || Math.sqrt(dx * dx + dy * dy + dz * dz) > reach - 0.05) continue;
                float yaw = yawTo(dx, dz), pitch = (float) -Math.toDegrees(Math.atan2(dy, hd));
                Hit hit;
                if (act) {
                    hit = oracle.pick(c, yaw, pitch);
                    if (hit == null || hit.x != nx || hit.y != ny || hit.z != nz || hit.face != OPP[d]) continue;
                } else {
                    if (!ray.cast(g, ex, ey, ez, ax + dx * 0.01, ay + dy * 0.01, az + dz * 0.01, reach) || ray.hx != nx || ray.hy != ny || ray.hz != nz || ray.face != OPP[d]) continue;
                    hit = new Hit(ax, ay, az, OPP[d], nx, ny, nz, false);
                }
                int pred = oracle.predict(sp.item, hit, yaw, pitch, sneak);
                if (pred == 0 || StateInfo.loose[pred] != StateInfo.loose[sp.first] || !gateOk(pred, sp.first, x, y, z) || oracle.placedX != x || oracle.placedY != y || oracle.placedZ != z) continue;
                if (!act) return true;
                c.look(yaw, pitch);
                c.clickUse();
                tick();
                if (g.get(x, y, z) != 0) return true;
                failedClicks++;
            }
        }
        return false;
    }

    /** MCB_CLOSESEAL: placeClose asks whether the block would shut the bot in once more at the spot: from where it set out the answer was for another
     *  place (always no from more than 6 blocks off), and the spot may lie inside the chamber the block closes. */
    boolean closeSeal = Sw.env("MCB_CLOSESEAL") != null;

    /** See planClose: goes to the spot found there and places the block. */
    boolean placeClose(int x, int y, int z, int t, Spec sp) {
        if (verbose && CROUCH && crouchHere && crouchLogs < 30) log("placeClose called for " + rel(x, y, z) + " multi=" + sp.multi + " chest=" + sp.chest);
        if (sp.multi || sp.chest || sp.content != ItemInfo.NONE) return false;
        int i = g.idx(x, y, z), sur = surroundings(i);
        if (closeFailed.containsKey(i) && closeFailed.get(i) == sur) return false;
        reach = 4.5;
        if (!planClose(x, y, z, sp)) { closeFailed.put(i, sur); return false; }
        if (sealsIn(x, y, z, sp.first)) { sealRefused = true; return false; }
        int sx = closeSx, sy = closeSy, sz = closeSz;
        if (closeCrouch) {
            int[] path = closePath;
            endLean();
            if (!rope.isEmpty()) undoRope();
            int ex = path[0], ey = path[1], ez = path[2];
            if (!(cx() == ex && cy() == ey && cz() == ez && c.onGround()) && (!route(ex, ey, ez, 20000) || !travel())) return false;
            if (!(cx() == ex && cy() == ey && cz() == ez) || !centre(ex, ey, ez)) return false;
            settle();
            c.keys(false, false, false, false, false, true, false);
            for (int n = 0; n < 6; n++) tick();
            boolean in = true;
            for (int k = 1; k < path.length / 3 && in; k++) in = sneakTo(path[3 * k], path[3 * k + 1], path[3 * k + 2]);
            boolean ok = in && closeAimAt(x, y, z, t, sp, sx, sy, sz);
            // out again the way it came (the ordinary route search does not know a 1.5 gap)
            for (int k = path.length / 3 - 2; k >= 0; k--) sneakTo(path[3 * k], path[3 * k + 1], path[3 * k + 2]);
            c.releaseKeys();
            tick();
            if (!ok) { badStand.add(g.idx(sx, sy, sz)); return false; }
            crouchPlaced++;
            placed++;
            int now = g.get(x, y, z);
            if (!sameKind(now, t) && StateInfo.loose[now] != StateInfo.loose[sp.first]) { misplaced++; return false; }
            return true;
        }
        if (closePit) {
            // onto the spot, then the block underfoot goes
            endLean();
            if (!rope.isEmpty()) undoRope();
            if (!(cx() == sx && cy() == sy + 1 && cz() == sz && c.onGround()) && (!route(sx, sy + 1, sz, 20000) || !travel())) return false;
            if (!(cx() == sx && cy() == sy + 1 && cz() == sz) || !centre(sx, sy + 1, sz)) return false;
            settle();
            if (!breakBlock(sx, sy, sz, sx + 0.5, sy + 1.0, sz + 0.5, 200)) return false;
            pits++;
            for (int n = 0; n < 20 && !(cy() == sy && c.onGround()); n++) tick();
        } else if (!(cx() == sx && cy() == sy && cz() == sz && c.onGround())) {
            endLean();
            if (!rope.isEmpty()) undoRope();
            if (!route(sx, sy, sz, 20000) || !travel()) return false;
        }
        if (!(cx() == sx && cy() == sy && cz() == sz) || !centre(sx, sy, sz) || !hold(sp.item)) return false;
        settle();
        if (closeSeal && sealsIn(x, y, z, sp.first)) { sealRefused = true; badStand.add(g.idx(sx, sy, sz)); return false; }
        // the last few tenths of a block, slowly
        for (int n = 0; n < 40; n++) {
            double dx = closeX - c.x(), dz = closeZ - c.z(), dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.05) break;
            c.look(yawTo(dx, dz), c.pitch());
            c.keys(hspeed() < dist, false, false, false, false, true, false);
            tick();
        }
        c.keys(false, false, false, false, false, closeSneak, false);
        for (int n = 0; n < 6 && (hspeed() > 0.003 || c.sneaking() != closeSneak); n++) tick();
        tick();
        var e = c.eye();
        boolean ok = cy() == sy && closeAim(x, y, z, sp, e.x, e.y, e.z, c.sneaking(), true);
        c.releaseKeys();
        tick();
        centre(sx, sy, sz);
        if (!ok) { badStand.add(g.idx(sx, sy, sz)); return false; }
        placed++;
        int now = g.get(x, y, z);
        if (!sameKind(now, t) && StateInfo.loose[now] != StateInfo.loose[sp.first]) {
            misplaced++;
            log("MISPLACED " + StateInfo.name(now) + " in " + rel(x, y, z) + " wanted " + StateInfo.name(t) + " (from close by)");
            return false;
        }
        if (!matches(now, t) && StateInfo.loose[now] == StateInfo.loose[t]) adjust(x, y, z, t);
        if (sp.tool != 0) workSoil(x, y, z, t, sp, false);   // (TOOLWORK: the dirt just placed is tilled / flattened at once)
        return true;
    }

    /** Before leaving a spot: place whatever else is allowed and within reach from here. */
    void sweepHere() {
        if (colNext == null || sweeping) return;
        sweeping = true;
        // (profile: a sweep from the same cell with no tick and no change to the world since the last one, which put
        // nothing in place: it asks the same questions again)
        boolean repeat = ticks == sweepTicks && worldEdits == sweepEdits && g.idx(cx(), cy(), cz()) == sweepCell && sweepNone;
        // SWEEP_ONCE: such a sweep is left out. A bot shut in where it stands tries one
        // stance after another; each try swept first (two failing searches for every cell in reach) and then found
        // no route, without a tick in between - for hours on he4afb455.
        if (repeat) { sweeping = false; sweepRepeats++; return; }
        long e0 = nav.totalExpanded;
        long placedWas = placed;
        try {
            boolean again = true;
            int rounds = 0;
            float whole = c.health();
            around:
            while (again && rounds++ < 40) {
                again = false;
                int bx = cx(), by = cy(), bz = cz();
                for (int dz = -4; dz <= 4; dz++) for (int dx = -4; dx <= 4; dx++) {
                    if (comeAway()) break around;
                    // SWEEP_LOOK: struck since the sweep began, it looks for who did it before the next block goes in
                    if (SWEEP_LOOK && c.health() < whole - 0.9f && fightFooting() && fightHook()) {
                        if (c.dead()) break around;
                        whole = c.health();
                        again = true;
                        continue around;   // (the fight may have moved it: what is in reach from here is asked anew)
                    }
                    whole = Math.max(whole, c.health());
                    int x = bx + dx, z = bz + dz;
                    if (x < g.ox || z < g.oz || x >= g.ox + g.sx || z >= g.oz + g.sz) continue;
                    int y = colNext[col(x, z)];
                    if (y == NONE || y > by + 5 || y < by - 5 || !eligible(x, z)) continue;
                    int i = g.idx(x, y, z);
                    int t = g.tgt[i];
                    Spec sp = spec(t);
                    if (!sp.placeable || g.cur[i] != 0 || (count(sp.item) == 0 && !cheatGive(sp.item)) || bodyIn(x, y, z) || waitsForWater(x, y, z, t)) continue;
                    if (sp.content != ItemInfo.NONE && count(sp.content) == 0) continue;   // (a pot without its plant: doCell fetches that)
                    if (climbSweeping && sweepAvoid.contains(i)) continue;
                    if (scaffoldInColumn[col(x, z)] != 0 && looseBelow(x, y, z)) continue;
                    if (placeFromHere(x, y, z, t, sp)) {
                        coverSwept++;   // (COVER_TOUR: what a tour step's sweep placed)
                        blocked.remove(i);
                        // SWEEP_BACK: in place but not finished (snow short of layers, a slab not doubled, something still to
                        // be set right - the further clicks were out of reach from here): the cell stays its column's next
                        if (SWEEP_BACK && (SWEEP_BACK_ALL || sp.multi) && needs(i)) { sweepBacks++; again = true; continue; }
                        // (TOOLWORK: dirt not yet tilled / flattened from here: the column stays at the cell for doCell)
                        setNext(x, z, sp.tool != 0 && needs(i) ? scanColumn(x, y, z) : scanColumn(x, y + 1, z));
                        again = true;
                    }
                }
            }
        } finally {
            sweeping = false;
            if (repeat) { sweepRepeats++; sweepRepeatExpanded += nav.totalExpanded - e0; }
            sweeps++;
            sweepTicks = ticks; sweepEdits = worldEdits; sweepCell = g.idx(cx(), cy(), cz()); sweepNone = placed == placedWas;
        }
    }
    boolean sweeping;
    /** MCB_SWEEPLOOK=off: as before, a sweep from one spot (up to some dozens of blocks) asks for no mob until it is over; a zombie struck the bot 7
     *  or 8 times in one (traced in three plays; a night scene: five blows while it placed on). */
    static final boolean SWEEP_LOOK = !"off".equals(Sw.env("MCB_SWEEPLOOK"));
    /** SWEEP_BACK (reach experiment, MCB_SWEEPBACK): a cell that a sweep (or a click on the move) put a block into, but
     *  not in its final form, stays the next cell of its column: the main programme comes back to it (doCell: top-up,
     *  adjust) instead of going on above it for good. Before, such a cell was in no list at all: ed1630b8 ended with 19
     *  snow cells short of layers, each placed in passing from a spot the snow's top was out of reach of. */
    static final boolean SWEEP_BACK = Sw.env("MCB_SWEEPBACK") != null;
    /** MCB_SWEEPBACK=2: any unfinished cell (also what a click would have to set right: a chest half, a door); =1: only
     *  blocks made of several clicks (snow layers, slabs to double ...). On b2fd8aad the wide form cost 12 % ticks: its
     *  29 chest halves that no click can set right each held their column and the eight around it until taken up. */
    static final boolean SWEEP_BACK_ALL = "2".equals(Sw.env("MCB_SWEEPBACK"));
    public long sweepBacks;
    long sweepTicks = -1, sweepEdits = -1; int sweepCell = -1; boolean sweepNone;
    public long sweeps, sweepRepeats, sweepRepeatExpanded;
    String sweepStats() { return sweeps + "/" + sweepRepeats + "/" + sweepRepeatExpanded; }
}
