package mcb.bot;

import mcb.build.ItemInfo;
import mcb.game.Stack;
import mcb.game.Vec3;
import mcb.game.SlotClick;
import mcb.build.StateInfo;
import mcb.game.Client;
import mcb.game.Oracle;

/**
 * Low-level skills: keeping the grid in sync, walking a path cell by cell, jumping, dropping, aiming and clicking,
 * holding the right item. Everything goes through {@link Client}; every method that lets time pass does so by
 * calling {@link #tick()}.
 */
public class Body {
    public final Client c;
    public final Grid g;
    public final Ray ray = new Ray();
    public long ticks;
    /** (cheat ladder) Ticks that ran but are not billed against the tick budget. */
    public long freed, freedUp, freedDown;
    public long maxTicks = Long.MAX_VALUE;
    public long placed, broken, failedClicks;
    public boolean verbose;
    /** True while the bot itself has its inventory screen open (to tell that from a screen opened by a stray click). */
    protected boolean inventoryOpenByMe;

    public static final class OutOfTime extends RuntimeException { }

    /** What the world is like (fall damage, whose blocks are around, whether the world is re-read): see {@link Rules}. */
    public final Rules rules;

    public Body(Client c, Grid g) { this(c, g, Rules.headless()); }

    public Body(Client c, Grid g, Rules rules) {
        this.c = c;
        this.g = g;
        this.rules = rules;
        Ray.init();
        water = WaterSteer.ON ? new WaterSteer(c) : null;
    }
    /** (MCB_WATERMOVE) the keys while any part of the body is in water; null: off. */
    final WaterSteer water;
    /** (MCB_WATERMOVE) Is any part of the body in water now? */
    boolean wet() { return water != null && water.look(); }
    /** Standing still, or as still as a body held against running water gets. */
    boolean still(double v) { return hspeed() < v || hspeed() < 0.03 && wet(); }

    // ------------------------------------------------------------------ time & sync
    public void tick() {
        if (ticks - freed >= maxTicks) throw new OutOfTime();
        if (CATCH && rules.fallDamage) catchBefore();
        if (rules.fallDamage) edgeGuard();
        if (ATTACK_REL && c.screenOpen()) screenSeen = true;
        if (water != null) water.before();
        c.tick();
        if (water != null) water.after();
        g.outsideEpoch++;   // (Grid's outside cache: the world outside the grid may have changed)
        ticks++;
        float hp = c.health();
        if (hp < lastHealth && lastHealth >= 0) { hurts++; Gap.hpLost += lastHealth - hp; if (hurtAt == null) hurtAt = String.format("%.1f,%.1f,%.1f", c.x() - g.ox, c.y() - g.oy, c.z() - g.oz); }
        if (hp < lastHealth && lastHealth >= 0) hpLost += lastHealth - hp;
        float hpBefore = lastHealth;
        if (hp < hpBefore && hpBefore >= 0 && Trace.sink != null) Trace.sink.event(ticks, "hurt", Trace.NO, 0, 0, String.format(java.util.Locale.ROOT, "%.1f -> %.1f", hpBefore, hp));
        lastHealth = hp;
        descentStats();
        trackFall();
        if (hp < hpBefore && hpBefore >= 0) noteHurt(hpBefore, hp);
        if (catchOn) catchAfter(hpBefore, hp);
        headUnder = StateInfo.water[g.get(cx(), (int) Math.floor(c.eye().y), cz())] ? headUnder + 1 : 0;
        if (c.dead()) { died = true; Gap.deaths++; if (Trace.sink != null) Trace.sink.event(ticks, "death", cx(), cy(), cz(), "health " + hp); throw new OutOfTime(); }
        sync();
    }

    /** Ticks the eyes have been in a water cell without a break (the air lasts 300). */
    protected int headUnder;
    /** (MCB_BREATHE) Air is short: whatever takes long stops. */
    boolean mustBreathe() { return false; }

    // ---- (descent experiment) how the bot gets down: falls (airborne drops), slow descent, ticks going down
    /** Falls of >= 2 blocks (peak to landing), their total and the longest; falls of 1-2 blocks; health lost. */
    public long falls2, fallsSmall, downTicks, upTicks, downClimb, downAir, descendLevels, digLevels;
    /** True when the last tick took the bot lower. */
    protected boolean wentDown;
    public double fall2Dist, fallMax, downDist, upDist, hpLost;
    private double lastY = Double.NaN, airPeak = Double.NaN, bouncePeak;
    private long bounceAt = -1;
    public long bounces, bounceTicks;
    private String bounceTag = "";
    /** Falls of 2+ and bounces, by what the bot was doing when it fell. */
    public final java.util.TreeMap<String, Long> fallsBy = new java.util.TreeMap<>(), bouncesBy = new java.util.TreeMap<>();
    protected String fallTag() { return "?"; }
    private void descentStats() {
        double y = c.y();
        if (!Double.isNaN(lastY)) {
            wentDown = y < lastY - 1e-4;
            if (wentDown) { downTicks++; downDist += lastY - y; } else if (y > lastY + 1e-4) { upTicks++; upDist += y - lastY; }
        }
        lastY = y;
        // a fall of 2+ and back up to where it came from within 600 ticks: a bounce (the fall was undone by a climb)
        if (bounceAt >= 0) {
            if (ticks - bounceAt > 600) bounceAt = -1;
            else if (y >= bouncePeak - 1.01) { bounces++; bounceTicks += ticks - bounceAt; bounceAt = -1; bouncesBy.merge(bounceTag, 1L, Long::sum); }
        }
        // airborne and not held by a climbable: track the highest point; on landing, the fall is peak - here
        boolean free = !c.onGround();
        int fx = (int) Math.floor(c.x()), fy = (int) Math.floor(y), fz = (int) Math.floor(c.z());
        boolean climb = false;
        if (free && g.in(fx, fy, fz)) { int w = g.get(fx, fy, fz); if (StateInfo.scaffolding[w] || g.rung(fx, fy, fz) != 0) { airPeak = y; climb = true; } }   // held by a climbable: no fall
        if (wentDown) { if (climb) downClimb++; else if (free) downAir++; }
        if (free) { if (Double.isNaN(airPeak) || y > airPeak) airPeak = y; }
        else if (!Double.isNaN(airPeak)) {
            double f = airPeak - y;
            if (f >= 2 && Trace.sink != null) Trace.sink.event(ticks, "fall", fx, fy, fz, String.format(java.util.Locale.ROOT, "%.2f blocks", f));
            if (f >= 2) { falls2++; fall2Dist += f; if (f > fallMax) fallMax = f; bouncePeak = airPeak; bounceAt = ticks; bounceTag = fallTag(); fallsBy.merge(bounceTag, 1L, Long::sum); } else if (f >= 1) fallsSmall++;
            airPeak = Double.NaN;
        }
    }
    public String descentCounters() {
        return String.format(java.util.Locale.ROOT, "bounces:%d,bounceTicks:%d,descendLv:%d,digLv:%d,falls2:%d,fall2m:%.0f,fallMax:%.1f,falls1:%d,downTicks:%d,downAir:%d,downClimb:%d,downM:%.0f,upTicks:%d,upM:%.0f,hpLost:%.0f,hurts:%d,died:%d,",
            bounces, bounceTicks, descendLevels, digLevels, falls2, fall2Dist, fallMax, fallsSmall, downTicks, downAir, downClimb, downDist, upTicks, upDist, hpLost, hurts, died ? 1 : 0);
    }

    /** (gaps experiment) Falls as the game counts them (from the highest point since leaving the ground, reset on
     *  ladders, vines and scaffolding): falls of 2+ blocks, and the damage each would do with fall damage on. */
    private double fallTop = Double.NaN;
    /** (catch) The feet's height the last time the bot stood on something (where the game starts counting a fall). */
    private double lastGroundY = Double.NEGATIVE_INFINITY;
    /** (deaths) where and when the current airborne stretch began, and what the bot was doing then. */
    private long airT0 = -1;
    private String airWhat = "";
    private double airX0, airY0, airZ0;
    /** The last landing: fall height (game rules: from the highest point, reset in climbables/fluids). */
    public double lastFall;
    private void trackFall() {
        double y = c.y();
        if (!c.onGround()) {
            int s = g.get((int) Math.floor(c.x()), (int) Math.floor(y), (int) Math.floor(c.z()));
            if (airT0 < 0) { airT0 = ticks; airWhat = fallTag() + "/" + moveTag(); airX0 = c.x() - g.ox; airY0 = c.y() - g.oy; airZ0 = c.z() - g.oz; }
            if (StateInfo.climbable[s] || StateInfo.scaffolding[s] || StateInfo.fluid[s]) lastGroundY = Double.NEGATIVE_INFINITY;   // (the game resets the fall there)
            if (Double.isNaN(fallTop) || y > fallTop || StateInfo.climbable[s] || StateInfo.scaffolding[s] || StateInfo.fluid[s]) fallTop = y;
            if (rules.fallDamage && !safetyPaused && c.velocity().y < 0 && !StateInfo.climbable[s] && !StateInfo.scaffolding[s] && safetyWouldPause(y)) { safetyPaused = true; safetyPauses++; notePause(); }
            // (survival3) the Safety threshold study: the episode's highest predicted fall, and health before landing
            // (the same exemption as Safety's: with the catch armed (scaffolding carried) Safety does not pause at all)
            if (rules.fallDamage && c.velocity().y < 0 && !StateInfo.climbable[s] && !StateInfo.scaffolding[s] && !(CATCH && c.count(ItemInfo.SCAFFOLDING) > 0)) { boolean was = safetyPaused; double pp = pausePred; pausePred = 0; safetyWouldPause(y); maxPred = Math.max(maxPred, pausePred); pausePred = pp; safetyPaused = was; }
            if (StateInfo.climbable[s] || StateInfo.scaffolding[s] || StateInfo.fluid[s]) maxPred = 0;
            hpAir = c.health();
            return;
        }
        if (airT0 >= 0 && maxPred > 3.9) {
            if (maxPred >= 4.0 - 1e-6 - 1e-9) pauses40++;
            else { pauses39only++; landCheck = ticks + 2; landHp = hpAir; }
        }
        maxPred = 0;
        if (landCheck >= 0 && ticks >= landCheck) { if (c.health() < landHp - 0.01f) pauses39onlyHurt++; landCheck = -1; }
        if (airT0 >= 0) { lastAirWhat = airWhat; lastAirX0 = airX0; lastAirY0 = airY0; lastAirZ0 = airZ0; lastAirTicks = ticks - airT0; }
        airT0 = -1;
        safetyPaused = false;
        lastGroundY = y;
        if (Double.isNaN(fallTop)) { lastFall = 0; return; }
        double f = fallTop - y;
        lastFall = f;
        fallTop = Double.NaN;
        if (f < 2) return;
        Gap.falls2++;
        Gap.fallMax = Math.max(Gap.fallMax, f);
        int dmg = (int) Math.floor(f + 1e-6 - 3);
        if (dmg > 0) { Gap.fallsHurt++; Gap.fallDamage += dmg; }
    }

    /** (deaths experiment, measurement only) the real client's fall pause (mcbc Safety.check), modelled: in the air,
     *  falling, not in a climbable, and the fall so far plus the drop still to come over 3.9 blocks (a fluid or a climbable
     *  below adds no drop; a scaffolding top is a floor unless sneaking with CATCH); not with CATCH while the bot
     *  carries scaffolding (Safety leaves that fall to the catch). Counted once per airborne spell. With the hurts
     *  (Safety's stopOnDamage) this is what would pause a real-client job. */
    public long safetyPauses;
    /** (survival3, Safety threshold study) airborne episodes whose highest predicted fall was 4.0+ / in (3.9, 4.0), and
     *  of the latter those whose landing hurt. */
    public long pauses40, pauses39only, pauses39onlyHurt;
    private double maxPred; private float hpAir = 20, landHp; private long landCheck = -1;
    private boolean safetyPaused;
    /** (survival3) MCB_SAFETY40: the client mod's fall pause at 4.0 (mcbc.Safety.FALL_PAUSE); default 3.9. */
    static final double SAFETY_FALL = Sw.env("MCB_SAFETY40") != null ? 4.0 - 1e-6 - 1e-9 : 3.9;
    private boolean safetyWouldPause(double y) {
        if (CATCH && c.count(ItemInfo.SCAFFOLDING) > 0) return false;
        double fd = Double.isNaN(fallTop) ? 0 : Math.max(0, fallTop - y);   // (fallTop: the spell's highest point, reset in climbables/fluids)
        double[] land = catchLanding(c.x(), y, c.z(), CATCH && c.sneaking());
        double drop = land == null || !Double.isNaN(land[4]) ? 0 : Math.max(0, y - land[0]);   // (null: a fluid below)
        pausePred = fd + drop;
        return fd + drop > SAFETY_FALL;
    }

