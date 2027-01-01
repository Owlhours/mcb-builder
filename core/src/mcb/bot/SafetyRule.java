package mcb.bot;

import java.util.Locale;

/**
 * The client mod's pause rule (mcbc.Safety), without the game: which observation stops the
 * bot, in which order, with which message. The client mod asks it every tick with what the player sees; the survival
 * harness asks it every tick with the same facts read on the server, for the row columns {@code safetyWouldPauseClient}
 * (today's client profile) and {@code safetyWouldPauseSurvival} (stage A), counting what would have paused a real
 * client job without changing the run.
 *
 * <p>Stage A (switch {@code MCB_SAFETY_STAGE=A}, off by default; the client mod applies it only in a
 * {@code survival=true} launch): with FIGHT on the bot fights back, so damage no longer stops it ({@code stopOnDamage}
 * off) and only health at or below 6 does; with SWIM on it swims, so being in water no longer stops it. Hostile mobs,
 * lava/fire, falls, players and hunger still stop it (stage B, hostile/lava off, waits for a Grim-lab run and the player).
 */
public final class SafetyRule {
    private SafetyRule() { }

    /** The thresholds (the client mod's config, mcbc.Config, defaults below). */
    public static final class Profile {
        /** Hostile mob within this many blocks: stop. */
        public double hostileRadius = 16;
        /** Another player within this many blocks: stop (0 = off). */
        public double playerRadius = 64;
        /** Lava or fire within this many blocks: stop. */
        public int hazardRadius = 4;
        /** Health at or below this: stop. */
        public float minHealth = 14;
        /** Food at or below this: stop. */
        public int minFood = 6;
        /** Any damage at all: stop. */
        public boolean stopOnDamage = true;
        /** In water: stop. */
        public boolean pauseInWater = true;
        /** A predicted fall over this many blocks: stop. */
        public double fallPause = DEFAULT_FALL_PAUSE;
        /** (MCB_LAVAOUT) The bot is on its way out of lava: what the lava does to it (damage, low health, lava, fire) is no reason, all the rest is. */
        boolean leavingLava;
        /** Burning with no lava or fire block at the body (a burning zombie's blow, a flaming arrow) is no reason to stop: it burns out in seconds, and low
         *  health still is. (A morning after the night's hole the build stood paused for good.) */
        public boolean burnsOn;

        public Profile copy() {
            Profile p = new Profile();
            p.hostileRadius = hostileRadius; p.playerRadius = playerRadius; p.hazardRadius = hazardRadius; p.minHealth = minHealth;
            p.minFood = minFood; p.stopOnDamage = stopOnDamage; p.pauseInWater = pauseInWater; p.fallPause = fallPause; p.leavingLava = leavingLava; p.burnsOn = burnsOn;
            return p;
        }
        /** This profile for the ticks in which the bot leaves the lava ({@link LavaPause}). */
        public Profile leavingLava() {
            Profile p = copy();
            p.leavingLava = true;
            // (MCB_TOWATER: water puts the fire out. With MCB_WATERMOVE only a minute in it, or two seconds under, is a reason to stop)
            if (ToWater.ON && !Grid.WATERMOVE) p.pauseInWater = false;
            return p;
        }
    }

    /** (survival3) MCB_SAFETY40: pause only for a predicted fall of 4.0+ blocks (26.2 fall damage is
     *  floor(fall + 1e-6 - 3): 3.9-4.0 does no harm); default 3.9 as before. */
    public static final double DEFAULT_FALL_PAUSE = Sw.env("MCB_SAFETY40") != null ? 4.0 - 1e-6 - 1e-9 : 3.9;

    /** Stage A's health floor. */
    public static final float STAGE_A_MIN_HEALTH = 6;

    /** Stage A of the survival profile from a base profile: {@code fight} = MCB_FIGHT on, {@code swim} = MCB_SWIM on. */
    public static Profile stageA(Profile base, boolean fight, boolean swim) {
        Profile p = base.copy();
        if (fight) { p.stopOnDamage = false; p.minHealth = Math.min(base.minHealth, STAGE_A_MIN_HEALTH); }
        if (swim) p.pauseInWater = false;
        return p;
    }

    /** A supplied build in a survival launch that fights: a hostile
     *  mob near or a blow is no reason to stop; low health ({@link #STAGE_A_MIN_HEALTH}), hunger, lava, water, falls and other players still are. */
    public static Profile supplied(Profile base, boolean fight) {
        Profile p = stageA(base, fight, false);
        if (fight) { p.hostileRadius = 0; p.burnsOn = true; }
        return p;
    }

    /** A gathered build in a survival launch: nobody watches it, the bot fights and eats itself. Stage A, and a hostile mob
     *  near is no reason to stop (with FIGHT); low health and hunger still are: the gathering run waits until they have passed. */
    public static Profile gathered(Profile base, boolean fight, boolean swim) {
        Profile p = stageA(base, fight, swim);
        if (fight) p.hostileRadius = 0;
        return p;
    }

    /** {@link #gathered} for a builder that keeps off lava itself (MCB_LAVAGUARD: it never stands with lava beside its feet, head
     *  or floor): lava or fire somewhere near is no reason to stop, only being in it. A pool within 4 blocks of the building spot
     *  paused the build for good (scene lava-build). */
    public static Profile gathered(Profile base, boolean fight, boolean swim, boolean lavaGuard) {
        Profile p = gathered(base, fight, swim);
        if (lavaGuard) p.hazardRadius = 0;
        return p;
    }

