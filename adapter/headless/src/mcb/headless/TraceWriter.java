package mcb.headless;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import mcb.bot.Builder;
import mcb.bot.Grid;
import mcb.bot.Trace;
import mcb.build.Judge;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.env.BotClient;
import mcb.env.Env;
import mcb.env.TraceTap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.ScaffoldingBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * MCB_REPLAY=&lt;dir&gt; (web viewer, phase 0): writes one replay trace (.mcbt, see web-viewer/format/FORMAT.md) per
 * headless run. It is the planner's {@link Trace.Sink} (decisions) and the client's {@link TraceTap} (world and
 * player); it keeps everything in memory and writes the file once the run's TSV row is known.
 *
 * <p>Tracing must not change the run (SPEC rule 2). So this class never queries the world in a way that loads a chunk
 * or touches a chunk cache (blocks are read straight from loaded chunks through the chunk map), never draws a random
 * number, never hashes an object by identity, and only reads the player, its inventory and the depot chests.
 *
 * <p>Ticks: the run's tick 0 is when the planner starts. Everything the client reports during its k-th tick is
 * labelled k; the player state after that tick is labelled k; the planner's reports between tick k and k+1 carry
 * the planner's own count, which is also k. The five server ticks after the planner ended (before the judge looks)
 * are labelled T+1 .. T+5.
 *
 * <p>Header provenance (for the viewer's past-runs menu; never "?"): {@code bot.commit} (full sha), {@code bot.branch},
 * {@code bot.dirty} and {@code harness.commit} from MCB_REPLAY_SHA / _BRANCH / _DIRTY / _HARNESS, else from the
 * classpath resource mcb-build.properties, else "unknown"; {@code bot.build} = MCB_REPLAY_CLASSES or the classes
 * directory. {@code run.box} = MCB_REPLAY_BOX or the host name; {@code run.campaign} = MCB_REPLAY_CAMPAIGN, the
 * runner's campaign, or the MCB_REPLAY directory's name; {@code run.arm} = MCB_REPLAY_ARM (a short arm label such as
 * base, climbh12), else "default". None of these enter switch_hash.
 */
public final class TraceWriter implements Trace.Sink, TraceTap {
    public static final int VERSION = 1;
    public static final String DIR = System.getenv("MCB_REPLAY");
    public static final boolean ON = DIR != null && !DIR.isBlank();
    public static final boolean FULL = !"basic".equals(System.getenv("MCB_REPLAY_DETAIL"));
    /** Rows per time chunk: a stream with more rows than this is split into several chunks. */
    static final int CHUNK_ROWS = Integer.getInteger("mcb.replayChunk", 1 << 18);
    /** Attempt samples kept (full detail). */
    /** plan_cells rows kept at most (16 B each in memory); later routes get n = 0 and are counted in final.path_cells_dropped. */
    static final int MAX_PLAN_CELLS = 8 << 20;
    static final int MAX_SAMPLES = 200000;
    /** A runner that writes the row itself (Ladder) sets this and calls {@link #finishPending}; else BuildRun writes. */
    public static boolean deferWrite;
    /** The trace of the run that ended, waiting for its row. */
    public static TraceWriter pending;

    // block change causes (low 6 bits) and the temporary-block flag
    static final int C_PLACE = 1, C_BREAK = 2, C_USE = 3, C_SIDE = 4, C_FALL_START = 5, C_FALL_LAND = 6, C_FLUID = 7, C_COLLAPSE = 8, C_ENV = 9, C_RECONCILE = 10;
    static final int TEMP = 0x80;
    static final String[] CAUSES = {"none", "bot_place", "bot_break", "bot_use", "bot_side", "fall_start", "fall_land", "fluid", "collapse", "env", "reconcile"};
    // action kinds
    static final int A_USE = 1, A_BREAK_START = 2, A_BREAK_DONE = 3, A_BREAK_ABORT = 4, A_SWING = 5, A_SLOT = 6, A_HELD = 7, A_PICKUP = 8, A_SCREEN_OPEN = 9, A_SCREEN_CLOSE = 10, A_SLOT_CLICK = 11, A_JUMP = 12, A_LAND = 13;
    static final String[] ACTIONS = {"none", "use", "break_start", "break_done", "break_abort", "swing", "slot", "held", "pickup", "screen_open", "screen_close", "slot_click", "jump", "land"};
    // plan kinds
    static final int P_ACTIVITY = 1, P_TARGET = 2, P_STAND = 3, P_PATH = 4, P_PATH_END = 5, P_TEMP_UP = 6, P_TEMP_DOWN = 7, P_RESULT = 8;
    static final String[] PLANS = {"none", "activity", "target", "stand", "path", "path_end", "temp_up", "temp_down", "cell_result"};
    static final String[] MOVES = {"walk", "jump", "drop", "pillar", "bridge", "dig", "clear", "mine", "climb", "descend", "tower", "gate", "ladder", "wing", "stilt", "slide", "tbridge", "gap"};
    /** (survival) + swim (MCB_SWIM: a step through water at the surface, into it from the bank or a drop, or out onto the bank). */
    static final String[] SURV_MOVES = {"walk", "jump", "drop", "pillar", "bridge", "dig", "clear", "mine", "climb", "descend", "tower", "gate", "ladder", "wing", "stilt", "slide", "tbridge", "gap", "swim"};
    /** (survival, MCB_SNOWDIG) + snow (a step that digs powder snow out of the column ahead). */
    static final List<String> SURV_MOVES_SNOW = java.util.stream.Stream.concat(java.util.Arrays.stream(SURV_MOVES), java.util.stream.Stream.of("snow")).toList();
    static final short NOCELL = Short.MIN_VALUE;
    // item entity rows (`items` stream): first seen, moved / count changed, and how it went
    static final int I_SPAWN = 0, I_MOVE = 1, I_PICKED = 2, I_MERGED = 3, I_DESPAWNED = 4, I_DESTROYED = 5, I_LEFT = 6;
    static final String[] ITEM_EV = {"spawn", "move", "picked", "merged", "despawned", "destroyed", "left"};

    final Env env;
    final ServerLevel level;
    final BotClient client;
    final Site site;
    final Target target;
    final int x0, y0, z0, nx, ny, nz, ox, oy, oz;
    final char[] mirror;
    long t;                 // ticks completed (the label of the tick in progress is t + 1)
    long nanos;             // time spent in this class
    long t0Wall = System.currentTimeMillis();
    int unloadedAtStart, outsideChanges, reconciled, packetsInClick;
    String status = "";
    long botTicks = -1, endTick = -1;

    // ---------------------------------------------------------------- tables
    final int[] stateIdx;   // game state id -> table index + 1 (0 = not yet)
    final List<String> states = new ArrayList<>();
    final HashMap<Integer, Integer> itemIdx = new HashMap<>();
    final List<String> items = new ArrayList<>();
    final HashMap<String, Integer> textIdx = new HashMap<>();
    final List<String> texts = new ArrayList<>();

    int state(int gameId) {
        int k = stateIdx[gameId];
        if (k != 0) return k - 1;
        BlockState s = Block.stateById(gameId);
        String name = net.minecraft.commands.arguments.blocks.BlockStateParser.serialize(s);
        // the three airs are one state for the viewer: air
        if (s.isAir()) name = "minecraft:air";
        int idx = -1;
        if (s.isAir()) idx = 0;
        else { idx = states.size(); states.add(name); }
        stateIdx[gameId] = idx + 1;
        return idx;
    }
    int item(int itemId) {
        Integer k = itemIdx.get(itemId);
        if (k != null) return k;
        Item it = BuiltInRegistries.ITEM.byId(itemId);
        items.add(BuiltInRegistries.ITEM.getKey(it).toString());
        itemIdx.put(itemId, items.size() - 1);
        return items.size() - 1;
    }
    int text(String s) {
        if (s == null) s = "";
        Integer k = textIdx.get(s);
        if (k != null) return k;
        texts.add(s);
        textIdx.put(s, texts.size() - 1);
        return texts.size() - 1;
    }

    // ---------------------------------------------------------------- columns and streams
    static final class Col {
        final String name, type;
        int n;
        int[] iv; float[] fv;
        Col(String name, String type) { this.name = name; this.type = type; if (type.equals("f32")) fv = new float[64]; else iv = new int[64]; }
        void add(int v) { if (n == iv.length) iv = java.util.Arrays.copyOf(iv, n * 2); iv[n++] = v; }
        void add(float v) { if (n == fv.length) fv = java.util.Arrays.copyOf(fv, n * 2); fv[n++] = v; }
        int get(int i) { return iv[i]; }
        void set(int i, int v) { iv[i] = v; }
        int width() { return switch (type) { case "u8", "i8" -> 1; case "u16", "i16" -> 2; default -> 4; }; }
    }
    static final class Stream {
        final String name, doc;
        final Col[] cols;
        final boolean timed;
        Stream(String name, boolean timed, String doc, Col... cols) { this.name = name; this.timed = timed; this.doc = doc; this.cols = cols; }
        int rows() { return cols[0].n; }
    }
    static Col c(String n, String t) { return new Col(n, t); }

    final Stream sBlocks = new Stream("blocks", true, "every block change in bounds", c("tick", "u32"), c("x", "i16"), c("y", "i16"), c("z", "i16"), c("state", "u32"), c("prev", "u32"), c("cause", "u8"));
    final Stream sPlayer = new Stream("player", true, "player state after each tick in which it changed", c("tick", "u32"), c("x", "f32"), c("y", "f32"), c("z", "f32"), c("yaw", "f32"), c("pitch", "f32"), c("flags", "u8"), c("hp", "u8"));
    final Stream sActions = new Stream("actions", true, "clicks, swings, hotbar, screens, pickups", c("tick", "u32"), c("kind", "u8"), c("x", "i16"), c("y", "i16"), c("z", "i16"), c("face", "i8"), c("a", "i32"), c("b", "i32"), c("hx", "f32"), c("hy", "f32"), c("hz", "f32"));
    final Stream sSupplies = new Stream("supplies", true, "item counts carried / in the depot chests, on change", c("tick", "u32"), c("item", "u32"), c("where", "u8"), c("count", "i32"));
    final Stream sEvents = new Stream("events", true, "discrete events", c("tick", "u32"), c("kind", "u32"), c("x", "i16"), c("y", "i16"), c("z", "i16"), c("detail", "u32"));
    final Stream sPlan = new Stream("plan", true, "the planner's current activity, target, stand, route, temporary blocks", c("tick", "u32"), c("kind", "u8"), c("x", "i16"), c("y", "i16"), c("z", "i16"), c("a", "i32"), c("b", "i32"), c("c", "i32"), c("f", "u8"), c("list", "u32"), c("n", "u32"));
    final Stream sPlanCells = new Stream("plan_cells", false, "cell lists of plan rows (routes)", c("x", "i16"), c("y", "i16"), c("z", "i16"), c("move", "u8"));
    final Stream sQueue = new Stream("queue", true, "column heads: lowest cell still to do per column (full detail)", c("tick", "u32"), c("x", "i16"), c("z", "i16"), c("y", "i16"));
    final Stream sSamples = new Stream("attempts", true, "individual stand choices (sample, full detail)", c("tick", "u32"), c("x", "i16"), c("y", "i16"), c("z", "i16"), c("sx", "i16"), c("sy", "i16"), c("sz", "i16"), c("lean", "i8"), c("column", "i16"), c("cap", "u8"), c("cost", "i32"));
    final Stream sCells = new Stream("cells", false, "per target cell the planner took up: aggregated attempts", c("x", "i16"), c("y", "i16"), c("z", "i16"), c("first", "u32"), c("last", "u32"), c("attempts", "u32"), c("stands", "u32"), c("result", "u8"), c("reason", "u32"), c("placed", "u32"), c("defers", "u32"));
    final Stream sJudge = new Stream("judge", false, "the judge's bad cells (missing, wrong, leftover) and the cells it does not judge (exempt, impossible)", c("x", "i16"), c("y", "i16"), c("z", "i16"), c("cls", "u8"), c("target", "u32"), c("world", "u32"));
    final Stream sInitial = new Stream("world_initial", false, "run-length encoded world in bounds at tick 0", c("state", "u32"), c("run", "u32"));
    final Stream sTargets = new Stream("targets", false, "run-length encoded target over the build box", c("state", "u32"), c("run", "u32"));
    final Stream sVitals = new Stream("vitals", true, "health, absorption, food, saturation, air: tick 0 and on change", c("tick", "u32"), c("health", "f32"), c("absorption", "f32"), c("food", "u8"), c("saturation", "f32"), c("air", "i16"));
    final Stream sBoxes = new Stream("boxes", true, "(logistics) shulker box contents: per inventory slot holding a box (0..40, 41 = cursor) and the box open on screen (-1), on change; kind 0 = the box (item = box item, count = content rows that follow, -1 = no box there any more), kind 1 = one content stack (item, count)", c("tick", "u32"), c("slot", "i8"), c("kind", "u8"), c("item", "u32"), c("count", "i32"));
    final Stream sDamage = survival
        ? new Stream("damage", true, "damage taken: amount (health + absorption lost) and damage type; source = entity type of the attacker (survival)", c("tick", "u32"), c("amount", "f32"), c("type", "u32"), c("health", "f32"), c("source", "u32"))
        : new Stream("damage", true, "damage taken: amount (health + absorption lost) and damage type", c("tick", "u32"), c("amount", "f32"), c("type", "u32"), c("health", "f32"));
    /** (survival env) Mobs within 32 blocks of the bot, every 5th tick. */
    final Stream sMobs = new Stream("mobs", true, "(survival) mobs within 32 blocks of the bot that are inside the traced bounds + 8 blocks or target the bot, sampled every 5 ticks: entity id, type (text), feet position, health, flags (1 hostile, 2 targets the bot, 4 dead/dying), body yaw (degrees, Minecraft convention)",
        c("tick", "u32"), c("id", "u32"), c("type", "u32"), c("x", "f32"), c("y", "f32"), c("z", "f32"), c("hp", "f32"), c("flags", "u8"), c("yaw", "f32"));
    /** (survival env) Time of day and weather, every 100 ticks. */
    final Stream sWorld = new Stream("world", true, "(survival) time of day (overworld clock mod 24000; 0 = sunrise, 13000 night) and weather, every 100 ticks",
        c("tick", "u32"), c("daytime", "u32"), c("rain", "f32"), c("thunder", "f32"));
    /** (survival env) The top block of every column in a 128 x 128 square round the build's centre, at tick 0. */
    final Stream sSurround = new Stream("surroundings", false, "(survival) at tick 0, the top block of each column (heightmap WORLD_SURFACE: leaves, water, snow included) in a 128 x 128 square centred on the build: x, z, y origin-relative, state",
        c("x", "i16"), c("z", "i16"), c("y", "i16"), c("state", "u32"));
    final Stream sItems = new Stream("items", true, "item entities (drops) in bounds + 8: spawn, movement, and how each one went", c("tick", "u32"), c("id", "u32"), c("item", "u32"), c("ev", "u8"), c("count", "u8"), c("x", "f32"), c("y", "f32"), c("z", "f32"));
    /** (survival env) Set before constructing: adds the mobs stream and the damage source column. */
    public static boolean survival;
    /** (survival env) Header additions of the pending trace (Ladder merges them into its meta). */
    public static Map<String, Object> pendingMeta;
    final Stream[] all = survival ? new Stream[] {sInitial, sTargets, sBlocks, sPlayer, sActions, sSupplies, sEvents, sPlan, sPlanCells, sQueue, sSamples, sCells, sJudge, sVitals, sDamage, sMobs, sWorld, sSurround, sBoxes, sItems}
        : new Stream[] {sInitial, sTargets, sBlocks, sPlayer, sActions, sSupplies, sEvents, sPlan, sPlanCells, sQueue, sSamples, sCells, sJudge, sVitals, sDamage, sBoxes, sItems};

    // ---------------------------------------------------------------- set-up
    /** (survmid, MCB_LOGOFF) one clock for every stream: the trace clock (t, the ticks the client was online). The run's
     *  clock (Builder.ticks, SurvivalRun's st.ticks) also counts the ticks offline (Env.logoff); a tick from it is mapped
     *  back by the offline ticks so far. The row keeps logoff_ticks. Without a log-off this is the identity. */
    private long offline0 = -1;
    long tt(long runTick) {
        if (extraClientTicks > 0) return t + 1;   // (timer) see tickEnd: the planner's clock counts client ticks; stamped "now" on the server-tick clock
        if (offline0 < 0) offline0 = env.logoffTicks;
        return runTick - (env.logoffTicks - offline0);
    }
    /** (survmid 12-11, trace gap with MCB_TIMER) client ticks that had no server tick (a timer client sends several ticks
     *  per server tick). The trace clock counts SERVER ticks online (game time, as the rows' ticks): such a tick does not
     *  advance it, and once one happened every planner/harness stamp is taken as "now" (the sinks always report the
     *  current moment, but the planner counts client ticks and the harness server ticks). 0 = no timer effect: the clock
     *  and the stamps are exactly as before. */
    long extraClientTicks;
    public TraceWriter(Env env, BotClient client, Site site, Target target, Grid grid) {
        long n0 = System.nanoTime();
        this.env = env; this.level = env.level; this.client = client; this.site = site; this.target = target;
        offline0 = env.logoffTicks;   // (survmid, MCB_LOGOFF) see tt
        x0 = grid.x0; y0 = grid.y0; z0 = grid.z0; nx = grid.nx; ny = grid.ny; nz = grid.nz;
        ox = grid.ox; oy = grid.oy; oz = grid.oz;
        stateIdx = new int[Block.BLOCK_STATE_REGISTRY.size()];
        states.add("minecraft:air");
        mirror = new char[nx * ny * nz];
        int grass = Block.getId(net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState());
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int cx = x0 >> 4; cx <= (x0 + nx - 1) >> 4; cx++) for (int cz = z0 >> 4; cz <= (z0 + nz - 1) >> 4; cz++) {
            LevelChunk ch = chunk(cx, cz);
            if (ch == null) unloadedAtStart++;
            for (int z = Math.max(z0, cz << 4); z <= Math.min(z0 + nz - 1, (cz << 4) + 15); z++)
                for (int x = Math.max(x0, cx << 4); x <= Math.min(x0 + nx - 1, (cx << 4) + 15); x++)
                    for (int y = y0; y < y0 + ny; y++) {
                        int id = ch == null ? (y == y0 ? grass : 0) : Block.getId(ch.getBlockState(p.set(x, y, z)));
                        if (Block.stateById(id).isAir()) id = 0;
                        mirror[idx(x, y, z)] = (char) id;
                    }
        }
        if (survival) {
            Col[] sc = sSurround.cols;
            int cx = ox + target.sx / 2 - 64, cz = oz + target.sz / 2 - 64;
            for (int z = cz; z < cz + 128; z++) for (int x = cx; x < cx + 128; x++) {
                if (!level.hasChunk(x >> 4, z >> 4)) continue;
                int ty = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                sc[0].add(x - ox); sc[1].add(z - oz); sc[2].add(ty - oy); sc[3].add(state(Block.getId(level.getBlockState(p.set(x, ty, z)))));
            }
        }
        prevInv = inventory();
        lastSlot = client.player.getInventory().getSelectedSlot();
        lastHeld = Item.getId(client.player.getMainHandItem().getItem());
        for (var e : prevInv.entrySet()) supply(0, e.getKey(), 0, e.getValue());
        prevDepot = depot();
        for (var e : prevDepot.entrySet()) supply(0, e.getKey(), 1, e.getValue());
        player(0, true);
        vitals(0, true);
        nanos += System.nanoTime() - n0;
    }

    private float vh = -1, va, vs; private int vf = -1, vair;
    private static java.lang.reflect.Field LAST_DMG;
    /** Health etc. (field reads only: getLastDamageSource() would clear a stale source, so the field is read directly). */
    void vitals(long tick, boolean force) {
        var p = client.player;
        float h = p.getHealth(), a = p.getAbsorptionAmount(), sat = p.getFoodData().getSaturationLevel();
        int f = p.getFoodData().getFoodLevel(), air = p.getAirSupply();
        if (!force && vh >= 0 && h + a < vh + va - 1e-4f) {
            String type = "?", source = "";
            try {
                if (LAST_DMG == null) { LAST_DMG = net.minecraft.world.entity.LivingEntity.class.getDeclaredField("lastDamageSource"); LAST_DMG.setAccessible(true); }
                Object ds = LAST_DMG.get(p);
                if (ds instanceof net.minecraft.world.damagesource.DamageSource d) {
                    type = d.typeHolder().unwrapKey().map(k -> k.identifier().toString()).orElse(d.getMsgId());
                    net.minecraft.world.entity.Entity e = d.getEntity() != null ? d.getEntity() : d.getDirectEntity();
                    if (e != null && e != p) source = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
                }
            } catch (ReflectiveOperationException | RuntimeException e) { type = "?"; }
            Col[] c = sDamage.cols;
            c[0].add((int) tick); c[1].add(vh + va - h - a); c[2].add(text(type)); c[3].add(h);
            if (c.length > 4) c[4].add(text(source));
        }
        if (!force && h == vh && a == va && f == vf && sat == vs && air == vair) return;
        vh = h; va = a; vf = f; vs = sat; vair = air;
        Col[] c = sVitals.cols;
        c[0].add((int) tick); c[1].add(h); c[2].add(a); c[3].add(f); c[4].add(sat); c[5].add(air);
    }

    int idx(int x, int y, int z) { return ((y - y0) * nz + (z - z0)) * nx + (x - x0); }
    boolean in(int x, int y, int z) { return x >= x0 && x < x0 + nx && y >= y0 && y < y0 + ny && z >= z0 && z < z0 + nz; }

    // straight from the chunk map: no ticket, no chunk cache entry, nothing loaded
    private static java.lang.reflect.Method VISIBLE;
    private long lastKey = Long.MIN_VALUE; private LevelChunk lastChunk;
    /** Env.logoffs when lastChunk was read: a log-off unloads the site, and its chunks come back as new objects. */
    private long lastLogoffs;
    LevelChunk chunk(int cx, int cz) {
        long key = net.minecraft.world.level.ChunkPos.pack(cx, cz);
        if (key == lastKey && lastChunk != null && lastLogoffs == env.logoffs) return lastChunk;
        try {
            if (VISIBLE == null) { VISIBLE = net.minecraft.server.level.ChunkMap.class.getDeclaredMethod("getVisibleChunkIfPresent", long.class); VISIBLE.setAccessible(true); }
            Object holder = VISIBLE.invoke(level.getChunkSource().chunkMap, key);
            if (holder == null) return null;
            ChunkAccess ca = ((net.minecraft.server.level.ChunkHolder) holder).getChunkIfPresent(ChunkStatus.FULL);
            LevelChunk lc = ca instanceof LevelChunk l ? l : null;
            if (lc != null) { lastKey = key; lastChunk = lc; lastLogoffs = env.logoffs; }
            return lc;
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
    private final BlockPos.MutableBlockPos rp = new BlockPos.MutableBlockPos();
    /** Game state id at (x,y,z) from a loaded chunk; -1 if its chunk is not loaded. Airs read as 0. */
    int read(int x, int y, int z) {
        LevelChunk ch = chunk(x >> 4, z >> 4);
        if (ch == null) return -1;
        BlockState s = ch.getBlockState(rp.set(x, y, z));
        return s.isAir() ? 0 : Block.getId(s);
    }

    // ---------------------------------------------------------------- block changes
    private final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap lastRec = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
    { lastRec.defaultReturnValue(-1); }

    private void block(long tick, int x, int y, int z, int id, int cause) {
        int i = idx(x, y, z);
        int prev = mirror[i];
        if (prev == id) return;
        mirror[i] = (char) id;
        Col[] c = sBlocks.cols;
        lastRec.put(i, c[0].n);
        c[0].add((int) tick); c[1].add(x - ox); c[2].add(y - oy); c[3].add(z - oz); c[4].add(state(id)); c[5].add(state(prev)); c[6].add(cause);
    }

    static boolean airish(BlockState s) { return s.isAir() || s.canBeReplaced() || !s.getFluidState().isEmpty() && s.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock; }

    private int physicsCause(int prevId, int id) {
        BlockState prev = Block.stateById(prevId), now = Block.stateById(id);
        if (prev.getBlock() instanceof ScaffoldingBlock && now.isAir()) return C_COLLAPSE;
        if (prev.getBlock() instanceof FallingBlock && (now.isAir() || now.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock)) return C_FALL_START;
        if (now.getBlock() instanceof FallingBlock && airish(prev)) return C_FALL_LAND;
        if (!prev.getFluidState().isEmpty() || !now.getFluidState().isEmpty()) return C_FLUID;
        if (now.isAir()) return C_COLLAPSE;
        return C_ENV;
    }

    // a click in progress: the cells around it before the server handled it
    private boolean inClick;
    private int clickKind, cpx, cpy, cpz, cfx, cfy, cfz;
    private final int[] around = new int[(2 * 27 + 40) * 4];
    private int nAround;
    private final it.unimi.dsi.fastutil.ints.IntArrayList clickPackets = new it.unimi.dsi.fastutil.ints.IntArrayList();

    @Override public void change(int x, int y, int z, int state) {
        long n0 = System.nanoTime();
        if (!in(x, y, z)) { outsideChanges++; nanos += System.nanoTime() - n0; return; }
        if (Block.stateById(state).isAir()) state = 0;
        if (inClick) { packetsInClick++; clickPackets.add(x); clickPackets.add(y); clickPackets.add(z); clickPackets.add(state); }
        else { int prev = mirror[idx(x, y, z)]; if (prev != state) block(t + 1, x, y, z, state, physicsCause(prev, state)); }
        nanos += System.nanoTime() - n0;
    }

    private void addAround(int cx, int cy, int cz) {
        for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) addCell(cx + dx, cy + dy, cz + dz);
    }
    private void addCell(int x, int y, int z) {
        {
            if (!in(x, y, z) || nAround >= around.length / 4) return;
            boolean dup = false;
            for (int k = 0; k < nAround && !dup; k++) if (around[k * 4] == x && around[k * 4 + 1] == y && around[k * 4 + 2] == z) dup = true;
            if (dup) return;
            int s = read(x, y, z);
            if (s < 0) return;
            around[nAround * 4] = x; around[nAround * 4 + 1] = y; around[nAround * 4 + 2] = z; around[nAround * 4 + 3] = s;
            nAround++;
        }
    }

    @Override public void beforeClick(int kind, BlockPos pos, Direction face, double hx, double hy, double hz, boolean forced) {
        long n0 = System.nanoTime();
        inClick = true; clickKind = kind;
        cpx = pos.getX(); cpy = pos.getY(); cpz = pos.getZ();
        cfx = cpx + face.getStepX(); cfy = cpy + face.getStepY(); cfz = cpz + face.getStepZ();
        nAround = 0; clickPackets.clear();
        addAround(cpx, cpy, cpz);
        if (kind == USE) addAround(cfx, cfy, cfz);
        // a use on scaffolding puts the piece on top of the column; breaking scaffolding takes the column above with it
        if (Block.stateById(Math.max(0, read(cpx, cpy, cpz))).getBlock() instanceof ScaffoldingBlock)
            for (int dy = 2; dy <= 32 && nAround < around.length / 4; dy++) { int s = read(cpx, cpy + dy, cpz); if (s != 0 && !(Block.stateById(Math.max(0, s)).getBlock() instanceof ScaffoldingBlock)) break; addCell(cpx, cpy + dy, cpz); if (s == 0) break; }
        int ak = kind == USE ? A_USE : kind == BREAK_START ? A_BREAK_START : A_BREAK_DONE;
        action(ak, cpx, cpy, cpz, face.get3DDataValue(), forced ? 1 : 0, 0, kind == USE ? (float) (hx - ox) : 0, kind == USE ? (float) (hy - oy) : 0, kind == USE ? (float) (hz - oz) : 0);
        nanos += System.nanoTime() - n0;
    }

    @Override public void afterClick() {
        long n0 = System.nanoTime();
        long tick = t + 1;
        for (int k = 0; k < nAround; k++) {
            int x = around[k * 4], y = around[k * 4 + 1], z = around[k * 4 + 2], before = around[k * 4 + 3];
            int now = read(x, y, z);
            if (now < 0 || now == before) continue;
            BlockState b = Block.stateById(before), a = Block.stateById(now);
            boolean atPos = x == cpx && y == cpy && z == cpz;
            int cause;
            if (clickKind == USE) {
                if (atPos && b.getBlock() == a.getBlock()) cause = C_USE;
                else if (!a.isAir() && airish(b)) cause = C_PLACE;
                else cause = C_SIDE;
            } else cause = atPos && (a.isAir() || !a.getFluidState().isEmpty()) ? C_BREAK : C_SIDE;
            block(tick, x, y, z, now, cause);
        }
        inClick = false;
        for (int k = 0; k < clickPackets.size(); k += 4) {
            int x = clickPackets.getInt(k), y = clickPackets.getInt(k + 1), z = clickPackets.getInt(k + 2), s = clickPackets.getInt(k + 3);
            if (mirror[idx(x, y, z)] != s) block(tick, x, y, z, s, C_SIDE);
        }
        clickPackets.clear();
        nanos += System.nanoTime() - n0;
    }

    // ---------------------------------------------------------------- actions, player, supplies
    private void action(int kind, int x, int y, int z, int face, int a, int b, float hx, float hy, float hz) {
        Col[] c = sActions.cols;
        boolean cell = x != Integer.MIN_VALUE;
        c[0].add((int) (t + 1)); c[1].add(kind); c[2].add(cell ? x - ox : NOCELL); c[3].add(cell ? y - oy : NOCELL); c[4].add(cell ? z - oz : NOCELL);
        c[5].add(face); c[6].add(a); c[7].add(b); c[8].add(hx); c[9].add(hy); c[10].add(hz);
    }
    private void action(int kind, int a, int b) { action(kind, Integer.MIN_VALUE, 0, 0, -1, a, b, 0, 0, 0); }

    @Override public void swing(boolean attack) { long n0 = System.nanoTime(); action(A_SWING, attack ? 1 : 0, 0); nanos += System.nanoTime() - n0; }
    @Override public void breakAbort(BlockPos pos) { long n0 = System.nanoTime(); action(A_BREAK_ABORT, pos.getX(), pos.getY(), pos.getZ(), -1, 0, 0, 0, 0, 0); nanos += System.nanoTime() - n0; }
    @Override public void slot(int slot) { long n0 = System.nanoTime(); action(A_SLOT, slot, 0); nanos += System.nanoTime() - n0; }
    private boolean screenOpen, containerOpen, depotDirty, boxOpen, nextScreenBox;
    @Override public void screenIsBox(boolean box) { nextScreenBox = box; }
    @Override public void screen(boolean open, boolean container) {
        long n0 = System.nanoTime();
        // (logistics) a = 2: the container is a shulker box
        if (open) { boolean box = container && nextScreenBox; nextScreenBox = false; if (!screenOpen || container != containerOpen) action(A_SCREEN_OPEN, box ? 2 : container ? 1 : 0, 0); screenOpen = true; containerOpen = container; boxOpen = box; }
        else { if (screenOpen) action(A_SCREEN_CLOSE, boxOpen ? 2 : container ? 1 : 0, 0); if (containerOpen && !boxOpen) depotDirty = true; screenOpen = false; containerOpen = false; boxOpen = false; }
        nanos += System.nanoTime() - n0;
    }
    @Override public void slotClick(int slot, int button, int type) { long n0 = System.nanoTime(); action(A_SLOT_CLICK, slot, button | (type << 8)); nanos += System.nanoTime() - n0; }

    private float lx = Float.NaN, ly, lz, lyaw, lpitch; private int lflags = -1, lhp = -1;
    private int lastSlot, lastHeld;
    private boolean wasOnGround = true; private double lastFall;
    private Map<Integer, Integer> prevInv, prevDepot;

    void player(long tick, boolean force) {
        var p = client.player;
        float x = (float) (p.getX() - ox), y = (float) (p.getY() - oy), z = (float) (p.getZ() - oz), yaw = p.getYRot(), pitch = p.getXRot();
        int fx = (int) Math.floor(p.getX()), fy = (int) Math.floor(p.getY()), fz = (int) Math.floor(p.getZ());
        LevelChunk ch = chunk(fx >> 4, fz >> 4);
        boolean climb = false;
        if (ch != null) {
            BlockState feet = ch.getBlockState(rp.set(fx, fy, fz));
            climb = feet.is(net.minecraft.tags.BlockTags.CLIMBABLE) || feet.getBlock() instanceof ScaffoldingBlock;
        }
        int flags = (p.onGround() ? 1 : 0) | (p.isShiftKeyDown() ? 2 : 0) | (p.isSprinting() ? 4 : 0) | (climb ? 8 : 0)
            | (p.isInWater() ? 16 : 0) | (client.screenOpen() ? 32 : 0) | (client.isBreaking() ? 64 : 0) | (p.isDeadOrDying() ? 128 : 0);
        int hp = Math.max(0, Math.min(255, Math.round(p.getHealth())));
        if (!force && x == lx && y == ly && z == lz && yaw == lyaw && pitch == lpitch && flags == lflags && hp == lhp) return;
        lx = x; ly = y; lz = z; lyaw = yaw; lpitch = pitch; lflags = flags; lhp = hp;
        Col[] c = sPlayer.cols;
        c[0].add((int) tick); c[1].add(x); c[2].add(y); c[3].add(z); c[4].add(yaw); c[5].add(pitch); c[6].add(flags); c[7].add(hp);
    }

    Map<Integer, Integer> inventory() {
        TreeMap<Integer, Integer> m = new TreeMap<>();
        var inv = client.player.getInventory();
        for (int i = 0; i < 41; i++) { ItemStack s = inv.getItem(i); if (!s.isEmpty()) m.merge(Item.getId(s.getItem()), s.getCount(), Integer::sum); }
        ItemStack cur = client.player.containerMenu.getCarried();
        if (!cur.isEmpty()) m.merge(Item.getId(cur.getItem()), cur.getCount(), Integer::sum);
        return m;
    }
    // ---- (logistics) shulker boxes: contents of carried boxes and of the box open on screen
    private final Map<Integer, List<int[]>> prevBoxes = new HashMap<>();
    private final Map<Integer, Integer> prevBoxItem = new HashMap<>();
    private Map<Integer, Integer> prevInBoxes = new TreeMap<>();
    private static List<int[]> boxContents(ItemStack st) {
        var cc = st.get(net.minecraft.core.component.DataComponents.CONTAINER);
        if (cc == null) return null;
        List<int[]> l = new ArrayList<>();
        cc.nonEmptyItemCopyStream().forEach(x -> l.add(new int[] {Item.getId(x.getItem()), x.getCount()}));
        return l;
    }
    private static boolean isBoxItem(ItemStack st) { return st.getItem() instanceof net.minecraft.world.item.BlockItem bi && bi.getBlock() instanceof net.minecraft.world.level.block.ShulkerBoxBlock; }
    private static boolean same(List<int[]> a, List<int[]> b) {
        if (a == null || b == null) return a == b;
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (a.get(i)[0] != b.get(i)[0] || a.get(i)[1] != b.get(i)[1]) return false;
        return true;
    }
    private void boxRows(long tick, int slot, int boxItem, List<int[]> l) {
        Col[] c = sBoxes.cols;
        c[0].add((int) tick); c[1].add(slot); c[2].add(0); c[3].add(item(boxItem)); c[4].add(l == null ? -1 : l.size());
        if (l != null) for (int[] e : l) { c[0].add((int) tick); c[1].add(slot); c[2].add(1); c[3].add(item(e[0])); c[4].add(e[1]); }
    }
    /** box contents per slot (and the open box), written on change; supplies where = 2: totals inside carried boxes */
    private void boxes(long tick) {
        var inv = client.player.getInventory();
        TreeMap<Integer, Integer> inBoxes = new TreeMap<>();
        for (int i = 0; i <= 42; i++) {
            ItemStack st = i < 41 ? inv.getItem(i) : i == 41 ? client.player.containerMenu.getCarried() : ItemStack.EMPTY;
            int key = i;
            List<int[]> l = null; int boxItem = 0;
            if (i == 42) {   // the box open on screen: its 27 slots
                key = -1;
                if (boxOpen && client.player.containerMenu instanceof net.minecraft.world.inventory.ShulkerBoxMenu m) {
                    l = new ArrayList<>(); boxItem = Item.getId(net.minecraft.world.item.Items.SHULKER_BOX);
                    for (int k = 0; k < 27; k++) { ItemStack x = m.getSlot(k).getItem(); if (!x.isEmpty()) l.add(new int[] {Item.getId(x.getItem()), x.getCount()}); }
                }
            } else if (!st.isEmpty() && isBoxItem(st)) {
                boxItem = Item.getId(st.getItem());
                l = boxContents(st); if (l == null) l = new ArrayList<>();
                for (int[] e : l) inBoxes.merge(e[0], e[1], Integer::sum);
            }
            List<int[]> was = prevBoxes.get(key);
            if (!same(was, l)) {
                if (l == null) { boxRows(tick, key, prevBoxItem.getOrDefault(key, boxItem), null); prevBoxes.remove(key); prevBoxItem.remove(key); }
                else { boxRows(tick, key, boxItem, l); prevBoxes.put(key, l); prevBoxItem.put(key, boxItem); }
            }
        }
        if (!inBoxes.equals(prevInBoxes)) { diffSupplies(tick, prevInBoxes, inBoxes, 2, false); prevInBoxes = inBoxes; }
    }
    /** What the depot chests hold (headless depot: double chests at the stock positions); read without side effects. */
    Map<Integer, Integer> depot() {
        TreeMap<Integer, Integer> m = new TreeMap<>();
        java.util.TreeSet<Long> seen = new java.util.TreeSet<>();
        for (Site.Stock s : site.stock) {
            for (int dx = 0; dx <= (site.depot ? 1 : 0); dx++) {
                long k = BlockPos.asLong(s.chestX + dx, s.chestY, s.chestZ);
                if (!seen.add(k)) continue;
                LevelChunk ch = chunk((s.chestX + dx) >> 4, s.chestZ >> 4);
                if (ch == null) continue;
                BlockEntity be = ch.getBlockEntity(rp.set(s.chestX + dx, s.chestY, s.chestZ), LevelChunk.EntityCreationType.CHECK);
                if (!(be instanceof Container c)) continue;
                for (int i = 0; i < c.getContainerSize(); i++) { ItemStack st = c.getItem(i); if (!st.isEmpty()) m.merge(Item.getId(st.getItem()), st.getCount(), Integer::sum); }
            }
        }
        return m;
    }
    private void supply(long tick, int itemId, int where, int count) {
        Col[] c = sSupplies.cols;
        c[0].add((int) tick); c[1].add(item(itemId)); c[2].add(where); c[3].add(count);
    }
    private void diffSupplies(long tick, Map<Integer, Integer> before, Map<Integer, Integer> now, int where, boolean pickups) {
        for (var e : now.entrySet()) {
            int b = before.getOrDefault(e.getKey(), 0);
            if (b != e.getValue()) { supply(tick, e.getKey(), where, e.getValue()); if (pickups && e.getValue() > b) action(A_PICKUP, item(e.getKey()), e.getValue() - b); }
        }
        for (var e : before.entrySet()) if (!now.containsKey(e.getKey())) supply(tick, e.getKey(), where, 0);
    }

    // ---------------------------------------------------------------- item entities (drops)
    /** An item entity being followed: the entity, and what its last row said. */
    private static final class Tracked {
        final net.minecraft.world.entity.item.ItemEntity e; final int item; int count, before; float x, y, z; long rowTick; boolean seen;
        Tracked(net.minecraft.world.entity.item.ItemEntity e, int item) { this.e = e; this.item = item; }
    }
    /** by entity id (TreeMap: a fixed order, no identity hashing) */
    private final TreeMap<Integer, Tracked> tracked = new TreeMap<>();
    private final long[] itemCounts = new long[ITEM_EV.length];
    private net.minecraft.world.phys.AABB itemBox;
    private void itemRow(long tick, int id, Tracked k, int ev) {
        Col[] c = sItems.cols;
        c[0].add((int) tick); c[1].add(id); c[2].add(item(k.item)); c[3].add(ev); c[4].add(Math.min(255, k.count)); c[5].add(k.x); c[6].add(k.y); c[7].add(k.z);
        k.rowTick = tick;
        itemCounts[ev]++;
    }
    /** Item entities in bounds + 8 after this tick (read from the level's entity sections: loads nothing, draws no
     *  random). A row when one is first seen, then every 2nd tick while it moves (and the tick it comes to rest) or at
     *  once when its count changes; a last row says how it went: picked up by the bot (the carried count of its item
     *  grew this tick, or it went within 4 blocks of the bot and nothing else explains it), merged into a neighbouring
     *  stack, despawned (age 6000), destroyed (lava, fire, cactus, void), or left (out of the area, unloaded, removed by
     *  the harness). Items still lying at the end get no last row. */
    void items(long tick, Map<Integer, Integer> inv) {
        if (itemBox == null) itemBox = new net.minecraft.world.phys.AABB(x0 - 8, y0 - 8, z0 - 8, x0 + nx + 8, y0 + ny + 8, z0 + nz + 8);
        for (Tracked k : tracked.values()) { k.seen = false; k.before = k.count; }
        List<net.minecraft.world.entity.item.ItemEntity> list = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, itemBox, e -> !e.isRemoved());
        for (var e : list) {
            ItemStack st = e.getItem();
            if (st.isEmpty()) continue;
            int id = e.getId(), item = Item.getId(st.getItem());
            Tracked k = tracked.get(id);
            float x = (float) (e.getX() - ox), y = (float) (e.getY() - oy), z = (float) (e.getZ() - oz);
            if (k == null || k.e != e) {
                k = new Tracked(e, item); k.count = k.before = st.getCount(); k.x = x; k.y = y; k.z = z;
                tracked.put(id, k);
                k.seen = true;
                itemRow(tick, id, k, I_SPAWN);
                continue;
            }
            k.seen = true;
            boolean moved = Math.abs(x - k.x) + Math.abs(y - k.y) + Math.abs(z - k.z) > 0.01f;
            boolean rest = e.onGround() && e.getDeltaMovement().lengthSqr() < 1e-4;
            if (st.getCount() != k.count || moved && (tick - k.rowTick >= 2 || rest)) {
                k.count = st.getCount(); k.x = x; k.y = y; k.z = z;
                itemRow(tick, id, k, I_MOVE);
            }
        }
        // gone this tick: how. The carried counts that grew (pickups) are handed out first.
        HashMap<Integer, Integer> gain = null;
        var p = client.player;
        for (var it = tracked.entrySet().iterator(); it.hasNext(); ) {
            var en = it.next(); Tracked k = en.getValue();
            if (k.seen) continue;
            int id = en.getKey();   // (read before remove(): TreeMap's iterator may reuse the entry for the next key)
            it.remove();
            var e = k.e;
            int ev;
            if (!e.isRemoved()) ev = I_LEFT;
            else {
                if (gain == null) { gain = new HashMap<>(); for (var g : inv.entrySet()) { int d = g.getValue() - prevInv.getOrDefault(g.getKey(), 0); if (d > 0) gain.put(g.getKey(), d); } }
                int g = gain.getOrDefault(k.item, 0);
                double dx = e.getX() - p.getX(), dy = e.getY() - p.getY(), dz = e.getZ() - p.getZ();
                boolean near = dx * dx + dy * dy + dz * dz < 16;
                if (g > 0 && near) { ev = I_PICKED; gain.put(k.item, Math.max(0, g - k.count)); }
                else if (e.getAge() >= 5999) ev = I_DESPAWNED;
                else if (mergedInto(id, k)) ev = I_MERGED;
                else if (e.getRemovalReason() == net.minecraft.world.entity.Entity.RemovalReason.KILLED || e.isInLava() || e.isOnFire() || e.getY() < level.getMinY() - 32) ev = I_DESTROYED;
                // (the carried count can grow by less than was picked up: a piece placed in the same tick)
                else if (near) ev = I_PICKED;
                else ev = I_LEFT;
                k.x = (float) (e.getX() - ox); k.y = (float) (e.getY() - oy); k.z = (float) (e.getZ() - oz);
            }
            itemRow(tick, id, k, ev);
        }
    }
    /** A stack of the same item close by that grew this tick (ItemEntity.merge empties one stack into the other). */
    private boolean mergedInto(int id, Tracked gone) {
        for (var en : tracked.entrySet()) {
            Tracked o = en.getValue();
            if (en.getKey() == id || o.item != gone.item || !o.seen) continue;
            if (o.count > o.before && Math.abs(o.e.getX() - gone.e.getX()) < 1.5 && Math.abs(o.e.getY() - gone.e.getY()) < 1.5 && Math.abs(o.e.getZ() - gone.e.getZ()) < 1.5) return true;
        }
        return false;
    }

    @Override public void tickEnd() {
        long n0 = System.nanoTime();
        boolean advanced = client == null || client.serverTickRan();
        if (!advanced) extraClientTicks++;   // (timer) see extraClientTicks: no server tick, the clock stays
        else t++;
        player(t, false);
        vitals(t, false);
        var inv = client.player.getInventory();
        int slot = inv.getSelectedSlot(), held = Item.getId(client.player.getMainHandItem().getItem());
        Map<Integer, Integer> now = inventory();
        items(t, now);
        // (the action rows of this tick are labelled t + 1 by action(): step back one for this tick's own rows - only when
        // the clock advanced: on a timer client's extra tick t did not move, and this tick's rows belong to t + 1 like the
        // actions sent during it; stepping back made the actions stream go back one tick: slot/swing at t + 1, then held/jump at t)
        if (advanced) t--;
        {   // jumps and landings (sounds): the game's own fall distance, the block landed on
            var p = client.player;
            boolean og = p.onGround();
            if (wasOnGround && !og && p.getDeltaMovement().y > 0.2) action(A_JUMP, (int) Math.floor(p.getX()), (int) Math.floor(p.getY()), (int) Math.floor(p.getZ()), -1, 0, 0, 0, 0, 0);
            if (!wasOnGround && og) {
                int bx = (int) Math.floor(p.getX()), by = (int) Math.floor(p.getY() - 0.2), bz = (int) Math.floor(p.getZ());
                int on = read(bx, by, bz);
                action(A_LAND, bx, by, bz, -1, (int) Math.round(lastFall * 100), on < 0 ? 0 : state(on), 0, 0, 0);
            }
            wasOnGround = og;
            lastFall = p.fallDistance;
        }
        if (held != lastHeld || slot != lastSlot) { action(A_HELD, item(held), slot); lastHeld = held; lastSlot = slot; }
        if (!now.equals(prevInv)) { diffSupplies(t + 1, prevInv, now, 0, !screenOpen && !client.screenOpen()); prevInv = now; }
        boxes(t + 1);
        if (depotDirty) { depotDirty = false; Map<Integer, Integer> d = depot(); if (!d.equals(prevDepot)) { diffSupplies(t + 1, prevDepot, d, 1, false); prevDepot = d; } }
        if (advanced) t++;
        nanos += System.nanoTime() - n0;
    }

    /** One of the server ticks after the planner ended (before the judge): advances the clock. */
    public void settleTick() { t++; }

    // ---------------------------------------------------------------- the planner (Trace.Sink)
    private short rx(int x) { return (short) (x - ox); }
    private short ry(int y) { return (short) (y - oy); }
    private short rz(int z) { return (short) (z - oz); }

    private void plan(long tick, int kind, int x, int y, int z, int a, int b, int cc, int f, int list, int n) {
        Col[] c = sPlan.cols;
        boolean cell = x != Trace.NO;
        c[0].add((int) tick); c[1].add(kind); c[2].add(cell ? rx(x) : NOCELL); c[3].add(cell ? ry(y) : NOCELL); c[4].add(cell ? rz(z) : NOCELL);
        c[5].add(a); c[6].add(b); c[7].add(cc); c[8].add(f); c[9].add(list); c[10].add(n);
    }

    @Override public void activity(long tick, String name) { tick = tt(tick); long n0 = System.nanoTime(); plan(tick, P_ACTIVITY, Trace.NO, 0, 0, text(name), 0, 0, 0, 0, 0); nanos += System.nanoTime() - n0; }

    @Override public void event(long tick, String kind, int x, int y, int z, String detail) { tick = tt(tick);
        long n0 = System.nanoTime();
        Col[] c = sEvents.cols;
        boolean cell = x != Trace.NO;
        c[0].add((int) tick); c[1].add(text(kind)); c[2].add(cell ? rx(x) : NOCELL); c[3].add(cell ? ry(y) : NOCELL); c[4].add(cell ? rz(z) : NOCELL); c[5].add(text(detail));
        nanos += System.nanoTime() - n0;
    }

    static final class Agg { long first, last, placed = -1; int attempts, defers, result = -1, reason; it.unimi.dsi.fastutil.ints.IntOpenHashSet stands = new it.unimi.dsi.fastutil.ints.IntOpenHashSet(); }
    private final TreeMap<Integer, Agg> cells = new TreeMap<>();
    private int curCell = -1;
    private Agg agg(int x, int y, int z, long tick) {
        int i = idx(x, y, z);
        Agg a = cells.get(i);
        if (a == null) { a = new Agg(); a.first = tick; cells.put(i, a); }
        return a;
    }

    @Override public void target(long tick, int x, int y, int z) { tick = tt(tick);
        long n0 = System.nanoTime();
        plan(tick, P_TARGET, x, y, z, 0, 0, 0, 0, 0, 0);
        if (in(x, y, z)) { curCell = idx(x, y, z); Agg a = agg(x, y, z, tick); a.attempts++; a.last = tick; }
        nanos += System.nanoTime() - n0;
    }

    @Override public void cellResult(long tick, int x, int y, int z, int result, String why) { tick = tt(tick);
        long n0 = System.nanoTime();
        int w = text(why);
        plan(tick, P_RESULT, x, y, z, result, w, 0, 0, 0, 0);
        if (in(x, y, z)) {
            Agg a = agg(x, y, z, tick);
            a.last = tick; a.result = result; a.reason = w;
            if (result == 0 && a.placed < 0) a.placed = tick;
            if (result == 1) a.defers++;
        }
        curCell = -1;
        nanos += System.nanoTime() - n0;
    }

    @Override public void stand(long tick, int x, int y, int z, int sx, int sy, int sz, int lean, int column, boolean cap, int cost) { tick = tt(tick);
        long n0 = System.nanoTime();
        plan(tick, P_STAND, sx, sy, sz, lean, column, cost, cap ? 1 : 0, 0, 0);
        if (in(x, y, z)) { Agg a = agg(x, y, z, tick); a.last = tick; a.stands.add(in(sx, sy, sz) ? idx(sx, sy, sz) : (sx * 31 + sy) * 31 + sz); }
        if (FULL && sSamples.rows() < MAX_SAMPLES) {
            Col[] c = sSamples.cols;
            c[0].add((int) tick); c[1].add(rx(x)); c[2].add(ry(y)); c[3].add(rz(z)); c[4].add(rx(sx)); c[5].add(ry(sy)); c[6].add(rz(sz)); c[7].add(lean); c[8].add(column); c[9].add(cap ? 1 : 0); c[10].add(cost);
        } else if (FULL) samplesDropped++;
        nanos += System.nanoTime() - n0;
    }
    int samplesDropped;

    @Override public void path(long tick, int[] xyz, byte[] moves, int n) { tick = tt(tick);
        long n0 = System.nanoTime();
        Col[] c = sPlanCells.cols;
        int start;
        if (n == lastPathN && samePath(xyz, moves, n)) start = lastPathStart;     // the same route again: share its list
        else if (sPlanCells.rows() + n > MAX_PLAN_CELLS) { pathCellsDropped += n; start = 0; n = 0; }
        else {
            start = sPlanCells.rows();
            for (int k = 0; k < n; k++) { c[0].add(rx(xyz[k * 3])); c[1].add(ry(xyz[k * 3 + 1])); c[2].add(rz(xyz[k * 3 + 2])); c[3].add(k == 0 ? 255 : moves[k] & 0xff); }
            lastPathStart = start; lastPathN = n;
        }
        plan(tick, P_PATH, Trace.NO, 0, 0, 0, 0, 0, 0, start, n);
        nanos += System.nanoTime() - n0;
    }
    int lastPathStart = -1, lastPathN = -1;
    long pathCellsDropped;
    private boolean samePath(int[] xyz, byte[] moves, int n) {
        Col[] c = sPlanCells.cols;
        for (int k = 0; k < n; k++) {
            int r = lastPathStart + k;
            if (c[0].get(r) != rx(xyz[k * 3]) || c[1].get(r) != ry(xyz[k * 3 + 1]) || c[2].get(r) != rz(xyz[k * 3 + 2]) || c[3].get(r) != (k == 0 ? 255 : moves[k] & 0xff)) return false;
        }
        return true;
    }
    @Override public void pathEnd(long tick, boolean ok) { tick = tt(tick); long n0 = System.nanoTime(); plan(tick, P_PATH_END, Trace.NO, 0, 0, ok ? 1 : 0, 0, 0, 0, 0, 0); nanos += System.nanoTime() - n0; }

    @Override public void temp(long tick, int x, int y, int z, boolean up) { tick = tt(tick);
        long n0 = System.nanoTime();
        plan(tick, up ? P_TEMP_UP : P_TEMP_DOWN, x, y, z, 0, 0, 0, 0, 0, 0);
        // flag the world change that put up / took down this temporary block
        if (in(x, y, z)) {
            int r = lastRec.get(idx(x, y, z));
            if (r >= 0 && tick - sBlocks.cols[0].get(r) <= 40) {
                int cause = sBlocks.cols[6].get(r);
                int k = cause & 0x3f;
                boolean isAir = sBlocks.cols[4].get(r) == 0;
                if (up ? !isAir && (k == C_PLACE || k == C_SIDE) : isAir) sBlocks.cols[6].set(r, cause | TEMP);
            }
        }
        nanos += System.nanoTime() - n0;
    }

    @Override public void colHead(long tick, int x, int z, int y) { tick = tt(tick);
        long n0 = System.nanoTime();
        Col[] c = sQueue.cols;
        c[0].add((int) tick); c[1].add(rx(x)); c[2].add(rz(z)); c[3].add(y == Integer.MAX_VALUE ? Short.MAX_VALUE : ry(y));
        nanos += System.nanoTime() - n0;
    }

    // ---------------------------------------------------------------- the end
    Judge.Result judge;
    long exact, exactAll, right;
    String worldSha1 = "";
    Map<String, Object> outcome = new TreeMap<>();

    /** (survival env) Mobs within r blocks of the player (sMobs). */
    public void mobs(long tick, Env env, net.minecraft.world.entity.player.Player p, double r) { tick = tt(tick);
        long n0 = System.nanoTime();
        Col[] c = sMobs.cols;
        for (net.minecraft.world.entity.Entity e : env.level.getEntities((net.minecraft.world.entity.Entity) null, p.getBoundingBox().inflate(r), x -> x instanceof net.minecraft.world.entity.Mob)) {
            net.minecraft.world.entity.Mob m = (net.minecraft.world.entity.Mob) e;
            boolean targets = m.getTarget() == p;
            if (!targets && (m.getX() < x0 - 8 || m.getX() > x0 + nx + 8 || m.getY() < y0 - 8 || m.getY() > y0 + ny + 8 || m.getZ() < z0 - 8 || m.getZ() > z0 + nz + 8)) continue;
            int f = (m instanceof net.minecraft.world.entity.monster.Enemy ? 1 : 0) | (targets ? 2 : 0) | (m.isDeadOrDying() ? 4 : 0);
            c[0].add((int) tick); c[1].add(m.getId()); c[2].add(text(BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()).toString()));
            c[3].add((float) (m.getX() - ox)); c[4].add((float) (m.getY() - oy)); c[5].add((float) (m.getZ() - oz)); c[6].add(m.getHealth()); c[7].add(f); c[8].add(m.getYRot());
        }
        nanos += System.nanoTime() - n0;
    }

    /** (survival env) A world row (time of day, weather). */
    public void world(long tick, long daytime, float rain, float thunder) { tick = tt(tick);
        Col[] c = sWorld.cols;
        c[0].add((int) tick); c[1].add((int) Math.floorMod(daytime, 24000L)); c[2].add(rain); c[3].add(thunder);
    }

    /** (survival env) The planner is through; ticks = the run's clock over every segment (deaths, resets). */
    public void botDoneTicks(long ticks, Builder b) {
        botDone(b, null);
        // the run's clock on the trace clock: the run's ticks minus the ticks offline since the writer started. That is server
        // ticks online, which t counts also with a timer client (whose extra client ticks advance neither); tick_check compares
        // those two independent counts (before: with a timer, t was compared with itself)
        long expect = ticks - (env.logoffTicks - offline0);
        botTicks = extraClientTicks > 0 ? t : tt(ticks);
        outcome.put("tick_check", t == expect ? "ok" : "trace " + t + " vs run " + expect + (extraClientTicks > 0 ? " (server ticks online; " + extraClientTicks + " extra client ticks)" : ""));
    }

    /** The planner is through (b.run() returned). */
    public void botDone(Builder b, BuildRun.Outcome o) {
        botTicks = b.ticks;
        status = b.status;
        outcome.put("status", b.status);
        outcome.put("placed", b.placed); outcome.put("broken", b.broken); outcome.put("trips", b.trips);
        outcome.put("scaffold_placed", b.scaffoldPlaced); outcome.put("replans", b.replans); outcome.put("skipped", b.skippedCells);
        outcome.put("skip_reasons", new TreeMap<>(b.skipReasons));
        // a run stopped by an exception inside a tick (client env: "crash: ... wall limit") ends in a tick the
        // planner did not count: the trace then holds one tick more than bot_ticks
        boolean midTick = t == b.ticks + 1 && b.status != null && b.status.startsWith("crash");
        outcome.put("tick_check", t == b.ticks ? "ok" : midTick ? "ok (ended inside tick " + t + ")" : "trace " + t + " vs bot " + b.ticks);
    }

    /** The judge has looked at {@code snap} (the build box, Target layout): record its verdict and every bad cell, then
     *  check the mirror against the world (any change the client was not told of is added as a reconcile row). */
    public void judged(Judge.Result j, char[] snap, mcb.build.Survival surv) {
        long n0 = System.nanoTime();
        endTick = t;
        judge = j;
        // reconcile: the trace's picture vs the world, over the bounds (loaded chunks only)
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int cx = x0 >> 4; cx <= (x0 + nx - 1) >> 4; cx++) for (int cz = z0 >> 4; cz <= (z0 + nz - 1) >> 4; cz++) {
            LevelChunk ch = chunk(cx, cz);
            if (ch == null) continue;
            for (int y = y0; y < y0 + ny; y++)
                for (int z = Math.max(z0, cz << 4); z <= Math.min(z0 + nz - 1, (cz << 4) + 15); z++)
                    for (int x = Math.max(x0, cx << 4); x <= Math.min(x0 + nx - 1, (cx << 4) + 15); x++) {
                        BlockState s = ch.getBlockState(p.set(x, y, z));
                        int id = s.isAir() ? 0 : Block.getId(s);
                        if (mirror[idx(x, y, z)] != id) { block(t, x, y, z, id, C_RECONCILE); reconciled++; }
                    }
        }
        // the judge's cells, by the judge's own rules (Judge.judge), and the exact count
        String[] imp = Judge.impossibleCells(target, surv);
        long missing = 0, wrong = 0, leftover = 0;
        Col[] c = sJudge.cols;
        for (int y = 0; y < target.sy; y++) for (int z = 0; z < target.sz; z++) for (int x = 0; x < target.sx; x++) {
            int i = target.index(x, y, z);
            int a = target.ids[i], w = snap[i];
            if (StateInfo.air[w]) w = 0;
            int mw = mirror[idx(ox + x, oy + y, oz + z)];
            int want = target.exact(i);   // (waterlogged where the bot is to waterlog it; the targets stream holds the same)
            if (a != 0 && mw == want) exactAll++;
            int cls = 0;
            boolean exempt = a != 0 && (StateInfo.decorative(a) || StateInfo.gameMaster(a));
            if (exempt) cls = 4;
            else if (a != 0 && imp != null && imp[i] != null) cls = 5;
            else if (a != 0 && mw == want) exact++;
            if (cls != 0) { c[0].add(x); c[1].add(y); c[2].add(z); c[3].add(cls); c[4].add(state(a)); c[5].add(state(w)); continue; }
            int ff = Target.FLUID_JUDGE ? Judge.fluidFault(target, i, w) : 0;
            if (ff != 0) { cls = ff; if (ff == 1) missing++; else wrong++; a = target.fluid[i]; }
            else if (a == 0 && Target.FLUID_JUDGE && target.fluid[i] != 0) { }   // (its source stands)
            else if (a == 0) { if (w != 0 && !j.grassOk.get(i) && !StateInfo.fluid[w] && !StateInfo.technical[w] && !StateInfo.secondary[w]) { cls = 3; leftover++; } }
            else if (w == 0) { cls = 1; missing++; }
            else if (!Judge.rightCell(a, w) && !j.grassOk.get(i)) { cls = 2; wrong++; }   // (dirt for grass and grass for dirt: the cells the judge accepted)
            if (cls != 0) { c[0].add(x); c[1].add(y); c[2].add(z); c[3].add(cls); c[4].add(state(a)); c[5].add(state(w)); }
        }
        right = j.targetCells - j.missing - j.wrong;
        if (missing != j.missing || wrong != j.wrong || leftover != j.leftover) outcome.put("judge_cells_check", "MISMATCH " + missing + "/" + wrong + "/" + leftover);
        else outcome.put("judge_cells_check", "ok");
        // the snapshot the judge used vs the trace's picture of the build box
        long snapDiff = 0;
        for (int y = 0; y < target.sy; y++) for (int z = 0; z < target.sz; z++) for (int x = 0; x < target.sx; x++) {
            int w = snap[target.index(x, y, z)]; if (StateInfo.air[w]) w = 0;
            if (w != mirror[idx(ox + x, oy + y, oz + z)]) snapDiff++;
        }
        outcome.put("snapshot_diff", snapDiff);
        // the final world hash: SHA-1 of the u32 LE state index of every cell in bounds, in index order
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            ByteBuffer bb = ByteBuffer.allocate(4 * 4096).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < mirror.length; i++) {
                bb.putInt(state(mirror[i]));
                if (!bb.hasRemaining()) { md.update(bb.array(), 0, bb.position()); bb.clear(); }
            }
            md.update(bb.array(), 0, bb.position());
            worldSha1 = hex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        client.removeTap(this);
        Trace.sink = null;
        nanos += System.nanoTime() - n0;
    }

    public static String hexOf(byte[] d) { return hex(d); }
    static String hex(byte[] d) { StringBuilder sb = new StringBuilder(); for (byte b : d) sb.append(String.format("%02x", b)); return sb.toString(); }

    // ---------------------------------------------------------------- writing
    /** Writes the trace with the run's TSV row (null: none); returns the file. */
    public Path write(String[] rowHeader, String[] row, Map<String, Object> meta) throws IOException {
        long n0 = System.nanoTime();
        // aggregated cells
        Col[] c = sCells.cols;
        for (var e : cells.entrySet()) {
            int i = e.getKey(); Agg a = e.getValue();
            int x = x0 + i % nx, z = z0 + (i / nx) % nz, y = y0 + i / (nx * nz);
            c[0].add(rx(x)); c[1].add(ry(y)); c[2].add(rz(z)); c[3].add((int) a.first); c[4].add((int) a.last); c[5].add(a.attempts); c[6].add(a.stands.size());
            c[7].add(a.result < 0 ? 255 : a.result); c[8].add(a.reason); c[9].add(a.placed < 0 ? -1 : (int) a.placed); c[10].add(a.defers);
        }
        // initial world: from the blocks stream backwards (prev of the first change of a cell) over the final mirror
        char[] init = mirror.clone();
        Col[] b = sBlocks.cols;
        int[] idxToGame = new int[states.size()];
        for (int g = 0; g < stateIdx.length; g++) if (stateIdx[g] != 0) { int k = stateIdx[g] - 1; if (k > 0 && idxToGame[k] == 0) idxToGame[k] = g; }
        for (int r = sBlocks.rows() - 1; r >= 0; r--) {
            int x = b[1].get(r) + ox, y = b[2].get(r) + oy, z = b[3].get(r) + oz;
            init[idx(x, y, z)] = (char) idxToGame[b[5].get(r)];
        }
        rle(sInitial, init.length, i -> state(init[i]));
        rle(sTargets, target.ids.length, i -> state(target.exact(i)));

        Map<String, Object> h = new java.util.LinkedHashMap<>();
        h.put("format", "mcbt"); h.put("version", VERSION); h.put("detail", FULL ? "full" : "basic");
        h.put("created", java.time.Instant.now().toString());
        h.putAll(meta);
        h.put("bot", Map.of("commit", stamp("MCB_REPLAY_SHA", "bot.commit"), "branch", stamp("MCB_REPLAY_BRANCH", "bot.branch"), "dirty", stamp("MCB_REPLAY_DIRTY", "bot.dirty"), "build", envOr("MCB_REPLAY_CLASSES", classesDir())));
        h.put("harness", Map.of("commit", stamp("MCB_REPLAY_HARNESS", "harness.commit"), "runner", meta.containsKey("runner") ? meta.get("runner") : "BuildRun"));
        h.put("run", Map.of("box", box(), "campaign", envOr("MCB_REPLAY_CAMPAIGN", meta.containsKey("campaign") ? String.valueOf(meta.get("campaign")) : campaignOfDir()), "arm", envOr("MCB_REPLAY_ARM", "default")));
        Map<String, String> sw = switches();
        h.put("switches", sw);
        h.put("switch_hash", switchHash(sw, meta));
        h.put("site", Map.of("x", ox, "y", oy, "z", oz));
        h.put("origin", List.of(ox, oy, oz));
        h.put("dims", List.of(target.sx, target.sy, target.sz));
        h.put("bounds", Map.of("min", List.of(x0 - ox, y0 - oy, z0 - oz), "size", List.of(nx, ny, nz)));
        h.put("target_blocks", target.blocks);
        if (row != null) { Map<String, Object> rm = new java.util.LinkedHashMap<>(); rm.put("columns", List.of(rowHeader)); rm.put("values", List.of(row)); h.put("row", rm); }
        Map<String, Object> jm = new java.util.LinkedHashMap<>();
        jm.put("pass", judge.pass); jm.put("sections", judge.sections); jm.put("failed_sections", judge.failedSections);
        jm.put("target_cells", judge.targetCells); jm.put("right", right); jm.put("exact", exact); jm.put("exact_all", exactAll); jm.put("missing", judge.missing); jm.put("wrong", judge.wrong);
        jm.put("leftover", judge.leftover); jm.put("exempt", judge.exemptCells); jm.put("strict_mismatch", judge.strictMismatch); jm.put("worst_ratio", judge.worstRatio);
        jm.put("first_bad", judge.firstBad);
        h.put("judge", jm);
        Map<String, Object> fm = new java.util.LinkedHashMap<>();
        fm.put("bot_ticks", botTicks); fm.put("end_tick", endTick); fm.put("extra_client_ticks", extraClientTicks); fm.put("world_sha1", worldSha1); fm.put("reconciled", reconciled);
        fm.put("outside_changes", outsideChanges); fm.put("unloaded_chunks_at_start", unloadedAtStart); fm.put("attempt_samples_dropped", samplesDropped); fm.put("path_cells_dropped", pathCellsDropped);
        { Map<String, Object> im = new java.util.LinkedHashMap<>(); for (int k = 0; k < ITEM_EV.length; k++) if (k != I_MOVE) im.put(ITEM_EV[k], itemCounts[k]); im.put("lying_at_end", tracked.size()); fm.put("items", im); }
        h.put("final", fm);
        h.put("outcome", outcome);
        Map<String, Object> en = new java.util.LinkedHashMap<>();
        en.put("cause", List.of(CAUSES)); en.put("cause_temp_flag", TEMP); en.put("action", List.of(ACTIONS)); en.put("plan", List.of(PLANS)); en.put("move", survival ? (mcb.bot.Nav.SNOW_DIG ? SURV_MOVES_SNOW : List.of(SURV_MOVES)) : List.of(MOVES));
        en.put("cell_result", List.of("placed", "put_off", "skipped")); en.put("judge_cls", List.of("none", "missing", "wrong", "leftover", "exempt", "impossible"));
        en.put("player_flags", List.of("on_ground", "sneak", "sprint", "climbing", "in_water", "screen_open", "breaking", "dead"));
        en.put("item_ev", List.of(ITEM_EV));
        en.put("face", List.of("down", "up", "north", "south", "west", "east")); en.put("supply_where", List.of("carried", "depot", "in_boxes"));
        en.put("screen", List.of("inventory", "container", "shulker_box"));
        en.put("box_row", List.of("box", "content"));
        h.put("enums", en);
        double traceMs = (nanos + (System.nanoTime() - n0)) / 1e6;
        h.put("trace_ms", Math.round(traceMs));
        Map<String, Object> tb = new java.util.LinkedHashMap<>();
        tb.put("states", states); tb.put("items", items); tb.put("text", texts);
        h.put("tables", tb);

        // the data area: every column of every chunk, 8-aligned. Offsets are known from the row counts, so the
        // columns are written straight into the gzip stream below (no second copy in memory).
        long dataLen = 0;
        Map<String, Object> sm = new java.util.LinkedHashMap<>();
        for (Stream s : all) {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("doc", s.doc);
            List<Object> cols = new ArrayList<>();
            for (Col col : s.cols) cols.add(Map.of("name", col.name, "type", col.type));
            m.put("columns", cols);
            m.put("rows", s.rows());
            m.put("timed", s.timed);
            List<Object> chunks = new ArrayList<>();
            int rows = s.rows();
            int per = s.timed ? CHUNK_ROWS : Math.max(rows, 1);
            for (int r0 = 0; r0 < Math.max(rows, 1); r0 += per) {
                int r1 = Math.min(rows, r0 + per);
                Map<String, Object> ck = new java.util.LinkedHashMap<>();
                ck.put("rows", r1 - r0);
                if (s.timed && r1 > r0) { ck.put("t0", Integer.toUnsignedLong(s.cols[0].get(r0))); ck.put("t1", Integer.toUnsignedLong(s.cols[0].get(r1 - 1))); }
                List<Object> offs = new ArrayList<>();
                for (Col col : s.cols) {
                    dataLen = (dataLen + 7) & ~7L;
                    long nb = (long) (r1 - r0) * col.width();
                    offs.add(List.of(dataLen, nb));
                    dataLen += nb;
                }
                ck.put("cols", offs);
                chunks.add(ck);
            }
            m.put("chunks", chunks);
            sm.put(s.name, m);
        }
        h.put("streams", sm);
        byte[] head = Json.write(h).getBytes(StandardCharsets.UTF_8);

        String build = String.valueOf(meta.getOrDefault("build", "build"));
        String name = build + "__" + ox + "_" + oz + "__" + h.get("switch_hash") + (meta.containsKey("seed") && !"0".equals(String.valueOf(meta.get("seed"))) ? "__s" + meta.get("seed") : "") + (meta.containsKey("stage_trace") ? "__k" + meta.get("stage_trace") : "") + ".mcbt";   // a stage that is not the last: its own file
        Path dir = Path.of(DIR);
        Files.createDirectories(dir);
        Path out = dir.resolve(name), tmp = dir.resolve(name + ".tmp" + ProcessHandle.current().pid());
        try (OutputStream os = new java.util.zip.GZIPOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(tmp), 1 << 16), 1 << 16)) {
            ByteBuffer pre = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
            pre.put(new byte[] {'M', 'C', 'B', 'T'}); pre.putInt(VERSION); pre.putInt(head.length); pre.putInt(0);
            os.write(pre.array());
            os.write(head);
            int pad = (8 - (16 + head.length) % 8) % 8;
            os.write(new byte[pad]);
            writeData(os);
        }
        Files.move(tmp, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        // one line per trace in the directory's index
        Map<String, Object> ix = new java.util.LinkedHashMap<>();
        ix.put("file", name); ix.put("build", build); ix.put("site", ox + "," + oz); ix.put("pass", judge.pass); ix.put("status", status);
        ix.put("ticks", botTicks); ix.put("bytes", Files.size(out)); ix.put("detail", FULL ? "full" : "basic"); ix.put("trace_ms", Math.round(traceMs));
        for (String k : new String[] {"list", "env", "rung", "seed"}) if (meta.containsKey(k)) ix.put(k, meta.get(k));
        Files.writeString(dir.resolve("index.jsonl"), Json.write(ix) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        return out;
    }

    /** The data area, in the same order and padding as the offsets in the header. */
    private void writeData(OutputStream os) throws IOException {
        ByteBuffer bb = ByteBuffer.allocate(1 << 16).order(ByteOrder.LITTLE_ENDIAN);
        long pos = 0;
        for (Stream s : all) {
            int rows = s.rows();
            int per = s.timed ? CHUNK_ROWS : Math.max(rows, 1);
            for (int r0 = 0; r0 < Math.max(rows, 1); r0 += per) {
                int r1 = Math.min(rows, r0 + per);
                for (Col col : s.cols) {
                    if (bb.remaining() < 8) { os.write(bb.array(), 0, bb.position()); bb.clear(); }
                    while (pos % 8 != 0) { bb.put((byte) 0); pos++; }
                    for (int r = r0; r < r1; r++) {
                        if (bb.remaining() < 4) { os.write(bb.array(), 0, bb.position()); bb.clear(); }
                        switch (col.type) {
                            case "f32" -> bb.putFloat(col.fv[r]);
                            case "u8", "i8" -> bb.put((byte) col.iv[r]);
                            case "u16", "i16" -> bb.putShort((short) col.iv[r]);
                            default -> bb.putInt(col.iv[r]);
                        }
                        pos += col.width();
                    }
                }
            }
        }
        os.write(bb.array(), 0, bb.position());
    }

    /** Row counts per stream (for the failure log). */
    String rowCounts() { StringBuilder sb = new StringBuilder(); for (Stream s : all) sb.append(s.name).append('=').append(s.rows()).append(' '); return sb.toString(); }

    interface IntFn { int at(int i); }
    static void rle(Stream s, int n, IntFn f) {
        int i = 0;
        while (i < n) {
            int v = f.at(i), j = i + 1;
            while (j < n && f.at(j) == v) j++;
            s.cols[0].add(v); s.cols[1].add(j - i);
            i = j;
        }
    }

    static String envOr(String k, String d) { String v = System.getenv(k); return v == null || v.isBlank() ? d : v; }

    /** Build stamp for the header (never "?"): the environment variable, else the classpath resource
     *  mcb-build.properties (keys bot.commit = full sha, bot.branch, bot.dirty, harness.commit; written by the build that
     *  made the classes), else "unknown". */
    static String stamp(String env, String key) {
        String v = System.getenv(env);
        if (v != null && !v.isBlank()) return v;
        String p = STAMP.getProperty(key);
        return p == null || p.isBlank() ? "unknown" : p;
    }
    static final java.util.Properties STAMP = new java.util.Properties();
    static {
        try (var in = TraceWriter.class.getClassLoader().getResourceAsStream("mcb-build.properties")) { if (in != null) STAMP.load(in); }
        catch (Exception e) { /* no stamp: "unknown" */ }
    }
    /** The classes directory (or jar) this writer was loaded from. */
    static String classesDir() {
        try { return Path.of(TraceWriter.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString(); }
        catch (Exception e) { return "unknown"; }
    }
    /** run.box: MCB_REPLAY_BOX, else the host name (a box's container name). */
    static String box() {
        String v = envOr("MCB_REPLAY_BOX", envOr("HOSTNAME", null));
        if (v != null) return v;
        try { return java.net.InetAddress.getLocalHost().getHostName(); } catch (Exception e) { return "unknown"; }
    }
    /** run.campaign default: the name of the MCB_REPLAY directory. */
    static String campaignOfDir() {
        Path f = Path.of(DIR).toAbsolutePath().normalize().getFileName();
        return f == null ? "unknown" : f.toString();
    }
    /** (survival) the build stamp's value for key, else d. */
    static String stampOr(String key, String d) { String v = STAMP.getProperty(key); return v == null || v.isBlank() ? d : v; }

    /** The effective switches: Sw's baked-in defaults with the environment's overrides, plus every other MCB_* variable. */
    static Map<String, String> switches() {
        TreeMap<String, String> m = new TreeMap<>();
        for (String k : mcb.bot.Sw.defaultNames()) { String v = mcb.bot.Sw.env(k); m.put(k, v == null ? "off" : v); }
        for (var e : System.getenv().entrySet()) if (e.getKey().startsWith("MCB_") && !e.getKey().startsWith("MCB_REPLAY")) m.put(e.getKey(), e.getValue());
        return m;
    }
    static String switchHash(Map<String, String> sw, Map<String, Object> meta) {
        StringBuilder sb = new StringBuilder();
        for (var e : sw.entrySet()) if (!e.getKey().equals("MCB_WORK") && !e.getKey().equals("MCB_SITE") && !e.getKey().equals("MCB_SEED")) sb.append(e.getKey()).append('=').append(e.getValue()).append(';');
        sb.append("env=").append(meta.getOrDefault("env", "")).append(";loose=").append(meta.getOrDefault("loose", "")).append(";scaf=").append(meta.getOrDefault("scaf", ""));
        try { return hex(java.security.MessageDigest.getInstance("SHA-1").digest(sb.toString().getBytes(StandardCharsets.UTF_8))).substring(0, 8); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** (default3 12-12, the harness hang watchdog) The trace of the run still in progress - the run is hung - with the
     *  given row: the pending writer if a run just ended, else the live one (Trace.sink). Called from the watchdog's
     *  thread while the run's thread is stuck; a failure is logged to trace-errors.log and null returned. */
    public static Path writeActive(String header, String row, Map<String, Object> meta) {
        TraceWriter w = pending != null ? pending : (mcb.bot.Trace.sink instanceof TraceWriter t ? t : null);
        pending = null;
        if (w == null) return null;
        // a hung run was never judged: an empty result (pass false, "hung") so the header can be written
        if (w.judge == null) { w.judge = new mcb.build.Judge.Result(); w.judge.firstBad = "hung (not judged: the run did not end)"; }
        // the file name and seed come from meta (Ladder fills them on a normal end): take them from the row
        String[] rv = row.split("\t", -1);
        Map<String, Object> m = new java.util.HashMap<>(meta);
        if (rv.length > 0) m.putIfAbsent("build", rv[0]);
        if (rv.length > 1) m.putIfAbsent("seed", rv[1]);
        meta = m;
        try { return w.write(header.split("\t", -1), row.split("\t", -1), meta); }
        catch (Throwable e) { failed("hang trace not written", e); return null; }
    }

    /** Ladder: the row of the run that just ended is known: write its trace. */
    public static Path finishPending(String header, String row, Map<String, Object> meta) {
        TraceWriter w = pending;
        pending = null;
        if (w == null) return null;
        try { return w.write(header.split("\t", -1), row.split("\t", -1), meta); }
        catch (Throwable e) { String rc = w.rowCounts(); w = null; failed("trace not written (" + rc + ")", e); return null; }
    }

    /** A writer step failed: log it, detach from the client and the planner, the run goes on untraced. */
    TraceWriter drop(String step, Throwable e) {
        failed("trace dropped in " + step, e);
        client.removeTap(this);
        if (mcb.bot.Trace.sink == this) mcb.bot.Trace.sink = null;
        return null;
    }

    /** Write failures go to {@code <MCB_REPLAY>/trace-errors.log} (the game's bootstrap swallows System.err). */
    static void failed(String what, Throwable e) {
        try {
            java.io.StringWriter sw = new java.io.StringWriter(); e.printStackTrace(new java.io.PrintWriter(sw));
            Files.createDirectories(Path.of(DIR));
            Files.writeString(Path.of(DIR, "trace-errors.log"), java.time.Instant.now() + " " + what + ": " + sw + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Throwable e2) { System.err.println(what + ": " + e); }
    }

    /** Minimal JSON writer (maps, lists, strings, numbers, booleans). */
    static final class Json {
        static String write(Object o) { StringBuilder sb = new StringBuilder(); w(sb, o); return sb.toString(); }
        static void w(StringBuilder sb, Object o) {
            if (o == null) sb.append("null");
            else if (o instanceof String s) str(sb, s);
            else if (o instanceof Double d) { if (d.isNaN() || d.isInfinite()) sb.append("null"); else sb.append(d); }
            else if (o instanceof Float f) w(sb, (double) f);
            else if (o instanceof Number || o instanceof Boolean) sb.append(o);
            else if (o instanceof Map<?, ?> m) { sb.append('{'); boolean first = true; for (var e : m.entrySet()) { if (!first) sb.append(','); first = false; str(sb, String.valueOf(e.getKey())); sb.append(':'); w(sb, e.getValue()); } sb.append('}'); }
            else if (o instanceof Iterable<?> it) { sb.append('['); boolean first = true; for (Object x : it) { if (!first) sb.append(','); first = false; w(sb, x); } sb.append(']'); }
            else str(sb, String.valueOf(o));
        }
        static void str(StringBuilder sb, String s) {
            sb.append('"');
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                switch (ch) {
                    case '"' -> sb.append("\\\""); case '\\' -> sb.append("\\\\"); case '\n' -> sb.append("\\n"); case '\r' -> sb.append("\\r"); case '\t' -> sb.append("\\t");
                    default -> { if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch)); else sb.append(ch); }
                }
            }
            sb.append('"');
        }
    }
}
