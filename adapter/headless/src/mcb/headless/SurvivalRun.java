package mcb.headless;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import mcb.bot.Builder;
import mcb.bot.Grid;
import mcb.build.Judge;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.env.BotClient;
import mcb.env.Env;
import mcb.schem.Schem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * (survival env) One build in hard-mode survival on natural terrain, with the client mod's planner (as {@link ClientRun}).
 * See /work/SURVIVAL-ENV.md (mcb-builder docs/SURVIVAL-ENV.md) for every rule; in short:
 * <ul>
 * <li>world: the real 26.2 overworld from a seed ({@link Env#bootSurvival}), hard, mobs, day/night, weather, hunger;</li>
 * <li>site: a land location from the seed and the build ({@link SurvivalSite}); the build's floor (its lowest layer)
 *     at the median ground height of the footprint; the footprint's terrain is left as generated (non-target terrain
 *     inside the box is in the way and must be cleared: the judge counts it as leftover); below the floor nothing is
 *     changed;</li>
 * <li>supply hut: a lit wooden hut with a door, a bed (respawn point) and as many double chests as the supplies
 *     need, overwriting the terrain on the flattest spot beside the box; exact bill of materials + temporary blocks:
 *     survival env 2 (owner 12-10, the default) {@link #LOOSE_ENV2} loose blocks and {@link #SCAF_ENV2} scaffolding,
 *     effectively unlimited, and no death cap; env 1 ({@code MCB_SURV_ENV=1}) capped as the capped env (-Dloose/-Dscaf,
 *     256 + 64) and 12 deaths at most; a spare kit chest;</li>
 * <li>the bot starts in the hut wearing max-enchanted netherite armour, carrying max-enchanted netherite tools and
 *     food (all unbreakable unless MCB_SURV_BREAKABLE);</li>
 * <li>deaths: the bot respawns at the bed and walks back for its items; all recovered = the run goes on, else the
 *     whole site is reset to its initial state and the run goes on with the clock still running.</li>
 * </ul>
 */
public final class SurvivalRun {
    private SurvivalRun() { }

    /** Survival env version (row column surv_env; abcheck refuses to pair rows of different versions). 2 (owner 12-10):
     *  scaffolding effectively unlimited in the hut; 1: scaffolding capped as the capped env (the -Dscaf / -S<n> value). */
    public static final int ENV = envInt("MCB_SURV_ENV", 3);
    /** (coordinator 12-10) env 3 = env 2 + MCBX_DETSHUFFLE=1 (a model change: vanilla's unseeded shuffles reseeded from
     *  the world seed, so the builds that did not repeat now do). The detrand agent reads the switch at start-up, so an
     *  env-3 run refuses to start without it. */
    static final boolean DETSHUFFLE = "1".equals(System.getenv("MCBX_DETSHUFFLE"));
    /** (survmid, owner 12-10: default on) MCB_LOGOFF=night; MCB_LOGOFF=off turns it off. Read when a run starts (Sw's
     *  survival-only default needs Sw.survivalWorld() first). */
    static boolean logoff() { return "night".equals(mcb.bot.Sw.env("MCB_LOGOFF")); }
    /** The row's surv_env value: the env version, "+logoff" when the nights are log-offs (owner 12-10: those rows never
     *  pair with older ones; abcheck refuses mixed surv_env values). */
    /** (owner R069 12-11) MCB_HARNESS_FALLS (BotPlayer: on whenever the variable is set) is part of the env: rows and traces
     *  say "+falls", so a falls-on null never pairs with falls-off rows (abcheck refuses mixed surv_env values). */
    static final boolean FALLS = System.getenv("MCB_HARNESS_FALLS") != null;
    /** MCB_HARNESS_GRAZE, MCB_HARNESS_SWIM (BotPlayer, each on with 1) change the body, so they are part of the env in the same way. */
    static final boolean GRAZE = "1".equals(System.getenv("MCB_HARNESS_GRAZE")), SWIM_BODY = "1".equals(System.getenv("MCB_HARNESS_SWIM"));
    static String survEnvTag() { return ENV + (logoff() ? "+logoff" : "") + (FALLS ? "+falls" : "") + (GRAZE ? "+graze" : "") + (SWIM_BODY ? "+hswim" : "") + (SPARE > 0 ? "+spare" + SPARE : "") + (PORCH_OUT ? "+porch" : ""); }
    /** MCB_SURV_PORCH=1: the hut's plank path ends one block outside the build's box. Without it the path's last row lies in the box: up to
     *  three cells of the box's floor become planks (a sapling cannot stand there) or a hole. Env change: marker "+porch". */
    static final boolean PORCH_OUT = "1".equals(System.getenv("MCB_SURV_PORCH"));
    /** (owner 12-11, "it can just make more chests or we start with empty chests at the beginning") MCB_SURV_SPARE=<n>: the
     *  hut gets n EMPTY double chests (registered containers, before the spare-kit chest) for put-backs: the kit filled
     *  ~374 of 378 slots and a put-back had nowhere to go (a2247ce0 salt 4: full-inventory deadlock). n = 4 (216 stacks)
     *  from data: debris TAKEN IN over a run in the q0e3 null + big8 traces (338 runs) is at most 191 stacks
     *  (a2247ce0 mid12; p99 99, p95 37, median 9; held at once at most 27 = a full inventory). Env change: the surv_env
     *  marker says "+spare<n>". 0 = the old hut. */
    static final int SPARE = envInt("MCB_SURV_SPARE", 4);
    /** Env 2's scaffolding stock: two double chests (6,912). The most a capped run ever had standing at once was 788
     *  temporary pieces and the most it never got back 140 (645 survival rows, 12-10), so no run comes near it; the
     *  rows' scaf_min_avail says how close each run came. A fixed stock, not a restock: a refill the bot does not see
     *  would leave its picture of the chests stale (it would never go back for scaffolding it thinks is gone). */
    static { if (ENV >= 3 && !DETSHUFFLE) throw new IllegalStateException("survival env 3 needs MCBX_DETSHUFFLE=1 (and MCB_DETRAND=1); MCB_SURV_ENV=2 for env 2 without it"); }
    public static final int SCAF_ENV2 = envInt("MCB_SURV_SCAF", 6912);
    /** Env 2's loose temporary blocks (owner 12-10: unlimited too), the same reasoning and size as the scaffolding. */
    public static final int LOOSE_ENV2 = envInt("MCB_SURV_LOOSE", 6912);
    public static final int LOOSE = ENV >= 2 ? LOOSE_ENV2 : Integer.getInteger("loose", 256), SCAF = ENV >= 2 ? SCAF_ENV2 : Integer.getInteger("scaf", 64);
    /** Reject sites whose estimated ground range over the footprint exceeds this (blocks); 0 = keep any. */
    public static final int RELIEF = envInt("MCB_SURV_RELIEF", 12);
    /** A run for which SurvivalSite found no fit site stops before the bot starts, status "unfit: no site": its row says nothing
     *  about the bot. MCB_SURV_NOSITE=build: it builds on the last rejected candidate, as before. */
    static final boolean NOSITE_BUILD = "build".equals(System.getenv("MCB_SURV_NOSITE"));
    /** Breakable tools with mending + a chest of experience bottles (final mode). */
    public static final boolean BREAKABLE = System.getenv("MCB_SURV_BREAKABLE") != null;
    /** Tick limit of a run (all segments, the clock runs through deaths and resets). */
    public static final long TICK_LIMIT = envInt("MCB_SURV_TICKS", 48 * 3600 * 20);

    // ---- (timer, MCB_TIMER) ----
    /** The builder now running: its activity switches the timer on and off, and its tick budget is kept in game ticks. */
    static volatile Builder timerBody;
    /** MCB_TIMER_WHEN: trip (default; owner 12-10 + orchestrator 12:50: the timer is on while the bot walks a route, activity
     *  "travel", outside the build site: supply runs and the walks to and from the build; off for walks inside the site between
     *  placements, and never in a fight), travel (every route walk) or always. */
    static final String TIMER_WHEN = mcb.bot.Sw.env("MCB_TIMER_WHEN") == null ? "trip" : mcb.bot.Sw.env("MCB_TIMER_WHEN");   // (bundle 12-11: default "travel" in Sw.DEFAULTS)
    /** MCB_TIMER_SITE: "inside the build site" = the player's block x/z within the build's footprint box grown by this many
     *  blocks (default 3; the hut stands GAP = 4 blocks off the box, so walks to the hut chests count as supply runs). Any y. */
    static final int TIMER_SITE = envInt("MCB_TIMER_SITE", 3);
    /** The build's footprint box (x0, z0, x1, z1), set when the site is known. */
    static int[] timerSite;
    /** (timer) Sent ticks of route walks (activity travel, no fight) inside / outside the site rule. */
    static long travelSiteTicks, travelOutTicks;
    static java.util.function.BooleanSupplier timerGate(BotClient client) {
        travelSiteTicks = travelOutTicks = 0;
        switch (TIMER_WHEN) {
            case "always": return () -> true;
            case "travel": case "trip": {
                boolean trip = TIMER_WHEN.equals("trip");
                return () -> {
                    Builder tb = timerBody;
                    if (tb == null || !"travel".equals(mcb.bot.ModView.activity(tb))) return false;
                    int[] b = timerSite;
                    int x = net.minecraft.util.Mth.floor(client.player.getX()), z = net.minecraft.util.Mth.floor(client.player.getZ());
                    boolean inSite = b != null && x >= b[0] - TIMER_SITE && x <= b[2] + TIMER_SITE && z >= b[1] - TIMER_SITE && z <= b[3] + TIMER_SITE;
                    if (inSite) travelSiteTicks++; else travelOutTicks++;
                    return !(trip && inSite);
                };
            }
            default: throw new IllegalArgumentException("MCB_TIMER_WHEN: trip, travel or always: " + TIMER_WHEN);
        }
    }
    /** At most this many deaths, then the run stops ("too many deaths"). */
    /** Deaths after which a run stops: env 1 12; env 2 (owner 12-10) none, only the 48 h clock ends a run (deaths are
     *  still counted and reported). MCB_SURV_MAXDEATHS sets it in either env. */
    public static final int MAX_DEATHS = envInt("MCB_SURV_MAXDEATHS", ENV >= 2 ? Integer.MAX_VALUE : 12);
    /** Radius (blocks) round the bot in which mobs count as encountered. */
    public static final int MOB_R = envInt("MCB_SURV_MOBR", 16);
    /** Gap between the build box and the hut's front wall. */
    static final int GAP = 4;

    static final boolean TOOLS = mcb.bot.Sw.env("MCB_TOOLS") != null;
    /** MCB_SURV_TORCHES=<n>: the kit carries n torches (for MCB_TORCHES). */
    static final int TORCH_KIT = envInt("MCB_SURV_TORCHES", 0);
    /** (survival) MCB_FLOODGUARD: see clearable. */
    static final boolean FLOOD_GUARD = mcb.bot.Sw.env("MCB_FLOODGUARD") != null;
    /** MCB_SURV_SLACK: the client env's extra material (n + max(4, n/20) of each kind) instead of the exact bill. */
    static final boolean SLACK = mcb.bot.Sw.env("MCB_SURV_SLACK") != null;
    /** (survival3) MCB_SURV_SLACK=<p>%[,<min>]: spare stock of p percent of each kind (at least min, default 1) instead of
     *  the round-1 formula; plain MCB_SURV_SLACK=1 keeps n + max(4, n/20). */
    static final double SLACK_PCT; static final int SLACK_MIN;
    static {
        String v = mcb.bot.Sw.env("MCB_SURV_SLACK"); double p = -1; int m = 1;
        if (v != null && v.contains("%")) { String[] a = v.split(","); p = Double.parseDouble(a[0].replace("%", "").trim()); if (a.length > 1) m = Integer.parseInt(a[1].trim()); }
        SLACK_PCT = p; SLACK_MIN = m;
    }
    static int slack(int n) { return !SLACK ? 0 : SLACK_PCT < 0 ? Math.max(4, n / 20) : Math.max(SLACK_MIN, (int) Math.ceil(n * SLACK_PCT / 100.0)); }
    /** MCB_RECOVER: full item recovery after a death (see recover()); off = the round-1 walk back and pick up. */
    static final boolean RECOVER = mcb.bot.Sw.env("MCB_RECOVER") != null;
    /** MCB_RECOVER_NONIGHT: the bot that goes back for its items does not first wait the night out in the hut (its drops would
     *  despawn meanwhile, and the site is reset); with MCB_RECOVER_WAIT recover() waits for daylight where the drops last that long. */
    static final boolean RECOVER_NONIGHT = mcb.bot.Sw.env("MCB_RECOVER_NONIGHT") != null;
    /** (client parity, plan Q9) MCB_SURV_TOOLHINT=off: the harness does not hand the bot its kit's item ids (tools,
     *  sword); the bot picks them from its own inventory (Builder.pickKit, mcb.bot.KitPicker) at the start of every
     *  segment, as the client mod does. Default: the hint, as before. With MCB_TOOLSCAN the client mod's whole path. */
    static final boolean TOOLHINT = !"off".equals(System.getenv("MCB_SURV_TOOLHINT"));
    /** MCB_RECOVER_JUDGE=kit: kit items (armour, tools, food) replaced from the spare-kit chest count as recovered;
     *  default (strict): every item must come back by pickup. Only with MCB_RECOVER. */
    static final boolean JUDGE_KIT = RECOVER && "kit".equals(mcb.bot.Sw.env("MCB_RECOVER_JUDGE"));
    /** MCB_RECOVER_WAIT: before going back, wait in the hut while hostile mobs are near the death spot (as long as the
     *  despawn timer allows). Only with MCB_RECOVER. */
    static final boolean RECOVER_WAIT = RECOVER && mcb.bot.Sw.env("MCB_RECOVER_WAIT") != null;
    /** Ticks a dropped item lies before it despawns (vanilla ItemEntity.LIFETIME). */
    static final int DESPAWN = 6000;
    /** (runner) System.currentTimeMillis() after which the run stops ("wall limit"); 0 = none. */
    public static long wallDeadline;

    /** (ckpt-resume fix 12-11) Ckpt.worldFp: the clock, the weather and every non-player entity of the level (type, block
     *  position, item kind and count or health), sorted, so the iteration order does not matter. Read-only; only computed at
     *  checkpoint / timeline ticks. */
    static long worldFp(Env env) {
        var level = env.level;
        java.util.ArrayList<long[]> es = new java.util.ArrayList<>();
        for (Entity e : level.getAllEntities()) {
            if (e instanceof net.minecraft.server.level.ServerPlayer) continue;
            long extra = e instanceof ItemEntity ie ? ((long) Item.getId(ie.getItem().getItem()) << 8 | ie.getItem().getCount())
                : e instanceof LivingEntity le ? Float.floatToIntBits(le.getHealth()) : 0;
            es.add(new long[] { net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getId(e.getType()), e.getBlockX(), e.getBlockY(), e.getBlockZ(), extra });
        }
        es.sort((x, y) -> java.util.Arrays.compare(x, y));
        long h = 0x9e3779b97f4a7c15L;
        var wd = level.getWeatherData();
        long[] head = { env.clockTicks(), wd.isRaining() ? 1 : 0, wd.isThundering() ? 1 : 0, wd.getRainTime(), wd.getThunderTime(), wd.getClearWeatherTime(), es.size() };
        for (long v : head) h = Long.rotateLeft((h ^ v) * 0x100000001b3L, 29);
        for (long[] r : es) for (long v : r) h = Long.rotateLeft((h ^ v) * 0x100000001b3L, 29);
        return h;
    }

    static int envInt(String k, int d) { String v = System.getenv(k); return v == null || v.isBlank() ? d : Integer.parseInt(v.trim()); }

    public static final class Outcome {
        public Judge.Result judge;
        public String status = "";
        public long ticks, placed, broken, scaffoldPlaced, scaffoldLeft, trips, targetBlocks, wallMs;
        public long[] ladder = new long[6];
        public String skips = "";
        /** The survival columns, in order (documented in SURVIVAL-ENV.md). */
        public final LinkedHashMap<String, String> cols = new LinkedHashMap<>();
    }

    /** Per-run statistics, updated every client tick. */
    static final class Stats {
        long ticks, nightTicks, waterTicks, underTicks, minAir = 300, rainTicks;
        double swim, damage, minHp = 20;
        final TreeMap<String, Double> dmgBy = new TreeMap<>();
        final TreeMap<String, Integer> mobsSeen = new TreeMap<>();
        final java.util.HashSet<java.util.UUID> seen = new java.util.HashSet<>();
        final TreeMap<String, Integer> engage = new TreeMap<>();
        final HashMap<Integer, Object[]> open = new HashMap<>();   // mob id -> {type, startTick, hurt(bool)}
        int foodEaten, deaths, resets, itemsLost, recovered;
        // (env 2) scaffolding available (inventory + hut chests), sampled every 100 ticks: lowest, and samples at 0
        long scafMinAvail = Long.MAX_VALUE, scafZeroSamples, scafZeroTick = -1;
        final List<String> causes = new ArrayList<>();
        int toolBreaks, kitLost;
        // (recovery metrics; every arm) death episodes recovered fully / partly / not at all; items not picked back by
        // kind; kit items replaced from the spare-kit chest; ticks from the death to the end of the recovery; drops by fate
        int recFull, recPart, recNone, lostKit, lostMat, lostTemp, kitReplaced, recDeaths;
        long recTicks, recWait;
        int recEaten;   // food items eaten during the current recovery (MCB_RECOVER: not a loss)
        final DropTracker drops = new DropTracker();
        long meals, sleeps, bedTicks, toolSwaps, hutNights, torches, flees, fleeTicks, silkBreaks;
        long staleGiveUps, oosMemoSkips;   // (survmid) MCB_FIGHTSTALE, MCB_OOSMEMO
        long chestDirects0 = mcb.bot.Builder.chestDirects;   // (survmid) MCB_CHESTDIRECT: the count at this run's start
        long treeCleanPieces, treesFelled, treeLogs, treeLogsLeft, leavesHand, leavesDecayed, leavesTimedOut, clearTicks;   // (survmid) TREEFELL
        int lastTools = -1;
        float lastHp = -1, lastAbs; int lastFood = -1;
        double lx = Double.NaN, lz;
        String lastDmg = "";
    }

    public static Outcome run(Env env, Schem schem, String build, long wseed) {
        long w0 = System.currentTimeMillis();
        StateInfo.init();
        Outcome out = new Outcome();
        Stats st = new Stats();
        statsNow = st;
        Target target = new Target(schem);
        out.targetBlocks = target.blocks;
        var level = env.level;
        // ---- the site
        long salt = wseed * 1000003L + build.hashCode();
        if (DetProbe.DIR != null) System.err.println("detidh R0 " + System.identityHashCode(new Object()));
        int[] pick = SurvivalSite.pick(env, salt, target.sx, target.sz, RELIEF);
        if (DetProbe.DIR != null) System.err.println("detidh R1 " + System.identityHashCode(new Object()));
        int ox = pick[0], oz = pick[1];
        // generate and keep loaded the whole neighbourhood (hut candidates included)
        int reach = Math.max(Math.max(target.sx, target.sz) + 40, 72);
        SiteCache.before(env, wseed, ox - reach, oz - reach, ox + target.sx + reach, oz + target.sz + reach);   // (javaspeed) MCBX_SITECACHE: a kept site's chunks are loaded, not generated
        env.pinSite(ox - reach, oz - reach, ox + target.sx + reach, oz + target.sz + reach, ox + target.sx / 2, oz + target.sz / 2);
        // every chunk of the neighbourhood generated and loaded before anything is read (else unloaded columns read as
        // stone, and runs differ by how far the async loading got)
        if (DetProbe.DIR != null) System.err.println("detidh R2 " + System.identityHashCode(new Object()));
        DetProbe.build = build;
        loadAll(env, ox - reach, oz - reach, ox + target.sx + reach, oz + target.sz + reach);
        // MCB_SURV_TERRAIN=<dir>: the generated terrain of the neighbourhood is saved on the first run of a site and put back
        // exactly on later runs (vanilla's threaded feature placement differs a little from run to run), worldgen animals
        // removed; the file is also a block snapshot for the sims (TerrainCache)
        String tdir = System.getenv("MCB_SURV_TERRAIN");
        String terrainNote = "";
        if (tdir != null && !tdir.isBlank()) terrainNote = TerrainCache.apply(env, java.nio.file.Paths.get(tdir), wseed, ox - reach, oz - reach, ox + target.sx + reach, oz + target.sz + reach);
        int[] ground = new int[target.sx * target.sz];
        for (int z = 0; z < target.sz; z++) for (int x = 0; x < target.sx; x++) ground[z * target.sx + x] = groundTop(level, ox + x, oz + z);
        int[] sorted = ground.clone(); java.util.Arrays.sort(sorted);
        int oy = sorted[sorted.length / 2] + 1;
        if (oy <= level.getMinY() + 1) throw new IllegalStateException("site floor at the world bottom (floor_y " + oy + " at " + ox + "," + oz + "): the site's chunks were not read");
        int gmin = sorted[0], gmax = sorted[sorted.length - 1];
        String biome = SurvivalSite.biome(env, ox + target.sx / 2, oy, oz + target.sz / 2);
        int waterCells = 0, treeCells = 0, terrainInBox = 0;
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int y = oy; y < oy + target.sy; y++) for (int z = 0; z < target.sz; z++) for (int x = 0; x < target.sx; x++) {
            BlockState s = level.getBlockState(q.set(ox + x, y, oz + z));
            if (s.isAir()) continue;
            if (!s.getFluidState().isEmpty()) waterCells++;
            else if (s.is(BlockTags.LOGS) || s.is(BlockTags.LEAVES)) treeCells++;
            else if (!s.getCollisionShape(level, q).isEmpty()) terrainInBox++;
        }
        int holes = 0;
        for (int z = 0; z < target.sz; z++) for (int x = 0; x < target.sx; x++) if (ground[z * target.sx + x] < oy - 1) holes++;
        // ---- the hut
        Hut hut = Hut.plan(env, target, ox, oy, oz, stacksNeeded(target, ox, oy, oz));
        // ---- the grid: box + hut, margin 6; from below the lowest ground (max 16 under the floor) up as ClientRun
        int x0 = Math.min(ox, hut.minX - 2), z0 = Math.min(oz, hut.minZ - 2), x1 = Math.max(ox + target.sx - 1, hut.maxX + 2), z1 = Math.max(oz + target.sz - 1, hut.maxZ + 2);
        int m = 6;
        int gx0 = x0 - m, gz0 = z0 - m, gx1 = x1 + m, gz1 = z1 + m;
        // lowest ground in the grid's area (bounded)
        int low = oy - 1;
        for (int z = gz0; z <= gz1; z += 2) for (int x = gx0; x <= gx1; x += 2) low = Math.min(low, groundTop(level, x, z));
        int gy0 = Math.max(oy - 17, low - 1);
        int top = Math.min(8, level.getMaxY() - (oy + target.sy));
        int gy1 = Math.max(oy - 1 + target.sy + 1 + Math.max(0, top) - 1, hut.floorY + 6);
        // ---- snapshot for resets (grid area + 8, before the hut is built, then the hut is part of the snapshot)
        hut.build(env);
        // MCB_SURV_MOAT (swimming test): a closed ring of still water, 2 wide and 2 deep, 1..2 blocks out from the box,
        // between the build and the hut (its surface level with the build's support layer)
        if (System.getenv("MCB_SURV_MOAT") != null) {
            BlockState water = Blocks.WATER.defaultBlockState();
            for (int z = oz - 3; z < oz + target.sz + 3; z++) for (int x = ox - 3; x < ox + target.sx + 3; x++) {
                int d = Math.max(Math.max(ox - x, x - (ox + target.sx - 1)), Math.max(oz - z, z - (oz + target.sz - 1)));
                if (d < 1 || d > 2) continue;
                for (int y = oy - 3; y <= oy + 3; y++) level.setBlock(q.set(x, y, z), y <= oy - 1 && y >= oy - 2 ? water : y == oy - 3 ? Blocks.DIRT.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2 | 16);
            }
        }
        Snapshot snap0 = Snapshot.take(level, gx0 - 8, gy0 - 4, gz0 - 8, gx1 + 8, gy1 + 8, gz1 + 8);
        hut.fill(env, target, ox, oy, oz);
        int nx = gx1 - gx0 + 1, nz = gz1 - gz0 + 1, ny = gy1 - gy0 + 1;
        int seed = System.getenv("MCB_SEED") == null ? 0 : Integer.parseInt(System.getenv("MCB_SEED"));
        env.setFallDamage(true);
        // MCB_SURV_NOSKIP: as on a server with other players awake - sleeping never skips the night
        if (System.getenv("MCB_SURV_NOSKIP") != null) level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.PLAYERS_SLEEPING_PERCENTAGE, 101, env.server);
        // start time: early morning (day time 0 = sunrise) unless MCB_SURV_TIME
        env.setClockTicks(envInt("MCB_SURV_TIME", 1000));
        // weather: clear at the start, for a vanilla-like stretch (12000..180000 ticks) drawn from the seeds; then vanilla
        {
            var wd = level.getWeatherData();
            java.util.SplittableRandom wr = new java.util.SplittableRandom(wseed * 31 + seed);
            wd.setRaining(false); wd.setThundering(false); wd.setRainTime(0); wd.setThunderTime(0);
            wd.setClearWeatherTime(wr.nextInt(12000, 180000));
        }
        BotClient client = env.join("Bot" + Math.floorMod(ox / 64, 1000), hut.standX + 0.5, hut.floorY, hut.standZ + 0.5);
        client.player.setRespawnPosition(new net.minecraft.server.level.ServerPlayer.RespawnConfig(
            net.minecraft.world.level.storage.LevelData.RespawnData.of(level.dimension(), hut.bedHead, 0f, 0f), false), false);
        giveKit(env, client);
        DetRand.reset(env, client, seed ^ wseed);
        DetProbe.open(build); DetProbe.line("s", 0, env, client);
        // (ckpt-resume fix 12-11) the checkpoint record names the run, and its fingerprint covers the world the bot does not hold
        mcb.bot.Ckpt.reset();
        mcb.bot.Ckpt.meta.clear(); mcb.bot.Ckpt.meta.put("build", build); mcb.bot.Ckpt.meta.put("seed", String.valueOf(seed)); mcb.bot.Ckpt.meta.put("wseed", String.valueOf(wseed)); mcb.bot.Ckpt.meta.put("site", ox + "," + oz);
        mcb.bot.Ckpt.worldFp = () -> worldFp(env);
        mcb.bot.Ckpt.runClock = () -> st.ticks;   // (12-12) MCB_CKPT_AT / FROM_TICK / resume on the RUN clock (ticks_real), not Builder.ticks (MCB_TIMER: ~1.6 client ticks per server tick)
        for (int i = 0; i < 3; i++) client.tick();
        client.clearChanges();
        int stone = Block.getId(Blocks.STONE.defaultBlockState());
        Grid grid = new Grid(ox, oy, oz, target.sx, target.sy, target.sz, target.ids, gx0, gy0, gz0, nx, nz, ny, Block.getId(Blocks.GRASS_BLOCK.defaultBlockState()), false);
        grid.outside = (x, y, z) -> {
            if (!BotClient.loaded(level, x, z)) return stone;
            int id = Block.getId(level.getBlockState(new BlockPos(x, y, z)));
            return StateInfo.air[id] ? 0 : id;
        };
        readGrid(level, grid, stone);
        client.clearChanges();
        client.takeLoadedChunks();
        mcb.env.ServerOracle oracle = new mcb.env.ServerOracle(env);
        List<ClientRun.Container> containers = hut.containers(env, gx0, gz0, gx1, gz1);
        if (System.getenv("MCB_SURVEYDIAG") != null) {
            // (survmid, measuring only) the kit as filled: stacks wanted, and what each chest half holds now
            List<ItemStack> want = hut.stacks; int wantItems = 0; for (ItemStack s : want) wantItems += s.getCount();
            StringBuilder sb = new StringBuilder("FILLDIAG stacks=" + want.size() + " items=" + wantItems + " chests=" + hut.chests + "/" + hut.chestPos.size());
            for (BlockPos[] cp : hut.chestPos) for (BlockPos p : cp) {
                var be = level.getBlockEntity(p); int n = 0, it = 0;
                if (be instanceof net.minecraft.world.Container ct) for (int s = 0; s < ct.getContainerSize(); s++) if (!ct.getItem(s).isEmpty()) { n++; it += ct.getItem(s).getCount(); }
                sb.append(" | ").append(p.toShortString()).append(' ').append(level.getBlockState(p).getValue(ChestBlock.TYPE)).append(": ").append(n).append(" stacks ").append(it);
            }
            for (ClientRun.Container c : containers) sb.append(" || access ").append(c.pos.toShortString()).append(" from ").append(c.ax).append(',').append(c.ay).append(',').append(c.az);
            System.out.println(sb);
        }
        Map<Integer, Integer> kitCounts = ClientRun.carried(client);
        java.util.Set<Integer> keep = new java.util.HashSet<>(kitCounts.keySet());
        // ---- trace
        TraceWriter tw = null;
        Site traceSite = new Site(target, ox, oy, oz, new HashMap<>());
        for (ClientRun.Container c : containers) { traceSite.containerBlocks.add(c.pos.asLong()); if (c.other != null) traceSite.containerBlocks.add(c.other.asLong()); }
        if (TraceWriter.ON) { TraceWriter.survival = true; tw = new TraceWriter(env, client, traceSite, target, grid); client.addTap(tw); mcb.bot.Trace.sink = tw; mcb.bot.Trace.full = TraceWriter.FULL; }
        final TraceWriter tw0 = tw;
        // ---- per-tick statistics
        Map<Integer, Integer>[] lastCarried = new Map[] { ClientRun.carried(client) };
        final long moveChestAt = envInt("MCB_SURV_MOVECHEST", -1);
        if (client.timer != null) { timerBody = null; timerSite = new int[] { ox, oz, ox + target.sx - 1, oz + target.sz - 1 }; client.timerGate = timerGate(client); }
        // (client parity) the client mod's pause rule, asked every tick, read-only: the safetyWouldPause* columns
        SafetyColumns safety = new SafetyColumns(mcb.bot.Sw.env("MCB_FIGHT") != null, mcb.bot.Sw.env("MCB_SWIM") != null, mcb.bot.Sw.env("MCB_CATCH") != null, target, ox, oy, oz);
        // (what a death is judged by: a block placed in the very tick the bot dies is in the build, not lost)
        client.afterInput = () -> { if (!client.player.isDeadOrDying()) lastCarried[0] = carriedAll(client); };
        client.afterTick = () -> {
            if (client.timer != null) {
                // (timer) the run's clock, statistics and 48 h budget go by server (game) ticks; the bot counts sent ticks
                if (!client.serverTickRan()) return;
                Builder tb = timerBody;
                if (tb != null) tb.maxTicks = tb.ticks + 1 - tb.freed + (TICK_LIMIT - (st.ticks + 1));
            }
            st.ticks++;
            // (survmid, test hook) MCB_SURV_MOVECHEST=<tick>: the first storage chest's contents go into a new double chest
            // beside the hut's porch, and the old chest is removed (supplies moved, as a helper or a griefer might)
            if (st.ticks == moveChestAt) {
                BlockPos[] cp = hut.chestPos.get(0);
                var a = (net.minecraft.world.level.block.entity.ChestBlockEntity) level.getBlockEntity(cp[0]);
                var b2 = (net.minecraft.world.level.block.entity.ChestBlockEntity) level.getBlockEntity(cp[1]);
                List<ItemStack> moved = new ArrayList<>();
                for (var be : new net.minecraft.world.level.block.entity.ChestBlockEntity[] { a, b2 }) if (be != null) for (int k = 0; k < be.getContainerSize(); k++) { if (!be.getItem(k).isEmpty()) moved.add(be.getItem(k).copy()); be.setItem(k, ItemStack.EMPTY); }
                level.setBlock(cp[0], Blocks.AIR.defaultBlockState(), 2 | 16); level.setBlock(cp[1], Blocks.AIR.defaultBlockState(), 2 | 16);
                // new place: outside the hut, beside the porch (u = -3, v = -3 / -2), on the ground there
                int mx1 = hut.wx(-3, -3), mz1 = hut.wz(-3, -3), mx2 = hut.wx(-3, -2), mz2 = hut.wz(-3, -2);
                int gy = Math.max(groundTop(level, mx1, mz1), groundTop(level, mx2, mz2)) + 1;
                Direction facing = Direction.getApproximateNearest(-hut.dux, 0, -hut.duz);
                BlockState base = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, facing);
                Direction along = Direction.getApproximateNearest(hut.dvx, 0, hut.dvz);
                ChestType ta = facing.getClockWise() == along ? ChestType.LEFT : ChestType.RIGHT, tb = ta == ChestType.LEFT ? ChestType.RIGHT : ChestType.LEFT;
                BlockPos p1 = new BlockPos(mx1, gy, mz1), p2 = new BlockPos(mx2, gy, mz2);
                level.setBlock(p1, base.setValue(ChestBlock.TYPE, ta), 2 | 16); level.setBlock(p2, base.setValue(ChestBlock.TYPE, tb), 2 | 16);
                var n1 = (net.minecraft.world.level.block.entity.ChestBlockEntity) level.getBlockEntity(p1);
                var n2 = (net.minecraft.world.level.block.entity.ChestBlockEntity) level.getBlockEntity(p2);
                for (int k = 0; k < moved.size() && k < 54; k++) (k < 27 ? n1 : n2).setItem(k % 27, moved.get(k));
                System.out.println("MOVECHEST t" + st.ticks + " " + cp[0].toShortString() + " -> " + p1.toShortString() + " (" + moved.size() + " stacks)");
            }
            if (wallDeadline > 0 && System.currentTimeMillis() > wallDeadline) throw new IllegalStateException("wall limit");
            tickStats(env, client, st, tw0);
            if (st.ticks % 100 == 0) scafAvail(level, client, containers, st);
            safety.tick(level, client.player);
            DetProbe.line("t", st.ticks, env, client);
            if (!client.player.isDeadOrDying()) lastCarried[0] = carriedAll(client);
            st.drops.update(client);
        };
        // (recovery metrics) the kinds of items: kit (armour, tools, food), temporary blocks, the rest = materials
        java.util.Set<Integer> kitIds = new java.util.HashSet<>(keep);
        for (ItemStack a : armor(env)) kitIds.add(Item.getId(a.getItem()));
        java.util.Set<Integer> tempIds = new java.util.HashSet<>();
        { Site dry = new Site(target, ox, oy, oz, null); tempIds.add(dry.scaffoldItem); tempIds.add(Item.getId(Items.SCAFFOLDING)); }
        ClientRun.Container kitChest = new ClientRun.Container();
        kitChest.pos = hut.chestPos.get(hut.chestPos.size() - 1)[0]; kitChest.other = hut.chestPos.get(hut.chestPos.size() - 1)[1];
        ClientRun.findAccess(env, kitChest, gx0, gz0, gx1, gz1, hut.floorY);
        // ---- build, segment after segment (a death ends a segment)
        long ticksDone = 0;
        Builder b = null;
        String status = "";
        long placed = 0, broken = 0, trips = 0;
        boolean noSite = pick[2] >= SurvivalSite.TRIES && !NOSITE_BUILD;
        try {
        while (true) {
            if (noSite) {
                // (the untouched site is judged and the row written with all its columns; only the status counts)
                b = ClientPlanner.builder(client, grid, new Site(target, ox, oy, oz, new HashMap<>()), oracle, ClientRun.maxFall16);
                status = "unfit: no site";
                break;
            }
            Site site = survey(client, grid, containers, target, ox, oy, oz, oracle, keep, st.ticks);
            b = gathered(ClientPlanner.builder(client, grid, site, oracle, ClientRun.maxFall16));
            b.keep.addAll(keep);
            care(b, hut);
            b.verbose = Boolean.getBoolean("mcb.verbose");
            // (survmid) MCB_LOGOFF=night (default on, owner 12-10): the hut night as a log-off (Env.logoff); the server ticks that pass count toward
            // the run's clock (st.ticks: no client tick runs while offline)
            if (logoff()) b.logoffHook = until -> { long n = client.logoff(until, 24000); st.ticks += n; return n; };
            b.leftClearHere = true;   // (survmid) MCB_LEFTCLEAR acts in survival only
            b.ticks = st.ticks;
            b.maxTicks = TICK_LIMIT;
            if (client.timer != null) timerBody = b;
            try {
                b.treeLeavesLater = true;   // (survmid) MCB_TREEFELL: the felled trees' leaves are finished after the levelling
                b.clearBox(i -> clearable(grid, site, i));
                b.levelSite();   // (survival3) MCB_LEVEL: fill the dips under the footprint
                b.treeLeavesNow(i -> clearable(grid, site, i));   // (survmid) MCB_TREEFELL
                b.run();
            } catch (RuntimeException e) {
                b.status = String.valueOf(e.getMessage()).equals("wall limit") ? "wall limit" : "crash: " + e;
            }
            placed += b.placed; broken += b.broken; trips += b.trips;
            st.treeCleanPieces += b.treeCleanPieces; st.treesFelled += b.treesFelled; st.treeLogs += b.treeLogs; st.treeLogsLeft += b.treeLogsLeft; st.leavesHand += b.leavesHand; st.leavesDecayed += b.leavesDecayed; st.leavesTimedOut += b.leavesTimedOut; st.clearTicks += b.clearTicks;   // (survmid)
            st.staleGiveUps += b.staleGiveUps; st.oosMemoSkips += b.oosMemoSkips; st.meals += b.meals; st.sleeps += b.sleeps; st.bedTicks += b.nightTicks + b.hutTicks; st.toolSwaps += b.toolSwaps; st.silkBreaks += b.silkBreaks; st.hutNights += b.hutNights; st.torches += b.torchesPlaced; st.flees += b.flees; st.fleeTicks += b.fleeTicks;
            status = b.status;
            if (!b.died) break;
            // ---- a death
            st.deaths++;
            st.causes.add(st.lastDmg.isEmpty() ? "?" : st.lastDmg);
            int[] diedAt = { (int) Math.floor(client.x()), (int) Math.floor(client.y()), (int) Math.floor(client.z()) };
            Map<Integer, Integer> had = lastCarried[0];
            long diedTick = st.ticks;
            st.drops.start(level, diedAt);
            for (int i = 0; i < 20 && client.player.isDeadOrDying(); i++) { env.tickServer(); st.ticks++; if (tw0 != null) tw0.settleTick(); }
            event(tw0, st.ticks, "death_cause", diedAt, st.lastDmg);
            if (st.deaths > MAX_DEATHS) { status = "too many deaths"; break; }
            revive(env, client, hut);
            readGrid(level, grid, stone);
            client.clearChanges();
            Map<Integer, Integer> borrowed = new HashMap<>();
            Builder recoverer = null;
            if (RECOVER) {
                // ---- MCB_RECOVER: back for the items until all are back, the drops despawn, or too many deaths
                Builder[] rb = new Builder[1];
                String rs = recover(env, client, hut, grid, stone, containers, target, ox, oy, oz, oracle, keep, st, tw0, diedAt, diedTick, had, borrowed, kitChest, kitIds, rb);
                if (rs != null) { status = rs; break; }
                recoverer = rb[0];
            } else {
            // walk back and pick up (as mcbc.Job after a death)
            Site s0 = survey(client, grid, containers, target, ox, oy, oz, oracle, keep, st.ticks);
            Builder r2 = gathered(ClientPlanner.builder(client, grid, s0, oracle, ClientRun.maxFall16));
            r2.keep.addAll(keep);
            care(r2, hut);
            r2.nightOff = RECOVER_NONIGHT;
            r2.ticks = st.ticks; r2.maxTicks = TICK_LIMIT;
            if (client.timer != null) timerBody = r2;
            try { r2.careNow(); r2.pickUpAround(diedAt[0], diedAt[1], diedAt[2], 18, 5000); } catch (RuntimeException e) { }
            if (client.player.isDeadOrDying()) {
                // died again on the way back for its items: a death of its own
                st.deaths++; st.recDeaths++;
                st.causes.add(st.lastDmg.isEmpty() ? "?" : st.lastDmg);
                int[] at2 = { (int) Math.floor(client.x()), (int) Math.floor(client.y()), (int) Math.floor(client.z()) };
                st.drops.start(level, at2);
                event(tw0, st.ticks, "death_cause", at2, st.lastDmg);
                for (int i = 0; i < 20 && client.player.isDeadOrDying(); i++) { env.tickServer(); st.ticks++; if (tw0 != null) tw0.settleTick(); }
            }
            equipArmor(client);
            }
            Map<Integer, Integer> now = carriedAll(client);
            int lost = 0, eatAllow = RECOVER ? st.recEaten : 0;
            for (var e : had.entrySet()) {
                int miss = Math.max(0, e.getValue() + (JUDGE_KIT ? 0 : borrowed.getOrDefault(e.getKey(), 0)) - now.getOrDefault(e.getKey(), 0));
                // (MCB_RECOVER) food it ate on the way is not lost
                if (eatAllow > 0 && miss > 0 && FOOD_IDS.contains(e.getKey())) { int d = Math.min(miss, eatAllow); miss -= d; eatAllow -= d; }
                lost += miss;
            }
            // (recovery metrics) what came back by pickup, by kind
            {
                int back = 0;
                for (var e : had.entrySet()) {
                    int k = e.getKey(), n = e.getValue();
                    int got = Math.min(n, Math.max(0, now.getOrDefault(k, 0) - borrowed.getOrDefault(k, 0)));
                    back += got;
                    int miss = n - got;
                    if (kitIds.contains(k)) { st.lostKit += miss; if (JUDGE_KIT) st.kitReplaced += Math.min(miss, Math.max(0, now.getOrDefault(k, 0) - got)); }
                    else if (tempIds.contains(k)) st.lostTemp += miss; else st.lostMat += miss;
                }
                if (lost == 0 && !client.player.isDeadOrDying()) st.recFull++; else if (back > 0) st.recPart++; else st.recNone++;
                st.recTicks += st.ticks - diedTick;
                st.drops.finish(tw0, st.ticks);
            }
            if (lost == 0 && !client.player.isDeadOrDying()) {
                st.recovered++; event(tw0, st.ticks, "recovered", diedAt, "all items back");
                if (RECOVER && !borrowed.isEmpty()) giveBack(env, client, recoverer, st, kitChest, borrowed, had);
                continue;
            }
            // ---- not all back: the site goes back to its initial state, the clock runs on
            st.itemsLost += lost;
            st.resets++;
            event(tw0, st.ticks, "reset", null, lost + " items not recovered");
            if (client.player.isDeadOrDying()) revive(env, client, hut);
            snap0.restore(level);
            for (Entity e : com.google.common.collect.Lists.newArrayList(level.getAllEntities()))
                if (!(e instanceof net.minecraft.server.level.ServerPlayer) && Math.abs(e.getX() - (gx0 + gx1) / 2.0) < nx / 2.0 + 40 && Math.abs(e.getZ() - (gz0 + gz1) / 2.0) < nz / 2.0 + 40) e.discard();
            hut.fill(env, target, ox, oy, oz);
            client.player.getInventory().clearContent();
            for (EquipmentSlot es : new EquipmentSlot[] { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET }) client.player.setItemSlot(es, ItemStack.EMPTY);
            giveKit(env, client);
            client.adminTeleport(hut.standX + 0.5, hut.floorY, hut.standZ + 0.5);
            client.player.setHealth(client.player.getMaxHealth());
            client.player.getFoodData().setFoodLevel(20);
            st.lastFood = -1; st.lastHp = -1;
            safety.gap();
            for (int i = 0; i < 5; i++) client.tick();
            readGrid(level, grid, stone);
            client.clearChanges();
        }
        } catch (IllegalStateException e) {
            // (the wall limit can strike outside a planner segment: during a death, the walk back, a reset)
            if (!"wall limit".equals(e.getMessage())) throw e;
            status = "wall limit";
        }
        client.afterTick = null;
        client.afterInput = null;
        out.status = status;
        out.ticks = st.ticks; out.placed = placed; out.broken = broken; out.trips = trips;
        out.scaffoldPlaced = b.scaffoldPlaced; out.scaffoldLeft = b.scaffoldLeft();
        out.ladder = new long[] { b.scaffoldRemoved, b.looseOut, b.freed, b.freedUp, b.freedDown, b.scaffoldPeak };
        out.skips = b.skipReasons.toString();
        if (tw != null) { tw.botDoneTicks(st.ticks, b); }
        for (int i = 0; i < 5; i++) { env.tickServer(); if (tw != null) tw.settleTick(); }
        // (MCB_GREWIN: what came into a clear cell in the ticks since the bot stopped looking)
        for (int y = oy; y < oy + target.sy; y++) for (int z = oz; z < oz + target.sz; z++) for (int x = ox; x < ox + target.sx; x++) {
            if (grid.cur[grid.idx(x, y, z)] != 0 || grid.tgt[grid.idx(x, y, z)] != 0) continue;
            int id = Block.getId(level.getBlockState(new BlockPos(x, y, z)));
            if (Judge.growsIn(id)) grid.set(x, y, z, id);
        }
        Site jsite = new Site(target, ox, oy, oz, new HashMap<>());
        char[] snap = jsite.snapshot(mcb.mc.Convert.view(level));
        mcb.mc.GameSurvival surv = new mcb.mc.GameSurvival(level);
        out.judge = Judge.judge(target, snap, surv, jsite.aboveLayer(mcb.mc.Convert.view(level)), jsite.grassReach(snap, mcb.mc.Convert.view(level)), grid.grewInBox());   // (: grass under terrain above the box)
        // terrain cleared: natural non-air cells in the grid that are no longer what they were
        long cleared = 0, outsideBroken = 0;
        for (int y = gy0; y <= gy1; y++) for (int z = gz0; z <= gz1; z++) for (int x = gx0; x <= gx1; x++) {
            BlockState s0 = snap0.get(x, y, z);
            if (s0 == null || s0.isAir() || !s0.getFluidState().isEmpty() || hut.contains(x, y, z) || s0.is(BlockTags.LEAVES) || s0.getCollisionShape(level, q.set(x, y, z)).isEmpty()) continue;
            BlockState s1 = level.getBlockState(q.set(x, y, z));
            if (s1.getBlock() != s0.getBlock() && !(s1.is(Blocks.DIRT) && s0.is(BlockTags.DIRT))) { cleared++; if (!grid.inBox(x, y, z)) outsideBroken++; }
        }
        DetProbe.close();
        out.wallMs = System.currentTimeMillis() - w0;
        var c = out.cols;
        c.put("wseed", "" + wseed); c.put("site_x", "" + ox); c.put("site_z", "" + oz); c.put("floor_y", "" + oy); c.put("biome", biome);
        c.put("site_tries", "" + pick[2]); c.put("relief", "" + (gmax - gmin)); c.put("holes", "" + holes);
        c.put("terrain_in_box", "" + terrainInBox); c.put("tree_in_box", "" + treeCells); c.put("water_in_box", "" + waterCells);
        c.put("hut_chests", "" + hut.chests); c.put("hut_side", hut.side); c.put("hut_spare", "" + SPARE);
        c.put("deaths", "" + st.deaths); c.put("resets", "" + st.resets); c.put("recovered", "" + st.recovered);
        c.put("death_causes", String.join(",", st.causes));
        c.put("damage", String.format("%.1f", st.damage));
        c.put("damage_by", join(st.dmgBy));
        c.put("min_hp", String.format("%.1f", st.minHp));
        c.put("mobs_seen", joinI(st.mobsSeen));
        c.put("engagements", joinI(st.engage));
        c.put("food_eaten", "" + st.foodEaten);
        c.put("night_ticks", "" + st.nightTicks); c.put("rain_ticks", "" + st.rainTicks);
        if (client.timer != null) {   // (timer) only with MCB_TIMER, so rows without it keep their columns
            c.put("timer", client.timer.spec.replace(',', ';')); c.put("timer_when", TIMER_WHEN + (TIMER_WHEN.equals("always") ? "" : ":" + TIMER_SITE));
            c.put("travel_site_ticks", "" + travelSiteTicks); c.put("travel_out_ticks", "" + travelOutTicks);
            c.put("client_ticks", "" + client.timer.clientTicks()); c.put("timer_on_ticks", "" + client.timerOnTicks); c.put("timer_toggles", "" + client.timerToggles);
            c.put("break_holds", "" + client.breakHolds); c.put("use_holds", "" + client.useHolds);
        }
        c.put("water_ticks", "" + st.waterTicks); c.put("under_ticks", "" + st.underTicks); c.put("min_air", "" + st.minAir);
        c.put("swim_dist", String.format("%.1f", st.swim));
        c.put("terrain_cleared", "" + cleared); c.put("outside_broken", "" + outsideBroken);
        c.put("items_lost", "" + st.itemsLost); c.put("tool_breaks", "" + st.toolBreaks);
        c.put("meals", "" + st.meals); c.put("stale_give_ups", "" + st.staleGiveUps); c.put("oos_memo_skips", "" + st.oosMemoSkips); c.put("sleeps", "" + st.sleeps); c.put("bed_ticks", "" + st.bedTicks); c.put("tool_swaps", "" + st.toolSwaps);
        c.put("final_food", "" + client.player.getFoodData().getFoodLevel()); c.put("final_hp", String.format("%.1f", client.player.getHealth()));
        c.put("breakable", BREAKABLE ? "1" : "0");
        c.put("terrain", terrainNote);
        c.put("hut_nights", "" + st.hutNights);
        c.put("repairs", "" + Builder.repairs); c.put("bottles", "" + Builder.bottlesThrown);
        c.put("tills", "" + Builder.tills); c.put("night_retries", "" + Builder.nightRetries); c.put("harvested", "" + Builder.harvested); c.put("harvest_fails", "" + Builder.harvestFails);
        c.put("fights", "" + Builder.fights); c.put("fight_ticks", "" + Builder.fightTicks); c.put("attacks", "" + Builder.attacksMade); c.put("fight_giveups", "" + Builder.fightGiveUps); c.put("attack_misses", "" + client.attackMisses); c.put("aim_turns", "" + Builder.aimTurns); c.put("level_cells", "" + Builder.levelCells); c.put("level_filled", "" + Builder.levelFilled); c.put("level_fails", "" + Builder.levelFails); c.put("level_deep", "" + Builder.levelDeep); c.put("level_loose", "" + Builder.levelLoose); c.put("level_own", "" + Builder.levelOwn); c.put("level_strands", "" + Builder.levelStrands);
        c.put("torches", "" + st.torches);
        c.put("flees", "" + st.flees); c.put("flee_ticks", "" + st.fleeTicks);
        c.put("rec_full", "" + st.recFull); c.put("rec_part", "" + st.recPart); c.put("rec_none", "" + st.recNone);
        c.put("lost_kit", "" + st.lostKit); c.put("lost_mat", "" + st.lostMat); c.put("lost_temp", "" + st.lostTemp);
        c.put("kit_replaced", "" + st.kitReplaced); c.put("rec_ticks", "" + st.recTicks); c.put("rec_wait", "" + st.recWait); c.put("rec_deaths", "" + st.recDeaths);
        c.put("drop_despawned", "" + st.drops.despawned); c.put("drop_burned", "" + st.drops.burned); c.put("drop_void", "" + st.drops.voided);
        c.put("drop_mob", "" + st.drops.mob); c.put("drop_notfound", "" + st.drops.notFound);
        c.put("silk_breaks", "" + st.silkBreaks);   // (int3) silk-only blocks broken with a silk-touch kit tool
        // (owner 12-10) the survival env version and how close the scaffolding stock came to running out
        scafAvail(level, client, containers, st);
        c.put("chest_directs", "" + (mcb.bot.Builder.chestDirects - st.chestDirects0));   // (survmid) MCB_CHESTDIRECT (this run)
        // (survmid) MCB_TREEFELL measures (every arm): leaves broken in a clear, clear ticks; leftover leaf cells in the box
        int leftLeaves = 0;
        for (int y = grid.oy; y < grid.oy + grid.sy; y++) for (int z = grid.oz; z < grid.oz + grid.sz; z++) for (int x = grid.ox; x < grid.ox + grid.sx; x++) { int i = grid.idx(x, y, z); if (grid.tgt[i] == 0 && StateInfo.leaves[grid.cur[i]]) leftLeaves++; }
        c.put("tree_felled", "" + st.treesFelled); c.put("tree_logs", "" + st.treeLogs); c.put("tree_logs_left", "" + st.treeLogsLeft);
        c.put("leaves_hand", "" + st.leavesHand); c.put("leaves_decayed", "" + st.leavesDecayed); c.put("leaves_timeout", "" + st.leavesTimedOut);
        c.put("clear_ticks", "" + st.clearTicks); c.put("tree_clean_pieces", "" + st.treeCleanPieces); c.put("leftover_leaves", "" + leftLeaves);
        c.put("surv_env", survEnvTag()); c.put("detshuffle", DETSHUFFLE ? "1" : "0"); c.put("bot_commit", botCommit()); c.put("hut_scaf", "" + SCAF); c.put("hut_loose", "" + LOOSE);
        c.put("scaf_min_avail", "" + st.scafMinAvail); c.put("scaf_zero_samples", "" + st.scafZeroSamples); c.put("scaf_zero_tick", "" + st.scafZeroTick);
        c.put("logoffs", "" + env.logoffs); c.put("logoff_ticks", "" + env.logoffTicks);   // (survmid) MCB_LOGOFF
        // pause episodes by kind a client job would have had: today's client profile, stage A
        c.put("safetyWouldPauseClient", safety.clientEp.toString());
        c.put("safetyWouldPauseSurvival", safety.stageAEp.toString());
        // MCB_LINT: what a Grim anticheat would flag (report only); the column only with the linter on
        if (mcb.env.GrimLinter.column() != null) c.put("lint", mcb.env.GrimLinter.column());
        if (tw != null) {
            tw.judged(out.judge, snap, surv);
            Map<String, Object> meta = new HashMap<>();
            meta.put("runner", "SurvivalRun");
            Map<String, Object> sv = new LinkedHashMap<>();
            for (var e : c.entrySet()) sv.put(e.getKey(), e.getValue());
            sv.put("hut", Map.of("min", List.of(hut.minX - ox, hut.floorY - 1 - oy, hut.minZ - oz), "max", List.of(hut.maxX - ox, hut.floorY + 3 - oy, hut.maxZ - oz), "bed", List.of(hut.bedHead.getX() - ox, hut.bedHead.getY() - oy, hut.bedHead.getZ() - oz)));
            meta.put("survival", sv);
            if (TraceWriter.deferWrite) { TraceWriter.pending = tw; TraceWriter.pendingMeta = meta; }
            else try { tw.write(null, null, meta); } catch (java.io.IOException e) { System.err.println("trace not written: " + e); }
        }
        return out;
    }

    /** (env 2 measurement) scaffolding the bot could still get: in its inventory (and cursor) plus in the hut chests. */
    static void scafAvail(net.minecraft.server.level.ServerLevel level, BotClient client, List<ClientRun.Container> containers, Stats st) {
        long n = client.player.getInventory().countItem(Items.SCAFFOLDING);
        for (ClientRun.Container ct : containers)
            for (BlockPos p : new BlockPos[] { ct.pos, ct.other }) {
                if (p == null || !(level.getBlockEntity(p) instanceof net.minecraft.world.Container box)) continue;
                for (int i = 0; i < box.getContainerSize(); i++) { ItemStack it = box.getItem(i); if (it.is(Items.SCAFFOLDING)) n += it.getCount(); }
            }
        if (n < st.scafMinAvail) st.scafMinAvail = n;
        if (n == 0) { st.scafZeroSamples++; if (st.scafZeroTick < 0) st.scafZeroTick = st.ticks; }
    }

    /** The classes' build stamp (mcb-build.properties bot.commit, short), so rows say which tree made them. */
    static String botCommit() {
        try (var in = SurvivalRun.class.getClassLoader().getResourceAsStream("mcb-build.properties")) {
            if (in == null) return "";
            var p = new java.util.Properties(); p.load(in);
            String c = p.getProperty("bot.commit", ""); return c.length() > 7 ? c.substring(0, 7) : c;
        } catch (java.io.IOException e) { return ""; }
    }

    static String join(Map<String, Double> m) { StringBuilder b = new StringBuilder(); for (var e : m.entrySet()) b.append(b.length() == 0 ? "" : ",").append(e.getKey()).append('=').append(String.format("%.1f", e.getValue())); return b.toString(); }
    static String joinI(Map<String, Integer> m) { StringBuilder b = new StringBuilder(); for (var e : m.entrySet()) b.append(b.length() == 0 ? "" : ",").append(e.getKey()).append('=').append(e.getValue()); return b.toString(); }

    static void event(TraceWriter tw, long tick, String kind, int[] at, String detail) {
        if (tw == null) return;
        if (at == null) tw.event(tick, kind, mcb.bot.Trace.NO, 0, 0, detail);
        else tw.event(tick, kind, at[0], at[1], at[2], detail);
    }

    /** Loads (generating as needed) every chunk over the area, synchronously, then lets the server settle (light). */
    static void loadAll(Env env, int x0, int z0, int x1, int z1) {
        int li = 0;
        for (int cx = (x0 >> 4) - 1; cx <= (x1 >> 4) + 1; cx++) for (int cz = (z0 >> 4) - 1; cz <= (z1 >> 4) + 1; cz++) {
            env.level.getChunk(cx, cz);
            if (DetProbe.DIR != null) System.err.println("detidh L" + (li++) + " " + System.identityHashCode(new Object()));
        }
        DetProbe.gen(env, "gen0", x0, z0, x1, z1);
        SiteCache.afterChunks(env, x0, z0, x1, z1);   // (javaspeed) MCBX_SITECACHE: first run keeps the site, later runs put counters and entity ids back
        for (int i = 0; i < 40; i++) { DetProbe.settleLine(env, i); env.tickServer(); }
        DetProbe.settleLine(env, 40);
        DetProbe.gen(env, "gen1", x0, z0, x1, z1);
        for (int cx = (x0 >> 4) - 1; cx <= (x1 >> 4) + 1; cx++) for (int cz = (z0 >> 4) - 1; cz <= (z1 >> 4) + 1; cz++)
            if (!env.level.hasChunk(cx, cz)) env.level.getChunk(cx, cz);
    }

    /** The survival behaviours' knowledge (they act only with their switches: MCB_EAT, MCB_TOOLS, MCB_SLEEP). */
    static void care(Builder b, Hut hut) {
        b.foods.add(Item.getId(Items.GOLDEN_CARROT)); b.foods.add(Item.getId(Items.COOKED_BEEF));
        if (TOOLHINT) b.tools = new int[] { Item.getId(Items.NETHERITE_PICKAXE), Item.getId(Items.NETHERITE_AXE), Item.getId(Items.NETHERITE_SHOVEL), Item.getId(Items.NETHERITE_HOE), Item.getId(Items.SHEARS) };
        b.torchItem = TORCH_KIT > 0 ? Item.getId(Items.TORCH) : -1;
        if (TOOLHINT) b.swordItem = Item.getId(Items.NETHERITE_SWORD);
        else b.pickKit();   // MCB_SURV_TOOLHINT=off: the bot reads its kit from its inventory, as the client mod
        b.bottleItem = Item.getId(Items.EXPERIENCE_BOTTLE);
        b.bed = new int[] { hut.bedFoot.getX(), hut.bedFoot.getY(), hut.bedFoot.getZ(), hut.standX, hut.floorY, hut.standZ,
            hut.wx(2, 0), hut.floorY, hut.wz(2, 0), hut.wx(2, 1), hut.floorY, hut.wz(2, 1) };
    }

    /** ClientRun's clearBox rule: a block in the box the bot may break to clear it. */
    static boolean clearable(Grid grid, Site site, int i) {
        int w = grid.cur[i];
        float h = StateInfo.destroyTime[w];
        int bt = h < 0 ? -1 : (int) Math.ceil(h * (StateInfo.needsTool[w] ? 100 : 30) * 1.05f) + 1;
        // (MCB_TOOLS) with the kit's efficiency V netherite tool (speed 35) where one fits
        if (h >= 0 && TOOLS && StateInfo.tool[w] > 0) bt = (int) Math.ceil(h * 30 / 35f * 1.05f) + 1;
        if (bt < 0 || bt > 200) return false;
        if (!grid.inBox(grid.xOf(i), grid.yOf(i), grid.zOf(i))) return false;
        if (mcb.mc.BlockFacts.state(w).getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) return false;
        // (MCB_FLOODGUARD) a cell the target leaves empty, with water beside or above it, is not opened: the water would run
        // into the box (it stays: a leftover the judge counts, better than a flooded site)
        if (FLOOD_GUARD && grid.tgt[i] == 0) {
            int x = grid.xOf(i), y = grid.yOf(i), z = grid.zOf(i);
            if (StateInfo.water[grid.get(x + 1, y, z)] || StateInfo.water[grid.get(x - 1, y, z)] || StateInfo.water[grid.get(x, y, z + 1)]
                || StateInfo.water[grid.get(x, y, z - 1)] || StateInfo.water[grid.get(x, y + 1, z)]) return false;
        }
        return !site.containerBlocks.contains(BlockPos.asLong(grid.xOf(i), grid.yOf(i), grid.zOf(i)));
    }

    /** Registered containers read by walking to each (mcbc.Job / ClientRun). */
    static Site survey(BotClient client, Grid grid, List<ClientRun.Container> containers, Target target, int ox, int oy, int oz, mcb.env.ServerOracle oracle, java.util.Set<Integer> keep, long ticks) {
        Site site0 = new Site(target, ox, oy, oz, ClientRun.carried(client));
        for (ClientRun.Container c : containers) {
            Site.Stock s = new Site.Stock(mcb.build.ItemInfo.AIR, 0, c.pos.getX(), c.pos.getY(), c.pos.getZ(), 0);
            s.ax = c.ax; s.ay = c.ay; s.az = c.az; s.px = c.px; s.py = c.py; s.pz = c.pz;
            site0.stock.add(s);
            site0.containerBlocks.add(c.pos.asLong());
            if (c.other != null) site0.containerBlocks.add(c.other.asLong());
        }
        Builder reader = gathered(ClientPlanner.builder(client, grid, site0, oracle, ClientRun.maxFall16));
        reader.keep.addAll(keep);
        reader.ticks = ticks;
        reader.maxTicks = Long.MAX_VALUE;
        RuntimeException surveyErr = null;
        try { reader.survey(); } catch (RuntimeException e) { surveyErr = e; }
        if (System.getenv("MCB_SURVEYDIAG") != null) {
            // (survmid, measuring only) what the survey saw: failures, an exception that ended it, items per chest
            Map<Long, int[]> per = new java.util.LinkedHashMap<>();
            for (Site.Stock s : site0.stock) { int[] a = per.computeIfAbsent(BlockPos.asLong(s.chestX, s.chestY, s.chestZ), k -> new int[2]); if (s.count > 0) { a[0]++; a[1] += s.count; } }
            StringBuilder sb = new StringBuilder("SURVEYDIAG t" + ticks + " containers=" + containers.size() + " failures=" + reader.surveyFailures + " err=" + surveyErr);
            per.forEach((k, a) -> sb.append(" | ").append(BlockPos.of(k).toShortString()).append(": ").append(a[0]).append(" stacks ").append(a[1]).append(" items"));
            System.out.println(sb);
            if (surveyErr != null) surveyErr.printStackTrace(System.out);
        }
        Map<Integer, Integer> have = ClientRun.carried(client);
        for (Site.Stock s : site0.stock) if (s.count > 0) have.merge(s.item, s.count, Integer::sum);
        Site site = new Site(target, ox, oy, oz, have);
        site.stock.addAll(site0.stock);
        site.containerBlocks.addAll(site0.containerBlocks);
        return site;
    }

    static void readGrid(net.minecraft.server.level.ServerLevel level, Grid grid, int stone) {
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        grid.grewIn.clear();
        for (int y = grid.y0; y < grid.y0 + grid.ny; y++) for (int z = grid.z0; z < grid.z0 + grid.nz; z++) for (int x = grid.x0; x < grid.x0 + grid.nx; x++) {
            int id = BotClient.loaded(level, x, z) ? Block.getId(level.getBlockState(q.set(x, y, z))) : stone;
            grid.cur[grid.idx(x, y, z)] = (char) (StateInfo.air[id] ? 0 : id);
        }
    }

    /** The top ground cell of a column: the highest block that is neither air, nor a plant / leaves / log, nor
     *  without collision; water counts as ground (its surface). */
    static int groundTop(net.minecraft.server.level.ServerLevel level, int x, int z) {
        // the chunk's own heightmap, loaded if it is not: Level.getHeight answers getMinY() for an unloaded
        // chunk, and an unpinned site (> 2500 chunks, e.g. 5f7bf626's 237x200) unloads during TerrainCache's 20 restore ticks:
        // every column read the world bottom, floor_y -64, the bot fell out of the world (17,128 deaths, 0 placed). Same value
        // as before for a loaded chunk.
        int y = level.getChunk(x >> 4, z >> 4).getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(x, y, z);
        while (y > level.getMinY()) {
            BlockState s = level.getBlockState(p.setY(y));
            boolean skip = s.isAir() || s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS) || s.is(Blocks.BAMBOO) || s.is(Blocks.CACTUS)
                || s.is(Blocks.MUSHROOM_STEM) || s.is(Blocks.BROWN_MUSHROOM_BLOCK) || s.is(Blocks.RED_MUSHROOM_BLOCK)
                || (s.getFluidState().isEmpty() && s.getCollisionShape(level, p).isEmpty());
            if (!skip) return y;
            y--;
        }
        return y;
    }

    // ------------------------------------------------------------------ the kit
    static ItemStack kitItem(Env env, Item item, int count, Object... ench) {
        ItemStack s = new ItemStack(item, count);
        var reg = env.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        for (int i = 0; i + 1 < ench.length; i += 2) {
            @SuppressWarnings("unchecked") ResourceKey<Enchantment> k = (ResourceKey<Enchantment>) ench[i];
            s.enchant(reg.getOrThrow(k), (Integer) ench[i + 1]);
        }
        if (!BREAKABLE && s.isDamageableItem()) s.set(net.minecraft.core.component.DataComponents.UNBREAKABLE, net.minecraft.util.Unit.INSTANCE);
        return s;
    }

    static ItemStack[] armor(Env env) {
        return new ItemStack[] {
            kitItem(env, Items.NETHERITE_HELMET, 1, Enchantments.PROTECTION, 4, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1, Enchantments.RESPIRATION, 3, Enchantments.AQUA_AFFINITY, 1),
            kitItem(env, Items.NETHERITE_CHESTPLATE, 1, Enchantments.PROTECTION, 4, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1),
            kitItem(env, Items.NETHERITE_LEGGINGS, 1, Enchantments.PROTECTION, 4, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1),
            kitItem(env, Items.NETHERITE_BOOTS, 1, Enchantments.PROTECTION, 4, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1, Enchantments.FEATHER_FALLING, 4, Enchantments.DEPTH_STRIDER, 3) };
    }

    static ItemStack[] tools(Env env) {
        return new ItemStack[] {
            // (int3, owner 12-06: silk touch on every tool where it applies; MCB_SURV_FORTUNE=1 = the round-2 kit's fortune III pickaxe)
            kitItem(env, Items.NETHERITE_PICKAXE, 1, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1, System.getenv("MCB_SURV_FORTUNE") != null ? Enchantments.FORTUNE : Enchantments.SILK_TOUCH, System.getenv("MCB_SURV_FORTUNE") != null ? 3 : 1),
            kitItem(env, Items.NETHERITE_AXE, 1, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1, Enchantments.SILK_TOUCH, 1),
            kitItem(env, Items.NETHERITE_SHOVEL, 1, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1, Enchantments.SILK_TOUCH, 1),
            kitItem(env, Items.NETHERITE_HOE, 1, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1, Enchantments.SILK_TOUCH, 1),
            kitItem(env, Items.SHEARS, 1, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1),
            kitItem(env, Items.NETHERITE_SWORD, 1, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1, Enchantments.SWEEPING_EDGE, 3, Enchantments.LOOTING, 3) };
    }

    /** The bot starts with the kit: armour worn, tools and food in the top-right of the main inventory. */
    static void giveKit(Env env, BotClient c) {
        ItemStack[] a = armor(env);
        c.player.setItemSlot(EquipmentSlot.HEAD, a[0]); c.player.setItemSlot(EquipmentSlot.CHEST, a[1]);
        c.player.setItemSlot(EquipmentSlot.LEGS, a[2]); c.player.setItemSlot(EquipmentSlot.FEET, a[3]);
        var inv = c.player.getInventory();
        int slot = 35;
        for (ItemStack t : tools(env)) inv.setItem(slot--, t);
        inv.setItem(slot--, new ItemStack(Items.GOLDEN_CARROT, 64));
        inv.setItem(slot--, new ItemStack(Items.COOKED_BEEF, 32));
        // (survival3) MCB_SURV_BOTTLES=n: final mode, the kit carries n experience bottles (for MCB_REPAIR)
        if (BREAKABLE) for (int n = envInt("MCB_SURV_BOTTLES", 0); n > 0; n -= 64) inv.setItem(slot--, new ItemStack(Items.EXPERIENCE_BOTTLE, Math.min(64, n)));
        for (int n = TORCH_KIT; n > 0; n -= 64) inv.setItem(slot--, new ItemStack(Items.TORCH, Math.min(64, n)));
    }

    /** Armour found in the inventory (picked up after a death) goes back on. */
    static void equipArmor(BotClient c) {
        var inv = c.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) continue;
            var eq = s.get(net.minecraft.core.component.DataComponents.EQUIPPABLE);
            if (eq == null) continue;
            EquipmentSlot es = eq.slot();
            if (es.getType() != EquipmentSlot.Type.HUMANOID_ARMOR || !c.player.getItemBySlot(es).isEmpty()) continue;
            c.player.setItemSlot(es, s.copy());
            inv.setItem(i, ItemStack.EMPTY);
        }
    }

    /** Everything the bot has: the 36 slots, the armour, the off hand. */
    static Map<Integer, Integer> carriedAll(BotClient c) {
        Map<Integer, Integer> m = ClientRun.carried(c);
        for (EquipmentSlot es : new EquipmentSlot[] { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND }) {
            ItemStack s = c.player.getItemBySlot(es);
            if (!s.isEmpty()) m.merge(Item.getId(s.getItem()), s.getCount(), Integer::sum);
        }
        return m;
    }

    /** Alive again at the hut (the same player entity; as ClientRun's scripted death: the respawn screen skipped). */
    static void revive(Env env, BotClient client, Hut hut) {
        client.resetInput();
        try {
            java.lang.reflect.Field dead = LivingEntity.class.getDeclaredField("dead");
            dead.setAccessible(true);
            dead.setBoolean(client.player, false);
            java.lang.reflect.Field w = net.minecraft.server.network.ServerGamePacketListenerImpl.class.getDeclaredField("waitingForRespawn");
            w.setAccessible(true);
            w.setBoolean(client.player.connection, false);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        client.player.deathTime = 0;
        client.player.setHealth(client.player.getMaxHealth());
        client.player.getFoodData().setFoodLevel(20);
        client.player.getFoodData().setSaturation(5f);
        client.player.setAirSupply(client.player.getMaxAirSupply());
        client.player.clearFire();
        client.player.removeAllEffects();
        client.player.fallDistance = 0;
        client.player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        client.adminTeleport(hut.standX + 0.5, hut.floorY, hut.standZ + 0.5);
        client.player.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        if (statsNow != null) { statsNow.lastFood = -1; statsNow.lastHp = -1; }
        for (int i = 0; i < 20; i++) client.tick();
    }
    static Stats statsNow;

    // ------------------------------------------------------------------ statistics
    static final java.lang.reflect.Field LAST_DMG;
    static {
        java.lang.reflect.Field f = null;
        try { f = LivingEntity.class.getDeclaredField("lastDamageSource"); f.setAccessible(true); } catch (ReflectiveOperationException e) { }
        LAST_DMG = f;
    }

    static String dmgName(Object o) {
        if (!(o instanceof net.minecraft.world.damagesource.DamageSource d)) return "?";
        String t = d.typeHolder().unwrapKey().map(k -> k.identifier().getPath()).orElse(d.getMsgId());
        Entity e = d.getEntity() != null ? d.getEntity() : d.getDirectEntity();
        if (e != null && !(e instanceof net.minecraft.server.level.ServerPlayer)) t += ":" + typeName(e);
        return t;
    }

    static final java.util.Set<Item> KIT_TOOLS = java.util.Set.of(Items.NETHERITE_PICKAXE, Items.NETHERITE_AXE, Items.NETHERITE_SHOVEL, Items.NETHERITE_HOE, Items.SHEARS, Items.NETHERITE_SWORD);
    static String typeKey(Item i) { return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(i).getPath(); }
    static String typeName(Entity e) { return net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath(); }

    static void tickStats(Env env, BotClient c, Stats st, TraceWriter tw) {
        var p = c.player;
        float hp = p.getHealth(), ab = p.getAbsorptionAmount();
        if (st.lastHp >= 0 && hp + ab < st.lastHp + st.lastAbs - 1e-4f) {
            String src = "?";
            try { src = dmgName(LAST_DMG.get(p)); } catch (ReflectiveOperationException | RuntimeException e) { }
            double d = st.lastHp + st.lastAbs - hp - ab;
            st.damage += d;
            st.dmgBy.merge(src, d, Double::sum);
            st.lastDmg = src;
            // engagements: the mob that hurt the bot
            try {
                Object ds = LAST_DMG.get(p);
                if (ds instanceof net.minecraft.world.damagesource.DamageSource dd && dd.getEntity() != null) {
                    Object[] o = st.open.get(dd.getEntity().getId());
                    if (o != null) o[2] = Boolean.TRUE;
                }
            } catch (ReflectiveOperationException e) { }
        }
        st.lastHp = hp; st.lastAbs = ab;
        if (hp < st.minHp) st.minHp = hp;
        int food = p.getFoodData().getFoodLevel();
        if (st.lastFood >= 0 && food > st.lastFood && !p.isDeadOrDying()) st.foodEaten++;
        st.lastFood = food;
        // (final mode) a kit tool that vanishes from the inventory while alive and with no container open has broken
        {
            int tc = 0;
            var inv = p.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) { ItemStack s = inv.getItem(i); if (!s.isEmpty() && s.isDamageableItem() && KIT_TOOLS.contains(s.getItem())) tc++; }
            if (st.lastTools >= 0 && tc < st.lastTools && !p.isDeadOrDying() && !c.containerOpen()) st.toolBreaks += st.lastTools - tc;
            st.lastTools = p.isDeadOrDying() ? -1 : tc;
        }
        if (env.level.isDarkOutside()) st.nightTicks++;
        if (env.level.isRaining()) st.rainTicks++;
        if (p.isInWater()) {
            st.waterTicks++;
            if (!Double.isNaN(st.lx)) st.swim += Math.hypot(p.getX() - st.lx, p.getZ() - st.lz);
        }
        if (p.isUnderWater()) st.underTicks++;
        st.minAir = Math.min(st.minAir, p.getAirSupply());
        st.lx = p.getX(); st.lz = p.getZ();
        if (tw != null && st.ticks % 100 == 1) tw.world(st.ticks, env.clockTicks(), env.level.getRainLevel(1f), env.level.getThunderLevel(1f));
        // mobs (every 5 ticks)
        if (st.ticks % 5 != 0) return;
        var box = p.getBoundingBox().inflate(MOB_R);
        java.util.HashSet<Integer> stillOpen = new java.util.HashSet<>();
        for (Entity e : env.level.getEntities((Entity) null, box, x -> x instanceof Mob)) {
            Mob mob = (Mob) e;
            if (mob.distanceTo(p) > MOB_R) continue;
            if (st.seen.add(mob.getUUID())) st.mobsSeen.merge(typeName(mob), 1, Integer::sum);
            if (mob instanceof Enemy && mob.getTarget() == p && mob.isAlive()) {
                stillOpen.add(mob.getId());
                st.open.computeIfAbsent(mob.getId(), k -> new Object[] { typeName(mob), st.ticks, Boolean.FALSE, mob });
            }
        }
        if (tw != null) tw.mobs(st.ticks, env, p, 32);
        for (var it = st.open.entrySet().iterator(); it.hasNext(); ) {
            var en = it.next();
            if (stillOpen.contains(en.getKey()) && !p.isDeadOrDying()) continue;
            Object[] o = en.getValue();
            Mob mob = (Mob) o[3];
            String res = p.isDeadOrDying() ? "bot_died" : !mob.isAlive() || mob.isRemoved() && mob.getRemovalReason() == Entity.RemovalReason.KILLED ? "mob_died"
                : (Boolean) o[2] ? "bot_hurt" : "left";
            st.engage.merge(o[0] + ":" + res, 1, Integer::sum);
            it.remove();
        }
    }

    // ------------------------------------------------------------------ supplies
    /** Item stacks the hut must hold: the exact bill of materials, loose blocks and scaffolding as capped. */
    static List<ItemStack> stacksNeeded(Target target, int ox, int oy, int oz) {
        Site dry = new Site(target, ox, oy, oz, null);
        List<ItemStack> stacks = new ArrayList<>();
        addStacks(stacks, mcb.mc.BlockFacts.item(dry.scaffoldItem), LOOSE);
        addStacks(stacks, Items.SCAFFOLDING, SCAF);
        for (Map.Entry<Integer, Integer> e : dry.requirements().entrySet()) addStacks(stacks, mcb.mc.BlockFacts.item(e.getKey()), e.getValue() + slack(e.getValue()));
        return stacks;
    }

    static void addStacks(List<ItemStack> out, Item item, int count) {
        int max = new ItemStack(item).getMaxStackSize();
        while (count > 0) { int n = Math.min(max, count); out.add(new ItemStack(item, n)); count -= n; }
    }

    // ------------------------------------------------------------------ the hut
    static final class Hut {
        String side;
        int ax, az, dux, duz, dvx, dvz, len, floorY, chests;
        int minX, minZ, maxX, maxZ, standX, standZ;
        BlockPos bedHead, bedFoot;
        static final int W = 5;
        final List<BlockPos[]> chestPos = new ArrayList<>();   // {a, b} of each double chest, in fill order
        List<ItemStack> stacks;

        int wx(int u, int v) { return ax + dux * u + dvx * v; }
        int wz(int u, int v) { return az + duz * u + dvz * v; }
        boolean contains(int x, int y, int z) { return x >= minX && x <= maxX && z >= minZ && z <= maxZ && y >= floorY - 1 && y <= floorY + 3; }

        static Hut plan(Env env, Target t, int ox, int oy, int oz, List<ItemStack> stacks) {
            int doubles = (stacks.size() + 53) / 54 + SPARE + 1;   // + SPARE empty doubles for put-backs + the spare kit (and bottles) chest
            int rows = (doubles + 3) / 4;
            int len = 2 + 2 * rows + 3;
            var level = env.level;
            Hut best = null; double bestScore = Double.MAX_VALUE;
            String[] sides = { "north", "south", "west", "east" };
            for (int si = 0; si < 4; si++) {
                int span = si < 2 ? t.sx : t.sz;
                for (int off = -2; off <= Math.max(-2, span - W + 2); off += 3) {
                    Hut h = new Hut();
                    h.side = sides[si]; h.len = len; h.stacks = stacks;
                    switch (si) {
                        case 0 -> { h.dux = 1; h.duz = 0; h.dvx = 0; h.dvz = -1; h.ax = ox + off; h.az = oz - GAP - 1; }
                        case 1 -> { h.dux = 1; h.duz = 0; h.dvx = 0; h.dvz = 1; h.ax = ox + off; h.az = oz + t.sz + GAP; }
                        case 2 -> { h.dux = 0; h.duz = 1; h.dvx = -1; h.dvz = 0; h.ax = ox - GAP - 1; h.az = oz + off; }
                        default -> { h.dux = 0; h.duz = 1; h.dvx = 1; h.dvz = 0; h.ax = ox + t.sx + GAP; h.az = oz + off; }
                    }
                    // footprint incl. walls (u -1..W, v -1..len) and the porch (v -3..-2)
                    List<Integer> gs = new ArrayList<>();
                    int water = 0;
                    for (int u = -1; u <= W; u++) for (int v = -3; v <= len; v++) {
                        int x = h.wx(u, v), z = h.wz(u, v);
                        int g = groundTop(level, x, z);
                        gs.add(g);
                        if (!level.getBlockState(new BlockPos(x, g, z)).getFluidState().isEmpty()) water++;
                    }
                    java.util.Collections.sort(gs);
                    int med = gs.get(gs.size() / 2);
                    double score = water * 4;
                    for (int g : gs) score += Math.abs(g - med);
                    score += Math.abs(med + 1 - oy) * 2;   // near the build's floor
                    if (score < bestScore) { bestScore = score; best = h; h.floorY = med + 1; }
                }
            }
            Hut h = best;
            // the floor within one of the build's floor: the way between the build and the chests must be walkable
            h.floorY = Math.max(oy - 1, Math.min(oy + 1, h.floorY));
            h.chests = doubles;
            h.minX = Integer.MAX_VALUE; h.minZ = Integer.MAX_VALUE; h.maxX = Integer.MIN_VALUE; h.maxZ = Integer.MIN_VALUE;
            for (int u = -1; u <= W; u += W + 1) for (int v = -1; v <= len; v += len + 1) {
                h.minX = Math.min(h.minX, h.wx(u, v)); h.maxX = Math.max(h.maxX, h.wx(u, v));
                h.minZ = Math.min(h.minZ, h.wz(u, v)); h.maxZ = Math.max(h.maxZ, h.wz(u, v));
            }
            h.standX = h.wx(2, len - 3); h.standZ = h.wz(2, len - 3);
            return h;
        }

        Direction dir(int x, int z) { return Direction.getApproximateNearest(x, 0, z); }

        void set(net.minecraft.server.level.ServerLevel level, int u, int y, int v, BlockState s) { level.setBlock(new BlockPos(wx(u, v), y, wz(u, v)), s, 2 | 16); }

        /** Builds the hut over whatever is there. */
        void build(Env env) {
            var level = env.level;
            BlockState planks = Blocks.OAK_PLANKS.defaultBlockState(), log = Blocks.OAK_LOG.defaultBlockState(), air = Blocks.AIR.defaultBlockState();
            int fy = floorY;
            for (int u = -1; u <= W; u++) for (int v = PORCH_OUT ? -GAP : -(GAP + 1); v <= len; v++) {
                boolean porch = v < -1;   // (a 3-wide plank path from the door to the edge of the box)
                if (porch && (u < 1 || u > 3)) continue;
                int x = wx(u, v), z = wz(u, v);
                // foundation down to the ground (planks), cleared above (trees, overhangs)
                int g = groundTop(level, x, z);
                for (int y = Math.min(g, fy - 2); y <= fy - 2; y++) set(level, u, y, v, planks);
                set(level, u, fy - 1, v, porch ? planks : planks);
                for (int y = fy; y <= fy + (porch ? 4 : 12); y++) set(level, u, y, v, air);
                if (porch) continue;
                boolean wall = u == -1 || u == W || v == -1 || v == len;
                boolean corner = (u == -1 || u == W) && (v == -1 || v == len);
                if (wall) for (int y = fy; y <= fy + 2; y++) set(level, u, y, v, corner ? log : planks);
                set(level, u, fy + 3, v, (u == 2 && v >= 0 && v < len && v % 3 == 1) ? Blocks.GLOWSTONE.defaultBlockState() : planks);
            }
            // the door (front wall, middle), facing out towards the build
            Direction out = dir(-dvx, -dvz);
            BlockState door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, out.getOpposite());
            set(level, 2, fy, -1, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
            set(level, 2, fy + 1, -1, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
            // torches outside on the walls, every 3 blocks
            for (int v = 0; v < len; v += 3) {
                set(level, -2, fy + 1, v, Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING, dir(-dux, -duz)));
                set(level, W + 1, fy + 1, v, Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING, dir(dux, duz)));
            }
            set(level, 0, fy + 1, -2, Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING, out));
            set(level, 4, fy + 1, -2, Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING, out));
            // the bed at the back, head to the back wall
            Direction back = dir(dvx, dvz);
            BlockState bed = Blocks.BED.pick(net.minecraft.world.item.DyeColor.RED).defaultBlockState().setValue(BedBlock.FACING, back);
            set(level, 2, fy, len - 2, bed.setValue(BedBlock.PART, BedPart.FOOT));
            set(level, 2, fy, len - 1, bed.setValue(BedBlock.PART, BedPart.HEAD));
            bedHead = new BlockPos(wx(2, len - 1), fy, wz(2, len - 1));
            bedFoot = new BlockPos(wx(2, len - 2), fy, wz(2, len - 2));
            // the chests: along both side walls, two high, from the door backwards
            chestPos.clear();
            for (int k = 0; k < chests; k++) {
                int row = k / 4, slot = k % 4, u = slot % 2 == 0 ? 0 : W - 1, h = slot / 2, v = 2 + 2 * row;
                Direction facing = u == 0 ? dir(dux, duz) : dir(-dux, -duz);
                Direction along = dir(dvx, dvz);
                ChestType ta = facing.getClockWise() == along ? ChestType.LEFT : ChestType.RIGHT;
                ChestType tb = ta == ChestType.LEFT ? ChestType.RIGHT : ChestType.LEFT;
                BlockState base = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, facing);
                set(level, u, fy + h, v, base.setValue(ChestBlock.TYPE, ta));
                set(level, u, fy + h, v + 1, base.setValue(ChestBlock.TYPE, tb));
                chestPos.add(new BlockPos[] { new BlockPos(wx(u, v), fy + h, wz(u, v)), new BlockPos(wx(u, v + 1), fy + h, wz(u, v + 1)) });
            }
            env.busy(20);
        }

        /** Fills the chests (again): the stacks in order, the spare kit in the last chest. */
        void fill(Env env, Target t, int ox, int oy, int oz) {
            var level = env.level;
            int si = 0;
            for (int k = 0; k < chestPos.size(); k++) {
                BlockPos[] cp = chestPos.get(k);
                ChestBlockEntity a = (ChestBlockEntity) level.getBlockEntity(cp[0]), b = (ChestBlockEntity) level.getBlockEntity(cp[1]);
                a.clearContent(); b.clearContent();
                if (k == chestPos.size() - 1) {
                    int s = 0;
                    for (ItemStack it : armor(env)) a.setItem(s++, it);
                    for (ItemStack it : tools(env)) a.setItem(s++, it);
                    a.setItem(s++, new ItemStack(Items.GOLDEN_CARROT, 64));
                    a.setItem(s++, new ItemStack(Items.COOKED_BEEF, 64));
                    if (BREAKABLE) for (int j = 0; j < 27; j++) b.setItem(j, new ItemStack(Items.EXPERIENCE_BOTTLE, 64));
                    continue;
                }
                for (int s = 0; s < 54 && si < stacks.size(); s++, si++) (s < 27 ? a : b).setItem(s % 27, stacks.get(si).copy());
            }
        }

        /** The chests as registered containers (ClientRun.findAccess picks the cell to stand in). */
        List<ClientRun.Container> containers(Env env, int gx0, int gz0, int gx1, int gz1) {
            List<ClientRun.Container> l = new ArrayList<>();
            for (int k = 0; k < chestPos.size() - 1; k++) {
                ClientRun.Container c = new ClientRun.Container();
                c.pos = chestPos.get(k)[0]; c.other = chestPos.get(k)[1];
                ClientRun.findAccess(env, c, gx0, gz0, gx1, gz1, floorY);
                l.add(c);
            }
            return l;
        }
    }

    // ------------------------------------------------------------------ (MCB_RECOVER) back for the items after a death
    static final java.util.Set<Integer> FOOD_IDS = java.util.Set.of(Item.getId(Items.GOLDEN_CARROT), Item.getId(Items.COOKED_BEEF));
    static final EquipmentSlot[] ARMOR_SLOTS = { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET };

    /**
     * After a death (the bot alive again at the bed): armour from the spare-kit chest for the way back (it respawns
     * with none), optionally a wait in the hut while hostile mobs are near the death spot, then the pickup round the
     * death spot(s) - 18 blocks, then 32, then 32 climbing with temporary blocks - until nothing lies there or the
     * first drops are about to despawn. A death on the way is a death of its own: its spot is added and the bot goes
     * again (at most 2 more times, and only when no hostile mob is near the spots or the bed). With MCB_RECOVER_JUDGE=kit, kit items still missing are then taken from the
     * spare-kit chest. Returns a run status to stop with, or null. (The chest transfers are a harness shortcut, as
     * equipArmor: the bot walks to the chest, the items move without clicks.)
     */
    static String recover(Env env, BotClient client, Hut hut, Grid grid, int stone, List<ClientRun.Container> containers, Target target,
                          int ox, int oy, int oz, mcb.env.ServerOracle oracle, java.util.Set<Integer> keep, Stats st, TraceWriter tw0,
                          int[] diedAt, long diedTick, Map<Integer, Integer> had, Map<Integer, Integer> borrowed,
                          ClientRun.Container kitChest, java.util.Set<Integer> kitIds, Builder[] rb) {
        var level = env.level;
        long deadline = diedTick + DESPAWN - 200;
        List<int[]> spots = new ArrayList<>();
        spots.add(diedAt);
        st.recEaten = 0;
        for (int attempt = 0; ; attempt++) {
            // after a death on the way back: mobs at the bed (they followed it, or camp the hut) - no survey walk, no wait
            // among them: give up at once (the reset clears them)
            if (attempt > 0 && hostileNear(level, List.of(botAt(client)), 8)) { event(tw0, st.ticks, "recover_giveup", null, "hostile mobs at the bed"); return null; }
            Site s0 = survey(client, grid, containers, target, ox, oy, oz, oracle, keep, st.ticks);
            Builder r2 = gathered(ClientPlanner.builder(client, grid, s0, oracle, ClientRun.maxFall16));
            r2.keep.addAll(keep);
            care(r2, hut);
            r2.nightOff = RECOVER_NONIGHT;
            r2.ticks = st.ticks; r2.maxTicks = TICK_LIMIT;
            if (client.timer != null) timerBody = r2;
            r2.verbose = Boolean.getBoolean("mcb.verbose");
            rb[0] = r2;
            long meals0 = r2.meals;
            try {
                r2.careNow();
                gearUp(env, client, r2, kitChest, borrowed);
                // MCB_RECOVER_WAIT: wait in the hut while hostile mobs are near the spot(s), as long as the drops last; after a
                // death on the way back always, and if they are still there then, give up (another death there costs more
                // than the reset)
                boolean giveUp = false;
                // MCB_RECOVER_WAIT, at night: if the sun is up before the drops despawn (with time to walk there and pick
                // up), wait for it in the hut (zombies and skeletons burn)
                if (RECOVER_WAIT && attempt == 0) {
                    long tod = Math.floorMod(env.clockTicks(), 24000L);
                    if (tod >= 12542 && tod < 23460) {
                        long toDay = 24000 + 300 - tod;
                        if (st.ticks + toDay < deadline - 1500) {
                            long t0 = st.ticks;
                            // (a dead bot's idle() does nothing, so st.ticks would never move: leave the loop - the run hung here
                            // until the wall guard, 5f7bf626; fix from scenarios diag-recwait 899a51f)
                            while (st.ticks - t0 < toDay && !client.player.isDeadOrDying() && !hostileNear(level, List.of(botAt(client)), 6)) r2.idle(40);
                            st.recWait += st.ticks - t0;
                            event(tw0, st.ticks, "recover_wait", null, (st.ticks - t0) + " ticks for daylight");
                        }
                    }
                }
                if (RECOVER_WAIT || attempt > 0) {
                    long t0 = st.ticks;
                    while (st.ticks < deadline - 2500 && !client.player.isDeadOrDying() && hostileNear(level, spots, 24) && !hostileNear(level, List.of(botAt(client)), 8)) r2.idle(40);
                    st.recWait += st.ticks - t0;
                    if (st.ticks > t0) event(tw0, st.ticks, "recover_wait", null, (st.ticks - t0) + " ticks");
                    giveUp = attempt > 0 && (hostileNear(level, spots, 24) || hostileNear(level, List.of(botAt(client)), 8));
                    if (giveUp) event(tw0, st.ticks, "recover_giveup", null, "hostile mobs at the death spot");
                }
                for (int round = 0; round < 3 && st.ticks < deadline && !giveUp; round++) {
                    double r = round == 0 ? 18 : 32;
                    for (int[] sp : spots) {
                        if (st.ticks >= deadline) break;
                        long budget = Math.max(1, Math.min(5000, deadline - st.ticks));
                        if (round == 2) r2.pickUpAroundClimbing(sp[0], sp[1], sp[2], r, budget);
                        else r2.pickUpAround(sp[0], sp[1], sp[2], r, budget);
                    }
                    int left = 0;
                    for (int[] sp : spots) left += r2.lyingAround(sp[0], sp[1], sp[2], 32);
                    if (left == 0) break;
                }
            } catch (RuntimeException e) { }
            st.recEaten += (int) (r2.meals - meals0);
            if (!client.player.isDeadOrDying()) {
                equipArmor(client);
                if (JUDGE_KIT) try { replaceKit(env, client, r2, kitChest, borrowed, had, kitIds); } catch (RuntimeException e) { }
                equipArmor(client);
                return null;
            }
            // died again on the way: a death of its own; go again while the first drops last
            st.deaths++; st.recDeaths++;
            st.causes.add(st.lastDmg.isEmpty() ? "?" : st.lastDmg);
            int[] at = { (int) Math.floor(client.x()), (int) Math.floor(client.y()), (int) Math.floor(client.z()) };
            st.drops.start(level, at);
            spots.add(at);
            for (int i = 0; i < 20 && client.player.isDeadOrDying(); i++) { env.tickServer(); st.ticks++; if (tw0 != null) tw0.settleTick(); }
            event(tw0, st.ticks, "death_cause", at, st.lastDmg);
            if (st.deaths > MAX_DEATHS) return "too many deaths";
            revive(env, client, hut);
            readGrid(level, grid, stone);
            client.clearChanges();
            if (attempt >= 2 || st.ticks >= deadline - 600) return null;
        }
    }

    static int[] botAt(BotClient c) { return new int[] { (int) Math.floor(c.x()), (int) Math.floor(c.y()), (int) Math.floor(c.z()) }; }

    static boolean hostileNear(net.minecraft.server.level.ServerLevel level, List<int[]> spots, double r) {
        for (int[] sp : spots) {
            var box = new net.minecraft.world.phys.AABB(sp[0] - r, sp[1] - r, sp[2] - r, sp[0] + r + 1, sp[1] + r + 1, sp[2] + r + 1);
            if (!level.getEntitiesOfClass(Mob.class, box, m -> m instanceof Enemy && m.isAlive()).isEmpty()) return true;
        }
        return false;
    }

    static ChestBlockEntity atKitChest(Env env, BotClient client, Builder r2, ClientRun.Container kc) {
        if (!kc.reachable || !r2.walkTo(kc.ax, kc.ay, kc.az, 20000)) return null;
        BlockPos p = kc.pos;
        if (client.player.distanceToSqr(p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5) > 4.5 * 4.5) return null;
        return (ChestBlockEntity) env.level.getBlockEntity(p);
    }

    /** Armour for the way back: each empty armour slot from the spare-kit chest (recorded as borrowed). */
    static void gearUp(Env env, BotClient client, Builder r2, ClientRun.Container kc, Map<Integer, Integer> borrowed) {
        boolean need = false;
        for (EquipmentSlot es : ARMOR_SLOTS) if (client.player.getItemBySlot(es).isEmpty()) need = true;
        if (!need) return;
        ChestBlockEntity a = atKitChest(env, client, r2, kc);
        if (a == null) return;
        for (int i = 0; i < a.getContainerSize(); i++) {
            ItemStack s = a.getItem(i);
            if (s.isEmpty()) continue;
            var eq = s.get(net.minecraft.core.component.DataComponents.EQUIPPABLE);
            if (eq == null || eq.slot().getType() != EquipmentSlot.Type.HUMANOID_ARMOR || !client.player.getItemBySlot(eq.slot()).isEmpty()) continue;
            client.player.setItemSlot(eq.slot(), s.copy());
            borrowed.merge(Item.getId(s.getItem()), s.getCount(), Integer::sum);
            a.setItem(i, ItemStack.EMPTY);
        }
        a.setChanged();
    }

    /** (JUDGE_KIT) Kit items still missing after the pickup, from the spare-kit chest (as far as it has them). */
    static void replaceKit(Env env, BotClient client, Builder r2, ClientRun.Container kc, Map<Integer, Integer> borrowed, Map<Integer, Integer> had, java.util.Set<Integer> kitIds) {
        Map<Integer, Integer> now = carriedAll(client);
        Map<Integer, Integer> need = new HashMap<>();
        for (var e : had.entrySet()) if (kitIds.contains(e.getKey()) && e.getValue() > now.getOrDefault(e.getKey(), 0)) need.put(e.getKey(), e.getValue() - now.getOrDefault(e.getKey(), 0));
        if (need.isEmpty()) return;
        ChestBlockEntity a = atKitChest(env, client, r2, kc);
        if (a == null) return;
        var inv = client.player.getInventory();
        for (int i = 0; i < a.getContainerSize(); i++) {
            ItemStack s = a.getItem(i);
            if (s.isEmpty()) continue;
            int k = Item.getId(s.getItem()), n = Math.min(need.getOrDefault(k, 0), s.getCount());
            if (n <= 0) continue;
            ItemStack take = s.split(n);
            int had0 = take.getCount();
            inv.add(take);
            int moved = had0 - take.getCount();
            if (!take.isEmpty()) s.grow(take.getCount());
            need.merge(k, -moved, Integer::sum);
            borrowed.merge(k, moved, Integer::sum);
        }
        a.setChanged();
    }

    /** After a full recovery: what was borrowed from the spare-kit chest and is now surplus (the originals came back)
     *  goes back into it, so the bot does not carry two kits. */
    static void giveBack(Env env, BotClient client, Builder r2, Stats st, ClientRun.Container kc, Map<Integer, Integer> borrowed, Map<Integer, Integer> had) {
        if (r2 == null) return;
        Map<Integer, Integer> now = carriedAll(client);
        Map<Integer, Integer> back = new HashMap<>();
        for (var e : borrowed.entrySet()) {
            int n = Math.min(e.getValue(), now.getOrDefault(e.getKey(), 0) - had.getOrDefault(e.getKey(), 0));
            if (n > 0) back.put(e.getKey(), n);
        }
        if (back.isEmpty()) return;
        r2.ticks = st.ticks;
        ChestBlockEntity a;
        try { a = atKitChest(env, client, r2, kc); } catch (RuntimeException e) { return; }
        if (a == null) return;
        var inv = client.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) continue;
            int k = Item.getId(s.getItem()), n = Math.min(back.getOrDefault(k, 0), s.getCount());
            if (n <= 0) continue;
            ItemStack put = s.split(n);
            for (int j = 0; j < a.getContainerSize() && !put.isEmpty(); j++) {
                ItemStack t = a.getItem(j);
                if (t.isEmpty()) { a.setItem(j, put.copy()); put.setCount(0); }
                else if (ItemStack.isSameItemSameComponents(t, put) && t.getCount() < t.getMaxStackSize()) { int m = Math.min(put.getCount(), t.getMaxStackSize() - t.getCount()); t.grow(m); put.shrink(m); }
            }
            if (!put.isEmpty()) s.grow(put.getCount());
            back.merge(k, -(n - put.getCount()), Integer::sum);
        }
        a.setChanged();
    }

    /** (recovery metrics, every arm; observes only) The item entities a death dropped, and what became of them:
     *  burned (last seen on fire / in lava), despawned (age at the limit), fell out of the world, taken by a mob (a mob
     *  beside it when it went), picked up by the bot (not counted: the inventory says), merged into another drop (not
     *  counted), still lying at the end of the recovery (not found). */
    static final class DropTracker {
        final List<ItemEntity> ents = new ArrayList<>();
        final List<double[]> last = new ArrayList<>();   // age, fire, count, x, y, z; null = settled
        final java.util.Set<ItemEntity> have = new java.util.HashSet<>();
        int despawned, burned, voided, mob, notFound;
        net.minecraft.server.level.ServerLevel level;

        static double[] snap(ItemEntity e) { return new double[] { e.getAge(), e.isOnFire() || e.isInLava() ? 1 : 0, e.getItem().getCount(), e.getX(), e.getY(), e.getZ() }; }

        void start(net.minecraft.server.level.ServerLevel level, int[] at) {
            this.level = level;
            var box = new net.minecraft.world.phys.AABB(at[0] - 6, at[1] - 6, at[2] - 6, at[0] + 7, at[1] + 7, at[2] + 7);
            for (ItemEntity e : level.getEntitiesOfClass(ItemEntity.class, box, e -> e.isAlive() && e.getAge() >= 0 && e.getAge() < 100))
                if (have.add(e)) { ents.add(e); last.add(snap(e)); }
        }

        void update(BotClient c) {
            for (int i = 0; i < ents.size(); i++) {
                double[] l = last.get(i);
                if (l == null) continue;
                ItemEntity e = ents.get(i);
                if (e.isAlive()) { last.set(i, snap(e)); continue; }
                last.set(i, null);
                int n = (int) l[2];
                if (l[1] > 0) burned += n;
                else if (l[0] >= DESPAWN - 2) despawned += n;
                else if (l[4] < level.getMinY() + 1) voided += n;
                else if (c.player.distanceToSqr(l[3], l[4], l[5]) <= 9) { }
                else if (!level.getEntitiesOfClass(Mob.class, new net.minecraft.world.phys.AABB(l[3] - 2.5, l[4] - 2.5, l[5] - 2.5, l[3] + 2.5, l[4] + 2.5, l[5] + 2.5)).isEmpty()) mob += n;
            }
        }

        void finish(TraceWriter tw, long tick) {
            for (int i = 0; i < ents.size(); i++) if (last.get(i) != null && ents.get(i).isAlive()) {
                ItemEntity e = ents.get(i);
                notFound += e.getItem().getCount();
                event(tw, tick, "drop_left", new int[] { e.getBlockX(), e.getBlockY(), e.getBlockZ() }, e.getItem().getCount() + " " + typeKey(e.getItem().getItem())
                    + (e.isInWater() ? " in water" : "") + (e.onGround() ? "" : " airborne") + " age " + e.getAge());
            }
            ents.clear(); last.clear(); have.clear();
        }
    }

    // ------------------------------------------------------------------ resets
    static final class Snapshot {
        int x0, y0, z0, nx, ny, nz;
        int[] ids;
        static Snapshot take(net.minecraft.server.level.ServerLevel level, int x0, int y0, int z0, int x1, int y1, int z1) {
            Snapshot s = new Snapshot();
            y0 = Math.max(y0, level.getMinY()); y1 = Math.min(y1, level.getMaxY());
            s.x0 = x0; s.y0 = y0; s.z0 = z0; s.nx = x1 - x0 + 1; s.ny = y1 - y0 + 1; s.nz = z1 - z0 + 1;
            s.ids = new int[s.nx * s.ny * s.nz];
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            int i = 0;
            for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) s.ids[i++] = Block.getId(level.getBlockState(p.set(x, y, z)));
            return s;
        }
        BlockState get(int x, int y, int z) {
            if (x < x0 || y < y0 || z < z0 || x >= x0 + nx || y >= y0 + ny || z >= z0 + nz) return null;
            return Block.stateById(ids[((y - y0) * nz + (z - z0)) * nx + (x - x0)]);
        }
        void restore(net.minecraft.server.level.ServerLevel level) {
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            int i = 0;
            for (int y = y0; y < y0 + ny; y++) for (int z = z0; z < z0 + nz; z++) for (int x = x0; x < x0 + nx; x++) {
                int id = ids[i++];
                if (Block.getId(level.getBlockState(p.set(x, y, z))) != id) level.setBlock(p, Block.stateById(id), 2 | 16);
            }
        }
    }

    /** grassForDirt as the client's gathered build sets it (Job.java); MCB_GRASSFORDIRT=off: not. */
    private static Builder gathered(Builder b) {
        b.grassForDirt = !"off".equals(System.getenv("MCB_GRASSFORDIRT"));
        return b;
    }
}
