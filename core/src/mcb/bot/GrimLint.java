package mcb.bot;

import java.util.TreeMap;

/**
 * Report-only lint: what a Grim anticheat (GrimAC, rules as of commit 8eb5f28) would flag in the
 * packets the bot sends. Re-implemented here from the checks' documented conditions and thresholds (MCB's own code; no
 * Grim code), as pure functions the headless harness feeds (mcb.env.GrimLinter, a {@code TraceTap}) and the unit tests
 * check. It never changes what the bot does: rows get a {@code lint} column ("FastBreak=2,FarPlace=1"), and
 * It never fails a run.
 *
 * <p>Profiles ({@code MCB_LINT}, off by default): {@code 1} / {@code 9b9t} = FastBreak, MultiActionsC, AirLiquidPlace,
 * FarPlace; {@code grim} adds PositionPlace and PositionBreakA (left out of the 9b9t profile because placing and breaking
 * on a face the eye cannot see, MCB_ANYFACE, is allowed on 9b9t).
 *
 * <p>Modern client (26.x): the movement threshold is 0.0002 (Grim: 0.03 only for clients before 1.18.2), the eye box is
 * not widened (the client sends its tick end), the sneak flag comes from the player input packet (1.21.9+), possible
 * eye heights are standing 1.62, sneaking 1.27 and swimming / crawling 0.4.
 */
public final class GrimLint {
    private GrimLint() { }

    public static final String FAST_BREAK = "FastBreak", MULTI_ACTIONS_C = "MultiActionsC", AIR_LIQUID_PLACE = "AirLiquidPlace",
        FAR_PLACE = "FarPlace", POSITION_PLACE = "PositionPlace", POSITION_BREAK_A = "PositionBreakA";

    /** Movement threshold of a 1.18.2+ client. */
    public static final double THRESHOLD = 0.0002;
    /** The eye heights Grim allows for a 1.9+ player (any pose may be current). */
    public static final double[] EYE_HEIGHTS = {1.62, 1.27, 0.4};

    /** MCB_LINT: null (off, the default), "9b9t" (1 or 9b9t) or "grim". */
    public static String profile() { return profile(Sw.env("MCB_LINT")); }
    static String profile(String v) {
        if (v == null || v.isBlank()) return null;
        v = v.trim();
        if (v.equalsIgnoreCase("grim")) return "grim";
        if (v.equals("1") || v.equalsIgnoreCase("9b9t")) return "9b9t";
        return null;
    }
    /** Does the profile run this check? */
    public static boolean runs(String profile, String check) {
        if (profile == null) return false;
        if (check.equals(POSITION_PLACE) || check.equals(POSITION_BREAK_A)) return profile.equals("grim");
        return true;
    }

    /** Flags by check, for the row column. */
    public static final class Counts {
        final TreeMap<String, Integer> n = new TreeMap<>();
        public void flag(String check) { n.merge(check, 1, Integer::sum); }
        public int get(String check) { return n.getOrDefault(check, 0); }
        public int total() { int t = 0; for (int v : n.values()) t += v; return t; }
        /** "FarPlace=1,FastBreak=2" (check names in order); "" = nothing flagged. */
        @Override public String toString() {
            StringBuilder b = new StringBuilder();
            for (var e : n.entrySet()) b.append(b.length() == 0 ? "" : ",").append(e.getKey()).append('=').append(e.getValue());
            return b.toString();
        }
    }

    // ------------------------------------------------------------------ FastBreak
    /**
     * Two balances in milliseconds, each clamped to +-1000 (Grim: max(1000, ping); ping 0 here):
     * a START that follows the last FINISH by less than 275 ms adds 300 - delay to the delay balance (else it decays by
     * 0.9); a FINISH earlier than ceil(1 / best damage per tick) * 50 ms after its START by 25 ms or more adds the
     * difference to the break balance (else it decays). Either balance over 1000 flags. The damage per tick is the
     * block's destroy progress for the player at the START, raised to the best seen on later ticks of the break.
     */
    public static final class FastBreak {
        boolean target;
        double maxDamage;
        long lastFinish, startBreak;
        double breakBalance, delayBalance;

        /** START_DIGGING at time nowMs; damage = the block's destroy progress per tick for the player now. True = flag. */
        public boolean start(long nowMs, double damage) {
            startBreak = nowMs - (target ? 0 : 50);
            target = true;
            maxDamage = damage;
            double delay = nowMs - lastFinish;
            if (delay >= 275) delayBalance *= 0.9; else delayBalance += 300 - delay;
            boolean flag = delayBalance > 1000;
            clamp();
            return flag;
        }

