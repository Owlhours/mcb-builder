package mcb.headless;

import java.util.ArrayList;
import java.util.List;
import mcb.bot.Builder;
import mcb.bot.Grid;
import mcb.build.Judge;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.env.BotClient;
import mcb.env.Env;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;

/**
 * Staged depot runs: a big build that reaches 48 game hours while still making steady progress goes on into the next
 * 48-hour stretch. On by default (53 depot pairs: 20 -> 29 passes, none lost, builds that passed before identical); a build
 * that ends within 48 hours never notices. MCB_STAGE=off (or 0): one stretch of 48 hours, as before.
 *
 *   MCB_STAGE=restart   (default) each stage after the first is a NEW bot on the world as it stands (a player logging back on):
 *                       same body, inventory and chests, a fresh planner whose picture is read from the world; the
 *                       temporary blocks still standing are taken over as its own (Builder.adoptStanding)
 *   MCB_STAGE=cont      one bot over all stages (stage accounting only: rows at each boundary, the reserve held)
 *   MCB_STAGE_TICKS     stage length (default 3,456,000 = 48 h)
 *   MCB_STAGE_MAX       most stages (default 8)
 *   MCB_STAGE_WIN       progress window in run ticks (default 432,000 = 6 h; spans a stage boundary if need be)
 *   MCB_STAGE_MIN / MCB_STAGE_FRAC   steady = gain over the window >= max(MIN, FRAC x target cells) (2,000 / 0.005)
 *
 * The decision is taken where the bot would leave the main pass for the clean-up (Builder.timeShort reached): steady
 * and not the last allowed stage = "goes on" (no reserve on this stage, it builds to the stage end, scaffolding stays
 * up); else this stage is the last and the clean-up runs as always. A build that finishes inside a stage never asks.
 * So it is asked BEFORE the 48 hours are over, once a stage: when less than 45 ticks for every temporary block standing plus 40,000 ticks
 * are left. With 10,000 standing that is 6.8 hours early, with 75,000 nearly the whole stage; the six hours looked back on may then lie
 * in the stage before. Measured like that (53 pairs, 20 -> 29 passes). The rows' "asked_at" says when (ticks into the stage).
 * One row per stage ({@link #rows}, written by Ladder next to the rung); the build's own row is the final judged one.
 */
public final class StageRun {
    private StageRun() { }
    static final String MODE = mcb.bot.Sw.env("MCB_STAGE");
    public static final boolean ON = MODE != null && !MODE.isBlank() && !"0".equals(MODE.trim()) && !"off".equals(MODE.trim());
    /** Is this run staged? The default is for plain depot runs of the full 48 hours: a run with a shorter limit of its own, or one that a
     *  rung prepares (onStart: block drops and the like, never measured with stages), is staged only when MCB_STAGE is set by hand. */
    public static boolean on(long tickLimit, boolean prepared) {
        return on(ON, mcb.bot.Sw.given("MCB_STAGE"), tickLimit, prepared);
    }
    static boolean on(boolean on, boolean given, long tickLimit, boolean prepared) {
        return on && (given || tickLimit == BuildRun.TICK_LIMIT && !prepared);
    }
    static final boolean CONT = "cont".equals(MODE == null ? "" : MODE.trim());
    static long env(String k, long d) { String v = System.getenv(k); return v == null || v.isBlank() ? d : Long.parseLong(v.trim()); }
    static final long S = env("MCB_STAGE_TICKS", BuildRun.TICK_LIMIT);
    static final int MAX = (int) env("MCB_STAGE_MAX", 8);
    static final long WIN = env("MCB_STAGE_WIN", 432000);
    static final long MIN = env("MCB_STAGE_MIN", 2000);
    static final double FRAC = System.getenv("MCB_STAGE_FRAC") == null ? 0.005 : Double.parseDouble(System.getenv("MCB_STAGE_FRAC").trim());
    static final long EVERY = env("MCB_STAGE_SAMPLE", 24000);
    /** Temporary blocks taken down count as progress too (net fall of the standing count over the window), so a stage
     *  that is through with building and busy with the clean-up goes on (on with
     *  MCB_STAGE). MCB_STAGE_CLEAN=0: built cells only. */
    static final boolean CLEAN = !"0".equals(System.getenv("MCB_STAGE_CLEAN"));