    // ------------------------------------------------------------------ CATCH (deaths experiment, client only)
    /**
     * MCB_CATCH=1 (only where falls hurt, {@link Rules#fallDamage}): a last-resort catch for any fall that would hurt.
     * While airborne and going down, the bot looks for the floor it will land on (straight down under the feet). If
     * the fall distance (the game's: from the highest point, reset in climbables and water) at landing would be
     * {@link #CATCH_MIN} or more, it holds sneak, takes scaffolding from the hotbar, aims straight down at the floor's
     * top face and clicks as soon as that face is within reach (4.5 from the eye). The scaffolding piece appears
     * on the floor under the bot. Vanilla 26.2 then cancels the fall either way:
     * - falling at 1 block/tick or more (falls from about 8.6 blocks), {@code Entity.move} resets the fall distance
     *   when the feet's path this tick crosses a block tagged fall_damage_resetting (climbables: scaffolding),
     *   whether the bot passes into it or lands on its top;
     * - slower, the bot (sneaking: no collision with a scaffolding top) passes into the piece, and inside a climbable
     *   {@code LivingEntity.handleOnClimbable} resets the fall distance and caps the fall speed at 0.15 blocks/tick.
     * The piece is booked as one of the bot's temporary blocks ({@link #catchPlaced}), so the clean-up takes it down.
     * MCB_CATCH_MIN=&lt;blocks&gt; (default 4: the shortest fall that costs health).
     */
    public static boolean CATCH = Sw.env("MCB_CATCH") != null;
    /** (default3 12-13, owner: "near 100% reliable") MCB_CATCHSIDE (off; with MCB_CATCH): a landing with no full flat top
     *  (fence, carpet, lantern, chain, slab, stairs: "nofloor") gets its piece in a NEIGHBOURING column instead: the
     *  nearest of the 8 neighbours where a piece can stand (the cell free, a sturdy top under it, the piece's top above
     *  the landing's top, room for the body above it); the bot clicks that floor's top face and steers into the column
     *  (forward toward its centre, not sneaking: full air control), sneaking once over it so it passes into the piece. */
    public static final boolean CATCH_SIDE = Sw.env("MCB_CATCHSIDE") != null;
    /** MCB_CATCHSIDE_MIN=&lt;blocks&gt; (default 6): the side catch acts only on falls predicted this long or longer. Shorter
     *  ones it never saved in the drop test (8-10 ticks: no time to move a column), and in builds the prediction of a short
     *  fall onto an odd block was often wrong (a harmless 2.4-block drop onto stairs): acting there cost passes. */
    static final double CATCH_SIDE_MIN = Double.parseDouble(Sw.env("MCB_CATCHSIDE_MIN") == null ? "6" : Sw.env("MCB_CATCHSIDE_MIN"));
    /** Catches that used a neighbouring column (fires), and of those the falls that ended without damage. */
    public long catchSideFires, catchSideSaved;
    private boolean catchSideOn;
    /** Picks (once per fall) and keeps the neighbouring column for MCB_CATCHSIDE, sets catchX/Y/Z to the piece's cell and
     *  the movement keys; false: no neighbour will do. */
    private boolean catchSide(double[] land, int fx, int fz) {
        if (!catchSideOn && catchFall(land) < CATCH_SIDE_MIN) return false;
        if (!catchSideOn) {
            // piece cell: preferably with its top above the landing's top (caught on the way down even at the column's
            // edge); else down to two cells lower, at the neighbour's own floor (the bot is steered fully into that column
            // and lands in the piece, not on the special block)
            int Y0 = (int) Math.floor(land[0]);
            double px = land[5], pz = land[6], best = Double.MAX_VALUE; int bx = 0, bz = 0, bY = 0;
            for (int Y = Y0; Y >= Y0 - 2 && best == Double.MAX_VALUE; Y--)
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {   // (the feet's own column too: on an edge it may hold a piece)
                int nx = fx + dx, nz = fz + dz;
                int cell = c.blockAt(nx, Y, nz), below = c.blockAt(nx, Y - 1, nz);
                if (!(StateInfo.air[cell] || StateInfo.replaceable[cell]) || StateInfo.fluid[cell] || !StateInfo.sturdyTop[below]) continue;
                if (g.in(nx, Y, nz) && g.tgt[g.idx(nx, Y, nz)] != 0) continue;   // (never into a cell of the build: a piece left there blocks it)
                boolean room = true;
                for (int y = Y + 1; y <= Math.min(Y + 24, (int) Math.floor(c.y()) + 2) && room; y++) { int s2 = c.blockAt(nx, y, nz); room = StateInfo.air[s2] || StateInfo.noCollision[s2]; }
                if (!room) continue;
                double d = Math.hypot(nx + 0.5 - px, nz + 0.5 - pz);
                if (d < best) { best = d; bx = nx; bz = nz; bY = Y; }
            }
            if (best == Double.MAX_VALUE) return false;
            catchSideOn = true; catchSideFires++; catchX = bx; catchY = bY; catchZ = bz;
        }
        // steer: toward the column's centre, not sneaking, until the feet are well inside it; then sneak into the piece
        double dxc = catchX + 0.5 - c.x(), dzc = catchZ + 0.5 - c.z();
        boolean over = Math.abs(dxc) < 0.25 && Math.abs(dzc) < 0.25;
        // (MCB_CATCHSINK: standing it would come down on top of the piece, and that is a fall like any other)
        boolean sink = over || CATCH_SINK && (int) Math.floor(c.x()) == catchX && (int) Math.floor(c.z()) == catchZ && c.y() + 3 * c.velocity().y < catchY + 1;
        c.keys(!over, false, false, false, false, sink, false);
        return true;
    }
    /** MCB_CATCHSINK: the side catch sinks into its piece as soon as the body is over that column, not only over the middle of it: it came down standing on the piece's top, hurt as by a fall
     *  without it. */
    static final boolean CATCH_SINK = Sw.env("MCB_CATCHSINK") != null;
    static final double CATCH_MIN = Double.parseDouble(Sw.env("MCB_CATCH_MIN") == null ? "4" : Sw.env("MCB_CATCH_MIN"));
    /** Counters: falls the catch took on (fires), pieces placed, falls caught without damage (saved), caught but hurt,
     *  missed (no piece placed in time), and why it could not act: no scaffolding in the hotbar, no floor to place on,
     *  landing on an edge of a neighbouring column. */
    public long catchFires, catchPlaced, catchSaved, catchHurt, catchMissed, catchNoItem, catchNoFloor, catchEdge, catchClicks;
    /** By predicted fall height (blocks, bucketed 4-5, 6-8, 9-15, 16-30, 31+): fires and saves, "h:fires/saved". */
    public final java.util.TreeMap<String, long[]> catchByH = new java.util.TreeMap<>();
    private boolean catchOn;
    private int catchX, catchY, catchZ, catchSlot = -1;
    private float catchHp;
    private double catchFd;
    private long catchT;
    static String catchBucket(double fd) { return fd < 6 ? "a4-5" : fd < 9 ? "b6-8" : fd < 16 ? "c9-15" : fd < 31 ? "d16-30" : "e31+"; }
    /**
     * Where the feet would come to rest going straight down from (px, py, pz), sneaking or not: the top of the first
     * collision box under each corner of the player's footprint; the highest wins (a tie: the feet's own column).
     * A scaffolding piece is a floor (its top) unless sneaking; sneaking, the player passes through it and the game
     * resets the fall inside it, like a ladder or vine in the feet's own column ({@code reset}: the lowest such cell
     * above the landing, or NaN). Returns {top, column x, z, cell y of the floor block, reset}, or null when the
     * player will touch a fluid (no fall damage).
     */
    private double[] catchLanding(double px, double py, double pz, boolean sneak) {
        double best = Double.NEGATIVE_INFINITY; double[] out = null;
        int fy = (int) Math.floor(py), cx = (int) Math.floor(px), cz = (int) Math.floor(pz);
        double reset = Double.NaN;
        for (int k = 0; k < 4; k++) {
            int x = (int) Math.floor(px + ((k & 1) == 0 ? -0.299 : 0.299)), z = (int) Math.floor(pz + ((k & 2) == 0 ? -0.299 : 0.299));
            boolean centre = x == cx && z == cz;
            for (int y = fy; y > fy - 400; y--) {
                int s = c.blockAt(x, y, z);
                if (StateInfo.fluid[s]) return null;
                boolean climb = StateInfo.climbable[s] || StateInfo.rung[s] != 0 || StateInfo.cobweb[s];
                if (StateInfo.scaffolding[s]) {
                    if (!sneak) { double top = y + 1; if (top <= py + 1e-6) { if (top > best + 1e-9 || (centre && top >= best - 1e-9)) { best = top; out = new double[] { top, x, z, y, Double.NaN }; } break; } continue; }
                    if (centre) reset = y;
                    continue;
                }
                if (climb && centre) reset = y;
                if (StateInfo.air[s] || StateInfo.noCollision[s] || StateInfo.colTop[s] <= 0) continue;
                double top = y + StateInfo.colTop[s] / 16.0;
                if (top > py + 1e-6) continue;   // (beside the feet, above them: not under)
                if (top > best + 1e-9 || (centre && top >= best - 1e-9)) { best = top; out = new double[] { top, x, z, y, Double.NaN }; }
                break;
            }
        }
        if (out != null && !Double.isNaN(reset) && reset >= out[0] - 1e-9) out[4] = reset;
        return out;
    }
    /** Where the feet will be when they come down to height {@code top}: vanilla air physics with no keys
     *  (move by the velocity, then gravity 0.08 and drag 0.98 vertically, 0.91 horizontally). {x, z, ticks}. */
    private double[] catchPredict(double top) {
        Vec3 v = c.velocity();
        double x = c.x(), y = c.y(), z = c.z(), vx = v.x, vy = v.y, vz = v.z;
        for (int n = 1; n < 400; n++) {
            x += vx; y += vy; z += vz;
            if (y <= top) return new double[] { x, z, n };
            vy = (vy - 0.08) * 0.98; vx *= 0.91; vz *= 0.91;
        }
        return new double[] { x, z, 400 };
    }
    /** The landing as it will be: {top, column x, z, cell y of the floor block, reset, predicted feet x, z}, iterated
     *  on the predicted column; null: into a fluid. */
    private double[] catchWhere(boolean sneak) {
        double[] land = catchLanding(c.x(), c.y(), c.z(), sneak);
        for (int it = 0; it < 2 && land != null; it++) {
            double[] p = catchPredict(land[0]);
            double[] l2 = catchLanding(p[0], c.y(), p[1], sneak);
            if (l2 == null) return null;
            land = new double[] { l2[0], l2[1], l2[2], l2[3], l2[4], p[0], p[1] };
        }
        return land;
    }
    /** The fall distance the game will count on landing there (from the start of the fall, or from a reset). */
    private double catchFall(double[] land) {
        double top = Math.max(Double.isNaN(fallTop) ? c.y() : Math.max(fallTop, c.y()), lastGroundY);
        return (Double.isNaN(land[4]) ? top : Math.min(top, land[4])) - land[0];
    }
    private String catchWhy = "";
    /** Falls that sneaking alone made safe (into scaffolding underneath). */
    public long catchSneak;
    private boolean catchPlacing;
    private void catchBefore() {
        if (catchOn) { catchStep(); return; }
        double vy = c.velocity().y;
        // a real descent: falling faster than 0.25 blocks/tick (a jump's top and a pillar jump's way down are slower),
        // and not in a move whose own clicks put the support underfoot (pillar, tower, climb, ladder, sinking) unless
        // the bot is plainly falling anyway
        if (c.onGround() || vy >= -0.25 || c.screenOpen()) return;
        int m = moveCode();
        if ((m == Nav.PILLAR || m == Nav.TOWER || m == Nav.CLIMB || m == Nav.LADDER || m == Nav.DESCEND) && vy > -0.6) return;
        double[] land = catchWhere(c.sneaking());
        if (land == null) return;
        double fd = catchFall(land);
        if (fd < CATCH_MIN) return;
        catchOn = true; catchFires++; catchFd = fd; catchHp = c.health(); catchT = ticks; catchSlot = -1; catchWhy = ""; catchPlacing = false; catchSwap = 0;
        catchByH.computeIfAbsent(catchBucket(fd), k -> new long[2])[0]++;
        for (int i = 0; i < 9 && catchSlot < 0; i++) { Stack st = c.inventorySlot(i); if (!st.isEmpty() && st.getItem() == ItemInfo.SCAFFOLDING) catchSlot = i; }
        catchStep();
    }
    /** Ticks left before the feet come down to the landing (vanilla air physics, no keys). */
    private int catchTicksLeft(double[] land) { return (int) catchPredict(land[0])[2]; }
    /** Mid-fall swap of scaffolding from the main inventory into the hotbar: 1 = inventory opened, 2 = swapped. */
    private int catchSwap;
    private int catchSwapSlot, catchSwapFrom;
    /** Mid-fall swaps of scaffolding into the hotbar; falls that ended without damage and without a piece (a false
     *  alarm: the bot came down higher than foreseen, on what its own move put there). */
    public long catchSwaps, catchFalse;
    /** MCB_CATCHSTAY: the catch's piece is there, right under the feet: into it, sneaking, whatever lies below. (Under it was a trapdoor, and it steered for a second place and let the key go:
     *  down on the top of its own piece, 36 blocks, dead. 5e9c9036) */
    static final boolean CATCH_STAY = Sw.env("MCB_CATCHSTAY") != null;
    /** One tick of an engaged catch: sneak; if that is not enough, scaffolding in hand, aim straight down at the floor
     *  of the column the feet will land in, click when that face is in reach. A drift to another column gets another
     *  piece. */
    private void catchStep() {
        c.sneak(true);
        if (CATCH_STAY && catchPlacing && catchClicks > 0 && (int) Math.floor(c.x()) == catchX && (int) Math.floor(c.z()) == catchZ && c.y() >= catchY && c.y() < catchY + 6
            && StateInfo.scaffolding[c.blockAt(catchX, catchY, catchZ)]) {
            c.keys(false, false, false, false, false, true, false);
            return;
        }
        double[] land = catchWhere(true);
        if (land == null || catchFall(land) < CATCH_MIN) { if (!catchPlacing) catchWhy = "sneak"; return; }   // (sneaking is enough)
        catchPlacing = true;
        if (catchSlot < 0) {
            // none in the hotbar: with 6 ticks or more to go, open the inventory, swap a stack into the least recently
            // used hotbar slot, close (one step per tick; the screen lets go of every key meanwhile)
            if (catchSwap == 1) { c.clickSlot(catchSwapFrom, catchSwapSlot, SlotClick.SWAP); catchSwap = 2; return; }
            if (catchSwap == 2) { c.closeScreen(); inventoryOpenByMe = false; catchSwap = 3; catchSlot = catchSwapSlot; catchSwaps++; return; }
            catchWhy = c.count(ItemInfo.SCAFFOLDING) > 0 ? "late" : "noitem";   // (late: in the main inventory, too few ticks to swap)
            if (catchSwap != 0 || catchTicksLeft(land) < 6) return;
            catchSwapFrom = -1;
            for (int i = 9; i < 36 && catchSwapFrom < 0; i++) { Stack st = c.inventorySlot(i); if (!st.isEmpty() && st.getItem() == ItemInfo.SCAFFOLDING) catchSwapFrom = i; }
            if (catchSwapFrom < 0) return;
            long bestStamp = Long.MAX_VALUE; catchSwapSlot = 0;
            for (int h = 0; h < 9; h++) { long st = c.inventorySlot(h).isEmpty() ? -1 : hotbarStamp[h]; if (st < bestStamp) { bestStamp = st; catchSwapSlot = h; } }
            c.releaseKeys();
            inventoryOpenByMe = true;
            c.openInventory();
            catchSwap = 1;
            return;
        }
        int fx = (int) Math.floor(land[5]), fz = (int) Math.floor(land[6]);
        if ((int) land[1] != fx || (int) land[2] != fz) {
            // (only when the block it would land on has no full flat top: an edge over plain full blocks stays as it was -
            // in builds those are mostly harmless, and a side piece there cost passes)
            boolean oddLanding = !StateInfo.sturdyTop[c.blockAt((int) land[1], (int) land[3], (int) land[2])];
            if (!CATCH_SIDE || !oddLanding || !catchSide(land, fx, fz)) { catchWhy = "edge"; return; }
            catchWhy = "reach"; catchClick(); return;
        }
        int by = (int) land[3];
        int under = c.blockAt(fx, by, fz), cell = c.blockAt(fx, by + 1, fz);
        if (land[0] != by + 1 || !StateInfo.sturdyTop[under] || !(StateInfo.air[cell] || StateInfo.replaceable[cell])) {
            if (!CATCH_SIDE || !catchSide(land, fx, fz)) { catchWhy = "nofloor"; return; }
        } else { catchSideOn = false; catchX = fx; catchY = by + 1; catchZ = fz; }
        catchWhy = "reach";
        catchClick();
    }
    /** Aim at the top face of the floor under (catchX, catchY, catchZ) and click it when in reach. */
    private void catchClick() {
        if (c.isBreaking()) c.holdAttack(false);
        c.holdUse(false);
        c.selectSlot(catchSlot);
        // aim at the point of the floor's top face nearest the eye
        Vec3 e = c.eye();
        double ax = Math.min(catchX + 0.999, Math.max(catchX + 0.001, e.x)), az = Math.min(catchZ + 0.999, Math.max(catchZ + 0.001, e.z));
        double ay = catchY;
        lookAt(ax, ay, az);
        double d = Math.sqrt((e.x - ax) * (e.x - ax) + (e.y - ay) * (e.y - ay) + (e.z - az) * (e.z - az));
        if (d <= Math.min(4.5, c.reach()) - 0.02) {
            c.forceHit(new mcb.game.Hit(ax, ay, az, mcb.game.Hit.UP, catchX, catchY - 1, catchZ, false));
            c.clickUse();
            catchClicks++;
        }
    }
    /** After a tick of an engaged catch: book the piece; on landing, the outcome. */
    private void catchAfter(float hpBefore, float hp) {
        if (catchSlot >= 0 && catchClicks > catchClicksBooked && StateInfo.scaffolding[c.blockAt(catchX, catchY, catchZ)] && !(catchBooked && catchX == catchBX && catchY == catchBY && catchZ == catchBZ)) {
            catchClicksBooked = catchClicks;
            catchBooked = true; catchBX = catchX; catchBY = catchY; catchBZ = catchZ; catchPlaced++; catchPlaced(catchX, catchY, catchZ);
        }
        int fs = c.blockAt((int) Math.floor(c.x()), (int) Math.floor(c.y()), (int) Math.floor(c.z()));
        boolean held = StateInfo.scaffolding[fs] || StateInfo.climbable[fs] || StateInfo.fluid[fs];
        if (!c.onGround() && ticks - catchT < 400 && !c.dead()) {
            if (!held) return;
            double[] l = catchWhere(true);
            if (l != null && catchFall(l) >= CATCH_MIN) return;   // (held for now, but a hanging piece: the fall goes on below)
        }
        // landed (or held by the piece): the outcome
        boolean hurt = c.health() < catchHp;
        if (catchSwap == 1 || catchSwap == 2) { c.closeScreen(); inventoryOpenByMe = false; }
        if (catchSideOn && !hurt) catchSideSaved++;
        boolean steered = catchSideOn;
        catchSideOn = false;
        if (catchBooked) { if (hurt) catchHurt++; else { catchSaved++; catchByH.get(catchBucket(catchFd))[1]++; } }
        else if (catchWhy.equals("sneak")) { if (hurt) catchHurt++; else { catchSneak++; catchByH.get(catchBucket(catchFd))[1]++; } }
        else if (!hurt) catchFalse++;
        else switch (catchWhy) {
            case "noitem" -> catchNoItem++;
            case "late" -> catchLate++;
            case "edge" -> catchEdge++;
            case "nofloor" -> catchNoFloor++;
            case "reach" -> catchMissed++;
            default -> { }
        }
        if (steered) c.releaseKeys();   // (the side catch holds forward: a wait that sets no keys, settle(), would walk on)
        else c.sneak(false);
        catchOn = false; catchBooked = false; catchSlot = -1;
    }
    private boolean catchBooked;
    private int catchBX, catchBY, catchBZ;
    private long catchClicksBooked;
    // ------------------------------------------------------------------ BLOCKDOWN (catch fix, owner's descend)
    /**
     * (default3 12-13, owner's catch design step 3, legal variant) MCB_BLOCKDOWN: a way down a drop that no landing can
     * catch, with loose full blocks only (scaffolding cannot do it: by the game's own rules - mcb.headless.ScaffoldTable,
     * all 32,366 states - a scaffolding piece survives only on a sturdy top, on scaffolding, or beside scaffolding; never
     * under a block nor beside a plain block):
     * (1) if the drop is beside the bot (dirX/dirZ), click the SIDE face of the block underfoot that faces the drop: a
     *     loose block appears in the air cell in front (any block may be placed against a solid face; full blocks need no
     *     support), and the bot walks onto it, sneaking (no slip off the edge);
     * (2) click the BOTTOM face of the block underfoot (a forced hit, as STILT does; the server accepts any face in
     *     reach): a loose block appears in the air cell under it; then break the block underfoot and drop one block onto
     *     the new one (a 1-block fall: no damage; the broken block's drop is picked up where it lands);
     * (3) repeat (2) until breaking the block underfoot leaves a drop under {@link #CATCH_MIN} (harmless): break it and
     *     land on the floor.
     * Leaves nothing behind (each block is broken in turn; the very first one in (1) stays: a temporary block, the
     * clean-up takes it). Returns true when the feet came down to the floor without damage. Counters bd*.
     */
    public static final boolean BLOCK_DOWN = Sw.env("MCB_BLOCKDOWN") != null;
    /** (MCB_ENDDOWN) blockDown also starts from a half-height floor (the support in the feet's own cell). */
    static final boolean BD_HALF = Sw.env("MCB_ENDDOWN") != null;
    /** The blocks blockDown put down itself (packed x,y,z): its own, so it may break them. */
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet bdOwn = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
    private static long bdKey(int x, int y, int z) { return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | (y & 0xFFF); }
    protected boolean bdOwned(int x, int y, int z) { return bdOwn.contains(bdKey(x, y, z)); }
    public long bdRuns, bdSteps, bdPlaced, bdBroken, bdTicks, bdFails;
    public String bdWhy = "";
    private boolean bdFree(int x, int y, int z) { int s = c.blockAt(x, y, z); return StateInfo.air[s] || StateInfo.noCollision[s] && !StateInfo.fluid[s]; }
    /** (MCB_CLEANFREE, where falls hurt) A thin block under the bot's way down - a pane, bars, a fence, a chain -, or a cobweb. The fall is counted to it, but
     *  {@link #dangerousBreak} takes none of them for a floor and refuses the last break, and no block goes into its cell: the bot stayed between the panes
     *  (fbaaa74e, client, drops on). It is broken, and a loose block takes its place. */
    private boolean bdThin(int x, int y, int z) {
        if (!rules.fallDamage || !Finish.CLEANFREE) return false;
        int s = c.blockAt(x, y, z);
        return Nav.narrowTop(s) || StateInfo.cobweb[s];
    }
    /** blockDown broke {@code state} at (x, y, z), a thin block in its way. */
    protected void bdBroke(int x, int y, int z, int state) { }
    /** Place {@code item} into the air cell beside (bx, by, bz) by clicking that block's face {@code face}; true if it appeared. */
    private boolean bdPlace(int item, int bx, int by, int bz, int face, int tx, int ty, int tz) {
        if (!hold(item)) { bdWhy = "no block"; return false; }
        double ax = bx + 0.5, ay = by + 0.5, az = bz + 0.5;
        switch (face) { case mcb.game.Hit.DOWN -> ay = by; case mcb.game.Hit.EAST -> ax = bx + 1; case mcb.game.Hit.WEST -> ax = bx; case mcb.game.Hit.SOUTH -> az = bz + 1; case mcb.game.Hit.NORTH -> az = bz; default -> { } }
        // (a bed, trapdoor, chest: the click uses it unless the game knows already that the bot sneaks, which it does a tick after the key.
        // d426c142 start 3 stood on a lamp of beds: 12 ways down, 12 clicks on a bed, no block)
        for (int k = 0; k < 5 && StateInfo.interactive[c.blockAt(bx, by, bz)] && !c.sneaking(); k++) { c.sneak(true); tick(); }
        lookAt(ax, ay, az);
        c.forceHit(new mcb.game.Hit(ax, ay, az, face, bx, by, bz, false));
        c.clickUse();
        for (int k = 0; k < 3; k++) { tick(); if (!StateInfo.air[c.blockAt(tx, ty, tz)]) { bdPlaced++; bdOwn.add(bdKey(tx, ty, tz)); catchPlaced(tx, ty, tz); return true; } }
        bdWhy = "placement failed"; return false;
    }
    /** MCB_HANGDOWN: the way down with loose blocks goes on where the piece of scaffolding broken last leaves the bot on another piece, and starts from a hanging piece as well: from a walkway
     *  whose way back the build has closed it came down one piece, stood on the next, and gave the rest of the build up (e3395b99: 486 clicks of 80,000 blocks). */
    static final boolean HANG_DOWN = Sw.env("MCB_HANGDOWN") != null;
    public boolean blockDown(int item, int dirX, int dirZ) {
        long t0 = ticks; bdRuns++; bdWhy = "";
        float hp0 = c.health();
        try {
            settle();
            int x = (int) Math.floor(c.x()), y = (int) Math.floor(c.y()), z = (int) Math.floor(c.z());
            // (ENDDOWN) a half-height floor (a bottom slab in the feet's own cell): the support is in the feet's cell; the
            // first block goes beside it, and the bot steps up onto that full block
            int sup = BD_HALF && c.y() - Math.floor(c.y()) > 1e-3 ? y : y - 1;
            if ((dirX != 0 || dirZ != 0) && bdFree(x + dirX, sup, z + dirZ)) {
                int face = dirX > 0 ? mcb.game.Hit.EAST : dirX < 0 ? mcb.game.Hit.WEST : dirZ > 0 ? mcb.game.Hit.SOUTH : mcb.game.Hit.NORTH;
                c.sneak(true);
                if (!bdPlace(item, x, sup, z, face, x + dirX, sup, z + dirZ)) { bdFails++; return false; }
                // step onto it, sneaking: toward the new block's centre
                int nx = x + dirX, nz = z + dirZ;
                for (int k = 0; k < 60; k++) {
                    double dx = nx + 0.5 - c.x(), dz = nz + 0.5 - c.z();
                    if (Math.abs(dx) < 0.2 && Math.abs(dz) < 0.2) break;
                    c.look((float) Math.toDegrees(Math.atan2(-dx, dz)), 60f);
                    c.keys(true, false, false, false, false, true, false);
                    tick();
                }
                c.keys(false, false, false, false, false, true, false); tick();
                if ((int) Math.floor(c.x()) != nx || (int) Math.floor(c.z()) != nz) { bdWhy = "did not step out"; bdFails++; return false; }
            }
            for (int step = 0; step < 512; step++) {
                x = (int) Math.floor(c.x()); y = (int) Math.floor(c.y()); z = (int) Math.floor(c.z());
                // (MCB_HANGDOWN) from a hanging piece of scaffolding, too: the feet are inside it, on its tray, and the loose block goes against its underside
                if (HANG_DOWN && StateInfo.scaffolding[c.blockAt(x, y, z)] && c.y() - y > 0.05) y++;
                int d = 0; while (d < 400 && bdFree(x, y - 2 - d, z)) d++;
                boolean more = HANG_DOWN && d < 3 && StateInfo.scaffolding[c.blockAt(x, y - 2 - d, z)];   // (what is just below is a piece itself, and may hang as well)
                boolean refused = d + 1 < CATCH_MIN && rules.fallDamage && Finish.CLEANFREE && dangerousBreak(x, y - 1, z);
                if (d + 1 < CATCH_MIN && !refused) {   // the last block: the drop under it is harmless
                    c.keys(false, false, false, false, false, false, false);
                    if (!breakBlock(x, y - 1, z, x + 0.5, y - 0.001, z + 0.5, 200)) { bdWhy = "last break failed: " + breakRefusal; bdFails++; return false; }
                    bdBroken++;
                    for (int k = 0; k < 40 && !c.onGround(); k++) tick();
                    settle();
                    if (more && c.health() >= hp0 && (int) Math.floor(c.y()) < y) continue;
                    return c.health() >= hp0;
                }
                c.sneak(true);
                if (bdThin(x, y - 2, z)) {
                    int s = c.blockAt(x, y - 2, z);
                    if (!breakBlock(x, y - 2, z, x + 0.5, y - 1.001, z + 0.5, 600)) { bdWhy = "thin block under: " + breakRefusal; bdFails++; return false; }
                    bdBroke(x, y - 2, z, s);
                }
                if (!bdFree(x, y - 2, z) || !bdPlace(item, x, y - 1, z, mcb.game.Hit.DOWN, x, y - 2, z)) { if (bdWhy.isEmpty()) bdWhy = "no cell under"; bdFails++; return false; }
                c.sneak(false);
                if (!breakBlock(x, y - 1, z, x + 0.5, y - 0.001, z + 0.5, 200)) { bdWhy = "break failed: " + breakRefusal; bdFails++; return false; }
                bdBroken++;
                for (int k = 0; k < 20 && !(c.onGround() && (int) Math.floor(c.y()) == y - 1); k++) tick();
                bdSteps++;
            }
            bdWhy = "too deep"; bdFails++; return false;
        } finally { bdTicks += ticks - t0; c.sneak(false); }
    }