        /** A tick while a break target is known (the client's swing / movement packet): the best damage so far. */
        public void progress(double damage) { if (target) maxDamage = Math.max(maxDamage, damage); }

        /** FINISHED_DIGGING at time nowMs. True = flag. */
        public boolean finish(long nowMs) {
            if (!target) return false;
            double predicted = Math.ceil(1 / maxDamage) * 50;
            double diff = predicted - (nowMs - startBreak);
            clamp();
            if (diff < 25) breakBalance *= 0.9; else breakBalance += diff;
            boolean flag = breakBalance > 1000;
            lastFinish = startBreak = nowMs;
            return flag;
        }

        void clamp() {
            breakBalance = Math.max(-1000, Math.min(1000, breakBalance));
            delayBalance = Math.max(-1000, Math.min(1000, delayBalance));
        }
    }

    // ------------------------------------------------------------------ MultiActionsC
    /** A window click while the server knows the player as sprinting (not swim-sprinting on the ground), sneaking, or
     *  with a movement key down; not in the tick the server opened the screen. */
    public static boolean multiActionsC(boolean serverOpenedThisTick, boolean sprinting, boolean swimming, boolean onGround,
                                        boolean sneaking, boolean movingInput) {
        if (serverOpenedThisTick) return false;
        boolean sprint = sprinting && (!swimming || !onGround);
        return sprint || sneaking || movingInput;
    }

    // ------------------------------------------------------------------ AirLiquidPlace
    /** A placement against air, water or lava (not in creative); exempt when that cell was dug (START_DIGGING) less
     *  than 2 ticks ago and held something else then. */
    public static boolean airLiquidPlace(boolean creative, boolean againstAirOrLiquid, boolean recentlyDugSolid) {
        return !creative && againstAirOrLiquid && !recentlyDugSolid;
    }

    // ------------------------------------------------------------------ FarPlace
    /** A placement (not of scaffolding) whose clicked block (its unit cube at bx,by,bz) is farther from every possible
     *  eye than the block interaction range + hypot(threshold, threshold). */
    public static boolean farPlace(double px, double py, double pz, int bx, int by, int bz, double range, boolean scaffolding) {
        if (scaffolding) return false;
        double min = Double.MAX_VALUE;
        for (double h : EYE_HEIGHTS) min = Math.min(min, dist2ToBox(px, py + h, pz, bx, by, bz, bx + 1, by + 1, bz + 1));
        double max = range + Math.hypot(THRESHOLD, THRESHOLD);
        return min > max * max;
    }

    /** Squared distance from a point to a box (0 inside). */
    public static double dist2ToBox(double x, double y, double z, double x0, double y0, double z0, double x1, double y1, double z1) {
        double dx = x < x0 ? x0 - x : x > x1 ? x - x1 : 0;
        double dy = y < y0 ? y0 - y : y > y1 ? y - y1 : 0;
        double dz = z < z0 ? z0 - z : z > z1 ? z - z1 : 0;
        return dx * dx + dy * dy + dz * dz;
    }

    // ------------------------------------------------------------------ PositionPlace / PositionBreakA
    /** Faces as the game numbers them: 0 down, 1 up, 2 north (z-), 3 south (z+), 4 west (x-), 5 east (x+). */
    public static final int DOWN = 0, UP = 1, NORTH = 2, SOUTH = 3, WEST = 4, EAST = 5;

    /**
     * The clicked face cannot be seen from any possible eye: the eye segment (x, y + lowest .. highest eye height, z) is
     * wholly on the far side of the face's plane of the block's box (minX..maxZ, its shape's bounds). An eye inside the
     * box sees every face.
     */
    public static boolean hiddenFace(int face, double px, double py, double pz,
                                     double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        double eMinY = py + 0.4, eMaxY = py + 1.62;
        boolean inside = px >= minX && px <= maxX && pz >= minZ && pz <= maxZ && eMaxY >= minY && eMinY <= maxY;
        if (inside) return false;
        switch (face) {
            case NORTH: return pz > minZ;
            case SOUTH: return pz < maxZ;
            case EAST: return px < maxX;
            case WEST: return px > minX;
            case UP: return eMaxY < maxY;
            case DOWN: return eMinY > minY;
            default: return false;
        }
    }
}