    public static final String HEADER = String.join("\t", "build", "seed", "rung", "env", "stage", "mode", "stage_start", "stage_ticks", "status", "pass",
        "missing", "wrong", "leftover", "done_cells", "target_cells", "gain_win", "need", "decision", "standing", "adopted", "adopt_diff",
        "placed", "scaf_placed", "scaf_removed", "trips", "wall_ms", "stage_limit", "stage_max", "asked_at");
    /** Rows of the run that ended (without the first four columns: Ladder adds build, seed, rung, env). */
    public static final List<String> rows = new ArrayList<>();
    /** Set by the runner (Ladder) before a run: the build id and seed, for the stage traces' names. */
    public static String build = "build"; public static int seed;

    /** What BuildRun needs after the stages: the last bot, its trace writer, and the earlier stages' counts. */
    public static final class Result {
        public Builder b; public TraceWriter tw; public Grid grid;
        public long ticks0, placed0, broken0, trips0, scafPlaced0, scafRemoved0, replans0, peak;
        public int stage;
    }

    // progress samples over the run clock
    static final List<long[]> samples = new ArrayList<>();
    static String decision = "";
    static long gain = -1, need;
    static long targetCells;
    /** Run tick at which the bot of this stage was asked whether the build goes on; -1 = not asked (yet). */
    static long askedAt = -1;

    static void sample(long t, long done, long standing) { if (samples.isEmpty() || samples.get(samples.size() - 1)[0] < t) samples.add(new long[] { t, done, standing }); }

    /** Asked at the clean-up reserve of stage k (0-based) at run tick now. */
    static boolean goOn(int k, long now, long done, long standing) {
        sample(now, done, standing);
        askedAt = now;
        need = Math.max(MIN, (long) Math.ceil(FRAC * targetCells));
        long[] then = samples.get(0);
        for (long[] s : samples) if (s[0] <= now - WIN) then = s;
        gain = done - then[1] + (CLEAN ? Math.max(0, then[2] - standing) : 0);
        if (k + 1 >= MAX) { decision = "last (cap " + MAX + ")"; return false; }
        boolean go = gain >= need;
        decision = go ? "goes on" : "stops (gain " + gain + " < " + need + ")";
        return go;
    }