    /** The catch put a scaffolding piece at (x, y, z): the bot's own temporary block from now on. */
    protected void catchPlaced(int x, int y, int z) { }
    public String catchCounters() {
        StringBuilder sb = new StringBuilder();
        sb.append("catchFires:").append(catchFires).append(",catchPlaced:").append(catchPlaced).append(",catchSaved:").append(catchSaved).append(",catchSneak:").append(catchSneak)
          .append(",catchHurt:").append(catchHurt).append(",catchMissed:").append(catchMissed).append(",catchNoItem:").append(catchNoItem).append(",catchLate:").append(catchLate).append(",catchKept:").append(catchKept)
          .append(",catchNoFloor:").append(catchNoFloor).append(",catchEdge:").append(catchEdge).append(",catchClicks:").append(catchClicks)
          .append(",catchSwaps:").append(catchSwaps).append(",catchFalse:").append(catchFalse).append(',');
        for (var e : catchByH.entrySet()) sb.append("catch_").append(e.getKey()).append(':').append(e.getValue()[0]).append('/').append(e.getValue()[1]).append(',');
        return sb.toString();
    }

    // ------------------------------------------------------------------ EDGEGUARD (deaths experiment, client only)
    /**
     * Edge guard (only where falls hurt): on the ground and moving, the bot's slide is projected with the floor's
     * friction (vanilla: horizontal speed x friction x 0.91 per tick; ice 0.98, blue ice 0.989, slime 0.8, else 0.6).
     * If the footprint would come over a drop deeper than the planner's capped fall on the way, sneak is held for this
     * tick: vanilla's edge back-off (Player.maybeBackOffFromEdge) then keeps the player on the block. Slippery floors
     * only (friction above 0.6). Not during a
     * planned gap jump or slide. Found on 44bccc86: a step down onto ice at 0.22 blocks/tick slid past the turn and
     * off a 47-block edge.
     */
    public long edgeGuards;
    private static float[] FRICTION;
    static float friction(int s) {
        if (FRICTION == null) {
            float[] f = new float[StateInfo.name.length];
            for (int i = 0; i < f.length; i++) {
                String n = StateInfo.name[i] == null ? "" : StateInfo.name[i].replaceAll("\\[.*", "").replace("minecraft:", "");
                f[i] = n.equals("ice") || n.equals("packed_ice") || n.equals("frosted_ice") ? 0.98f : n.equals("blue_ice") ? 0.989f : n.equals("slime_block") ? 0.8f : 0.6f;
            }
            FRICTION = f;
        }
        return s >= 0 && s < FRICTION.length ? FRICTION[s] : 0.6f;
    }
    /** MCB_THINWALK (found in the simulator with falls that take health): the tops of panes, bars and fences are walked from cell to cell, not across a corner (Strides.straightFree), with
     *  sneak held at their edge, and stepped down or jumped onto slowly, steered in the air: there is a hand's breadth to land on. =2: and no stand on one beside a drop that hurts (Nav.thinGuard). */
    static final boolean THIN_WALK = Sw.env("MCB_THINWALK") != null;
    /** Nothing but thin tops under the feet. */
    private boolean onThin() {
        double px = c.x(), pz = c.z();
        int y = (int) Math.floor(c.y() - 0.2);
        boolean thin = false;
        for (int k = 0; k < 4; k++) {
            int s = c.blockAt((int) Math.floor(px + ((k & 1) == 0 ? -0.3 : 0.3)), y, (int) Math.floor(pz + ((k & 2) == 0 ? -0.3 : 0.3)));
            if (Nav.thinFloor(s)) thin = true; else if (!StateInfo.walkThrough[s] || StateInfo.scaffolding[s]) return false;
        }
        return thin;
    }
    /** In the air: how far from (tx, tz) the body comes down at height feet if no key is held. */
    private double[] landsOff(double tx, double feet, double tz) {
        Vec3 v = c.velocity();
        double y = c.y(), vy = v.y;
        int n = 0;
        while (n < 30 && !(vy < 0 && y <= feet)) { y += vy; vy = (vy - 0.08) * 0.98; n++; }
        double k = (1 - Math.pow(0.91, n)) / 0.09;
        return new double[] {tx - c.x() - v.x * k, tz - c.z() - v.z * k};
    }
    /** In the air: the keys that bring the body down on (tx, tz). */
    void airAim(double tx, double feet, double tz) {
        double[] o = landsOff(tx, feet, tz);
        boolean far = Math.sqrt(o[0] * o[0] + o[1] * o[1]) > 0.04;
        if (far) c.look(yawTo(o[0], o[1]), c.pitch());
        c.keys(far, false, false, false, false, false, false);
    }
    /** MCB_PIECEHOLD (the simulator): what the last break took the hold from comes down one piece after the other, a tick each and more, and the bot walked onto it in the same tick. It
     *  waits until those on its way have fallen, breaks nothing that holds what is under any part of its feet, and enters the tray of a hanging piece from the side only. */
    static final boolean PIECE_HOLD = Sw.env("MCB_PIECEHOLD") != null;
    /** (MCB_PIECEHOLD) Not onto pieces that are coming down (Moves.waitForPieces). False: another way is wanted. */
    protected boolean waitForPieces(int[] path, int from, int n) { return true; }
    /** (MCB_PIECEHOLD) the tick of the last break */
    long brokeAt = -1000;

    /** The Nav move under way (Nav codes), -1 if none; overridden in Moves. */
    protected int moveCode() { return -1; }
    private void edgeGuard() {
        if (!c.onGround() || c.screenOpen()) return;
        int m = moveCode();
        if (m == Nav.GAP) return;
        Vec3 v = c.velocity();
        double sp = Math.sqrt(v.x * v.x + v.z * v.z);
        if (sp < 0.002) return;
        double px = c.x(), py = c.y(), pz = c.z();
        float fr = 0;   // (the slipperiest block under the footprint: the centre may already be over the edge)
        for (int k = 0; k < 4; k++) {
            int s = c.blockAt((int) Math.floor(px + ((k & 1) == 0 ? -0.3 : 0.3)), (int) Math.floor(py - 0.2), (int) Math.floor(pz + ((k & 2) == 0 ? -0.3 : 0.3)));
            if (!StateInfo.air[s]) fr = Math.max(fr, friction(s));
        }
        // only on slippery floors (ice, packed/blue ice, slime): on ordinary ones a walk stops within ~0.2 block and the
        // guard, tried everywhere, held sneak ~200k times per site and slowed the client runs (geo 1.04)
        // (MCB_THINWALK: and on a thin top - bars, panes, fences - off which it goes sideways)
        if (fr <= 0.6f && !(THIN_WALK && onThin())) return;
        float f = fr * 0.91f;
        double maxDrop = (rules.maxFall16 >= Nav.NO_FALL_LIMIT ? 1000 : rules.maxFall16 / 16.0) + 0.01;
        // (at least 0.05 of a block ahead: a creeping last bit of slide goes over the edge too)
        double k = sp < 0.05 ? 0.05 / sp : 1;
        double vx = v.x * k, vz = v.z * k, x = px, z = pz;
        for (int t = 0; t < 30 && vx * vx + vz * vz > 1e-6; t++) {
            x += vx; z += vz; vx *= f; vz *= f;
            double[] land = catchLanding(x, py, z, false);
            if (land == null) continue;
            if (py - land[0] > maxDrop) { c.sneak(true); edgeGuards++; return; }
        }
    }

