package mcb.headless;

import mcb.env.BotClient;
import mcb.env.Env;

/**
 * MCB_DETRAND=1 (harness only; no bot decision changes): runs with block drops on (the capped depot, the client env)
 * repeat exactly. Needs the JVM started with -javaagent:adapter/detrand/detrand.jar (adapter/detrand/build.sh), which
 * (1) takes System.nanoTime() out of RandomSupport.generateUniqueSeed(), (2) spawns drops (Block.popResource*,
 * ItemEntity's first motion) from one random of its own (DetRandHook) instead of the level's random, which async
 * chunk ticking draws from a varying number of times, and (3) gives every new entity a random seeded from a counter
 * only entity construction moves. At a run's start (after the bot joined) this resets those, the level's random and
 * the bot player's random (items it throws) to fixed seeds derived from {@code salt} (MCB_SEED), optionally perturbed
 * by MCB_DETRAND_SALT (see {@link #SALT_X}).
 * Without the agent loaded, or without MCB_DETRAND, it does nothing.
 */
public final class DetRand {
    private DetRand() { }
    public static final boolean ON = System.getenv("MCB_DETRAND") != null;

    /**
     * MCB_DETRAND_SALT=&lt;long&gt; (placebo arm of targeted A/Bs, coordinator 12-10; a MODEL-NEUTRAL PERTURBATION, never a
     * default): a value mixed into the {@code salt} of {@link #reset}, so that the level's random, the random-tick
     * position LCG, the bot player's random, the drop random and the entity-seed counter start elsewhere, while the
     * world seed, the site, the seed column and every bot decision rule stay as they are. Unset (or 0): {@link
     * #SALT_X} is 0 and nothing changes, bit for bit. n != 0 gives a non-zero mix (odd multiplier and xor-shift are
     * bijections). Needs MCB_DETRAND (a salt without it would silently do nothing: {@link #reset} refuses that).
     */
    public static final long SALT_X = saltX(System.getenv("MCB_DETRAND_SALT"));
    static long saltX(String v) {
        if (v == null || v.trim().isEmpty()) return 0L;
        long n;
        try { n = Long.parseLong(v.trim()); }
        catch (NumberFormatException e) { throw new IllegalStateException("MCB_DETRAND_SALT must be a long, got '" + v + "'"); }
        long x = n * 0x9E3779B97F4A7C15L;
        return x ^ (x >>> 29);
    }

    /**
     * (hostdiff, 12-08) MCB_DETRAND: sets the server's entity id counter ({@code ServerLevel.ENTITY_COUNTER}) to a
     * fixed value, so that a run does not depend on how many entities earlier runs in the same JVM made. Without it
     * the counter carries over from build to build, and the number of item entities a build's end leaves (the wipe
     * drops the supply chests' contents in stacks split by the level's random, which the chunk-ticking shuffle draws
     * from a timing-dependent number of times) varies run to run. A resting item moves only when
     * (tickCount + id) % 4 == 0, so a shifted id changes when drops slide and get picked up, and the client env's
     * later builds diverge. Called twice per run: {@link #PLAYER_IDS} just before the bot joins (so its id is fixed
     * too and lies far from the ids items take; the game skips ids in use, and a player id met by the item count
     * shifted every later item id by one) and {@link #ITEM_IDS} once the run's own players exist. ITEM_IDS = 2^24 + 2
     * has the remainder mod 4 the counter has at that point of the first build of a fresh JVM (player 1, oracle 2).
     */
    public static final int PLAYER_IDS = 1 << 30, ITEM_IDS = (1 << 24) + 2;
    public static void resetEntityIds(int next) {
        if (!ON) return;
        try {
            java.lang.reflect.Field f = net.minecraft.server.level.ServerLevel.class.getDeclaredField("ENTITY_COUNTER");
            f.setAccessible(true);
            ((java.util.concurrent.atomic.AtomicInteger) f.get(null)).set(next);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    public static void reset(Env env, BotClient bc, long salt) {
        if (!ON) {
            if (SALT_X != 0) throw new IllegalStateException("MCB_DETRAND_SALT set but MCB_DETRAND is not: the salt would do nothing");
            return;
        }
        salt ^= SALT_X;   // MCB_DETRAND_SALT (placebo arm); 0 when unset
        Class<?> hook;
        try { hook = Class.forName("DetRandHook"); }
        catch (ClassNotFoundException e) { throw new IllegalStateException("MCB_DETRAND set but the JVM has no -javaagent:detrand.jar"); }
        try {
            java.lang.reflect.Field f = Class.forName("net.minecraft.world.level.levelgen.RandomSupport").getDeclaredField("SEED_UNIQUIFIER");
            f.setAccessible(true);
            ((java.util.concurrent.atomic.AtomicLong) f.get(null)).set(8682522807148012L ^ salt);
            env.level.getRandom().setSeed(0x5DEECE66DL ^ salt);
            // (simsurv) the random-tick position LCG (Level.randValue) starts from a thread-local random: reset it too, so
            // that random ticks (leaf decay, grass, snow, crops) repeat run to run
            java.lang.reflect.Field rv = net.minecraft.world.level.Level.class.getDeclaredField("randValue");
            rv.setAccessible(true);
            rv.setInt(env.level, (int) (0x2F6B1C3DL ^ salt ^ (salt >>> 32)));
            bc.player.getRandom().setSeed(0x2545F4914F6CDD1DL ^ salt);
            hook.getMethod("reset", long.class).invoke(null, 0x9E3779B97F4A7C15L ^ salt);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
}