    /** The world as it stands into a grid's picture (a new bot looking round). */
    static void readWorld(Env env, Grid g) {
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int y = g.y0; y < g.y0 + g.ny; y++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) {
            int id = Block.getId(env.level.getBlockState(q.set(x, y, z)));
            g.cur[g.idx(x, y, z)] = (char) (StateInfo.air[id] ? 0 : id);
        }
    }

    static String row(int k, long start, long ticks, String status, Judge.Result j, long done, String dec, long standing, long adopted, long adoptDiff, Builder b, long wallMs) {
        long asked = askedAt < 0 ? -1 : askedAt - start; askedAt = -1;
        return String.join("\t", "" + (k + 1), CONT ? "cont" : "restart", "" + start, "" + ticks, status, j == null ? "" : j.pass ? "1" : "0",
            j == null ? "" : "" + j.missing, j == null ? "" : "" + j.wrong, j == null ? "" : "" + j.leftover, "" + done, "" + targetCells, "" + gain, "" + need, dec,
            "" + standing, "" + adopted, "" + adoptDiff, "" + b.placed, "" + b.scaffoldPlaced, "" + b.scaffoldRemoved, "" + b.trips, "" + wallMs, "" + S, "" + MAX, "" + asked);
    }

    static Judge.Result judgeNow(Env env, Site site, Target target) {
        char[] snap = site.snapshot(mcb.mc.Convert.view(env.level));
        return Judge.judge(target, snap, new mcb.mc.GameSurvival(env.level));
    }

    /** The stage can end between the click that opens a chest and the bot's closing it: a screen still open is closed here (one
     *  client tick, not the bot's, not traced). The next bot starts with a restock, where the stray-screen guard is off: it
     *  could not walk, or read the open chest as the one it wants. */
    static void closeLeftScreen(BotClient client) {
        if (!client.screenOpen()) return;
        Runnable after = client.afterTick; var tap = client.tap;
        client.afterTick = null; client.tap = null;
        try { client.closeScreen(); client.tick(); } finally { client.afterTick = after; client.tap = tap; }
    }

    /** Runs the build in stages (in place of b.run()). */
    /** hand = { first stage's Builder, its TraceWriter or null }; both slots are cleared here, so that nothing keeps an
     *  earlier stage's bot, grid or trace buffers alive once the next stage has started (they held 2 GB on one large build). */
    public static Result run(Env env, BotClient client, Site site, Target target, java.util.function.Supplier<Grid> newGrid, Object[] hand, mcb.env.ServerOracle oracle, long wallLimitMs) {
        Builder b0 = (Builder) hand[0]; TraceWriter tw0 = (TraceWriter) hand[1]; hand[0] = hand[1] = null;
        rows.clear(); samples.clear(); askedAt = -1; decision = ""; gain = -1; need = 0;
        Result r = new Result();
        long w0 = System.currentTimeMillis();
        final Builder[] cur = { b0 };
        final long[] base = { 0 };
        final int[] stage = { 0 };
        final long[] stageStart = { 0 };
        targetCells = countTarget(target);
        sample(0, b0.doneCells(), b0.tempCount());
        b0 = null;
        Runnable prev = client.afterTick;
        long[] stageW = { w0 };
        client.afterTick = () -> {
            if (prev != null) prev.run();
            Builder b = cur[0];
            long now = base[0] + b.ticks;
            if (b.ticks % EVERY == 0) sample(now, b.doneCells(), b.tempCount());
            // cont: the stage ends while the reserve is held: a row, and the bot carries on into the next stage
            if (CONT && b.stageHeld && b.ticks + 1 - b.freed >= b.maxTicks) {
                long done = b.doneCells();
                Judge.Result j = judgeNow(env, site, target);
                rows.add(row(stage[0], stageStart[0], now + 1 - stageStart[0], "stage end", j, done, decision, b.tempCount(), 0, 0, b, System.currentTimeMillis() - stageW[0]));
                stageW[0] = System.currentTimeMillis();
                stage[0]++; stageStart[0] = now + 1;
                b.maxTicks += S; b.stageHeld = false; b.stageAsked = false; decision = "";
            }
        };
        try {
            while (true) {
                Builder b = cur[0];
                int k = stage[0];
                b.maxTicks = S;
                if (wallLimitMs > 0) b.wallLimitMs = Math.max(1, wallLimitMs - (System.currentTimeMillis() - w0));
                b.stageGoOn = () -> goOn(stage[0], base[0] + cur[0].ticks, cur[0].doneCells(), cur[0].tempCount());
                try { b.run(); } catch (RuntimeException e) { b.status = "crash: " + e; }
                boolean next = !CONT && b.stageHeld && "out of time".equals(b.status) && !b.died;
                if (!next) { r.stage = stage[0]; r.ticks0 = base[0]; r.b = b; r.tw = tw0; finalStart = stageStart[0]; finalW = stageW[0]; finalAdopted = b.stageAdopted; finalDiff = lastDiff; return r; }
                // the stage ends and the build goes on: the bot logs off with its scaffolding standing
                it.unimi.dsi.fastutil.ints.IntOpenHashSet standing = b.standingSet();
                long done = b.doneCells();
                if (tw0 != null) try { tw0.botDone(b, null); } catch (Throwable e) { tw0 = tw0.drop("botDone", e); }
                for (int i = 0; i < 5; i++) { env.tickServer(); if (tw0 != null) try { tw0.settleTick(); } catch (Throwable e) { tw0 = tw0.drop("settleTick", e); } }
                char[] snap = site.snapshot(mcb.mc.Convert.view(env.level));
                mcb.mc.GameSurvival surv = new mcb.mc.GameSurvival(env.level);
                Judge.Result j = Judge.judge(target, snap, surv);
                if (tw0 != null) {
                    try {
                        tw0.judged(j, snap, surv);
                        java.util.Map<String, Object> meta = new java.util.HashMap<>();
                        meta.put("runner", "BuildRun"); meta.put("env", "depot"); meta.put("build", build); meta.put("seed", seed); meta.put("stage_trace", k + 1);
                        meta.put("stage", k + 1); meta.put("stage_start", stageStart[0]);
                        tw0.write(null, null, meta);
                    } catch (Throwable e) { TraceWriter.failed("stage trace not written", e); }
                    if (client.tap == tw0) client.tap = null;
                    if (mcb.bot.Trace.sink == tw0) mcb.bot.Trace.sink = null;
                }
                rows.add(row(k, stageStart[0], b.ticks, b.status, j, done, decision, standing.size(), b.stageAdopted, lastDiff, b, System.currentTimeMillis() - stageW[0]));
                r.placed0 += b.placed; r.broken0 += b.broken; r.trips0 += b.trips; r.scafPlaced0 += b.scaffoldPlaced; r.scafRemoved0 += b.scaffoldRemoved; r.replans0 += b.replans;
                r.peak = Math.max(r.peak, b.scaffoldPeak);
                base[0] += b.ticks; stageStart[0] = base[0]; stageW[0] = System.currentTimeMillis();
                decision = "";
                closeLeftScreen(client);
                // the next stage: a new bot, its picture read from the world, its standing temporary blocks taken over
                Grid g2 = newGrid.get();
                readWorld(env, g2);
                if (tw0 != null) { tw0 = new TraceWriter(env, client, site, target, g2); client.tap = tw0; mcb.bot.Trace.sink = tw0; mcb.bot.Trace.full = TraceWriter.FULL; }
                Builder b2 = new Builder(client, g2, site, oracle, BuildRun.rules());
                b2.verbose = b.verbose;
                b2.adoptStanding();
                it.unimi.dsi.fastutil.ints.IntOpenHashSet now2 = b2.standingSet();
                int diff = 0;
                for (int i : now2) if (!standing.contains(i)) diff++;
                for (int i : standing) if (!now2.contains(i)) diff++;
                lastDiff = diff;
                if (mcb.bot.Trace.sink != null) mcb.bot.Trace.sink.event(0, "stage_start", mcb.bot.Trace.NO, 0, 0, "stage " + (k + 2) + " at run tick " + base[0] + ": " + now2.size() + " temporary blocks taken over (" + diff + " differ from the last stage's own)");
                BuildRun.current = b2;
                cur[0] = b2;
                stage[0]++;
            }
        } finally {
            client.afterTick = prev;
        }
    }
    static long finalStart, finalW, finalAdopted, lastDiff;

    static long countTarget(Target t) { long n = 0; for (char c : t.ids) if (c != 0 && !StateInfo.secondary[c]) n++; return n; }

    /** The last stage's row, once BuildRun has judged the build. */
    public static void finish(Result r, Judge.Result j) {
        Builder b = r.b;
        boolean fin = b.status.equals("done") || b.status.equals("built");
        String dec = fin && !b.stageHeld ? "finished" + (decision.startsWith("stops") || decision.startsWith("last") ? " after: " + decision : "") : decision.isEmpty() ? b.status : decision + (fin ? ", finished" : "");
        rows.add(row(r.stage, finalStart, r.ticks0 + b.ticks - finalStart, b.status, j, b.doneCells(), dec, b.tempCount(), r.stage > 0 && !CONT ? finalAdopted : 0, r.stage > 0 && !CONT ? finalDiff : 0, b, System.currentTimeMillis() - finalW));
    }
    static long finalDiff;
}