    /** (deaths) The current Nav move under way, as a letter ("-" when none); overridden in Moves. */
    protected String moveTag() { return "-"; }
    /** (deaths) What hurt the bot (the damage source's id), set by the harness; null = unknown. */
    public static java.util.function.Supplier<String> hurtWhy;
    /** (deaths) Up to 8 modelled Safety fall pauses: "t<tick>:fall<so far + predicted drop>:<what when it left the ground>@<x,y,z start>". */
    public final StringBuilder pauseLog = new StringBuilder();
    private int pauseLogged;
    private double pausePred;
    private void notePause() {
        if (pauseLogged++ >= 8) return;
        boolean air = airT0 >= 0;
        pauseLog.append(String.format(java.util.Locale.ROOT, "t%d:fall%.1f:%s@%.1f,%.1f,%.1f;", ticks, pausePred,
            air ? airWhat : "?", air ? airX0 : c.x() - g.ox, air ? airY0 : c.y() - g.oy, air ? airZ0 : c.z() - g.oz));
    }
    /** (deaths) Up to 8 hurt events and the death: "t<tick>:<hp before>><hp after>:<source>:fall<h>:<what when it left the ground>@<x,y,z start>><x,y,z now>:air<ticks>". */
    public final StringBuilder hurtLog = new StringBuilder();
    private int hurtLogged;
    private void noteHurt(float before, float after) {
        if (hurtLogged++ >= 8 && !c.dead()) return;
        boolean air = airT0 >= 0;
        hurtLog.append(String.format(java.util.Locale.ROOT, "t%d:%.0f>%.0f:%s:fall%.1f:%s@%.1f,%.1f,%.1f>%.1f,%.1f,%.1f:air%d%s;",
            ticks, before, after, hurtWhy == null ? "?" : hurtWhy.get(), lastFall, air ? fallTag() + "/" + moveTag() : lastAirWhat,
            air ? airX0 : lastAirX0, air ? airY0 : lastAirY0, air ? airZ0 : lastAirZ0, c.x() - g.ox, c.y() - g.oy, c.z() - g.oz,
            air ? ticks - airT0 : lastAirTicks, c.dead() ? ":DEAD" : ""));
    }
    private String lastAirWhat = "";
    private double lastAirX0, lastAirY0, lastAirZ0;
    private long lastAirTicks;

    /** Damage taken (number of times), where first, and whether it ended the run. */
    public long hurts;
    public String hurtAt;
    public boolean died;
    private float lastHealth = -1;