    /** The hazard radius of a build that rested beside lava or fire: they do not go away, so it goes on with the smaller one ({@code near} < 0: none set). */
    public static int nearer(int radius, int near) { return near < 0 ? radius : Math.min(radius, near); }

    /** MCB_SAFETY_STAGE: "A" = stage A; null = today's profile (the default). Other values are not stages (yet): null. */
    public static String stage() { return stage(Sw.env("MCB_SAFETY_STAGE")); }
    static String stage(String v) { return v != null && v.trim().equalsIgnoreCase("A") ? "A" : null; }

    /** The profile the client mod applies: the config's (base) unless this is a survival launch with stage A on, then
     *  {@link #stageA}. (mcbc.Safety.profile) */
    public static Profile inForce(Profile base, boolean survivalLaunch, String stage, boolean fight, boolean swim) {
        return survivalLaunch && "A".equals(stage) ? stageA(base, fight, swim) : base;
    }

    /** What the player sees, as the rule needs it. The costly scans are asked last, only when nothing before stopped. */
    public interface View {
        boolean dead();
        float health();
        /** Health at the previous check (negative: none yet). */
        float lastHealth();
        int food();
        /** Damage of this size is one the bot need not stop for (a sweet berry bush pricks a gathered build). */
        default boolean harmless(float lost) { return false; }
        boolean inLavaOrFire();
        /** On fire, but neither in lava nor with a fire block in or beside the body. */
        default boolean onlyBurning() { return false; }
        boolean inWater();
        /** In the air and going down with a predicted fall over {@code pause} blocks the catch does not take: the
         *  message's detail ("4.5 blocks: it would hurt; ..."), else null. */
        String falling(double pause);
        /** Another player within r blocks: "player NAME N blocks away", else null. */
        String playerWithin(double r);
        /** A live hostile mob within r blocks: "hostile NAME N blocks away", else null. */
        String hostileWithin(double r);
        /** Lava or fire within r blocks (cube): "lava at x, y, z" / "fire at x, y, z", else null. */
        String hazardWithin(int r);
    }

    /** Why the bot must stop now, or null; the messages are mcbc.Safety's. */
    public static String check(Profile p, View v) {
        if (v.dead()) return "died";
        float hp = v.health(), was = v.lastHealth();
        if (!p.leavingLava && p.stopOnDamage && was >= 0 && hp < was - 0.01f && !v.harmless(was - hp)) return "took damage (health " + fmt(was) + " -> " + fmt(hp) + ")";
        if (!p.leavingLava && hp <= p.minHealth) return "health low (" + fmt(hp) + ")";
        if (v.food() <= p.minFood) return "hungry (food " + v.food() + "): eat, then /mcbc resume";
        if (!p.leavingLava && v.inLavaOrFire() && !(p.burnsOn && v.onlyBurning())) return "in lava or on fire";
        if (p.pauseInWater && v.inWater()) return "in water";
        String f = v.falling(p.fallPause);
        if (f != null) return "falling (" + f + ")";
        if (p.playerRadius > 0) { String o = v.playerWithin(p.playerRadius); if (o != null) return o; }
        String h = p.hostileRadius > 0 ? v.hostileWithin(p.hostileRadius) : null;
        if (h != null) return h;
        return p.leavingLava ? null : v.hazardWithin(p.hazardRadius);
    }

    /** A reason's kind, for counts: died, damage, health, hungry, lava_fire, water, falling, player, hostile, lava, fire. */
    public static String kind(String reason) {
        if (reason == null) return null;
        if (reason.startsWith("took damage")) return "damage";
        if (reason.startsWith("health low")) return "health";
        if (reason.startsWith("hungry")) return "hungry";
        if (reason.startsWith("in lava")) return "lava_fire";
        if (reason.startsWith("in water")) return "water";
        if (reason.startsWith("falling")) return "falling";
        if (reason.startsWith("player ") || reason.startsWith("another player ")) return "player";
        if (reason.startsWith("hostile ")) return "hostile";
        if (reason.startsWith("lava at")) return "lava";
        if (reason.startsWith("fire at")) return "fire";
        return reason.split(" ", 2)[0];
    }

    /** Counts pause episodes (a tick that would pause after one that would not) by kind, for a row column. */
    public static final class Episodes {
        private final java.util.TreeMap<String, Integer> byKind = new java.util.TreeMap<>();
        private boolean was;
        public long ticks;
        public void tick(String reason) {
            boolean now = reason != null;
            if (now) { ticks++; if (!was) byKind.merge(kind(reason), 1, Integer::sum); }
            was = now;
        }
        /** A gap in the observation (a death, a reset): the next pause is a new episode. */
        public void gap() { was = false; }
        public int episodes() { int n = 0; for (int v : byKind.values()) n += v; return n; }
        /** "hostile=3,water=1" (kinds in name order); "" = it would never have paused. */
        @Override public String toString() {
            StringBuilder b = new StringBuilder();
            for (var e : byKind.entrySet()) b.append(b.length() == 0 ? "" : ",").append(e.getKey()).append('=').append(e.getValue());
            return b.toString();
        }
    }

    static String fmt(float f) { return String.format(Locale.ROOT, "%.1f", f); }
}