    /** ({@link Rules#readWorld}) Chunks that arrived: their cells are read again; and now and then the cells around the
     *  bot are compared with the client's world (a change the bot was not told of is taken over). */
    long reconciled;
    protected void refreshFromWorld() {
        for (long cp : c.takeLoadedChunks()) {
            int ccx = Client.chunkX(cp) << 4, ccz = Client.chunkZ(cp) << 4;
            readCells(Math.max(g.x0, ccx), Math.min(g.x0 + g.nx - 1, ccx + 15), g.y0, g.y0 + g.ny - 1, Math.max(g.z0, ccz), Math.min(g.z0 + g.nz - 1, ccz + 15));
        }
        if ((ticks & 127) == 0) readCells(Math.max(g.x0, cx() - 6), Math.min(g.x0 + g.nx - 1, cx() + 6), Math.max(g.y0, cy() - 4), Math.min(g.y0 + g.ny - 1, cy() + 6), Math.max(g.z0, cz() - 6), Math.min(g.z0 + g.nz - 1, cz() + 6));
    }
    private void readCells(int x0, int x1, int y0, int y1, int z0, int z1) {
        if (x0 > x1 || z0 > z1 || y0 > y1) return;
        if (!c.loaded(x0, z0) || !c.loaded(x1, z1) || !c.loaded(x0, z1) || !c.loaded(x1, z0)) return;
        for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) {
            int id = c.blockAt(x, y, z);
            int have = g.cur[g.idx(x, y, z)];
            if (have != (StateInfo.air[id] ? 0 : id)) { reconciled++; onBlockChange(x, y, z, id); }
        }
    }

    protected void sync() {
        if (rules.readWorld) refreshFromWorld();
        int n = c.changeCount();
        if (n == 0) return;
        int[] ch = c.changes();
        for (int i = 0; i < n; i++) {
            int k = i * 4;
            onBlockChange(ch[k], ch[k + 1], ch[k + 2], ch[k + 3]);
        }
        c.clearChanges();
    }

    protected void onBlockChange(int x, int y, int z, int state) {
        g.now = ticks;
        if (g.ownPlaced == null) g.ownPlaced = s -> StateInfo.item[s] != ItemInfo.NONE && StateInfo.item[s] == heldItem();   // (MCB_GREWIN)
        g.set(x, y, z, state);
    }

    public void idle(int n) { c.releaseKeys(); for (int i = 0; i < n; i++) tick(); }

    // ------------------------------------------------------------------ where am I
    public int cx() { return (int) Math.floor(c.x()); }
    public int cz() { return (int) Math.floor(c.z()); }
    public int cy() {
        int y = (int) Math.floor(c.y() + 1e-4);
        if (Grid.HOPPER_BOWL) { double f = c.y() - y; if (f > 0.6 && f < 0.75 && StateInfo.hopper[g.get(cx(), y, cz())]) return y + 1; }
        // (MCB_WATERMOVE) afloat, the feet bob between the cell with the surface, the one below and the one above: it is in the one with the surface
        if (water != null && !c.onGround()) {
            int x = cx(), z = cz(), s = g.get(x, y, z);
            if (StateInfo.water[s] ? g.swimCell(x, y + 1, z) : StateInfo.air[s] && g.swimCell(x, y - 1, z)) return StateInfo.water[s] ? y + 1 : y - 1;
        }
        return y;
    }
    public double hspeed() { Vec3 v = c.velocity(); return Math.sqrt(v.x * v.x + v.z * v.z); }
    public double feetOf(int x, int y, int z) { int h = g.stand16(x, y, z); return h < 0 ? Double.NaN : y + h / 16.0; }

    public static float yawTo(double dx, double dz) { return (float) Math.toDegrees(Math.atan2(-dx, dz)); }

    public void lookAt(double tx, double ty, double tz) {
        Vec3 e = c.eye();
        double dx = tx - e.x, dy = ty - e.y, dz = tz - e.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        float yaw = h < 1e-6 ? c.yaw() : yawTo(dx, dz);
        c.look(yaw, (float) -Math.toDegrees(Math.atan2(dy, h)));
    }

    // ------------------------------------------------------------------ walking
    /**
     * Walks/jumps/drops through the given cells (x,y,z triples of feet cells; consecutive ones adjacent in the
     * plane). Returns false if the body ended up somewhere unexpected or got stuck (the caller replans).
     */
    /** After a failed {@link #follow}: index of the path step that was not completed. */
    public int failedStep = -1;

    public boolean follow(int[] path, int from, int n) {
        boolean ok = follow0(path, from, n);
        // MCB_HIGHSTEP: at the edge of a thin top it keeps sneaking until it is still: the speed held back there took it off as soon as the key was let go (ca90290b, 31 and 36 down)
        if (HIGHSTEP && Strides.SURESTEP && rules.fallDamage && c.onGround() && !still(0.003) && !onRungs(true) && !onRungs(false) && onThinHeight()) {
            for (int k = 0; k < 12 && c.onGround() && !still(0.003); k++) { c.keys(false, false, false, false, false, true, false); tick(); }
            c.releaseKeys();
        }
        return ok;
    }

    /** Profile: ticks and count of follow's steps by kind (0 level, 1 up, 2 down), and of the stop at the end (3). */
    public final long[] stepTicks = new long[4], stepCount = new long[4];

    /** More than a jump lifts (1.25): from right below a cell higher up than this there is no getting into it. */
    static final double JUMP_MAX = 1.3;
    /** MCB_HIGHSTEP: see follow0, Moves.endLean, Placing.adjust. */
    static final boolean HIGHSTEP = Sw.env("MCB_HIGHSTEP") != null;
    public long highSteps;
    /** MCB_AIRSTEER: see follow0. */
    static final boolean AIR_STEER = Sw.env("MCB_AIRSTEER") != null;
    private boolean dropBeside(int x, int y, int z) {
        if (Strides.harmfulDrop(g, x + 1, y, z) || Strides.harmfulDrop(g, x - 1, y, z) || Strides.harmfulDrop(g, x, y, z + 1) || Strides.harmfulDrop(g, x, y, z - 1)) return true;
        // (MCB_HIGHSTEP: a thin top there is no floor to count on: between two of them the body slips down, ca90290b)
        return HIGHSTEP && (thinBeside(x + 1, y, z) || thinBeside(x - 1, y, z) || thinBeside(x, y, z + 1) || thinBeside(x, y, z - 1));
    }
    private boolean thinBeside(int x, int y, int z) {
        for (int v = y; v >= y - 3; v--) {
            int h = g.stand16(x, v, z);
            if (h >= 0) return Nav.thinFloor(g.get(x, h > 0 ? v : v - 1, z));
        }
        return false;
    }

    /** (MCB_HIGHSTEP) The column whose floor holds the body: its own, or where that has none the nearest one it reaches into that has. */
    private int[] heldBy(int cx, int cz) {
        int y = cy();
        int[] at = {cx, cz};
        if (g.stand16(cx, y, cz) >= 0) return at;
        double best = 0.8;
        for (int z = cz - 1; z <= cz + 1; z++) for (int x = cx - 1; x <= cx + 1; x++) {
            double d = Math.max(Math.abs(c.x() - x - 0.5), Math.abs(c.z() - z - 0.5));
            if (d < best && g.stand16(x, y, z) >= 0) { best = d; at = new int[] {x, z}; }
        }
        return at;
    }

    private static final float[] WHOLE = {0, 0, 0, 1, 1, 1}, NO_FLOOR = {};
    private float[] floorOf(int x, int y, int z) {
        int h = g.stand16(x, y, z);
        if (h < 0) return NO_FLOOR;
        int s = g.get(x, h > 0 ? y : y - 1, z);
        return StateInfo.scaffolding[s] ? WHOLE : StateInfo.outline[s];
    }
    private static boolean restsOn(float[] f, float x, float z) {
        for (int k = 0; k + 5 < f.length; k += 6) if (f[k] < x + 0.299f && f[k + 3] > x - 0.299f && f[k + 2] < z + 0.299f && f[k + 5] > z - 0.299f) return true;
        return false;
    }
    /** (MCB_HIGHSTEP) Does the body stand on a thin top with a harmful drop beside it? */
    private boolean onThinHeight() {
        int y = cy();
        int[] at = heldBy(cx(), cz());
        int h = g.stand16(at[0], y, at[1]);
        return h >= 0 && Nav.thinFloor(g.get(at[0], h > 0 ? y : y - 1, at[1])) && dropBeside(at[0], y, at[1]);
    }
    /** (MCB_HIGHSTEP) On the straight way from cell (ax,y,az) to its neighbour (bx,y,bz): is there a place where the body rests on neither floor? */
    private boolean gapBetween(int ax, int az, int bx, int y, int bz) {
        if (Math.abs(bx - ax) + Math.abs(bz - az) != 1) return false;
        float[] a = floorOf(ax, y, az), b = floorOf(bx, y, bz);
        if (a.length == 0 || b.length == 0) return false;
        float dx = bx - ax, dz = bz - az;
        for (int k = 0; k <= 16; k++) {
            float u = k / 16f, x = 0.5f + dx * u, z = 0.5f + dz * u;
            if (!restsOn(a, x, z) && !restsOn(b, x - dx, z - dz)) return true;
        }
        return false;
    }

    /** (MCB_HIGHSTEP) Is the head stopped less than a third of a block above it, over any part of the body? */
    private boolean lowCeiling() {
        double x = c.x(), z = c.z(), top = c.y() + 1.8;
        for (int bz = (int) Math.floor(z - 0.299); bz <= (int) Math.floor(z + 0.299); bz++) for (int bx = (int) Math.floor(x - 0.299); bx <= (int) Math.floor(x + 0.299); bx++)
            for (int by = (int) Math.floor(top); by <= (int) Math.floor(top + 0.35); by++) {
                int s = g.get(bx, by, bz);
                if (StateInfo.scaffolding[s] || StateInfo.walkThrough[s]) continue;
                float[] b = StateInfo.outline[s];
                float rx = (float) (x - bx), rz = (float) (z - bz);
                for (int k = 0; k + 5 < b.length; k += 6) {
                    double lo = by + (double) b[k + 1];
                    if (lo >= top - 1e-6 && lo < top + 0.35 && b[k] < rx + 0.299f && b[k + 3] > rx - 0.299f && b[k + 2] < rz + 0.299f && b[k + 5] > rz - 0.299f) return true;
                }
            }
        return false;
    }

    private boolean follow0(int[] path, int from, int n) {
        c.note("follow");
        int i = from;
        int pi = -1; long pt = ticks;
        failedStep = -1;
        int stuck = 0;
        double lastX = c.x(), lastZ = c.z(), lastY = c.y();
        // (less walking: Strides, off unless asked for)
        boolean straight = Strides.STRAIGHT, easy = easyStop && path.length == n * 3, hurts = rules.fallDamage, running = false;   // (running: in the air from a jump on the run)
        int aimed = -1, hits = lavaHits;
        double near = Double.POSITIVE_INFINITY; long nearAt = ticks;   // (MCB_STEPSTUCK) how near the body has come to the cell it heads for, and when it last came nearer
        int budget = 40 + 30 * (n - from);
        for (int k = Math.max(from, 1); k < n; k++) budget += 9 * Math.max(0, path[k * 3 - 2] - path[k * 3 + 1]); // falling takes time (more so past ladders or vines)
        c.holdAttack(false);
        if (!waitForPieces(path, from, n)) return false;
        boolean thinWalk = THIN_WALK && hurts && Strides.SURESTEP;
        int backs = 0;
        while (i < n) {
            // (survival3, MCB_FIGHT) a hostile mob in reach on the way: fight it off where the bot stands, then walk on
            if (FIGHT_HOOK && fightHook()) { long ft = lastFightTicks; budget += (int) ft + 20; stuck = 0; near = Double.POSITIVE_INFINITY; lastX = c.x(); lastZ = c.z(); lastY = c.y(); continue; }
            // (MCB_STRAIGHT) the farthest cell of the route that is straight ahead over open floor
            if (straight && aimed != i && c.onGround()) aimed = i = Strides.straightTo(g, c.x(), c.y(), c.z(), cx(), cy(), cz(), path, i, n, hurts);
            // (MCB_RUNJUMP) a step down on the way straight on: over the cell in the air the bot heads for the next one already, not back to the middle of this one
            if (Strides.RUNJUMP && i > from && i + 1 < n && !c.onGround() && cx() == path[i * 3] && cz() == path[i * 3 + 2] && Strides.runsOnDown(g, c.y(), path, i, hurts)) { i++; continue; }
            int wx = path[i * 3], wy = path[i * 3 + 1], wz = path[i * 3 + 2];
            boolean last = i == n - 1;
            double tx = wx + 0.5, tz = wz + 0.5;
            double dx = tx - c.x(), dz = tz - c.z();
            double dist = Math.sqrt(dx * dx + dz * dz);
            double feet = feetOf(wx, wy, wz);
            failedStep = i;
            if (i != pi) {
                if (pi >= 0) { int kd = pi == n - 1 ? 3 : kindOf(path, pi); stepTicks[kd] += ticks - pt; stepCount[kd]++; }
                pi = i; pt = ticks; near = Double.POSITIVE_INFINITY;
            }
            if (Double.isNaN(feet)) { c.releaseKeys(); return false; }
            boolean atHeight = c.onGround() && Math.abs(c.y() - feet) < 0.02;
            if (atHeight && cx() == wx && cz() == wz && (last && !(easy && !onTower() && !(hurts && Strides.edgeNear(g, wx + 0.5, wy, wz + 0.5, 1))) ? dist < 0.18 && still(0.03) : dist < 0.38)) { i++; continue; }
            if (--budget < 0) { c.releaseKeys(); return false; }
            // (MCB_PIECEHOLD) what it stood on has gone, and it stands a block or more below its way: the way is over. (It went on towards the next cell, over the edge of the block it had
            // come down on: 48 blocks, 57eb2674)
            if (PIECE_HOLD && Strides.SURESTEP && hurts && c.onGround() && i > 0 && c.y() < Math.min(wy, path[i * 3 - 2]) - 0.9) { c.releaseKeys(); return false; }
            // (MCB_SURESTEP) one up from inside scaffolding: a jump only climbs there, some 0.1 a tick, and on the run it was out of the piece before it was up. First to the top of it, then across
            if (Strides.SURESTEP && hurts && c.onGround() && dist < 1.25 && feet - c.y() > 0.6 && i > 0 && wy == cy() + 1 && !(cx() == wx && cz() == wz) && onRungs(true)) {
                sureSteps++;
                if (!climb(cx(), wy, cz())) return false;
                stuck = 0; lastX = c.x(); lastZ = c.z(); lastY = c.y();
                continue;
            }
            // (MCB_THINWALK) up or down onto a thin top - a pane, bars, a fence
            boolean thinTo = thinWalk && i > 0 && wy != path[i * 3 - 2] && Nav.thinFloor(g.get(wx, wy - 1, wz));
            // (MCB_PIECEHOLD) onto the tray of a hanging piece it has to come from the side: where the body reaches into that cell already (it climbed up beside it), the tray is no floor to it,
            // and it falls through. Back first
            if (PIECE_HOLD && Strides.SURESTEP && hurts && c.onGround() && feet - c.y() >= 0.05 && feet - c.y() < 0.2 && !(cx() == wx && cz() == wz) && StateInfo.scaffolding[g.get(wx, wy, wz)]
                && Math.abs(c.x() - tx) < 0.8 && Math.abs(c.z() - tz) < 0.8 && backs < 5) {
                backs++;
                sureSteps++;
                int[] own = HIGHSTEP ? heldBy(cx(), cz()) : new int[] {cx(), cz()};
                middle(own[0], own[1]);
                stuck = 0; lastX = c.x(); lastZ = c.z(); lastY = c.y();
                continue;
            }
            boolean fwd = true, jump = false, sneak = false;
            double rise = feet - c.y();
            if (Strides.STEPSTUCK) {
                double far = dist + Math.abs(rise);
                if (far < near - 0.05) { near = far; nearAt = ticks; }
                else if (ticks - nearAt > Strides.STEP_STUCK) { stepStuck++; c.releaseKeys(); return false; }
            }
            boolean wet = wet();
            // (MCB_WATERMOVE) deeper than 0.4 there is no jump off the ground: the key is held, the body rises in the water, and
            // against the bank the game lifts it over an edge one up
            if (wet && !(c.onGround() && water.depth <= WaterSteer.JUMP_DEPTH)) {
                if (rise > 0.05 && dist < 1.6) jump = true;
                else if (last && dist < 0.12) fwd = false;
            } else if (c.onGround()) {
                if (rise > 0.6) {
                    if (dist < 1.25) jump = true;
                } else if (last && rise > -0.6) {
                    double coast = hspeed() * 2.2;
                    if (dist <= coast + 0.02) fwd = false;
                    else if (dist < 0.45 && !wet && !onTower()) sneak = true; // fine approach (sneaking on scaffolding means sinking into it)
                }
            } else if (Strides.SURESTEP && hurts && rise > 0.05 && i > 0 && wy > path[i * 3 - 2] && onRungs(false)) { jump = true; sureSteps++; }   // (a jump begun on a ladder or a vine only climbs: the key let go, it ends half a block up)
            // (survival3) MCB_HOTFLOOR: over magma the walk sneaks (a sneaking player takes no harm from magma)
            if (HOT_WALK && c.onGround() && !jump && (StateInfo.hot[g.get(cx(), cy() - 1, cz())] || StateInfo.hot[g.get(wx, wy - 1, wz)]) && !onTower()) { sneak = true; hotSneaks++; }
            // (MCB_SURESTEP) a step down with a harmful drop behind it is not taken at a run: over a ledge one block wide the body is gone
            if (Strides.SURESTEP && hurts && fwd && !jump && !wet && c.onGround() && dist < 1.6 && hspeed() > 0.09 && Strides.ontoLedge(g, path, i)) { fwd = false; sureSteps++; }
            // (MCB_THINWALK: and onto a thin top on which the way turns or climbs it does not run: braked only there, it slid off a pane's edge, 33 down, fbaaa74e)
            if (thinWalk && !wet && !jump && c.onGround() && i > 0 && i + 1 < n && dist < 1.6 && hspeed() > 0.1 && Nav.thinFloor(g.get(wx, wy - 1, wz))
                && (path[i * 3 + 4] != wy || path[i * 3 + 3] - wx != wx - path[i * 3 - 3] || path[i * 3 + 5] - wz != wz - path[i * 3 - 1]) && dropBeside(wx, wy, wz)) fwd = false;
            if (thinTo && !wet && !onRungs(true) && !onRungs(false)) {
                if (c.onGround()) {
                    // (off the ledge or into the jump at a walk's half)
                    if (dist < 1.6 && Math.abs(rise) > 0.1 && hspeed() > 0.055) fwd = jump = false;
                } else {
                    double[] o = landsOff(tx, feet, tz);
                    dx = o[0]; dz = o[1];
                    fwd = Math.sqrt(dx * dx + dz * dz) > 0.04;
                }
            }
            // MCB_HIGHSTEP: and no jump at a run up to a cell with a harmful drop beside it: the run carries the body over the far side (e3395b99: onto a hanging piece, 64 down)
            else if (HIGHSTEP && Strides.SURESTEP && hurts && jump && !wet && c.onGround() && i > 0 && dist > 0.8 && hspeed() > 0.12 && dropBeside(wx, wy, wz)) { fwd = jump = false; highSteps++; }
            // MCB_AIRSTEER: any step up or down with a harmful drop beside the cell it lands in is steered by where the body will come down. Held towards the middle of the cell the key was let
            // go when the body had passed it already: from the top of a gate over a column 3 lower, and 24 more down (7720be21).
            else if (AIR_STEER && Strides.SURESTEP && hurts && !wet && !c.onGround() && i > 0 && dist < 1.6 && !onRungs(true) && !onRungs(false) && c.y() > feet - 1.3 && dropBeside(wx, wy, wz)) {
                double[] o = landsOff(tx, feet, tz);
                dx = o[0]; dz = o[1];
                fwd = Math.sqrt(dx * dx + dz * dz) > 0.04;
            }
            // MCB_HIGHSTEP: from one thin top to the next, with a gap between them that the feet do not span: a jump from the near edge. At a walk it sank into the gap, against the side of the next
            // one and down (ca90290b: from a pane to a candle, 33 down)
            if (HIGHSTEP && Strides.SURESTEP && hurts && !jump && !wet && i > 0 && c.onGround() && wy == path[i * 3 - 2] && rise >= -0.1 && rise <= 0.6 && dist >= 0.4 && dist < 1.3
                && !onRungs(true) && !onRungs(false) && dropBeside(wx, wy, wz) && gapBetween(path[i * 3 - 3], path[i * 3 - 1], wx, wy, wz)) {
                // (what it does in one more tick counts: at a run it was over the edge before the key for the jump was down, ca90290b, 35 down)
                if (dist > 0.7 + hspeed() && stuck < 2) fwd = hspeed() < 0.1; else { fwd = true; jump = true; }
            }
            // MCB_HIGHSTEP: the jump up to a cell with a harmful drop beside it
            if (HIGHSTEP && Strides.SURESTEP && hurts && jump && rise > 0.6 && !wet && i > 0 && c.onGround() && !onRungs(true) && !onRungs(false) && dropBeside(wx, wy, wz)) {
                // not where the head is stopped at once: it went on forward under the ceiling and off the edge (bd08c394, 130 down)
                if (lowCeiling()) { highSteps++; c.releaseKeys(); return false; }
                // onto a thin top: first to the near edge of what it stands on. From the middle of a candle the jump came down short of the next one (ca90290b, 34 down). (stuck: against something)
                if (thinTo && dist > 0.7 + hspeed() && stuck < 2) { jump = false; fwd = hspeed() < 0.055; }
            }
            // MCB_HIGHSTEP: on a thin top with a harmful drop beside it the walk sneaks: the game keeps a sneaking player on it (ca90290b: off panes and candles five ways, 26 to 47 down)
            if (HIGHSTEP && Strides.SURESTEP && hurts && !jump && !wet && c.onGround() && rise > -0.1 && !onRungs(true) && !onRungs(false) && onThinHeight()) sneak = true;
            // sprint along straight, level stretches (and stop sprinting well before the end or a turn)
            boolean sprint = false;
            if (c.onGround()) running = false;
            if (straight && fwd && !sneak && !jump && !wet && (c.onGround() && dist > 2.5 || running) && fedToRun()) sprint = true;   // (so far ahead only where the floor is open)
            else if (fwd && !sneak && !jump && !wet && c.onGround() && i + 3 < n) {
                sprint = true;
                int ddx = path[(i + 1) * 3] - wx, ddz = path[(i + 1) * 3 + 2] - wz;
                for (int k = i; k < i + 3 && sprint; k++) {
                    if (path[(k + 1) * 3 + 1] != wy || path[(k + 1) * 3] - path[k * 3] != ddx || path[(k + 1) * 3 + 2] - path[k * 3 + 2] != ddz) sprint = false;
                }
                // only when already heading that way (not while turning into the stretch)
                if (sprint && (Math.abs(dx) > 0.3 && ddx == 0 || Math.abs(dz) > 0.3 && ddz == 0)) sprint = false;
            }
            // (MCB_WALKPLACE) a block put down on the way: the look is the click's, the keys go where the walk goes
            WalkClick ck = Strides.WALKPLACE && !jump && !sneak && !wet && c.onGround() ? walkClick(path, i, tx, tz) : null;
            if (ck != null) {
                hold(ck.item, false);
                int k = fwd ? Strides.keysFor(ck.yaw, dx, dz) : 0;
                c.look(ck.yaw, ck.pitch);
                if (ck.hit != null) c.forceHit(ck.hit);
                c.keys((k & Strides.FORWARD) != 0, (k & Strides.BACK) != 0, (k & Strides.LEFT) != 0, (k & Strides.RIGHT) != 0, false, false, sprint && (k & Strides.FORWARD) != 0);
                c.clickUse();
            } else {
                // (MCB_RUNJUMP) on a long open stretch it jumps as it sprints, as players do: a jump carries it some 4 blocks
                if (straight && Strides.RUNJUMP && sprint && c.onGround() && dist > 6 && aimed == i && Strides.runsTowards(c.velocity().x, c.velocity().z, dx, dz)
                    && Strides.jumpFloor(g, c.x(), cy(), c.z(), dx, dz, hurts)) { jump = running = true; runJumps++; }
                c.look(yawTo(dx, dz), c.pitch());
                c.keys(fwd, false, false, false, jump, sneak, sprint);
            }
            tick();
            if (lavaHits != hits) { c.releaseKeys(); return false; }   // (MCB_LAVAOUT: moved out of lava on the way, and not back into it by the old route)
            if (ck != null) walkClicked(ck);
            double moved = Math.abs(c.x() - lastX) + Math.abs(c.z() - lastZ) + Math.abs(c.y() - lastY);
            if (moved < 1e-4) { if (++stuck > 25) { c.releaseKeys(); return false; } } else stuck = 0;
            lastX = c.x(); lastZ = c.z(); lastY = c.y();
            // fell somewhere we did not mean to go? Out of a jump's reach of the cell also right below it, and also when the
            // cell before has no floor any more (that is why the bot fell; its height is NaN then)
            double was = feetOf(path[Math.max(0, i - 1) * 3], path[Math.max(0, i - 1) * 3 + 1], path[Math.max(0, i - 1) * 3 + 2]);
            if (c.onGround() && (feet - c.y() > JUMP_MAX ? !(c.y() >= was - 0.6) : c.y() < Math.min(feet, was) - 0.6 && !(cx() == wx && cz() == wz))) { c.releaseKeys(); return false; }
        }
        if (pi >= 0) { int kd = pi == n - 1 ? 3 : kindOf(path, pi); stepTicks[kd] += ticks - pt; stepCount[kd]++; }
        c.releaseKeys();
        return true;
    }

    /** (MCB_WALKPLACE) One click on the way: the cell, the item, the look, and the face to click where the look alone does not say it. */
    protected record WalkClick(int cell, int x, int y, int z, int item, float yaw, float pitch, mcb.game.Hit hit) { }
    /** (MCB_WALKPLACE) What can be put down in this tick of a walk along path, on the way to step i at (tx,tz); null: nothing (LessWalking). */
    protected WalkClick walkClick(int[] path, int i, double tx, double tz) { return null; }
    /** (MCB_WALKPLACE) The tick with that click is over. */
    protected void walkClicked(WalkClick k) { }
    /** (MCB_WALKPLACE) The walk under way may end without standing still (Moves.goTo). */
    boolean easyStop;
    /** (hunger) The new sprints and jumps on the run may cost what they cost (LessWalking). */
    protected boolean fedToRun() { return true; }
    /** (MCB_SURESTEP) ticks in which a step was made safe */
    public long sureSteps;
    /** (MCB_STEPSTUCK) steps given up because the body came no nearer */
    public int stepStuck;
    /** (MCB_LAVAOUT) Times {@link LavaOut} took the body over. */
    int lavaHits;
    /** The feet are inside scaffolding; or (false) in something else to climb. */
    private boolean onRungs(boolean scaffolding) { int s = g.get(cx(), cy(), cz()); return StateInfo.scaffolding[s] ? scaffolding : !scaffolding && StateInfo.climbable[s]; }
    /** (MCB_RUNJUMP) jumps on the run */
    public long runJumps;

    /** (survival3) MCB_FIGHT: set by Builder; fightHook() fights off hostile mobs in reach at safe points (each tick of a
     *  walk, before a block is broken, before each cell, at route searches) and returns true if it did (lastFightTicks). */
    public static final boolean FIGHT_HOOK = Sw.env("MCB_FIGHT") != null;
    protected boolean fightHook() { return false; }
    /** Where the fight checks of the place / break paths may run: on the ground (Builder: MCB_FIGHTWATER adds water). */
    protected boolean fightFooting() { return c.onGround(); }
    static final boolean HOT_WALK = Sw.env("MCB_HOTFLOOR") != null;
    public long hotSneaks;
    protected long lastFightTicks;

    private static int kindOf(int[] path, int i) {
        if (i < 1) return 0;
        int d = path[i * 3 + 1] - path[i * 3 - 2];
        return d > 0 ? 1 : d < 0 ? 2 : 0;
    }

    /** True if what carries the bot is (or may be) a scaffolding block: sneaking would make it sink. */
    public boolean onTower() {
        int y = (int) Math.floor(c.y() - 0.02);
        double px = c.x(), pz = c.z();
        for (int k = 0; k < 4; k++) {
            int x = (int) Math.floor(px + ((k & 1) == 0 ? -0.3 : 0.3)), z = (int) Math.floor(pz + ((k & 2) == 0 ? -0.3 : 0.3));
            if (g.isTower(x, y, z)) return true;
        }
        return false;
    }

    /** Shuffles to the middle of column (x,z) so that the body does not overlap (and rest on) anything beside it. */
    public boolean middle(int x, int z) {
        for (int n = 0; n < 40; n++) {
            double dx = x + 0.5 - c.x(), dz = z + 0.5 - c.z();
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist < 0.12 && still(0.01)) { c.releaseKeys(); return true; }
            c.look(yawTo(dx, dz), c.pitch());
            c.keys(dist > hspeed() * 2.2 + 0.05, false, false, false, false, false, false);
            tick();
        }
        c.releaseKeys();
        return Math.abs(x + 0.5 - c.x()) < 0.2 && Math.abs(z + 0.5 - c.z()) < 0.2;
    }

    /** Inside a scaffolding column at (x,z): rise (jump held) until the feet are at level toY, on top of the block below it.
     *  ({@link Rules#timedClimb}) The jump is let go at a tick chosen so that the hop out of the top does not end a hair above the top
     *  of the column: a player that comes to rest there one tick before it lands (airborne, within a thousandth of a
     *  block of the surface) is set back by the server. The vanilla climbing physics are simulated for that. */
    public boolean climb(int x, int toY, int z) {
        c.note("climb>" + toY);
        c.holdAttack(false);
        int budget = 30 + 12 * Math.max(0, toY - cy());
        for (int n = 0; n < budget && c.y() < toY; n++) {
            double dx = x + 0.5 - c.x(), dz = z + 0.5 - c.z();
            boolean drift = dx * dx + dz * dz > 0.01;
            if (drift) c.look(yawTo(dx, dz), c.pitch());
            boolean jump = true;
            if (rules.timedClimb && !nearTouch(c.y(), c.velocity().y, c.onGround(), false, toY) && nearTouch(c.y(), c.velocity().y, c.onGround(), true, toY)) { jump = false; climbGaps++; }
            c.keys(drift, false, false, false, jump, false, false);
            tick();
        }
        c.releaseKeys();
        for (int n = 0; n < 30 && !(c.onGround() && still(0.003)); n++) tick();
        // MCB_HIGHSTEP: carried past the middle on the way out of the top: back, while the feet are still held (ca90290b, 47 down)
        if (HIGHSTEP && rules.fallDamage && c.onGround() && (cx() != x || cz() != z) && Math.abs(c.y() - toY) < 0.2 && Math.abs(c.x() - x - 0.5) < 0.8 && Math.abs(c.z() - z - 0.5) < 0.8) middle(x, z);
        return c.onGround() && cy() == toY && cx() == x && cz() == z;
    }

    public long climbGaps;

    /**
     * Vanilla vertical motion in a scaffolding column whose cells below toY are climbable: from feet y, velocity v, with
     * jump held this tick if {@code jumpNow} and afterwards while the feet are below toY (the climb() policy). True if the
     * way out of the top ends a tick airborne within 0.002 of the top (a near touch), or does not get out within 80 ticks
     * (then holding is worse only if the other choice is clean - see the caller).
     */
    static boolean nearTouch(double y, double v, boolean ground, boolean jumpNow, int toY) {
        final double G = 0.08, D = 0.98F;
        boolean first = true;
        for (int t = 0; t < 80; t++) {
            boolean climbable = Math.floor(y) < toY;
            boolean jump = first ? jumpNow : y < toY;
            first = false;
            double move;
            if (ground && jump) { move = 0.42F; ground = false; }
            else move = climbable ? Math.max(v, -0.15) : v;
            if (ground && move < 0) move = 0;
            double ny = y + move;
            if (!climbable && move < 0 && ny <= toY) {
                // lands on the top of the column this tick; the tick before it ended at y
                return y - toY > 0 && y - toY < 0.002;
            }
            if (climbable && ny < toY - 1 + 1e-9 && move < 0) return false;   // (slid back to the floor inside: no landing on top)
            y = ny;
            v = ((jump && climbable) ? 0.2 : move) - G;
            v *= D;
        }
        return false;
    }

    /** On or inside a scaffolding column at (x,z): sink (sneak held) until the feet are at level toY. */
    public boolean descend(int x, int toY, int z) {
        c.note("descend>" + toY);
        c.holdAttack(false);
        int budget = 30 + 10 * Math.max(0, cy() - toY);
        c.keys(false, false, false, false, false, true, false);
        for (int n = 0; n < budget && c.y() > toY + 0.155; n++) tick();
        c.releaseKeys();
        for (int n = 0; n < 30 && !(c.onGround() && still(0.003)); n++) tick();
        return c.onGround() && cy() == toY && cx() == x && cz() == z;
    }

    /** Lets the body come to rest (on the ground, not sliding). */
    public void settle() {
        // (SWIM) in water: come up to the surface (jump held) instead of sinking to the bottom
        // (but not in a shaft the surface leads nowhere from, and where the head is in air at the bottom: {@link #sinksOut})
        if (Grid.SWIM && inWaterCell()) {
            if (!Grid.WATERMOVE || !sinksOut()) { surface(); return; }
            sinkDown();
            return;
        }
        // (a bot sneaking at an edge keeps sneaking: letting go would drop it off)
        if (holdSneak) c.keys(false, false, false, false, false, true, false); else c.releaseKeys();
        long t0 = ticks;
        for (int i = 0; i < 40 && !(c.onGround() && still(0.003)); i++) tick();
        settleTicks += ticks - t0;
    }
    /** (SWIM) Feet or eyes in a water cell and not standing. */
    boolean inWaterCell() {
        if (c.onGround()) return false;
        int x = cx(), z = cz();
        return mcb.build.StateInfo.water[g.get(x, cy(), z)] || mcb.build.StateInfo.water[g.get(x, (int) Math.floor(c.eye().y), z)];
    }
    /** (MCB_WATERMOVE) Cells of a pool looked at for a way out; a larger one is a lake, there the bot comes up. */
    static final int POOL = 64;
    /** (MCB_WATERMOVE) At the surface of a pool no swim move leads out of, while a body that sinks comes to stand with its head in air:
     *  849d57ac, a shaft two cells wide with a layer of water held up by signs. Kept up at the surface for every way it asked for, the
     *  bot stayed there for 246,000 ticks; at the bottom it has the door. */
    boolean sinksOut() {
        int x = cx(), z = cz(), y = cy();
        // where a body sinks to from here, and what its eyes are in there
        int f = y, dry = 0;   // dry: cells fallen through since the last water, which takes a fall away
        for (;; f--) {
            int in = g.get(x, f, z);
            if (hurtsToEnter(in)) return false;
            dry = mcb.build.StateInfo.water[in] ? 0 : dry + 1;
            if (f <= g.y0) return false;
            if (!mcb.build.StateInfo.noCollision[g.get(x, f - 1, z)]) break;
        }
        int floor = g.get(x, f - 1, z);
        if (hurtsToEnter(floor) || mcb.build.StateInfo.water[g.get(x, f + 1, z)]) return false;
        // no deeper through air than a fall that does not hurt: 3 blocks (a floor lower than a full block counts too)
        if (rules.fallDamage && dry * 16 + Math.max(0, 16 - mcb.build.StateInfo.colTop[floor]) > 48 && dry > 0) return false;
        // the surface it floats at: this cell, or the one below when it bobs out of the water
        int top = g.swimCell(x, y, z) ? y : g.swimCell(x, y - 1, z) ? y - 1 : Integer.MIN_VALUE;
        if (top == Integer.MIN_VALUE) return false;
        return !leadsOut(x, top, z, false);
    }
    /** Does a swim move (Nav.swimMoves) lead out of the pool whose surface is in (x,top,z)? A pool of more than {@link #POOL} cells is a lake: yes.
     *  @param lift a bank one up counts only where the water lifts the body over it ({@link WaterSteer#swimsOut}), as in the search */
    boolean leadsOut(int x, int top, int z, boolean lift) {
        int[] qx = new int[POOL], qz = new int[POOL];
        int n = 1;
        qx[0] = x; qz[0] = z;
        for (int k = 0; k < n; k++) for (int d = 0; d < 4; d++) {
            int nx = qx[k] + BuildState.DXH[d], nz = qz[k] + BuildState.DZH[d];
            if (!g.in(nx, top, nz)) return true;
            if (g.swimCell(nx, top, nz)) {
                boolean had = false;
                for (int j = 0; j < n && !had; j++) had = qx[j] == nx && qz[j] == nz;
                if (had) continue;
                if (n == POOL) return true;
                qx[n] = nx; qz[n++] = nz;
            } else if (g.stand16(nx, top, nz) >= 0 && g.stand16(nx, top, nz) <= 9 || (!lift || WaterSteer.swimsOut(g.get(qx[k], top, qz[k]))) && g.stand16(nx, top + 1, nz) == 0 && g.passable(qx[k], top + 2, qz[k])) return true;   // (a way out: Nav.swimMoves)
        }
        return false;
    }
    /** Fire, a lit campfire, a cactus ... (StateInfo.hazard), magma (hot), lava, and powder snow, which is in that table only with MCB_SNOWGUARD. */
    static boolean hurtsToEnter(int s) {
        String n = mcb.build.StateInfo.blockName[s];
        return mcb.build.StateInfo.hazard[s] || mcb.build.StateInfo.hot[s] || mcb.build.StateInfo.lava[s] || n != null && n.endsWith("powder_snow");
    }
    /** (MCB_WATERMOVE) times {@link #settle} let the body sink there */
    public long shaftSinks;
    /** (MCB_WATERMOVE) Down to the floor: no key, and not held at the surface by {@link WaterSteer} (about 40 ticks a block). */
    void sinkDown() {
        shaftSinks++;
        long t0 = ticks;
        int from = cy();
        c.releaseKeys();
        water.sink = true;
        try { for (int i = 0; i < 240 && !(c.onGround() && still(0.003)) && !c.dead(); i++) tick(); } finally { water.sink = false; }
        settleTicks += ticks - t0;
        if (verbose) System.out.println("[t" + ticks + "] water: no way out at the surface, sank from " + from + " to " + cy() + (c.onGround() ? ", stands" : ", does not stand"));
    }
    /** (SWIM) Hold jump until the body floats in a surface cell (Grid.swimCell) or stands; at most 80 ticks. */
    void surface() {
        long t0 = ticks;
        int stood = 0;
        for (int i = 0; i < 80 && !c.dead(); i++) {
            if (c.onGround() && hspeed() < 0.003) break;
            if (g.swimCell(cx(), cy(), cz()) && c.velocity().y > -0.05 && c.velocity().y < 0.08 && i > 3) break;
            // water to stand in: with jump held the body never came down, so neither test above was ever met, and every way asked for
            // cost 80 ticks and left it afloat (54de4e52 start 4: 400,000 ticks). It lands; in a current it may never be still: 10 ticks do
            boolean wade = g.wadeCell(cx(), cy(), cz());
            if (wade && c.onGround() && ++stood > 10) break;
            c.keys(false, false, false, false, !wade, false, false);
            tick();
        }
        c.releaseKeys();
        surfaceTicks += ticks - t0;
    }
    public long surfaceTicks;
    /** (experiment onmove) ticks spent in settle() waiting to stand still */
    public long settleTicks;

    /** Set while the bot leans out over an edge. */
    protected boolean holdSneak;

    // ------------------------------------------------------------------ items
    public int count(int item) {
        int n = c.count(item);
        return CATCH && item == ItemInfo.SCAFFOLDING && rules.fallDamage ? Math.max(0, n - CATCH_RESERVE) : n;
    }
    /** MCB_CATCH_RESERVE=n (default 2, with MCB_CATCH, where falls hurt): the last n scaffolding pieces the bot carries
     *  are kept for the catch: the planner's counts leave them out and {@link #hold} does not take them up. In the
     *  client env the 64 pieces are often all out in columns and walkways, and the catch had nothing to place. */
    public long catchKept, catchLate;
    static final int CATCH_RESERVE = Integer.parseInt(Sw.env("MCB_CATCH_RESERVE") == null ? "2" : Sw.env("MCB_CATCH_RESERVE"));

    public int freeSlots() {
        int n = 0;
        for (int i = 0; i < 36; i++) if (c.inventorySlot(i).isEmpty()) n++;
        return n;
    }

    private int hotbarUse = 0;
    private final long[] hotbarStamp = new long[9];

    /** One of the nine slots a number key reaches holds the item. */
    boolean inHotbar(int item) {
        for (int k = 0; k < 9; k++) if (!c.inventorySlot(k).isEmpty() && c.inventorySlot(k).getItem() == item) return true;
        return false;
    }

    /** Makes the main hand hold the item (number key, or a swap in the inventory screen). False if the bot has none. */
    public boolean hold(int item) { return hold(item, true); }

    /**
     * @param mayOpenInventory false while sneaking at an edge: opening the inventory screen lets go of every key,
     *                         sneak included, and the player would drop off
     */
    public boolean hold(int item, boolean mayOpenInventory) {
        if (CATCH && item == ItemInfo.SCAFFOLDING && rules.fallDamage && count(item) <= 0) return false;   // (the catch's reserve)
        Stack cur = c.inventorySlot(c.selectedSlot());
        if (!cur.isEmpty() && cur.getItem() == item) {
            hotbarStamp[c.selectedSlot()] = ++hotbarUse;
            c.selectSlot(c.selectedSlot());   // cancels a slot change asked for earlier that has not taken effect yet
            return true;
        }
        for (int i = 0; i < 9; i++) {
            Stack s = c.inventorySlot(i);
            if (!s.isEmpty() && s.getItem() == item) { c.selectSlot(i); hotbarStamp[i] = ++hotbarUse; tickSelect(); return true; }
        }
        if (!mayOpenInventory) return false;
        for (int i = 9; i < 36; i++) {
            Stack s = c.inventorySlot(i);
            if (!s.isEmpty() && s.getItem() == item) return swapToHand(i);
        }
        return false;
    }

    /** Main inventory slot i (9..35) into the least recently used hotbar slot, and that slot into the hand. */
    private boolean swapToHand(int i) {
        int item = c.inventorySlot(i).getItem();
        Stack now = c.inventorySlot(swapIn(i));   // (the slot change itself takes effect with the next tick)
        return !now.isEmpty() && now.getItem() == item;
    }

    /** Main inventory slot i (9..35) into the least recently used hotbar slot (an empty one first; the player's own tools
     *  only when nothing else is left), through the inventory screen, and that hotbar slot selected; returns it. */
    private int swapIn(int i) {
        int best = 0;
        long bestStamp = Long.MAX_VALUE;
        for (int h = 0; h < 9; h++) {
            long st = c.inventorySlot(h).isEmpty() ? -1 : hotbarStamp[h] + (c.ownTool(h) ? 1L << 40 : 0);
            if (st < bestStamp) { bestStamp = st; best = h; }
        }
        c.releaseKeys();
        inventoryOpenByMe = true;
        c.openInventory(); tick();
        c.clickSlot(i, best, SlotClick.SWAP); tick();   // inventory screen: main slots keep their index 9..35
        c.closeScreen(); tick();
        inventoryOpenByMe = false;
        c.selectSlot(best); hotbarStamp[best] = ++hotbarUse; tickSelect();
        return best;
    }

    /** (TOOLSCAN-1) Makes the main hand hold what inventory slot i (0..35) holds: its number key, or a swap into the
     *  hotbar (only when mayOpenInventory). False if the slot is empty or the swap is not allowed. */
    public boolean holdSlot(int i, boolean mayOpenInventory) {
        Stack want = c.inventorySlot(i);
        if (want.isEmpty()) return false;
        if (i == c.selectedSlot()) { hotbarStamp[i] = ++hotbarUse; c.selectSlot(i); return true; }
        if (i < 9) { c.selectSlot(i); hotbarStamp[i] = ++hotbarUse; tickSelect(); return true; }
        if (!mayOpenInventory) return false;
        int best = swapIn(i);
        Stack now = c.inventorySlot(best);
        return !now.isEmpty() && now.getItem() == want.getItem();
    }

    /** The slot change takes effect at the start of the next client tick, before that tick's clicks; nothing to wait for. */
    private void tickSelect() { }

    /** The item in the main hand, or ItemInfo.NONE. */
    public int heldItem() { Stack s = c.inventorySlot(c.selectedSlot()); return s.isEmpty() ? ItemInfo.NONE : s.getItem(); }

    // ------------------------------------------------------------------ clicking
    /** Result of {@link #findClick}: the neighbour block face to click, the point to aim at and the view angles. */
    public static final class Click {
        public int nx, ny, nz, face;
        public double ax, ay, az;
        public float yaw, pitch;
        /** (cheat ladder) the click goes at the cell itself (air) or through a wall (sight): the hit is forced. */
        public boolean air, forced;
        /** FREE_LOOK: the look sent with the click does not go through the clicked point. */
        public boolean free;
    }

    protected static final int[] DX = {0, 0, 0, 0, -1, 1}, DY = {-1, 1, 0, 0, 0, 0}, DZ = {0, 0, -1, 1, 0, 0};
    protected static final int[] OPP = {1, 0, 3, 2, 5, 4};
    // aim offsets from the face centre: {u, v}; for side faces v is the vertical one
    private static final double[][] FREE = {{0, 0}, {0.3, 0.3}, {-0.3, 0.3}, {0.3, -0.3}, {-0.3, -0.3}, {0.42, 0}, {-0.42, 0}, {0, 0.42}, {0, -0.42}};
    private static final double[][] QUAD = {{0.25, 0.25}, {-0.25, 0.25}, {0.25, -0.25}, {-0.25, -0.25}, {0.4, 0.4}, {-0.4, 0.4}, {0.4, -0.4}, {-0.4, -0.4}, {0.1, 0.25}, {-0.1, 0.25}, {0.1, -0.25}, {-0.1, -0.25}};
    public double reach = Cheat.REACH ? 8.0 : 4.5;
    /** ANYFACE (MCB_ANYFACE=1; scaffold experiment 2026-12-03): the server checks reach to the clicked block, never that
     *  the clicked face can be seen (ServerGamePacketListenerImpl.handleUseItemOn, ServerPlayerGameMode). Any face within
     *  reach whose block can take the click will do - a back face, one behind a wall: the click is sent as a forced hit
     *  (the exact block, face and point), placements and breaks alike. */
    public static final boolean ANYFACE = Sw.env("MCB_ANYFACE") != null;
    public long anyfaceClicks, anyfaceBreaks, anyfaceUses;
    public boolean debugClick;
    /** FREE_LOOK (reach experiment, MCB_FREELOOK; the owner's answer of 2026-12-07: allowed on 9b9t, as Meteor's place
     *  modules with Rotate off): while set, findClick may pair a click on a face in reach with ANY look direction that
     *  gives the wanted state. Set only by Builder.attempt, for a part whose state the look decides, after no stance
     *  gave the click with a real look. Needs ANYFACE (the hit is sent as computed). */
    public boolean freeLook;
    public long freeLookClicks;
    /** AIMX (reach experiment, MCB_AIMX): for blocks that take their state from the click (a placement table), findClick
     *  also tries the four edges of each face at the point nearest the eye. The fixed aim points sit in the middle
     *  of the face's quadrants; a dropper that must face down needs a look steeper than 45 degrees up, which from
     *  beside and below is had only at the top edge of a neighbour's side. */
    public static final boolean AIMX = Sw.env("MCB_AIMX") != null;
    public boolean aimX = AIMX;

    /** GATE_PLACE (see Builder.doCell0): an open fence gate goes in with the facing of its target, not merely along the
     *  right axis - in every placing path (doCell, sweeps, close, inside). */
    /** GATE_PLACE: gate cells for which no such click was found by the end: they go in either way round, as before. */
    final it.unimi.dsi.fastutil.ints.IntOpenHashSet gateLoose = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    /** GATE_PLACE: may the click that gives state st go into cell (x,y,z) on the way to `want`? */
    boolean gateOk(int st, int want, int x, int y, int z) {
        if (!StateInfo.fenceGate[want] || StateInfo.closedGate[want] || !StateInfo.fenceGate[st]) return true;
        int fw = Placing.gateDir(want);
        return fw < 0 || Placing.gateDir(st) == fw || (g.in(x, y, z) && gateLoose.contains(g.idx(x, y, z)));
    }

    /**
     * Finds a way to put the wanted state into cell (x,y,z) by clicking a face of one of its six neighbours, as
     * seen from eye position (ex,ey,ez): the face must point at the cell, lie within reach, be the first thing the
     * line of sight meets, and - when a placement table is given - clicking it at that spot with that view
     * direction must produce the wanted state. faceMask restricts the neighbour directions (bit d).
     */
    public boolean findClick(int x, int y, int z, int want, char[] table, double ex, double ey, double ez, boolean sneak, int faceMask, Click out) {
        int wantCanon = StateInfo.loose[want];
        for (int d = 0; d < 6; d++) {
            if ((faceMask & (1 << d)) == 0) continue;
            int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
            int s = g.get(nx, ny, nz);
            if (debugClick) System.out.println("   click dbg: d=" + d + " neighbour " + StateInfo.name(s) + " replaceable=" + StateInfo.replaceable[s] + " interactive=" + StateInfo.interactive[s] + " boxes=" + Ray.outline(s).length);
            if (s == 0 || StateInfo.replaceable[s]) continue;
            if (StateInfo.interactive[s] && !sneak) continue;
            float[] boxes = Ray.outline(s);
            if (boxes.length == 0) continue;
            int face = OPP[d];
            double[][] offs = table == null ? FREE : QUAD;
            for (int b = 0; b < boxes.length; b += 6) {
                // the face of this box that looks towards the cell: plane coordinate and the rectangle (u, v) it spans
                double plane, u0, u1, v0, v1;
                switch (face) {
                    case 0: plane = ny + boxes[b + 1]; if (!ANYFACE && ey >= plane - 0.02) continue; u0 = boxes[b]; u1 = boxes[b + 3]; v0 = boxes[b + 2]; v1 = boxes[b + 5]; break;
                    case 1: plane = ny + boxes[b + 4]; if (!ANYFACE && ey <= plane + 0.02) continue; u0 = boxes[b]; u1 = boxes[b + 3]; v0 = boxes[b + 2]; v1 = boxes[b + 5]; break;
                    case 2: plane = nz + boxes[b + 2]; if (!ANYFACE && ez >= plane - 0.02) continue; u0 = boxes[b]; u1 = boxes[b + 3]; v0 = boxes[b + 1]; v1 = boxes[b + 4]; break;
                    case 3: plane = nz + boxes[b + 5]; if (!ANYFACE && ez <= plane + 0.02) continue; u0 = boxes[b]; u1 = boxes[b + 3]; v0 = boxes[b + 1]; v1 = boxes[b + 4]; break;
                    case 4: plane = nx + boxes[b]; if (!ANYFACE && ex >= plane - 0.02) continue; u0 = boxes[b + 2]; u1 = boxes[b + 5]; v0 = boxes[b + 1]; v1 = boxes[b + 4]; break;
                    default: plane = nx + boxes[b + 3]; if (!ANYFACE && ex <= plane + 0.02) continue; u0 = boxes[b + 2]; u1 = boxes[b + 5]; v0 = boxes[b + 1]; v1 = boxes[b + 4]; break;
                }
                if (u1 - u0 < 0.05 || v1 - v0 < 0.05) continue;
                for (int oi = ANYFACE ? -1 : 0; oi < offs.length + (aimX && table != null ? 4 : 0); oi++) {
                    // offsets are given for a unit face; keep the aim point inside this (possibly smaller) rectangle
                    // (ANYFACE: first the point of the face nearest the eye - the most reach for the click)
                    double ou, ov;
                    if (oi < 0) { ou = face < 2 ? ex - nx : face < 4 ? ex - nx : ez - nz; ov = face < 2 ? ez - nz : ey - ny; }
                    else if (oi >= offs.length) {
                        // AIMX: the four edges of the face, each at the point nearest the eye (the steepest and the
                        // flattest looks the face allows, and its outermost yaws)
                        int k = oi - offs.length;
                        ou = face < 2 ? ex - nx : face < 4 ? ex - nx : ez - nz; ov = face < 2 ? ez - nz : ey - ny;
                        if (k == 0) ov = 2; else if (k == 1) ov = -1; else if (k == 2) ou = 2; else ou = -1;
                    }
                    else { ou = 0.5 + offs[oi][0]; ov = 0.5 + offs[oi][1]; }
                    double u = Math.max(u0 + 0.02, Math.min(u1 - 0.02, ou)), v = Math.max(v0 + 0.02, Math.min(v1 - 0.02, ov));
                    double ax, ay, az;
                    if (face < 2) { ax = nx + u; az = nz + v; ay = plane; }
                    else if (face < 4) { ax = nx + u; ay = ny + v; az = plane; }
                    else { az = nz + u; ay = ny + v; ax = plane; }
                    int quad = (u > 0.5 ? 1 : 0) | (v > 0.5 ? 2 : 0);
                    double dx = ax - ex, dy = ay - ey, dz = az - ez;
                    double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (dist > reach - 0.05) continue;
                    double hd = Math.sqrt(dx * dx + dz * dz);
                    float yaw = hd < 1e-6 ? 0f : yawTo(dx, dz);
                    float pitch = (float) -Math.toDegrees(Math.atan2(dy, hd));
                    boolean freeHit = false;
                    if (table != null) {
                        int st = table[Oracle.index(face, quad, Oracle.yawClass(yaw), Oracle.pitchClass(pitch), sneak)];
                        if (debugClick) System.out.println("   click dbg: face " + face + " aim " + ax + "," + ay + "," + az + " yaw " + yaw + " pitch " + pitch + " table says " + StateInfo.name(st) + " want " + StateInfo.name(want));
                        if (st == 0 || StateInfo.loose[st] != wantCanon || !gateOk(st, want, x, y, z)) {
                            // FREE_LOOK: the look that goes through the aim point does not give the state - any look that does
                            // (the server takes the state from the look and the place from the click)
                            if (!freeLook || !ANYFACE) continue;
                            for (int pc = 0; pc < Oracle.NPITCH && !freeHit; pc++) for (int yc = 0; yc < Oracle.NYAW && !freeHit; yc++) {
                                int s2 = table[Oracle.index(face, quad, yc, pc, sneak)];
                                if (s2 == 0 || StateInfo.loose[s2] != wantCanon || !gateOk(s2, want, x, y, z)) continue;
                                float fy = Oracle.yawCentre(yc), fp = Oracle.pitchCentre(pc);
                                if (!exactClick(x, y, z, want, nx, ny, nz, face, ax, ay, az, fy, fp, sneak)) continue;
                                yaw = fy; pitch = fp; freeHit = true;
                            }
                            if (!freeHit) continue;
                        }
                    }
                    if (debugClick) { boolean hitAny = ray.cast(g, ex, ey, ez, ax + dx * 0.01, ay + dy * 0.01, az + dz * 0.01, reach); System.out.println("   click dbg: ray " + hitAny + " hit " + ray.hx + "," + ray.hy + "," + ray.hz + " face " + ray.face + " wanted " + nx + "," + ny + "," + nz + " face " + face); }
                    boolean seen = !ANYFACE && ray.cast(g, ex, ey, ez, ax + dx * 0.01, ay + dy * 0.01, az + dz * 0.01, reach) && ray.hx == nx && ray.hy == ny && ray.hz == nz && ray.face == face;
                    if (seen || Cheat.SIGHT || ANYFACE) {
                        // the table is coarse (view direction in steps): ask for this very click
                        if (table != null && !exactClick(x, y, z, want, nx, ny, nz, face, ax, ay, az, yaw, pitch, sneak)) continue;
                        out.air = false; out.forced = !seen; out.free = freeHit;
                        out.nx = nx; out.ny = ny; out.nz = nz; out.face = face; out.ax = ax; out.ay = ay; out.az = az; out.yaw = yaw; out.pitch = pitch;
                        return true;
                    }
                    if (u1 - u0 < 0.3 && v1 - v0 < 0.3) break; // tiny face: one aim point is enough
                }
            }
        }
        if (StateInfo.scaffolding[want] && findScaffoldClick(x, y, z, want, ex, ey, ez, sneak, out)) { out.air = false; out.forced = scafForced; scafForced = false; return true; }
        return Cheat.AIR && airClick(x, y, z, want, ex, ey, ez, sneak, out);
    }

    /** (cheat ladder: air) A click at the empty cell itself, where no face gives the block. */
    protected boolean airClick(int x, int y, int z, int want, double ex, double ey, double ez, boolean sneak, Click out) { return false; }

    /**
     * Scaffolding goes by rules of its own: used on the side of a scaffolding block it lands on top of that column,
     * used on the top of one it lands beside it, in the direction the player faces. So for a scaffolding block of
     * the build: the side of the one below it, or the top of one beside it seen from behind.
     */
    private boolean findScaffoldClick(int x, int y, int z, int want, double ex, double ey, double ez, boolean sneak, Click out) {
        if (sneak) return false;
        ray.scaffoldSolid = true;
        try {
            for (int k = 0; k < 8; k++) {
                int bx, by, bz, face;
                double ax, ay, az;
                if (k < 4) {
                    // a side of the block below
                    bx = x; by = y - 1; bz = z; face = 2 + k;
                    if (!g.isTower(bx, by, bz)) continue;
                    ax = bx + 0.5 + (face == 4 ? -0.5 : face == 5 ? 0.5 : 0); az = bz + 0.5 + (face == 2 ? -0.5 : face == 3 ? 0.5 : 0); ay = by + 0.5;
                } else {
                    // the top of a neighbour on the level
                    int d = k - 4;
                    bx = x + (d == 0 ? 1 : d == 1 ? -1 : 0); bz = z + (d == 2 ? 1 : d == 3 ? -1 : 0); by = y; face = 1;
                    if (!g.isTower(bx, by, bz)) continue;
                    ax = bx + 0.5; az = bz + 0.5; ay = by + 1;
                }
                double dx = ax - ex, dy = ay - ey, dz = az - ez;
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz), hd = Math.sqrt(dx * dx + dz * dz);
                if (dist > reach - 0.05 || dist < 1e-6) continue;
                float yaw = hd < 1e-6 ? 0f : yawTo(dx, dz), pitch = (float) -Math.toDegrees(Math.atan2(dy, hd));
                if (!ANYFACE && (!ray.cast(g, ex, ey, ez, ax + dx * 0.01, ay + dy * 0.01, az + dz * 0.01, reach) || ray.hx != bx || ray.hy != by || ray.hz != bz || ray.face != face)) continue;
                if (!exactClick(x, y, z, want, bx, by, bz, face, ax, ay, az, yaw, pitch, false)) continue;
                scafForced = ANYFACE;
                out.nx = bx; out.ny = by; out.nz = bz; out.face = face; out.ax = ax; out.ay = ay; out.az = az; out.yaw = yaw; out.pitch = pitch;
                return true;
            }
            return false;
        } finally {
            ray.scaffoldSolid = false;
        }
    }

    private boolean scafForced;

    /** Would this exact click (aim point on a face of block n, view direction) put the wanted state into cell (x,y,z)? */
    protected boolean exactClick(int x, int y, int z, int want, int nx, int ny, int nz, int face, double ax, double ay, double az, float yaw, float pitch, boolean sneak) { return true; }

    /** True if the player's body currently overlaps cell (x,y,z). */
    public boolean bodyIn(int x, int y, int z) {
        double px = c.x(), py = c.y(), pz = c.z();
        return px + 0.3 > x && px - 0.3 < x + 1 && pz + 0.3 > z && pz - 0.3 < z + 1 && py + 1.8 > y && py < y + 1;
    }

    /** NO_STAND (revision "nostand", taken 2026-11-20 on the owner's direction): the bot keeps the block under its feet
     *  when it would come down where it cannot stand - a floor of hoppers or cauldrons, where from the first step on no
     *  search had a move. Part 1: breakBlock (below). Part 2: the push-about in Moves (unstuck).
     *  Here: the bot stands on the block at (x,y,z), has footing there, and with the block gone would come down in a cell
     *  where its footing table has nowhere to stand (by the bot's picture of the world). */
    boolean noFootingUnder(int x, int y, int z) {
        if (!c.onGround() || cx() != x || cy() != y + 1 || cz() != z || !g.in(x, y, z)) return false;
        if (g.stand16(x, y + 1, z) < 0) return false;   // (no footing where it is: nothing to lose)
        int i = g.idx(x, y, z);
        char was = g.cur[i];
        boolean hf = g.hangFloor;
        // (MCB_AFLOAT: with its feet in water that leads nowhere the bot would float there again: the water comes down after it)
        int wet = BuildState.AFLOAT && mcb.build.StateInfo.water[g.get(x, y + 1, z)] && !leadsOut(x, y + 1, z, true) ? g.get(x, y + 1, z) : 0;
        g.cur[i] = (char) wet;   // (the block gone, in thought; put back below)
        // (WALK_WAY: Rust `stand16_gone` has no thin floor of hanging scaffolding - the two looks below are made without it)
        g.hangFloor = false;
        try {
            // the cell the feet come to rest in: down through what can be passed
            int f = y;
            while (f > g.y0 && g.passable(x, f - 1, z)) f--;
            if (f <= g.y0) return false;
            // (resting on the block below, or inside it: a slab, a carpet - or the bowl of a hopper, which is no footing)
            return g.stand16(x, f, z) < 0 && g.stand16(x, f - 1, z) < 0;
        } finally { g.cur[i] = was; g.hangFloor = hf; }
    }

    /** Breaks the block at (x,y,z) by aiming at the given point on it and holding attack. */
    /** (multibot trace) what was broken, by kind; null: not kept. */
    public java.util.Map<String, Integer> BREAK_LOG = System.getenv("MCB_MTRACE") == null ? null : new java.util.TreeMap<>();
    /** (survival) MCB_FLOODSEAL: before a block that holds water back is broken, the water cells beside and above it get
     *  a loose block each (Builder.beforeBreak), so that opening it does not let the water run in; ice is broken with the
     *  silk-touch axe (it drops itself instead of turning to water); water in a cell the target wants filled is placed
     *  into (water is replaceable). `place` (the client's default): only that last part, {@link #WATER_PLACE}. */
    private static final String FLOOD = Sw.env("MCB_FLOODSEAL");
    public static final boolean WATER_PLACE = FLOOD != null, FLOOD_SEAL = WATER_PLACE && !"place".equals(FLOOD);
    /** WATER_PLACE: a cell with w in it is placed into. (`place`: not kelp, which is water here but takes no click.) */
    static boolean placeInto(int w) { return WATER_PLACE && StateInfo.water[w] && (FLOOD_SEAL || StateInfo.replaceable[w]); }
    protected void beforeBreak(int x, int y, int z, int before) { }
    /** (survival) MCB_ATTACKREL: a screen (a chest, the inventory for a tool swap) sets the client's attack delay to
     *  10000, and it is only cleared by a tick with the attack key up - a break started with the key held right after a
     *  screen never swings. When a screen was open since the last break, the key is let up for one tick first. */
    public static final boolean ATTACK_REL = Sw.env("MCB_ATTACKREL") != null;
    boolean screenSeen;
    public long attackReleases;
    /** Why the last breakBlock refused without trying (null: it tried), for log lines. */
    String breakRefusal;
    /** breakBlock: held-back ticks left out of its limit, at most this many times the limit (a Timer up to about 16x). */
    static final int BREAK_HELD_MAX = 16;
    /** (MCB_BREAKHELD, on by default) Off: no tick counts as held, the limit is every tick. */
    static final boolean BREAK_HELD = Sw.env("MCB_BREAKHELD") != null;

    public boolean breakBlock(int x, int y, int z, double ax, double ay, double az, int maxTicks) {
        c.note("break " + x + "," + y + "," + z);
        int before = g.get(x, y, z);
        if (before == 0) return true;
        // (Rules.ownBlocksOnly) only cells of the build box and the bot's own temporary blocks are ever broken
        breakRefusal = null;
        // (water and lava never break: a bot standing in water took it for something thin on the block it wanted to dig, and hit at it for 3,620 ticks
        // each time, 23d2277e start 3; 54de4e52 start 4: 1.6 million ticks in one trench)
        if (StateInfo.plainFluid(before)) { breakRefusal = "fluid"; return false; }
        if (!mayBreak(x, y, z)) { refusedBreaks++; breakRefusal = "rules"; return false; }
        // (Rules.fallDamage) not when it would drop the bot further than is safe
        if (dangerousBreak(x, y, z)) { fallBreaksRefused++; breakRefusal = "fall"; return false; }
        // NO_STAND: not the block the bot stands on, when it would come down where it has no footing (a hopper's rim, a
        // cauldron). The block stays: a temporary one for the clean-up or for a stand beside it.
        if (noFootingUnder(x, y, z)) { breakRefusal = "footing"; return false; }
        // (survival) FLOOD_SEAL: water beside or above the block is shut off first (a loose block into each water cell)
        if (FLOOD_SEAL) beforeBreak(x, y, z, before);
        if (FIGHT_HOOK && fightFooting() && fightHook()) { var e = c.eye(); Click cl = new Click(); if (findBreak(x, y, z, e.x, e.y, e.z, cl)) { ax = cl.ax; ay = cl.ay; az = cl.az; } else return false; }
        if (TOOLS && tools != null && !byOwnTool()) { holdTool(before); if (mcb.build.StateInfo.silk[before] && isKitTool(heldItem())) silkBreaks++; }
        else if (TOOLS) holdOwnTool(x, y, z, before);
        mcb.game.Hit fh = ANYFACE ? forcedBreakHit(x, y, z, ax, ay, az) : null;
        if (fh != null) { anyfaceBreaks++; lookAt(ax, ay, az); c.forceHit(fh); }
        if (ATTACK_REL && screenSeen) { if (c.screenOpen()) c.closeScreen(); c.holdAttack(false); tick(); screenSeen = false; attackReleases++; }
        c.clickAttack();
        c.holdAttack(true);
        // maxTicks is digging time. A tick the client held back (Timer: a break may not end sooner than at 20 ticks a
        // second) is not one: the limit cut every long dig off at a Timer above 1.2. A block that does not give way
        // still ends it: held ticks beyond BREAK_HELD_MAX times the limit count again.
        long held0 = c.breakHolds();
        for (int t = 0; t - (BREAK_HELD ? Math.min(c.breakHolds() - held0, (long) BREAK_HELD_MAX * maxTicks) : 0) < maxTicks; t++) {
            lookAt(ax, ay, az);
            // (from the first tick on: the release of the attack above takes a tick, which used the forced hit up, and the first strike went at the crosshair: through the block it was after onto the
            // piece of scaffolding it stood in, gone at once, and 32 blocks down. be61dbf0)
            if (fh != null) c.forceHit(fh);
            tick();
            if (brokenNow(before, g.get(x, y, z))) { c.holdAttack(false); broken++; brokeAt = ticks; if (BREAK_LOG != null && g.in(x, y, z)) { int ti = g.tgt[g.idx(x, y, z)]; BREAK_LOG.merge((ti == 0 ? "air:" : mcb.build.StateInfo.block[ti] == mcb.build.StateInfo.block[before] ? "target:" : "other:") + mcb.build.StateInfo.name(before).replaceAll("\\[.*", ""), 1, Integer::sum); } return true; }
            // (the crosshair has moved off the block: given up. Not for an ANYFACE break: its forced hit is what the
            // attack goes at, every tick, and the crosshair rests on whatever hides that face - the check gave up every
            // hidden break after 3 ticks, so grass, dirt and leaves the box clear could only reach from behind another
            // block stayed, "could not be cleared" -> "occupied by another block" -> wrong cells)
            // (ANYFACE, any server: the forced hit is what is attacked, so the crosshair on another block - the face is not
            // in sight, a log's underside with the log below still standing - is no reason to stop; the tick limit ends
            // it. A screen that opens takes the click away: stop. on a server this check gave up 161 of 533
            // breaks, all scaffolding)
            var hit = c.lastHit();
            if (t > 2 && fh == null && (hit == null || hit.x != x || hit.y != y || hit.z != z)) break;
            if (t > 2 && fh != null && c.screenOpen()) break;
            if (t > 2 && mustBreathe()) break;   // (up for air first: the next route search does it)
        }
        c.holdAttack(false);
        tick();
        return brokenNow(before, g.get(x, y, z));
    }

    /** Is a cell that held {@code before} broken, now that it holds {@code now}: nothing there, or only the water that was in it with the
     *  block (seagrass, kelp, a waterlogged block). Water that ran into a dry block's cell does not count: that way is not free. */
    static boolean brokenNow(int before, int now) {
        return now == 0 || StateInfo.plainFluid(now) && !StateInfo.plainFluid(before) && (StateInfo.fluid[before] || StateInfo.dewater[before] != before);
    }

    /** (survival) MCB_TOOLS: break with the kit tool that fits the block (StateInfo.tool), when it is carried. */
    static final boolean TOOLS = Sw.env("MCB_TOOLS") != null;
    /** (survival) Item ids of the pickaxe, axe, shovel, hoe and shears (index = StateInfo.tool - 1); null = none. */
    public int[] tools;
    public long toolSwaps;
    /** (int3) breaks of silk-only blocks (StateInfo.silk) begun with a kit tool in hand (the kit's tools carry silk touch). */
    public long silkBreaks;
    /** MCB_KITOWNTOOL (client mod only: other clients name no tool): with a kit picked from the player's inventory the tool for a break is
     *  still the player's best for that block ({@link #holdOwnTool}: silk touch where it is wanted, none about to break). The kit keeps
     *  only one item id a class, so of two pickaxes the one without silk touch could be taken. Not where a tool is forced or spared. */
    static final boolean KIT_OWN_TOOL = Sw.env("MCB_KITOWNTOOL") != null;
    boolean kitOwnTool = KIT_OWN_TOOL;
    private boolean byOwnTool() { return kitOwnTool && forceTool < 0 && !spareTools; }
    boolean isKitTool(int item) { if (tools == null || item < 0) return false; for (int t : tools) if (t == item) return true; return false; }
    /** (survival3, MCB_HARVEST) when set (>= 0), breaking holds this item instead of the fitting tool (dirt from grass
     *  wants no silk touch: the sword). */
    protected int forceTool = -1;
    /** (the client's gathered builds) A block whose own tool is not carried is not broken with another tool in hand: gravel and dirt wore out the
     *  pickaxes made for the stone in the build's box (seen: 600 gravel beside 1,700 stones). */
    public boolean spareTools;
    /** Something in hand that does not wear: the first hotbar slot without a tool. */
    private void bareHand(int state) {
        if (mcb.build.StateInfo.destroyTime[state] <= 0 || !c.ownTool(c.selectedSlot())) return;   // (what breaks at once wears nothing)
        for (int s = 0; s < 9; s++) if (!c.ownTool(s)) { c.selectSlot(s); hotbarStamp[s] = ++hotbarUse; tickSelect(); return; }
    }
    void holdTool(int state) {
        if (forceTool >= 0) { if (heldItem() != forceTool && count(forceTool) > 0) hold(forceTool, !c.sneaking() && c.onGround()); return; }
        int k = mcb.build.StateInfo.tool[state];
        // (FLOOD_SEAL) ice with the silk-touch axe: it drops itself and leaves no water behind
        if (FLOOD_SEAL && mcb.build.StateInfo.ice[state] && tools.length > 1) k = 2;
        // (int3, owner: silk touch on every tool where it applies) a block that drops itself only with silk touch and has no
        // tool of its own (glass, glowstone, sea lanterns ...) is broken with the pickaxe (the kit's tools all carry silk
        // touch), not by hand
        if (k == 0 && mcb.build.StateInfo.silk[state]) k = 1;
        if (k <= 0 || k > tools.length) { if (spareTools && !mcb.build.StateInfo.cobweb[state]) bareHand(state); return; }   // (a web is cut with the sword)
        if (TOOLSCAN) { holdScanned(k, mcb.build.StateInfo.silk[state]); return; }
        int item = tools[k - 1];
        if (heldItem() != item && count(item) == 0) {
            // (the kit names one item a class: when that one is worn out, another of the class takes its place, the stone ones after an iron one)
            KitPicker.Slot next = KitPicker.best(KitPicker.scan(c), k, false);
            if (next == null) { if (spareTools) bareHand(state); return; }
            item = tools[k - 1] = next.item();
        }
        if (heldItem() == item || count(item) == 0) return;
        if (hold(item, !c.sneaking() && c.onGround())) toolSwaps++;
    }

    /** (MCB_TOOLS, no kit: the client) The player's own best tool for the block ({@link mcb.game.Client#toolSlot}), a
     *  silk-touch one when the block drops itself only with silk touch and the bot wants it back. A real player's
     *  inventory may hold several pickaxes, one of them with silk touch, or none: stone broken without silk touch
     *  comes back as cobblestone, and by hand not at all (a bot that shut itself in could not get out
     *  without losing the build's stone). */
    void holdOwnTool(int x, int y, int z, int state) {
        int s = c.toolSlot(state, mcb.build.StateInfo.silk[state] && wantBack(x, y, z, state));
        if (s < 0 || s == c.selectedSlot()) return;
        if (s < 9) { c.selectSlot(s); hotbarStamp[s] = ++hotbarUse; tickSelect(); toolSwaps++; }
        else if (!c.sneaking() && c.onGround() && swapToHand(s)) toolSwaps++;
    }
    /** Kinds of item the build's cells want (for wantBack). */
    private java.util.Set<Integer> buildItems;
    /** (the player's own tools) Is the block's own item worth getting back: one the bot put down itself, or a kind the
     *  build uses. (Grass broken for dirt is not: silk touch would give a grass block.) */
    protected boolean wantBack(int x, int y, int z, int state) {
        if (bdOwned(x, y, z)) return true;
        if (buildItems == null) { buildItems = new java.util.HashSet<>(); for (char t : g.tgt) if (t != 0) buildItems.add(mcb.build.StateInfo.item[t]); }
        return buildItems.contains(mcb.build.StateInfo.item[state]);
    }

    private static final java.util.List<String> WORK_TIERS = java.util.List.of("wooden", "golden", "stone", "copper", "iron", "diamond", "netherite");

    /** (MCB_TOOLWORK) The item id of a tool of the given kind (StateInfo.tool numbering: 3 shovel, 4 hoe) the bot carries:
     *  the survival kit's, else any hoe / shovel in the inventory, the cheapest first (a player's worn diamond one is not used up);
     *  {@link ItemInfo#NONE} if none. */
    public int workToolItem(int kind) {
        if (tools != null && kind >= 1 && kind <= tools.length && count(tools[kind - 1]) > 0) return tools[kind - 1];
        String suffix = kind == 4 ? "_hoe" : kind == 3 ? "_shovel" : null;
        if (suffix == null) return ItemInfo.NONE;
        int best = ItemInfo.NONE, rank = Integer.MAX_VALUE;
        for (int slot = 0; slot < 36; slot++) {
            Stack s = c.inventorySlot(slot);
            if (s.isEmpty()) continue;
            String n = ItemInfo.name(s.getItem());
            if (!n.endsWith(suffix)) continue;
            int r = WORK_TIERS.indexOf(n.substring(0, n.length() - suffix.length()));
            if (r < rank) { rank = r; best = s.getItem(); }
        }
        return best;
    }

    /** (client parity, TOOLSCAN-1) MCB_TOOLSCAN: the tool for a break is the best one of its class the bot carries, by
     *  slot ({@link KitPicker}: silk touch first for a block that drops itself only with it, then material, enchantments,
     *  hotbar), not the first slot holding the class's item id: two pickaxes of one material (silk touch and fortune, a
     *  worn and a fresh one) are told apart, and a class's best tool is found when {@link #tools} holds another id. */
    public static final boolean TOOLSCAN = Sw.env("MCB_TOOLSCAN") != null;
    public long scanSwaps;

    void holdScanned(int kind, boolean wantSilk) {
        if (holdBest(kind, wantSilk, !c.sneaking() && c.onGround()) == HELD_SWAPPED) { toolSwaps++; scanSwaps++; }
    }

    static final int HELD_NONE = 0, HELD_ALREADY = 1, HELD_SWAPPED = 2, HELD_FAILED = 3;

    /** (TOOLSCAN-1) The best carried item of a kit class in hand (KitPicker.best): HELD_NONE (none carried),
     *  HELD_ALREADY (the hand holds it or an equal one: same item, same enchantments), HELD_SWAPPED, HELD_FAILED. */
    int holdBest(int kind, boolean wantSilk, boolean mayOpenInventory) {
        KitPicker.Slot s = KitPicker.best(KitPicker.scan(c), kind, wantSilk);
        if (s == null) return HELD_NONE;
        int sel = c.selectedSlot();
        if (sel == s.index()) return HELD_ALREADY;
        Stack cur = c.inventorySlot(sel);
        if (!cur.isEmpty() && cur.getItem() == s.item() && c.enchantments(sel).equals(s.ench() == null ? java.util.Map.of() : s.ench())) return HELD_ALREADY;
        return holdSlot(s.index(), mayOpenInventory) ? HELD_SWAPPED : HELD_FAILED;
    }

    /** The kit from the bot's own inventory ({@link KitPicker}): {@link #tools} (null when it carries no
     *  tool at all) and, in a Builder, the sword. What a run without the harness's hint (the client mod, the survival
     *  harness with MCB_SURV_TOOLHINT=off) uses. */
    public KitPicker.Kit pickKit() {
        KitPicker.Kit k = KitPicker.pick(KitPicker.scan(c));
        tools = k.anyTool() ? k.tools.clone() : null;
        return k;
    }

    /** ANYFACE: the hit for breaking block (x,y,z) at aim point (ax,ay,az): the face is the side of the cell the point is
     *  nearest to. */
    static mcb.game.Hit forcedBreakHit(int x, int y, int z, double ax, double ay, double az) {
        double[] d = {ay - y, y + 1 - ay, az - z, z + 1 - az, ax - x, x + 1 - ax};
        int f = 0;
        for (int k = 1; k < 6; k++) if (d[k] < d[f]) f = k;
        return new mcb.game.Hit(ax, ay, az, f, x, y, z, false);
    }

    /** ({@link Rules#ownBlocksOnly}) May the block at (x,y,z) be broken? Overridden where the bot knows its own
     *  temporary blocks. */
    protected boolean mayBreak(int x, int y, int z) { return bdOwned(x, y, z) || !rules.ownBlocksOnly || g.inBox(x, y, z); }
    public long refusedBreaks, fallBreaksRefused;
    protected boolean dangerousBreak(int x, int y, int z) { return false; }

    /** A point on a visible face of block (x,y,z) from the eye, or false. Used for breaking. */
    public boolean findBreak(int x, int y, int z, double ex, double ey, double ez, Click out) {
        int s = g.get(x, y, z);
        if (s == 0) return false;
        if (!Ray.fullOutline(s)) {
            // a small or odd shape: aim at the middle of its boxes
            float[] b = Ray.outline(s);
            // where the game draws it: plus the block's per-cell random offset (bamboo, flowers, dripstone ...)
            double bx = x + mcb.build.StateInfo.offsetX(s, x, z), by = y + mcb.build.StateInfo.offsetY(s, x, z), bz = z + mcb.build.StateInfo.offsetZ(s, x, z);
            // (then at points just inside each of their faces: the middle may be hidden behind an edge)
            for (int pass = 0; pass < 7; pass++) {
                for (int k = 0; k < b.length; k += 6) {
                    double ax = bx + (b[k] + b[k + 3]) / 2, ay = by + (b[k + 1] + b[k + 4]) / 2, az = bz + (b[k + 2] + b[k + 5]) / 2;
                    switch (pass) {
                        case 1: ay = by + b[k + 4] - 0.01; break;
                        case 2: ay = by + b[k + 1] + 0.01; break;
                        case 3: ax = bx + b[k] + 0.01; break;
                        case 4: ax = bx + b[k + 3] - 0.01; break;
                        case 5: az = bz + b[k + 2] + 0.01; break;
                        case 6: az = bz + b[k + 5] - 0.01; break;
                        default: break;
                    }
                    double dx = ax - ex, dy = ay - ey, dz = az - ez;
                    double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (dist > reach - 0.05 || dist < 1e-6) continue;
                    if (ANYFACE) { out.nx = x; out.ny = y; out.nz = z; out.face = forcedBreakHit(x, y, z, ax, ay, az).face; out.ax = ax; out.ay = ay; out.az = az; return true; }
                    if (ray.cast(g, ex, ey, ez, ax, ay, az, reach) && ray.hx == x && ray.hy == y && ray.hz == z) {
                        out.nx = x; out.ny = y; out.nz = z; out.face = ray.face; out.ax = ax; out.ay = ay; out.az = az;
                        return true;
                    }
                }
            }
            return false;
        }
        for (int face = 0; face < 6; face++) {
            for (int o = 0; o < 5; o++) {
                double u = 0.5 + FREE[o][0], v = 0.5 + FREE[o][1];
                double ax, ay, az;
                switch (face) {
                    case 0: ax = x + u; ay = y; az = z + v; if (!ANYFACE && ey >= ay) continue; break;
                    case 1: ax = x + u; ay = y + 1; az = z + v; if (!ANYFACE && ey <= ay) continue; break;
                    case 2: ax = x + u; ay = y + v; az = z; if (!ANYFACE && ez >= az) continue; break;
                    case 3: ax = x + u; ay = y + v; az = z + 1; if (!ANYFACE && ez <= az) continue; break;
                    case 4: ax = x; ay = y + v; az = z + u; if (!ANYFACE && ex >= ax) continue; break;
                    default: ax = x + 1; ay = y + v; az = z + u; if (!ANYFACE && ex <= ax) continue; break;
                }
                double dx = ax - ex, dy = ay - ey, dz = az - ez;
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (dist > reach - 0.05) continue;
                if (ANYFACE) { out.nx = x; out.ny = y; out.nz = z; out.face = face; out.ax = ax; out.ay = ay; out.az = az; return true; }
                if (ray.cast(g, ex, ey, ez, ax + dx * 0.01, ay + dy * 0.01, az + dz * 0.01, reach) && ray.hx == x && ray.hy == y && ray.hz == z) {
                    out.nx = x; out.ny = y; out.nz = z; out.face = ray.face; out.ax = ax; out.ay = ay; out.az = az;
                    return true;
                }
            }
        }
        return false;
    }
}
