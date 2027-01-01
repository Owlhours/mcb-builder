package mcbc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mcb.bot.Builder;
import mcb.bot.Grid;
import mcb.bot.ModView;
import mcb.bot.Nav;
import mcb.bot.Rules;
import mcb.build.Judge;
import mcb.build.LeftOut;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.schem.Schem;
import mcbc.mixin.DeltaTimerAccessor;
import mcbc.mixin.MinecraftAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

/**
 * One build with the real player: the layout (box, grid, containers), the preview, and the run (on the bot thread,
 * in lockstep with the game thread, see {@link LocalClient}).
 */
public final class Job {
    enum State { NEW, RUNNING, PAUSED, DONE }

    final Minecraft mc;
    /** The world and dimension it is for ({@link Driver#WORLD}). */
    final String world = Driver.WORLD.key();
    final String name;
    /** The world round the box, in box coordinates. */
    private mcb.build.BlockView around(ClientLevel level) {
        mcb.build.BlockView view = mcb.mc.Convert.view(level);
        return (x, y, z) -> {
            if (!LocalClient.loaded(level, ox + x, oz + z) || level.isOutsideBuildHeight(oy + y)) return 0;
            int id = view.stateAt(ox + x, oy + y, oz + z);
            return StateInfo.air[id] ? 0 : id;
        };
    }

    /** The grass cells of {@code t} to build with dirt, with {@code real} grass blocks to be had; null: none. */
    private mcb.build.GrassSpread.Plan grass(ClientLevel level, Target t, int real) {
        if (!setup.grassDirt()) return null;
        char[] now = new Site(t, ox, oy, oz, null).snapshot(mcb.mc.Convert.view(level));
        var g = mcb.build.GrassSpread.plan(t, now, around(level), real);
        grassText = g.text(t, ox, oy, oz);
        return g.dirt().isEmpty() ? null : g;
    }

    private static int grassItem() { return StateInfo.item[StateInfo.defaultState("grass_block")]; }

    /** The whole target (what the result is judged against), and what the build works from: less what it leaves out ({@link LeftOut}). */
    final Target target;
    Target wanted;
    /** What can't be had and the player said to build without: item -> how many, and why. */
    final Map<Integer, Integer> gaps = new java.util.LinkedHashMap<>();
    final Map<Integer, String> gapWhy = new java.util.HashMap<>();
    /** What else of the schematic is not built, for the one list the player sees (blocks nobody knows, what is in a chest ...). */
    final mcb.build.GapList notBuilt = new mcb.build.GapList();
    /** (gathered builds) Items the build ran out of and no more can be got: their cells are skipped and named at the end. */
    final java.util.Set<Integer> doWithout = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Of those, the ones the containers were read for once more ({@link #askFor}); empty again after a pause: the player may have put some in. */
    final java.util.Set<Integer> lookedLast = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** (-Dmcbc.fill) What goes into the build's containers and onto its rails; null: nothing, or the switch is off. */
    mcb.build.Fill fill;
    /** What of it can't be had, as the gathering found out: item -> how many (why: {@link #gapWhy}). */
    final Map<Integer, Integer> fillLack = new LinkedHashMap<>();
    /** What it could not get for the filler slots of the item filters: another kind is taken. */
    final java.util.Set<Integer> noFiller = new java.util.HashSet<>();
    /** What the build left out, for the end's text (null: nothing). */
    private String leftOutText;
    /** The cells the builder's grid wants: {@link LeftOut#gridIds}. */
    private char[] gridIds;
    final int ox, oy, oz;

    /** (MCB_FLUIDS) Lava where the schematic has lava: the build's own, poured while it goes up, no reason to stop. */
    boolean ownLava(net.minecraft.core.BlockPos q) {
        int x = q.getX() - ox, y = q.getY() - oy, z = q.getZ() - oz;
        return mcb.build.Target.FLUIDS && target.wet != null && x >= 0 && y >= 0 && z >= 0 && x < target.sx && y < target.sy && z < target.sz
            && target.wet[target.index(x, y, z)] == mcb.build.Target.KIND_LAVA;
    }
    // the grid (the bot's whole site), inclusive bounds
    final int gx0, gz0, gx1, gz1, gy0, gy1;
    /** The supply containers: the block clicked, its other half (or null), the stand cell and look point. */
    final List<Container> containers = new ArrayList<>();
    final String layoutProblem;
    /** The container the layout problem is about, when it is one the bot can't stand next to. */
    Container unreachable;
    /** What a restart after a death needs: the schematic, the containers and the dimension the build is in. */
    final Schem schem;
    final List<BlockPos> supplies;
    final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension;
    /** The level the job started in. A respawn in the same dimension keeps it (a new player in the same level: a
     *  death, even when the respawn is immediate and the old player is never seen dead); a reconnect makes a new one. */
    final ClientLevel startLevel;
    /** The player died and respawned in the build's dimension: the bot thread is gone, and the build starts again
     *  (as a new /mcbc build of the same schematic at the same place) on /mcbc resume, or by itself with
     *  {@link Config#autoResumeAfterDeath}. */
    boolean waitingAfterDeath;
    int deaths, ticksSinceRespawn;
    /** Where the player last stood alive in this run (the game thread writes it every tick), and - for a run started
     *  again after a death - where the player died and when: what it dropped there is picked up first. */
    double aliveX = Double.NaN, aliveY, aliveZ;
    int[] diedAt;
    mcb.game.GameTimers.Drops dropped, dropsNow;

    volatile State state = State.NEW;
    LocalClient client;
    Builder builder;
    /** (MCB_SWIM) Ticks in water without a break, and the last of them on a planned swim ({@link Safety}). */
    int wetTicks, swamAt, dryTicks, underTicks;
    /** (MCB_WATERMOVE) where the player was when the count of wet ticks began. */
    net.minecraft.world.phys.Vec3 wadeFrom;
    Site site;
    Grid grid;
    Thread thread;
    volatile String phase = "not started", pauseReason;
    /** A gathered build that ran out of an item: the item (id) and how many more are needed while paused, else -1/0; the gathering run fetches them and resumes. */
    volatile int restockItem = -1, restockCount;
    /** What the build still needed (item to count) when it paused for {@link #restockItem}; null: never paused for one. */
    volatile Map<Integer, Integer> restockNeed;
    /** {@link #restockItem} is wanted as temporary blocks only. */
    volatile boolean restockTemp;
    volatile boolean finished;
    boolean late;
    /** (MCB_LAVAOUT, else null) A pause for lava that waits until the bot is out of it. */
    final mcb.bot.LavaPause lavaPause = mcb.bot.LavaPause.ifOn();
    /** (MCB_STALLPAUSE, else null) A job that gets nowhere pauses. */
    final mcb.bot.Stall stall = mcb.bot.Stall.ifOn();
    long lateTicks;
    float lastHealth = -1;
    BotInput input;
    ClientInput savedInput;
    List<String> meteorSwitchedOff = new ArrayList<>();
    float appliedYaw = Float.NaN, appliedPitch = Float.NaN;
    boolean serverMoved;
    final mcb.game.GameTimers.Setbacks setbackTimes = new mcb.game.GameTimers.Setbacks(GameTime.CLOCK);
    long setbacks, rejected;
    long startMs, endMs;
    Judge.Result result;
    String endText;
    List<int[]> notCleared = new ArrayList<>();
    String timerAtStart;
    boolean resumeAsked;
    /** Set by whoever fetches for the build when it has rested the player and nothing heals it any more ({@link Safety#profile}). */
    boolean weakOk;
    /** A gathered build that already rested beside lava or fire: it stops for lava only this near (blocks) and for fire only when burning; -1: as the settings say. */
    int hazardNear = -1;
    /** What {@link #plan} or the build's start decided about its grass cells ({@link BuildSetup#grassDirt}; null: nothing). */
    String grassText;
    /** What whoever started it asks of it. */
    final BuildSetup setup;
    /** Part of it stands already, whatever broke it off (a death, a restart): what the last builder of it left standing is this one's own too. Apart from
     *  {@link #goesOn}: this one starts with the full number of temporary blocks. */
    boolean begunBefore;
    /** It starts without temporary blocks of its own: the build uses every kind of them itself. */
    boolean noTemp;

    /** The temporary blocks a round of a build left standing: cell to what stands there. */
    record LeftTemp(String name, int x, int y, int z, Map<Long, Integer> cells) { }
    private static volatile LeftTemp leftTemp;
    /** What the round before left, until this one has taken it over. */
    LeftTemp before;
    private boolean tempNoted;

    LeftTemp leftBefore() { return setup.goesOn() || begunBefore ? leftTemp : null; }

    private int takeBefore() {
        int n = takeOver(builder, before, name, ox, oy, oz);
        before = null;
        return n;
    }

    /** What stands of its temporary blocks, for the next builder of this build. {@code broken}: it did not come to its end. */
    private void noteTemp(boolean broken) {
        takeBefore();   // (the round ended early: they are still there for the next one)
        leftTemp = leave(builder, name, ox, oy, oz);
        brokenOff = broken;
        tempNoted = true;
    }
    private static volatile boolean brokenOff;

    /** How many temporary blocks of its own the last round that came to its end left standing. */
    public static int leftStanding() { LeftTemp l = leftTemp; return l == null || brokenOff ? 0 : l.cells.size(); }

    static LeftTemp leave(Builder b, String name, int x, int y, int z) {
        Map<Long, Integer> cells = new java.util.HashMap<>();
        // (stopped while it took a block of the build out to get at a cell behind it: that one is no temporary block)
        for (int i : b.tempCells()) if (b.g.tgt[i] == 0 || StateInfo.canon[b.g.cur[i]] != StateInfo.canon[b.g.tgt[i]])
            cells.put(BlockPos.asLong(b.g.xOf(i), b.g.yOf(i), b.g.zOf(i)), (int) b.g.cur[i]);
        return new LeftTemp(name, x, y, z, cells);
    }

    /** The next round of the same build knows them as its own: to it they were ground in the way, "could not be cleared" from below, and stayed to the
     *  end with every block of the build in place (seen with wooden towers). */
    static int takeOver(Builder b, LeftTemp left, String name, int x, int y, int z) {
        if (left == null || !left.name.equals(name) || left.x != x || left.y != y || left.z != z) return 0;
        long before = b.adopted;
        for (var e : left.cells.entrySet()) {
            int cx = BlockPos.getX(e.getKey()), cy = BlockPos.getY(e.getKey()), cz = BlockPos.getZ(e.getKey());
            if (b.g.in(cx, cy, cz) && b.g.cur[b.g.idx(cx, cy, cz)] == e.getValue()) b.adoptStray(b.g.idx(cx, cy, cz));
        }
        return (int) (b.adopted - before);
    }

    /** The buckets a build that pours {@code water} and {@code lava} has too few of (null: none). One of water does: it is filled again. */
    static String bucketsShort(int water, int lava, Map<Integer, Integer> have) {
        List<String> out = new ArrayList<>();
        if (water > 0 && have.getOrDefault(mcb.build.ItemInfo.WATER_BUCKET, 0) == 0) out.add(water + " " + itemName(mcb.build.ItemInfo.WATER_BUCKET));
        int l = lava - have.getOrDefault(mcb.build.ItemInfo.LAVA_BUCKET, 0);
        if (l > 0) out.add(l + " " + itemName(mcb.build.ItemInfo.LAVA_BUCKET));
        return out.isEmpty() ? null : String.join(", ", out);
    }

    /** Temporary blocks too few to start with {@code loose} of them. */
    static int tempShort(int loose, int least, boolean goesOn) { return goesOn ? 0 : Math.max(0, least - loose); }
    /** (a build nobody fetches for) How many of an item were the player's own when it began ({@link mcb.bot.Supplies#theirs}); null: not looked at yet. */
    private Map<Integer, Integer> ownItems;
    /** With fewer slots to work with than this a build that has to fetch does not begin. */
    private static final int ROOM = 4;

    static final class Container {
        BlockPos pos, other;
        int ax, ay, az;
        double px, py, pz;
        boolean reachable;
    }

    // ------------------------------------------------------------------ layout (game thread)
    private static final boolean TOOL_WORK = mcb.bot.Sw.env("MCB_TOOLWORK") != null,
        RETURN_CELL = mcb.bot.Sw.env("MCB_RETURNCELL") != null;

    Job(Minecraft mc, String name, Schem schem, int ox, int oy, int oz, List<BlockPos> supplies) { this(mc, name, schem, ox, oy, oz, supplies, BuildSetup.PLAYER); }

    Job(Minecraft mc, String name, Schem schem, int ox, int oy, int oz, List<BlockPos> supplies, BuildSetup setup) {
        StateInfo.init();
        this.setup = setup;
        if (Driver.job == null || Driver.job.setup.toolWork() == setup.toolWork()) StateInfo.toolWork(setup.toolWork() && TOOL_WORK);   // (never under a running build of the other sort)
        StateInfo.berriesHurt(!"off".equals(System.getProperty("mcbc.berryHurt")));
        this.mc = mc;
        this.name = name;
        this.schem = schem;
        // (the bot's own chests of other sites are not this build's: SupplyBook.elsewhere)
        this.supplies = SupplyBook.at(supplies, new BlockPos(ox, oy, oz), schem.sx, schem.sy, schem.sz);
        supplies = this.supplies;
        this.dimension = mc.level.dimension();
        this.startLevel = mc.level;
        this.target = wanted = new Target(schem);
        gridIds = target.ids;
        if (schem.filling != null) fill = fillFor(ox, oy, oz);
        this.ox = ox; this.oy = oy; this.oz = oz;
        ClientLevel level = mc.level;
        int x0 = ox, z0 = oz, x1 = ox + target.sx - 1, z1 = oz + target.sz - 1;
        String problem = null;
        for (BlockPos p : supplies) {
            Container c = container(level, p);
            containers.add(c);
            x0 = Math.min(x0, p.getX() - 2); z0 = Math.min(z0, p.getZ() - 2); x1 = Math.max(x1, p.getX() + 2); z1 = Math.max(z1, p.getZ() + 2);
            if (c.other != null) { x0 = Math.min(x0, c.other.getX() - 2); z0 = Math.min(z0, c.other.getZ() - 2); x1 = Math.max(x1, c.other.getX() + 2); z1 = Math.max(z1, c.other.getZ() + 2); }
            if (p.getY() < oy - 1 || p.getY() > oy + target.sy + 4) problem = "the chest at " + p.getX() + " " + p.getY() + " " + p.getZ() + " is " + (p.getY() < oy ? (oy - p.getY()) + " blocks lower" : (p.getY() - oy) + " blocks higher") + " than the bottom of the build. The build starts at the height you're standing at: stand level with the chest and try again, or move the chest.";
        }
        int m = mcb.bot.ModView.siteMargin(supplies.isEmpty());
        gx0 = x0 - m; gz0 = z0 - m; gx1 = x1 + m; gz1 = z1 + m;
        int top = Math.min(8, level.getMaxY() - (oy + target.sy));
        gy1 = oy - 1 + target.sy + 1 + Math.max(0, top) - 1;
        if (oy - 1 < level.getMinY() || oy + target.sy + 2 > level.getMaxY()) problem = "the build does not fit between the bottom and the top of the world here";
        gy0 = Math.min(oy - 1, Math.max(level.getMinY(), oy - mcb.bot.ModView.siteDepth(supplies.isEmpty())));
        long vol = (long) (gx1 - gx0 + 1) * (gz1 - gz0 + 1) * (gy1 - gy0 + 1);
        if (vol > 60_000_000L) problem = "the site is too large (" + vol + " cells)";
        for (Container c : containers) {
            findAccess(level, c);
            if (!c.reachable && problem == null && !SupplyBook.isOwn(c.pos)) { problem = Blocked.message(level, c.pos, c.other); unreachable = c; }
        }
        // (the bot's own chest with no place to stand by it any more: the build goes on without it)
        for (Container c : containers) if (!c.reachable && SupplyBook.isOwn(c.pos))
            Driver.say("no place to stand by the chest at " + c.pos.toShortString() + ": the build goes on without what is in it");
        containers.removeIf(c -> !c.reachable && SupplyBook.isOwn(c.pos));
        layoutProblem = problem;
    }

    private static Container container(ClientLevel level, BlockPos p) {
        Container c = new Container();
        c.pos = p;
        BlockState s = level.getBlockState(p);
        if (s.getBlock() instanceof ChestBlock && s.getValue(ChestBlock.TYPE) != ChestType.SINGLE) c.other = p.relative(ChestBlock.getConnectedDirection(s));
        return c;
    }

    /** The bot's own chests put down here since the build began, on a fetch for it: the load it put into one was lost to the build, which
     *  then waited for good for what lay in it. Game thread, as the build goes on. */
    List<Container> newChests() {
        List<Container> out = new ArrayList<>();
        if (!setup.unwatched() || startLevel != mc.level) return out;
        for (BlockPos p : SupplyBook.at(Driver.supplies, new BlockPos(ox, oy, oz), target.sx, target.sy, target.sz)) {
            if (!SupplyBook.isOwn(p) || supplies.contains(p) || isContainerBlock(p) || !McbcMod.isContainer(mc.level.getBlockState(p))) continue;
            Container c = container(mc.level, p);
            // (the builder sees only the site's part of the world)
            if (p.getX() < gx0 || p.getX() > gx1 || p.getZ() < gz0 || p.getZ() > gz1 || p.getY() < gy0 || p.getY() > gy1) continue;
            findAccess(mc.level, c);
            if (c.reachable) out.add(c);
        }
        return out;
    }

    /** Bot thread: those chests are the build's from here on. */
    private void takeNewChests() {
        List<Container> now = fresh;
        fresh = List.of();
        for (Container c : now) {
            containers.add(c);
            supplies.add(c.pos);
            McbcMod.event("a supply container more: the chest at " + c.pos.toShortString());
            if (c.other == null) ModView.addSupply(builder, placeholder(c), c.pos.asLong()); else ModView.addSupply(builder, placeholder(c), c.pos.asLong(), c.other.asLong());
        }
    }
    private volatile List<Container> fresh = List.of();

    /** What goes into this build; what an earlier build at this place already put in is not on the bill again. */
    private mcb.build.Fill fillFor(int ox, int oy, int oz) {
        mcb.build.Fill f = new mcb.build.Fill(schem, target);
        notBuilt.addAll(f.left);
        Job l = Driver.last;
        if (l != null && l.fill != null && l.startLevel == startLevel && l.ox == ox && l.oy == oy && l.oz == oz && java.util.Arrays.equals(l.target.ids, target.ids))
            f.known(l.fill, (x, y, z) -> standsAt(startLevel, ox + x, oy + y, oz + z, target.get(x, y, z)));
        return f;
    }
    /** The block of that kind stands there, whichever way it is set. */
    private static boolean standsAt(ClientLevel level, int x, int y, int z, int state) {
        return LocalClient.loaded(level, x, z) && mcb.build.Fill.block(Block.getId(level.getBlockState(new BlockPos(x, y, z)))).equals(mcb.build.Fill.block(state));
    }

    /** A cell near the container to stand in (floor under it, two free cells), inside the grid, from which the
     *  container is within reach: as the core's stand search (Supplies.newStand), up to 3 below and 1 above the
     *  container, 4.2 from the eye to the nearest point of its block. A player opens the top chest of a stack of four
     *  from the ground, so the bot does too (the click is made on the block itself, MCB_CHESTDIRECT). Nearest first,
     *  then beside it, then level with the bottom of the build. */
    private void findAccess(ClientLevel level, Container c) {
        BlockPos[] blocks = c.other == null ? new BlockPos[] {c.pos} : new BlockPos[] {c.pos, c.other};
        double best = Double.MAX_VALUE;
        for (BlockPos b : blocks) for (int dy = -3; dy <= 1; dy++) for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) {
            if (dx == 0 && dz == 0) continue;
            BlockPos s = b.offset(dx, dy, dz);
            if (s.getX() < gx0 || s.getX() > gx1 || s.getZ() < gz0 || s.getZ() > gz1 || s.getY() < oy - 1) continue;
            if (s.equals(c.pos) || s.equals(c.other) || !standable(level, s)) continue;
            double dist = reach(s, b);
            if (dist > 4.2) continue;
            double score = dist + (Math.abs(dx) + Math.abs(dz) > 1 ? 0.3 : 0) + (s.getY() != oy ? 0.2 : 0);
            if (score < best) {
                best = score;
                c.ax = s.getX(); c.ay = s.getY(); c.az = s.getZ();
                c.px = b.getX() + 0.5; c.py = b.getY() + 0.45; c.pz = b.getZ() + 0.5; c.reachable = true;
            }
        }
    }

    /** Whether a chest put at {@code b} has a cell the builder can use it from ({@link #findAccess}'s search), for a build with its floor at {@code oy}, that
     *  is still there when the trees round it are cut: leaves and logs do not count as its floor. */
    public static boolean standBy(ClientLevel level, BlockPos b, int oy) {
        for (int dy = -3; dy <= 1; dy++) for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) {
            BlockPos s = b.offset(dx, dy, dz);
            // (not right over or under it: the chest itself is the floor or the ceiling there)
            if (dx == 0 && dz == 0 || s.getY() < oy - 1 || !standable(level, s)) continue;
            BlockState floor = level.getBlockState(s.below());
            if (floor.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock || floor.is(net.minecraft.tags.BlockTags.LOGS)) continue;
            if (reach(s, b) <= 4.2) return true;
        }
        return false;
    }

    /** From the eye of who stands at {@code s} to the nearest point of the block {@code b}. */
    private static double reach(BlockPos s, BlockPos b) {
        double ex = s.getX() + 0.5, ey = s.getY() + 1.62, ez = s.getZ() + 0.5;
        double nx = Math.max(b.getX(), Math.min(b.getX() + 1, ex)), ny = Math.max(b.getY(), Math.min(b.getY() + 1, ey)), nz = Math.max(b.getZ(), Math.min(b.getZ() + 1, ez));
        return Math.sqrt((ex - nx) * (ex - nx) + (ey - ny) * (ey - ny) + (ez - nz) * (ez - nz));
    }

    private static boolean standable(ClientLevel level, BlockPos s) {
        BlockState feet = level.getBlockState(s), head = level.getBlockState(s.above()), floor = level.getBlockState(s.below());
        return feet.getCollisionShape(level, s).isEmpty() && head.getCollisionShape(level, s.above()).isEmpty()
            // (leaves carry a player, though vanilla calls no face of theirs sturdy: the bot's own site chests on a tree top, over ground too low for the
            // builder, were left out with all that was gathered in them, "not started: short of" - 4 of 10 tries at one place)
            && (floor.isFaceSturdy(level, s.below(), Direction.UP) || net.minecraft.world.level.block.Block.isFaceFull(floor.getCollisionShape(level, s.below()), Direction.UP)) && feet.getFluidState().isEmpty();
    }

    boolean running() { return state == State.RUNNING; }

    String boxText() {
        return "(" + ox + " " + oy + " " + oz + ") to (" + (ox + target.sx - 1) + " " + (oy + target.sy - 1) + " " + (oz + target.sz - 1) + "), " + target.sx + " x " + target.sy + " x " + target.sz;
    }
    String siteText() {
        return "(" + gx0 + " " + gy0 + " " + gz0 + ") to (" + gx1 + " " + gy1 + " " + gz1 + ")";
    }

    /** The supply containers hold some of the item as far as this client knows, or are filled with it at the start. */
    private boolean supplied(int item) {
        if (containers.isEmpty()) return false;
        return setup.autoFill() && AutoFill.allowed(mc) || SupplyStock.stock(supplies).count(mcb.mc.BlockFacts.item(item)) > 0;
    }

    /** (E01333) What the build leaves out, the box as it is now: {@code had} says which items the player has any of. */
    /** What is left out, with the water deeper than one layer (MCB_DEEPOUT). */
    private String withDeepWater(String text) {
        if (wanted.deepWater == 0) return text;
        String w = wanted.deepWater + " water blocks (water deeper than one layer)";
        return text == null ? w : text + "; " + w;
    }

    private LeftOut leftOut(net.minecraft.world.level.Level level, java.util.function.IntPredicate had) {
        Map<Integer, Integer> lack = new java.util.HashMap<>(gaps);
        if (setup.grassDirt()) lack.remove(grassItem());   // (dirt goes there instead: no cell is left out for it)
        return LeftOut.of(target, new Site(target, ox, oy, oz, null).snapshot(mcb.mc.Convert.view(level)), had, lack, new mcb.mc.GameSurvival(level));
    }

    /** The judge on the box as it is now: the whole target, grass cells with dirt right where grass will get to. */
    Judge.Result judge(ClientLevel level) {
        char[] now = site.snapshot(mcb.mc.Convert.view(level));
        char[] above = level.isOutsideBuildHeight(site.oy + target.sy) ? null : site.aboveLayer(mcb.mc.Convert.view(level));
        Judge.Result r = Judge.judge(target, now, new mcb.mc.GameSurvival(level), above,
            setup.grassDirt() ? mcb.build.GrassSpread.reachBuilt(target, now, around(level)) : null, grid == null ? null : grid.grewInBox());
        // (MCB_FLUIDS) The bot pours: a source or waterlogged cell it did not fill fails the build. (The judge's own
        // count leaves fluid cells out, and its 3 % a section would pass one missing source anyway.)
        if (Target.FLUIDS && target.fluid != null) {
            int dry = 0;
            for (int i = 0; i < target.fluid.length; i++) {
                if (target.fluid[i] == 0) continue;
                boolean source = target.fluid[i] == mcb.build.StateInfo.defaultState("water") || target.fluid[i] == mcb.build.StateInfo.defaultState("lava");
                if (source ? now[i] != target.fluid[i] : mcb.build.StateInfo.dewater[now[i]] == now[i]) dry++;
            }
            if (dry > 0) { r.missing += dry; r.pass = r.passStrict = false; }
        }
        if (setup.strict()) r.pass = r.passStrict;   // (here, so that the end of the build, right() and /mcbc judge go by one rule)
        if (r.grassLater > 0) {   // (the two verdicts side by side, for checking the rule)
            Judge.Result old = Judge.judge(target, now, new mcb.mc.GameSurvival(level), above);
            McbcMod.LOG.info("[mcbc] judge with dirt-for-grass: {} (wrong {}, {} grass cells as dirt); without it: {} (wrong {})",
                r.passStrict ? "PASS" : "FAIL", r.wrong, r.grassLater, old.passStrict ? "PASS" : "FAIL", old.wrong);
        }
        return r;
    }

    Preview.Plan plan() {
        if (fill == null) return plan(this::supplied);
        SupplyStock.Stock s = SupplyStock.stock(supplies);
        return plan(this::supplied, it -> s.count(mcb.mc.BlockFacts.item(it)));
    }

    Preview.Plan plan(java.util.function.IntPredicate stored) { return plan(stored, it -> 0); }

    /** Grass blocks in the supplies, for {@link #plan}: the caller that counts them sets it. */
    int grassStored;

    /** What is in the box now that the target does not want: count, and those too hard to break by hand; and what the build
     *  needs, less what it leaves out ({@code stored}: which items the player has somewhere, besides those carried; {@code count}: how many). */
    Preview.Plan plan(java.util.function.IntPredicate stored, java.util.function.IntUnaryOperator count) {
        ClientLevel level = mc.level;
        Preview.Plan p = new Preview.Plan();
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        Map<Integer, Integer> carried = carried();
        LeftOut out = leftOut(level, it -> carried.containsKey(it) || stored.test(it));
        int i = 0;
        for (int y = 0; y < target.sy; y++) for (int z = 0; z < target.sz; z++) for (int x = 0; x < target.sx; x++, i++) {
            q.set(ox + x, oy + y, oz + z);
            if (!LocalClient.loaded(level, q.getX(), q.getZ())) { p.unloaded++; continue; }
            BlockState s = level.getBlockState(q);
            int w = Block.getId(s), t = out.gridIds()[i];
            if (StateInfo.air[w]) continue;
            if (t != 0 && (Judge.rightCell(t, w) || StateInfo.loose[w] == StateInfo.loose[t])) { if (Judge.rightCell(t, w)) p.alreadyRight++; continue; }
            // (grass in a dirt cell, or in a grass cell the plan makes dirt: it stays)
            if (t != 0 && setup.grassDirt() && Judge.grassOnDirt(t, w)) { p.alreadyRight++; continue; }
            if (!s.getFluidState().isEmpty() && s.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) { p.fluids.add(q.immutable()); continue; }
            if (isContainerBlock(q)) { p.containersInBox++; continue; }
            if (t != 0 && StateInfo.workBase(w, StateInfo.workTool[t])) continue;   // (the tool is used on what is there)
            int bt = breakTicks(w);
            if (bt < 0 || bt > maxClear()) p.tooHard.add(q.immutable());
            else p.toBreak.add(q.immutable());
        }
        // what the build still needs, against what the player carries (the containers are read at the start)
        var grass = grass(level, out.target, carried.getOrDefault(grassItem(), 0) + grassStored);
        Site left = new Site(grass == null ? out.target : out.target.with(grass.dirt(), StateInfo.defaultState("dirt")), ox, oy, oz, null);
        left.grassForDirt = setup.grassDirt();
        Map<Integer, Integer> need = left.stillNeeded(mcb.mc.Convert.view(level));
        p.toolCells = left.toolCells(mcb.mc.Convert.view(level));
        p.waterBuckets = left.bucketsNeeded(mcb.mc.Convert.view(level), false);
        p.lavaBuckets = left.bucketsNeeded(mcb.mc.Convert.view(level), true);
        // (where none can get there, the block to
        // start from is asked for as grass; once it is known that it can't be had (gaps) dirt goes there all the same, and the text names the cells
        if (grass != null && grass.wanting() > 0 && !gaps.containsKey(grassItem())) {
            int dirt = StateInfo.item[StateInfo.defaultState("dirt")], n = Math.min(grass.wanting(), need.getOrDefault(dirt, 0));
            if (n > 0) { need.merge(dirt, -n, Integer::sum); need.remove(dirt, 0); need.merge(grassItem(), n, Integer::sum); }
        }
        if (fill != null) {
            fill.on(out.target);
            Map<Integer, Integer> blocks = new java.util.HashMap<>(need);
            fill.fillers(it -> carried.getOrDefault(it, 0) + count.applyAsInt(it) - blocks.getOrDefault(it, 0), noFiller::contains);
            fill.need().forEach((it, n) -> { if (n > fillLack.getOrDefault(it, 0)) need.merge(it, n - fillLack.getOrDefault(it, 0), Integer::sum); });
        }
        mcb.build.GapList not = new mcb.build.GapList().addAll(notBuilt);
        if (fill != null) not.addAll(fill.withoutFiller()).addAll(mcb.build.Fill.lacking(fillLack, Job::itemName, gapWhy::get));
        p.leftOut = withDeepWater(out.text(Job::itemName, gapWhy::get, not));
        for (var e : need.entrySet()) {
            int have = carried.getOrDefault(e.getKey(), 0);
            p.need.put(e.getKey(), e.getValue());
            p.carried.put(e.getKey(), have);
        }
        for (int cx = gx0 >> 4; cx <= gx1 >> 4; cx++) for (int cz = gz0 >> 4; cz <= gz1 >> 4; cz++)
            if (!LocalClient.loaded(level, cx << 4, cz << 4)) p.unloadedChunks++;
        return p;
    }

    boolean isContainerBlock(BlockPos q) {
        for (Container c : containers) if (c.pos.equals(q) || q.equals(c.other)) return true;
        return false;
    }

    /** " (3 oak_leaves, 2 birch_log)": what notCleared holds, by kind. */
    private String clearedKinds() {
        Map<String, Integer> m = new java.util.TreeMap<>();
        for (int[] c : notCleared) m.merge(mcb.build.StateInfo.name(c[3]).replaceAll("\\[.*", "").replace("minecraft:", ""), 1, Integer::sum);
        return m.isEmpty() ? "" : " (" + m.toString().replaceAll("[{}]", "").replace("=", " x") + ")";
    }

    /** -Dmcbc.clearOres=off: a build that asks for ores to be cleared ({@link BuildSetup#clearOres}) leaves them in its box, as Config.maxClearTicks has it for any build. */
    private static final boolean CLEAR_ORES = !"off".equals(System.getProperty("mcbc.clearOres"));

    /**
     * The longest a block of the box may take by hand and still be cleared. A build that asks for it ({@link BuildSetup#clearOres}) takes ores
     * too (316 ticks, in deepslate 473): it has to come out exactly, and ores were left standing in a finished house without a word. Obsidian stays.
     */
    private int maxClear() { return setup.clearOres() && CLEAR_ORES ? Math.max(Config.maxClearTicks, 500) : Config.maxClearTicks; }

    static int breakTicks(int state) {
        float h = mcb.mc.BlockFacts.state(state).getBlock().defaultDestroyTime();
        if (h < 0) return -1;
        return (int) Math.ceil(h * (mcb.mc.BlockFacts.state(state).requiresCorrectToolForDrops() ? 100 : 30) * 1.05f) + 1;
    }

    /** What the player carries: item id -> count, in inventory order. */
    Map<Integer, Integer> carried() {
        Map<Integer, Integer> m = new LinkedHashMap<>();
        var inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) { ItemStack s = inv.getItem(i); if (!s.isEmpty()) m.merge(mcb.mc.BlockFacts.itemId(s.getItem()), s.getCount(), Integer::sum); }
        return m;
    }

    /** A shulker box with something in it is no building material: placed, it would stand in the build with the player's things. */
    private String ownBox(java.util.Set<Integer> uses) {
        var inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            int id = s.isEmpty() ? -1 : mcb.mc.BlockFacts.itemId(s.getItem());
            if (id >= 0 && uses.contains(id) && mcb.build.ItemInfo.name(id).endsWith("shulker_box") && !mcb.mc.Convert.plain(s))
                return "the build uses " + itemName(id) + " and you carry a full one, which it would place: put that away first";
        }
        return null;
    }

    // ------------------------------------------------------------------ start / stop (game thread)
    void start() {
        client = new LocalClient(mc);
        startMs = System.currentTimeMillis();
        lastHealth = mc.player.getHealth();
        timerAtStart = Compat.timerState();
        if (Compat.stopBaritone()) Driver.say("Baritone was pathing: cancelled.");
        meteorSwitchedOff = Compat.meteorOff();
        if (!meteorSwitchedOff.isEmpty()) Driver.say("Meteor modules off for the run: " + String.join(", ", meteorSwitchedOff));
        installInput();
        state = State.RUNNING;
        phase = "starting";
        thread = new Thread(this::botMain, "MCB bot");
        thread.setDaemon(true);
        thread.start();
    }

    private void installInput() {
        if (input == null) input = new BotInput();
        if (mc.player.input != input) { savedInput = mc.player.input; mc.player.input = input; }
    }

    private void restoreInput() {
        if (mc.player != null && mc.player.input == input) mc.player.input = new KeyboardInput(mc.options);
        if (input != null) input.release();
        if (mc.gameMode != null && mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
        Driver.clearClicks();
    }

    /** The inventory or container the bot has open at work. Left open, it kept a paused build from going on and the next one from beginning, where nobody sits to close it. */
    private void closeOwnScreen() {
        if (mc.player != null && mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) mc.player.closeContainer();
    }

    /** The player took over a build that was paused already: the pause is theirs now, and only they end it. */
    void hold(String why) {
        if (state != State.PAUSED) return;
        ownerThere = true;
        pauseReason = why;
        resumeAsked = false;
        Driver.say("the build stays paused (" + why + "). /mcbc resume to go on, /mcbc stop to end.");
    }

    void pause(String why) {
        if (state == State.PAUSED && "/mcbc pause".equals(why)) { hold(why); return; }
        if (state != State.RUNNING) return;
        if (!Safety.CHAT.equals(why)) closeOwnScreen();
        state = State.PAUSED;
        pauseReason = why;
        resumeAsked = false;
        if (lavaPause != null) lavaPause.reset();
        if (stall != null) stall.reset();
        ownerThere = !OWN_PAUSES.contains(mcb.bot.SafetyRule.kind(why));
        pausedYaw = mc.player == null ? 0 : mc.player.getYRot(); pausedPitch = mc.player == null ? 0 : mc.player.getXRot();
        restoreInput();
        if (!Safety.CHAT.equals(why)) Driver.say("paused: " + why + ". You have control. /mcbc resume to go on, /mcbc stop to end.");
        else McbcMod.event("paused: " + why);
    }

    // ---- (MCB_TOWATER) lava runs over a player the bot left standing at a pause of its own
    /** What the bot pauses for by itself ({@link mcb.bot.SafetyRule#kind}). */
    private static final java.util.Set<String> OWN_PAUSES = java.util.Set.of("damage", "health", "lava_fire", "lava", "fire", "falling", "water", "hungry", "hostile", "player");
    /** The player paused it, or has touched something since: the player is theirs. */
    private boolean ownerThere;
    private float pausedYaw, pausedPitch;
    private int outAgain;

    /** Paused, in lava, and nobody there: the bot gets out as it does at work, and the job pauses again. Not where anything else would stop it, nor twice within 5 s. */
    private boolean outOfTheLava() {
        if (lavaPause == null || !mcb.bot.LavaPause.putsOut() || builder == null || waitingAfterDeath || setup.unwatched() && Rest.on()) return false;
        var o = mc.options;
        ownerThere |= mc.player.getYRot() != pausedYaw || mc.player.getXRot() != pausedPitch || o.keyUp.isDown() || o.keyDown.isDown() || o.keyLeft.isDown() || o.keyRight.isDown()
            || o.keyJump.isDown() || o.keyShift.isDown() || o.keyAttack.isDown() || o.keyUse.isDown();
        if (outAgain > 0) outAgain--;
        if (ownerThere || outAgain > 0 || mc.gui.screen() != null || !mc.player.isInLava() || thread == null || !thread.isAlive() || Safety.besidesLava(mc, this) != null) return false;
        outAgain = 100;
        lavaPause.goOn(pauseReason);
        lastHealth = mc.player.getHealth();
        appliedYaw = Float.NaN;
        installInput();
        state = State.RUNNING;
        Driver.say("lava has reached you: getting out of it, the build stays paused.");
        return true;
    }

    // ---- a supplied build paused for low health or hunger: it fights and eats on, and goes on once it is well
    /** Well enough to go on after such a pause . */
    static final float RESTED = 16;
    private boolean caring;

    /** Paused for low health or hunger and nobody there: the fight and the meal go on ({@link Rest}); true: healed, the build goes on. */
    private boolean rested() {
        if (setup.unwatched() || !Config.fightMobs || !Rest.on() || waitingAfterDeath || pauseReason == null) return false;
        String kind = mcb.bot.SafetyRule.kind(pauseReason);
        if (!"health".equals(kind) && !"hungry".equals(kind)) return false;
        var p = mc.player;
        var o = mc.options;
        ownerThere |= !caring && (p.getYRot() != pausedYaw || p.getXRot() != pausedPitch) || o.keyUp.isDown() || o.keyDown.isDown() || o.keyLeft.isDown() || o.keyRight.isDown()
            || o.keyJump.isDown() || o.keyShift.isDown() || o.keyAttack.isDown() || o.keyUse.isDown();
        if (ownerThere || p.isDeadOrDying() || thread == null || !thread.isAlive()) { if (caring) Rest.stop(); caring = false; return false; }
        caring = Rest.tick(mc, McbcMod::event);
        pausedYaw = p.getYRot(); pausedPitch = p.getXRot();   // (it turned the view itself)
        if (caring || mc.gui.screen() != null || !p.onGround() || p.getHealth() < RESTED || p.getFoodData().getFoodLevel() <= Config.minFood) return false;
        if (Rest.mobs(mc, 8) > 0 && p.getHealth() < 18) return false;
        doResume();
        return true;
    }

    void resume() {
        if (state != State.PAUSED) return;
        resumeAsked = true;
    }

    private void doResume() {
        if (caring) { Rest.stop(); caring = false; }
        resumeAsked = false;
        wetTicks = swamAt = underTicks = 0;
        wadeFrom = null;
        lookedLast.clear();
        setbackTimes.clear();   // (the owner looked and said go on: the count starts again)
        lastHealth = mc.player.getHealth();
        appliedYaw = Float.NaN;
        installInput();
        fresh = newChests();
        state = State.RUNNING;
        restockItem = -1; restockCount = 0; restockTemp = false;
        if (!Safety.CHAT.equals(pauseReason)) Driver.say("resumed");
        pauseReason = null;
    }

    void stop(String why) {
        if (state == State.DONE) return;
        McbcMod.event("stop: " + why);
        if (state == State.RUNNING) closeOwnScreen();
        if (caring) { Rest.stop(); caring = false; }
        if (client != null) client.stopAsked = true;
        if (client != null && thread != null && thread.isAlive()) {
            client.giveTurn();
            try { thread.join(3000); } catch (InterruptedException ignored) { }
        }
        endText = endText == null ? "stopped: " + why : endText;
        end();
    }

    private void end() {
        state = State.DONE;
        endMs = System.currentTimeMillis();
        restoreInput();
        Compat.meteorOn(meteorSwitchedOff);
        if (Driver.job == this) Driver.job = null;
        Driver.last = this;
        Driver.say(endText + (result == null ? "" : "") );
        McbcMod.event("RESULT " + statsLine());
    }

    long recentSetbacks() {
        return setbackTimes.recent();
    }

    /** The last frames applied (for the log when the server moves the player). */
    private final String[] recent = new String[24];
    private static java.io.PrintWriter trace;
    static {
        if (Driver.DEBUG) try {
            trace = new java.io.PrintWriter(java.nio.file.Files.newBufferedWriter(net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("logs/mcb-trace.log"),
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND), true);
        } catch (java.io.IOException e) { trace = null; }
    }
    private int nRecent;
    private void remember(LocalClient.Frame f) {
        var p = mc.player;
        recent[nRecent++ % recent.length] = String.format(java.util.Locale.ROOT, "t%d pos=%.3f,%.3f,%.3f v=%.3f,%.3f,%.3f ground=%s keys=%s%s%s%s%s%s%s use=%s att=%s/%s yaw=%.1f pitch=%.1f item=%s",
            client.realTicks, p.getX(), p.getY(), p.getZ(), p.getDeltaMovement().x, p.getDeltaMovement().y, p.getDeltaMovement().z, p.onGround(),
            f.forward ? "F" : "", f.back ? "B" : "", f.left ? "L" : "", f.right ? "R" : "", f.jump ? "J" : "", f.sneak ? "S" : "", f.sprint ? "R" : "",
            f.useClick, f.attackClick, f.attackHeld, f.yaw, f.pitch, p.getMainHandItem().getItem())
            + " act=" + (builder != null ? ModView.activity(builder) : "-") + " note=" + client.note + (f.waitFrame ? " wait" : "");
        if (trace != null) trace.println(System.currentTimeMillis() + " " + recent[(nRecent - 1) % recent.length]);
    }

    void onServerMoveTrace() { if (trace != null) trace.println(System.currentTimeMillis() + " SETBACK " + mc.player.position()); }

    void onServerMove() {
        onServerMoveTrace();
        if (Driver.DEBUG && client != null) {
            StringBuilder sb = new StringBuilder("frames before the server move:");
            for (int k = Math.max(0, nRecent - 12); k < nRecent; k++) sb.append("\n    ").append(recent[k % recent.length]);
            McbcMod.event(sb.toString());
        }
        serverMoved = true;
        if (state == State.RUNNING || state == State.PAUSED) { setbacks++; setbackTimes.add(); McbcMod.event("server moved the player (setback or teleport) at " + mc.player.position()); }
    }

    /** A new player in the build's dimension came from a death: one seen (the death screen, or the old player dead),
     *  or - doImmediateRespawn - the same level kept, which a respawn does and leaving the world does not. */
    boolean respawned(Object level, boolean waiting, boolean oldDead) { return waiting || oldDead || level == startLevel; }

    // ------------------------------------------------------------------ every tick (game thread)
    void mainTick() throws RuntimeException {
        if (mc.player != null && mc.level != null && client != null && mc.player != client.player
                && mc.level.dimension() == dimension && respawned(mc.level, waitingAfterDeath, client.player.isDeadOrDying())) { afterDeath(); return; }
        if (mc.player == null || mc.level == null || (client != null && mc.player != client.player)) { endText = "stopped: left the world"; stop("left the world"); return; }
        if (!mc.player.isDeadOrDying()) { aliveX = mc.player.getX(); aliveY = mc.player.getY(); aliveZ = mc.player.getZ(); }
        if (finished) { finishOnGameThread(); return; }
        if (state == State.PAUSED) {
            boolean noScreen = mc.gui.screen() == null;
            if ((resumeAsked || Safety.CHAT.equals(pauseReason)) && noScreen) doResume();
            else if (!outOfTheLava() && !rested()) return;
        }
        if (state != State.RUNNING) return;
        // the owner turned the view (the mouse)
        if (Config.pauseOnOwnerInput && !Float.isNaN(appliedYaw) && !serverMoved && (mc.player.getYRot() != appliedYaw || mc.player.getXRot() != appliedPitch)) { pause("you turned the view"); return; }
        serverMoved = false;
        String why = Safety.check(mc, this);
        if (why == null && stall != null) why = stalled();
        if (why != null) { pause(why); return; }
        if (Compat.baritonePathing()) { Compat.stopBaritone(); McbcMod.event("Baritone started pathing during the run: cancelled"); }
        long t0 = System.nanoTime();
        if (!late) client.giveTurn();
        boolean back;
        try { back = client.awaitTurn(late ? 0 : Config.maxThinkMs); } catch (InterruptedException e) { back = false; }
        if (!back) {
            late = true; lateTicks++;
            input.release();
            Driver.clearClicks();
            return;
        }
        late = false;
        if (finished) { finishOnGameThread(); return; }
        apply(client.frame);
        if (System.nanoTime() - t0 > 40_000_000L) {
            // the bot thought for longer than a tick: the game is not to catch up with a burst of ticks
            ((DeltaTimerAccessor) ((MinecraftAccessor) mc).mcbc$deltaTracker()).mcbc$setLastMs(net.minecraft.util.Util.getMillis());
        }
    }

    private String stalled() {
        var p = mc.player;
        long bag = 0;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            var s = inv.getItem(i);
            if (!s.isEmpty()) bag += mcb.bot.Stall.item(net.minecraft.core.registries.BuiltInRegistries.ITEM.getId(s.getItem()), s.getCount());
        }
        return stall.ask(builder, bag, p.getBlockX(), p.getBlockY(), p.getBlockZ(), p.isInWater());
    }

    private void apply(LocalClient.Frame f) {
        var p = mc.player;
        installInput();
        input.forward = f.forward; input.back = f.back; input.left = f.left; input.right = f.right;
        input.jump = f.jump; input.sneak = f.sneak; input.sprint = f.sprint;
        // the edge guard: a careful player sneaks where one more step would be a fall that hurts (vanilla sneaking
        // keeps a player on the block it stands on); the planner's own drops are no longer than is safe
        if (!f.sneak && p.onGround() && !(mc.level.getBlockState(p.blockPosition().below()).getBlock() instanceof net.minecraft.world.level.block.ScaffoldingBlock)
            && !(mc.level.getBlockState(p.blockPosition()).getBlock() instanceof net.minecraft.world.level.block.ScaffoldingBlock) && (f.forward || f.back || f.left || f.right || p.getDeltaMovement().horizontalDistanceSqr() > 1e-4) && dangerousStep(p)) {
            input.sneak = true; input.sprint = false; edgeGuards++;
        }
        // the view turns the short way round from where it is, as a mouse turns it (the yaw is never wrapped: a jump of
        // 360 degrees is something no mouse makes, and anticheats look for it)
        float yaw = p.getYRot() + net.minecraft.util.Mth.wrapDegrees(f.yaw - p.getYRot());
        p.setYRot(yaw);
        p.setXRot(f.pitch);
        p.setYHeadRot(yaw);
        appliedYaw = p.getYRot(); appliedPitch = p.getXRot();
        boolean screen = mc.gui.screen() != null;
        if (f.slot >= 0 && !screen && f.slot != p.getInventory().getSelectedSlot()) p.getInventory().setSelectedSlot(f.slot);
        if (f.closeScreen) {
            if (screen || p.containerMenu != p.inventoryMenu) p.closeContainer();
        } else if (f.openInventory && !screen) {
            mc.gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(p));
        } else if (f.slotClick != null && (screen || p.containerMenu != p.inventoryMenu)) {
            var menu = p.containerMenu;
            mc.gameMode.handleContainerInput(menu.containerId, f.slotClick[0], f.slotClick[1], net.minecraft.world.inventory.ContainerInput.values()[f.slotClick[2]], p);
        }
        if (!screen) Driver.setClicks(f); else Driver.clearClicks();
        if (Driver.DEBUG) remember(f);
    }

    long edgeGuards, signsClosed, lastUseTick = -1000;

    /** Would the player, a little further along its way, stand over a drop that hurts? */
    private boolean dangerousStep(net.minecraft.client.player.LocalPlayer p) {
        var level = mc.level;
        var v = p.getDeltaMovement();
        double sp = Math.sqrt(v.x * v.x + v.z * v.z);
        // the way it is going: its velocity, or where the keys push it (yaw), a third of a block on
        double ux, uz;
        if (sp > 0.02) { ux = v.x / sp; uz = v.z / sp; }
        else {
            float yaw = p.getYRot() * ((float) Math.PI / 180f);
            double fx = input.forward ? 1 : input.back ? -1 : 0, sx = input.left ? 1 : input.right ? -1 : 0;
            ux = -Math.sin(yaw) * fx + Math.cos(yaw) * sx; uz = Math.cos(yaw) * fx + Math.sin(yaw) * sx;
            double n = Math.sqrt(ux * ux + uz * uz); if (n < 1e-6) return false; ux /= n; uz /= n;
        }
        double ahead = Math.max(0.35, sp * 3);
        var box = p.getBoundingBox().move(ux * ahead, 0, uz * ahead);
        // still something to stand on there (within a step down)?
        if (!level.noCollision(p, box.move(0, -0.6, 0).setMinY(box.minY - 0.6).setMaxY(box.minY))) return false;
        // no: how far down, from the middle of where it would be
        double cx = p.getX() + ux * ahead, cz = p.getZ() + uz * ahead;
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        double feet = p.getY();
        for (int y = net.minecraft.util.Mth.floor(feet) - 1; y > feet - 40; y--) {
            BlockState s = level.getBlockState(q.set(net.minecraft.util.Mth.floor(cx), y, net.minecraft.util.Mth.floor(cz)));
            if (s.getBlock() instanceof net.minecraft.world.level.block.ScaffoldingBlock) return feet - (y + 1) > Config.maxFall16 / 16.0;
            if (!s.getFluidState().isEmpty() || s.is(net.minecraft.tags.BlockTags.CLIMBABLE)) return false;
            var shape = s.getCollisionShape(level, q);
            if (!shape.isEmpty()) return feet - (y + shape.max(Direction.Axis.Y)) > Config.maxFall16 / 16.0;
        }
        return true;
    }

    private void finishOnGameThread() {
        finished = false;
        if (state == State.DONE || waitingAfterDeath) return;
        end();
    }

    // ------------------------------------------------------------------ after a death (game thread)
    /**
     * The player died and has respawned (a new player, same dimension). The planner's thread is retired - it was
     * planning for a body that no longer exists - and the job waits, paused. On /mcbc resume (or by itself with
     * {@link Config#autoResumeAfterDeath}, once the new player is healthy and nothing hostile is near) the build
     * starts again as a fresh run at the same place: it reads the site and the containers again and builds what is
     * still missing, as a second /mcbc build does after a reconnect. It first goes back to where the player died and
     * picks up what it dropped there (while that is still lying about); if it is short even then, the run says so,
     * as at any start.
     */
    void afterDeath() {
        if (!waitingAfterDeath) {
            waitingAfterDeath = true;
            deaths++;
            ticksSinceRespawn = 0;
            dropsNow = new mcb.game.GameTimers.Drops(GameTime.CLOCK);
            if (client != null) {
                client.stopAsked = true;
                if (thread != null && thread.isAlive()) {
                    client.giveTurn();
                    try { thread.join(3000); } catch (InterruptedException ignored) { }
                }
            }
            finished = false;
            restoreInput();
            state = State.PAUSED;
            resumeAsked = false;
            pauseReason = "died";
            McbcMod.event("died; respawned in the same dimension (death " + deaths + ")");
            Driver.say("paused: died. You have control. /mcbc resume starts the build again where it stands (it reads the site and the containers again), /mcbc stop ends it."
                + (Config.autoResumeAfterDeath ? " (autoResumeAfterDeath is on: it starts again by itself once you are healthy and nothing hostile is near.)" : ""));
            return;
        }
        ticksSinceRespawn++;
        if (mc.gui.screen() != null || mc.player.isDeadOrDying()) return;   // (the death screen, or a chat)
        boolean go = resumeAsked, asked = go;
        if (!go && Config.autoResumeAfterDeath && ticksSinceRespawn > 40) {
            lastHealth = mc.player.getHealth();
            go = Safety.check(mc, this) == null;
        }
        if (!go) return;
        resumeAsked = false;
        Job next = new Job(mc, name, schem, ox, oy, oz, supplies, setup);
        if (next.layoutProblem != null) { if (next.unreachable != null) Blocked.show(mc, next.unreachable.pos, next.unreachable.other); notAgainYet("cannot start again: " + next.layoutProblem, asked); return; }
        if (next.plan().unloadedChunks > 0) { notAgainYet("cannot start again yet: parts of the site are not loaded; come closer, then /mcbc resume", asked); return; }
        next.deaths = deaths;
        next.begunBefore = true;
        next.noTemp = noTemp;
        next.ownItems = ownItems;
        next.gaps.putAll(gaps);
        next.gapWhy.putAll(gapWhy);
        next.fill = fill;   // (it knows what is in already)
        next.fillLack.putAll(fillLack);
        next.noFiller.addAll(noFiller);
        if (!Double.isNaN(aliveX)) { next.diedAt = new int[] { (int) Math.floor(aliveX), (int) Math.floor(aliveY), (int) Math.floor(aliveZ) }; next.dropped = dropsNow; }
        Compat.meteorOn(meteorSwitchedOff);   // (the new run switches them off again, and back on at its end)
        endText = "ended by a death; started again";
        state = State.DONE;
        endMs = System.currentTimeMillis();
        McbcMod.event("RESULT " + statsLine());
        Driver.last = this;
        Driver.job = next;
        next.start();
        Driver.say("starting " + name + " again after the death (" + deaths + ")");
    }

    private String notAgain;

    /** The restart after a death failed: by itself it tries again in 12 seconds, not on every tick, and says so only when the reason is a new one. */
    private void notAgainYet(String why, boolean asked) {
        ticksSinceRespawn = -200;
        if (asked || !why.equals(notAgain)) Driver.say(why);
        notAgain = why;
    }

    // ------------------------------------------------------------------ the run (bot thread)
    private void botMain() {
        try {
            client.awaitFirstTurn();
            run();
        } catch (LocalClient.Stop s) {
            phase = "stopped";
        } catch (Throwable t) {
            phase = "crashed: " + t;
            endText = "the bot crashed: " + t + " (details in the log)";
            McbcMod.LOG.error("[mcbc] the bot crashed", t);
        } finally {
            // (stopped by a death or crashed: without it the build gone on with took its own pillars for ground in the way)
            if (builder != null && !tempNoted) try { noteTemp(true); } catch (Throwable e) { McbcMod.LOG.warn("[mcbc] its temporary blocks could not be noted", e); }
            finished = true;
            client.finish();
        }
    }

    /** After a death the dropped items are picked up on a grid this much wider each way (and within DEATH_R of the
     *  spot): thrown from high up the build, they land well beyond the usual margin. */
    static final int DEATH_MARGIN = 16, DEATH_R = 18;

    /** The grid round the site (wider by extra each way), read from the client's world. */
    private Grid readGrid(ClientLevel level, int extra) {
        int x0 = gx0 - extra, z0 = gz0 - extra, x1 = gx1 + extra, z1 = gz1 + extra;
        int nx = x1 - x0 + 1, nz = z1 - z0 + 1, ny = gy1 - gy0 + 1;
        int stone = Block.getId(Blocks.STONE.defaultBlockState());
        Grid gr = new Grid(ox, oy, oz, target.sx, target.sy, target.sz, gridIds, x0, gy0, z0, nx, nz, ny, Block.getId(Blocks.GRASS_BLOCK.defaultBlockState()), false);
        gr.outside = (x, y, z) -> {
            if (!LocalClient.loaded(level, x, z)) return stone;
            int id = Block.getId(level.getBlockState(new BlockPos(x, y, z)));
            return StateInfo.air[id] ? 0 : id;
        };
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int y = gy0; y <= gy1; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) {
            int id = LocalClient.loaded(level, x, z) ? Block.getId(level.getBlockState(q.set(x, y, z))) : stone;
            gr.cur[gr.idx(x, y, z)] = (char) (StateInfo.air[id] ? 0 : id);
        }
        return gr;
    }

    private void run() {
        ClientLevel level = mc.level;
        phase = "reading the site";
        // the grid from the client's world
        grid = readGrid(level, 0);
        client.clearChanges();
        client.takeLoadedChunks();
        ClientOracle oracle = new ClientOracle(client);

        // the containers: read what is in them
        Site site0 = new Site(target, ox, oy, oz, carried());
        addPlaceholders(site0);
        Builder reader = null;
        // started again after a death: first what the player dropped where it died (items vanish after 5 minutes)
        if (diedAt != null && dropped.worthWalking()) {
            phase = "picking up what was dropped at the death";
            reader = new Builder(client, readGrid(level, DEATH_MARGIN), site0, oracle, Rules.client(Config.maxFall16));
            addFoods(reader.foods);   // (a trip to the containers for blocks to climb with puts neither food nor these into them)
            if (ownItems != null) reader.theirs.putAll(ownItems);
            client.clearChanges();
            reader.maxTicks = Long.MAX_VALUE;
            int got = reader.pickUpAround(diedAt[0], diedAt[1], diedAt[2], DEATH_R, dropped.ticksLeft());
            McbcMod.event("after the death: picked up " + got + " items near " + diedAt[0] + " " + diedAt[1] + " " + diedAt[2]);
            if (got > 0) Driver.say("picked up " + got + " of the items dropped at the death");
        }
        if (!containers.isEmpty()) {
            phase = "reading the supply containers";
            if (reader == null) { reader = new Builder(client, grid, site0, oracle, Rules.client(Config.maxFall16)); reader.maxTicks = Long.MAX_VALUE; }
            reader.survey();
            for (String f : reader.surveyFailures) Driver.say("supply container " + f);
        }
        boolean grassCells = false;
        Map<Integer, Integer> have;
        List<String> shortList;
        LeftOut out;
        for (int attempt = 0; ; attempt++) {
            have = carried();
            for (Site.Stock s : site0.stock) if (s.count > 0) have.merge(s.item, s.count, Integer::sum);
            // (what still lies where the player died is the player's: short of it, the bot climbs to it below)
            out = leftOut(level, LeftOut.had(have, diedAt == null ? new int[0] : client.lyingItems(96), diedAt, DEATH_R));
            wanted = out.target;
            gridIds = out.gridIds();
            // (grass blocks still lying where the player died are had too: short of them, the bot climbs to them)
            int lying = 0;
            if (diedAt != null) {
                int[] items = client.lyingItems(96);
                for (int k = 0; k + 4 < items.length; k += 5)
                    if (items[k + 3] == grassItem() && Math.pow(items[k] - diedAt[0], 2) + Math.pow(items[k + 1] - diedAt[1], 2) + Math.pow(items[k + 2] - diedAt[2], 2) <= DEATH_R * DEATH_R)
                        lying += items[k + 4];
            }
            var grass = grass(level, wanted, have.getOrDefault(grassItem(), 0) + lying);
            if (grass != null) {
                int dirt = StateInfo.defaultState("dirt");
                wanted = wanted.with(grass.dirt(), dirt);
                gridIds = gridIds.clone();
                for (int i = grass.dirt().nextSetBit(0); i >= 0; i = grass.dirt().nextSetBit(i + 1)) gridIds[i] = (char) dirt;
                grassCells = true;
            }
            site = new Site(wanted, ox, oy, oz, have);
            site.grassForDirt = setup.grassDirt();
            site.stock.addAll(site0.stock);
            site.containerBlocks.addAll(site0.containerBlocks);

            // enough of everything?
            Map<Integer, Integer> need = site.stillNeeded(mcb.mc.Convert.view(level));
            shortList = new ArrayList<>();
            for (var e : need.entrySet()) {
                int h = have.getOrDefault(e.getKey(), 0);
                if (h < e.getValue()) shortList.add((e.getValue() - h) + " " + itemName(e.getKey()));
            }
            int[] work = site.toolCells(mcb.mc.Convert.view(level));
            for (int kind = 3; kind <= 4; kind++) {
                String suffix = kind == 4 ? "_hoe" : "_shovel";
                if (work[kind] > 0 && have.keySet().stream().noneMatch(i -> mcb.build.ItemInfo.name(i).endsWith(suffix)))
                    shortList.add("1 " + suffix.substring(1) + " (for " + work[kind] + (kind == 4 ? " farmland)" : " dirt path)"));
            }
            int loose = have.getOrDefault(site.scaffoldItem, 0), tower = have.getOrDefault(mcb.build.ItemInfo.SCAFFOLDING, 0);
            int fewer = tempShort(loose, noTemp ? 0 : setup.tempLeast(), setup.goesOn());
            if (fewer > 0) shortList.add(fewer + " " + itemName(site.scaffoldItem) + " (temporary blocks: any of moss, dirt, netherrack, cobblestone ... the build does not use)");
            if (tower < 16 && setup.scaffolding()) shortList.add((16 - tower) + " scaffolding");
            // short, and some of what was dropped still lies there (up on the build, out of walking reach): climb to it
            if (shortList.isEmpty() || attempt > 0 || reader == null || diedAt == null || !dropped.worthClimbing()) break;
            if (reader.lyingAround(diedAt[0], diedAt[1], diedAt[2], DEATH_R) == 0) break;
            phase = "climbing to what was dropped at the death";
            int got = reader.pickUpAroundClimbing(diedAt[0], diedAt[1], diedAt[2], DEATH_R, dropped.ticksLeft());
            McbcMod.event("after the death: climbed to and picked up " + got + " more items near " + diedAt[0] + " " + diedAt[1] + " " + diedAt[2]);
            if (got == 0) break;
            Driver.say("picked up " + got + " more of the items dropped at the death");
        }
        if (diedAt != null && reader != null || out.cells > 0 || grassCells) {
            // (the reader moved about on a grid of its own, or the grid still wants the cells left out: read afresh)
            grid = readGrid(level, 0);
            client.clearChanges();
            client.takeLoadedChunks();
        }
        // (gone on with half-way: what is short, one log lost on the way, it asks for when it comes to it, and the gathering run fetches it)
        if (setup.goesOn() && !shortList.isEmpty()) { Driver.say("short of " + String.join(", ", shortList) + ": the build goes on and asks for it"); shortList.clear(); }
        if (!shortList.isEmpty()) {
            endText = "not started: short of " + String.join(", ", shortList) + ". Put them in your inventory or a supply container, then /mcbc build again.";
            phase = "short of materials";
            return;
        }
        leftOutText = withDeepWater(out.text(Job::itemName, gapWhy::get, notBuilt));
        if (leftOutText != null) Driver.say("left out of the build: " + leftOutText);
        String dry = bucketsShort(site.bucketsNeeded(mcb.mc.Convert.view(level), false), site.bucketsNeeded(mcb.mc.Convert.view(level), true), have);
        if (dry != null) Driver.say("short of " + dry + ": the build goes on, but what is not poured counts as missing at its end");

        if (fill != null) startFill(level, have);

        builder = new Builder(client, grid, site, oracle, Rules.client(Config.maxFall16));
        before = leftBefore();
        builder.maxTicks = Long.MAX_VALUE;
        lastFoods(builder.lastFoods);
        addFoods(builder.foods);   // (MCB_EAT, on by default) what the bot may eat from its inventory
        if (!setup.unwatched()) {
            Map<Integer, Integer> uses = site.stillNeeded(mcb.mc.Convert.view(level)), bag = carried();
            if (ownItems == null) ownItems = builder.ownNow(uses);
            builder.theirs.putAll(ownItems);
            String no = ownBox(uses.keySet());
            int room = builder.roomToWork(uses);
            if (no == null && room < ROOM && uses.entrySet().stream().anyMatch(e -> bag.getOrDefault(e.getKey(), 0) < e.getValue()))
                no = "no room in the inventory: it has to fetch blocks, and only " + room + " slots are free of your own things (" + ROOM + " needed; they are never put into a supply container)";
            if (no != null) { builder = null; endText = "not started: " + no; phase = "not started"; return; }
        }
        // a survival launch: the kit (best tool of each class, the sword) from the inventory, as
        // the survival harness hands it (mcb.bot.KitPicker; MCB_TOOLS breaks with it, MCB_FIGHT fights with the sword)
        if (Config.survivalLaunch) {
            var kit = builder.pickKit();
            StringBuilder kb = new StringBuilder("kit:");
            for (int k = 0; k < kit.tools.length; k++) kb.append(' ').append(mcb.build.ItemInfo.name(kit.tools[k])).append('@').append(kit.toolSlots[k]);
            // it fights with what it has, stepping back between the strikes, and meets creepers: a build nobody watches, and every other with fightMobs
            if (setup.unwatched() || Config.fightMobs) { builder.bareHands = builder.backStep = builder.meetCreepers = true; if (kit.sword < 0) builder.swordItem = mcb.bot.KitPicker.weapon(kit); }
            builder.hideAtNight = Config.fightMobs && Config.hideAtNight && !setup.unwatched() && mc.level.getDifficulty() != net.minecraft.world.Difficulty.PEACEFUL;
            builder.nightTold = Driver::say;
            McbcMod.event(kb.append(", sword ").append(mcb.build.ItemInfo.name(kit.sword)).append('@').append(kit.swordSlot).toString());
        }
        builder.shortage = item -> askFor(item);
        builder.verbose = Boolean.getBoolean("mcbc.verbose");
        builder.grassDirtHere = builder.grassForDirt = setup.grassDirt();
        if (grassCells && grassText != null) Driver.say(grassText);
        setup.builder().accept(builder);

        // (once its own work is through, not before: taken over at the start they cost the temporary blocks the build itself was short of, 78 and 46 cells
        // missing where 2 and none had been)
                if (before != null) builder.helpClean = () -> {
            int n = takeBefore();
            if (n > 0) McbcMod.event(n + " temporary blocks of the round before are taken over");
            return n > 0;
        };

        // what is in the box and not wanted there: out first
        phase = "clearing the box";
        java.util.function.IntPredicate unwanted = i -> {
            int w = grid.cur[i];
            int bt = breakTicks(w);
            if (bt < 0 || bt > maxClear()) return false;
            if (!grid.inBox(grid.xOf(i), grid.yOf(i), grid.zOf(i))) return false;
            if (mcb.mc.BlockFacts.state(w).getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) return false;
            return !isContainerBlock(new BlockPos(grid.xOf(i), grid.yOf(i), grid.zOf(i)));
        };
        notCleared = builder.clearBox(unwanted);
        // (BuildSetup.clearPasses) once more over what the pass before left, from other stands, while each takes some off
        for (int pass = 2; !notCleared.isEmpty() && pass <= setup.clearPasses(); pass++) {
            int first = notCleared.size();
            notCleared = builder.clearBox(unwanted);
            Driver.say("clearing pass " + pass + ": " + first + " left by the one before, " + notCleared.size() + " still left" + clearedKinds());
            if (notCleared.size() >= first) break;   // no gain: stop
        }
        String ring = System.getProperty("mcbc.ringPlants", "repair");
        if (setup.ringPlants() && !ring.equals("false")) {
            // (BuildSetup.ringPlants) plants in the ring round the box: one of them beside a cell takes the click meant for it.
            // Cleared when a cell beside one is still bad at the end; -Dmcbc.ringPlants=first: all of them before the build, false: never
            java.util.function.IntPredicate may = i -> breakTicks(grid.cur[i]) >= 0 && breakTicks(grid.cur[i]) <= 40 && !isContainerBlock(new BlockPos(grid.xOf(i), grid.yOf(i), grid.zOf(i)));
            if (ring.equals("first")) builder.clearRingPlants(may); else builder.ringPlantsAtRepair(may);
        }
        if (!notCleared.isEmpty()) Driver.say(notCleared.size() + " blocks in the box could not be cleared (first at " + notCleared.get(0)[0] + " " + notCleared.get(0)[1] + " " + notCleared.get(0)[2] + ")" + clearedKinds() + "; the build goes round them");

        phase = "building";
        builder.run();
        String contents = fill == null ? "" : fillUp(level);
        phase = "finished: " + builder.status;
        noteTemp(false);
        result = judge(level);
        // (BuildSetup.strict) every cell right, not 3 % per section; the section count stays the judge's, for reference
        if (setup.strict()) result.pass = result.passStrict;
        endText = name + ": " + builder.status + " - " + (result.pass ? "PASS" : "FAIL") + " (" + result.failedSections + " of " + result.sections + " sections fail; missing " + result.missing + ", wrong " + result.wrong + ", left behind " + result.leftover + "); "
            + builder.placed + " placed, " + client.realTicks + " ticks (" + String.format(java.util.Locale.ROOT, "%.1f", client.realTicks / Math.max(1.0, builder.placed)) + " a block), " + setbacks + " setbacks."
            + (result.grassLater > 0 ? " " + result.grassLater + " grass cells hold dirt: grass spreads onto them by itself." : "")
            + (leftOutText == null ? "" : " Not built: " + leftOutText + ".") + contents + skippedText() + " /mcbc status for more.";
    }

    /** Whether the box passes now, by the rule the end goes by. */
    private boolean right(ClientLevel level) {
        return judge(level).pass;
    }

    // ------------------------------------------------------------------ the build's contents (bot thread)

    /** Before the first block: what of the contents there is too little of, beyond the blocks' own needs ({@code have}: carried and stored). It is no
     *  reason not to build. */
    private void startFill(ClientLevel level, Map<Integer, Integer> have) {
        fill.on(wanted);
        boolean old = false;
        for (var b : fill.boxes) old |= b.old = standsAt(level, ox + b.x, oy + b.y, oz + b.z, target.get(b.x, b.y, b.z));
        Map<Integer, Integer> rest = new LinkedHashMap<>(have);
        site.stillNeeded(mcb.mc.Convert.view(level)).forEach((it, n) -> rest.merge(it, -n, Integer::sum));
        fill.fillers(it -> rest.getOrDefault(it, 0), noFiller::contains);
        String lack = mcb.build.Fill.lacking(fill.share(rest), Job::itemName, gapWhy::get).addAll(fill.withoutFiller()).text();
        if (lack != null) Driver.say("too little for all of the build's contents: " + lack + ". It is built all the same, and what is there by the end goes in." + (old ? " (Some containers stand already: what is in them is only seen then.)" : ""));
    }

    /** After the last block: what goes into the containers and onto the rails. Returns the sentence about it for the end's text. */
    private String fillUp(ClientLevel level) {
        String more = "";
        if (builder.status.equals("done")) {   // (else the bot died or was stopped)
            boolean right = right(level);
            new mcb.bot.Filler(builder, fill, site, s -> phase = s, noFiller::contains).run();
            // (a machine that runs moves its blocks, and the judge counts them where they are)
            if (right && !right(level)) more = " Every section was right before the contents went in: the machine is running now.";
        }
        String done = fill.done(), not = fill.gaps(Job::itemName, gapWhy::get).text();
        return (done == null ? "" : " Contents: " + done + (not == null ? "" : "; not put in: " + not) + ".") + more;
    }

    /** (MCB_EAT) Every item with food properties, except those that harm or teleport (rotten flesh, spider eye,
     *  poisonous potato, pufferfish, raw chicken, chorus fruit, suspicious stew) and the enchanted golden apple. */
    static void lastFoods(java.util.Set<Integer> foods) { foods.add(Item.getId(Items.ENCHANTED_GOLDEN_APPLE)); }

    static void addFoods(java.util.Set<Integer> foods) {
        java.util.Set<Item> bad = java.util.Set.of(Items.ROTTEN_FLESH, Items.SPIDER_EYE, Items.POISONOUS_POTATO, Items.PUFFERFISH, Items.CHICKEN,
            Items.CHORUS_FRUIT, Items.SUSPICIOUS_STEW, Items.ENCHANTED_GOLDEN_APPLE);
        for (Item it : net.minecraft.core.registries.BuiltInRegistries.ITEM)
            if (it.components().has(net.minecraft.core.component.DataComponents.FOOD) && !bad.contains(it)) foods.add(Item.getId(it));
    }

    /** When cells are missing at the end: why cells were skipped on the way, most common first (" ... 180 no way to place, ..."). */
    private String skippedText() {
        if (builder == null || builder.skipReasons.isEmpty() || result == null || result.missing == 0) return "";
        List<Map.Entry<String, Integer>> r = new ArrayList<>(builder.skipReasons.entrySet());
        r.sort((a, b) -> b.getValue() - a.getValue());
        StringBuilder sb = new StringBuilder(" Cells skipped on the way (some went in later): ");
        for (int k = 0; k < r.size() && k < 4; k++) sb.append(k == 0 ? "" : ", ").append(r.get(k).getValue()).append(' ').append(r.get(k).getKey());
        if (r.size() > 4) sb.append(", ...");
        if (builder.count(mcb.bot.ModView.looseItem(builder)) == 0) sb.append(" (it had no temporary blocks left)");
        return sb.append('.').toString();
    }

    /** The place the way-out checks lead to must not lie where the build stands: its cell would have to stay empty to the end
     *  (g3 at seed 10129: "missing 1" after 5,000 ticks). In the build's columns: the nearest cell beside them that can be stood on. */
    private BlockPos outsideBox(BlockPos p) {
        int x1 = ox + target.sx - 1, z1 = oz + target.sz - 1;
        if (p.getX() < ox || p.getX() > x1 || p.getZ() < oz || p.getZ() > z1) return p;
        BlockPos best = null;
        for (int y = p.getY() - 3; y <= p.getY() + 3; y++) for (int z = oz - 3; z <= z1 + 3; z++) for (int x = ox - 3; x <= x1 + 3; x++) {
            if (x >= ox && x <= x1 && z >= oz && z <= z1) continue;
            BlockPos q = new BlockPos(x, y, z);
            if (standable(mc.level, q) && (best == null || q.distSqr(p) < best.distSqr(p))) best = q;
        }
        return best == null ? p : best;
    }

    private static Site.Stock placeholder(Container c) {
        Site.Stock st = new Site.Stock(mcb.build.ItemInfo.AIR, 0, c.pos.getX(), c.pos.getY(), c.pos.getZ(), 0);
        st.ax = c.ax; st.ay = c.ay; st.az = c.az; st.px = c.px; st.py = c.py; st.pz = c.pz;
        return st;
    }

    private void addPlaceholders(Site s) {
        for (Container c : containers) {
            s.stock.add(placeholder(c));
            s.containerBlocks.add(c.pos.asLong());
            if (c.other != null) s.containerBlocks.add(c.other.asLong());
        }
        if (containers.isEmpty()) {
            // inventory only: the start cell stands in for the supply place (the way-out checks go there)
            BlockPos at = RETURN_CELL ? outsideBox(mc.player.blockPosition()) : mc.player.blockPosition();
            Site.Stock st = new Site.Stock(mcb.build.ItemInfo.AIR, 0, at.getX(), at.getY(), at.getZ(), 0);
            st.ax = at.getX(); st.ay = at.getY(); st.az = at.getZ(); st.px = at.getX() + 0.5; st.py = at.getY(); st.pz = at.getZ() + 0.5;
            s.stock.add(st);
        }
    }

    /** Bot thread: out of an item. Pause and ask; true when the owner resumed (there may be more now). */
    boolean askFor(int item) {
        boolean loose = item == mcb.bot.ModView.looseItem(builder);   // (before the walk to them: on it the bot may change to another kind)
        // nothing to wait for, and in a gathered build nobody to end it: "out of Cobblestone: 0 more needed" stood for ever. Before the
        // containers are read, or each cell that asks sends the bot there
        if (!loose && stillShort(item) == 0) { McbcMod.event("out of " + itemName(item) + ", which no cell needs any more: it goes on"); return false; }
        // given up on: one more look at the containers (part of it may have been got and lie there), then no more until the build is resumed after a pause, or
        // each later cell that needs it sends the bot round them again
        if (!loose && doWithout.contains(item) && !lookedLast.add(item)) return false;
        // first look again: the bot's picture of the containers comes from reading them and from what it took since,
        // and a container read wrong once (a slot looked empty) must not stop the build. The planner reads them again
        // itself after a true answer.
        if (!site.stock.isEmpty() && !containers.isEmpty() && !mcb.bot.ModView.stranded(builder)) {
            phase = "reading the supply containers again";
            builder.survey();
            phase = "building";
            for (Site.Stock s : site.stock) if (s.item == item && s.count > 0) { McbcMod.event("the containers had more " + itemName(item) + " than the bot knew of"); return true; }
        }
        if (loose && item != mcb.bot.ModView.looseItem(builder)) {
            item = mcb.bot.ModView.looseItem(builder);
            if (builder.count(item) > 0) return true;
        }
        if (doWithout.contains(item)) return false;
        String msg;
        if (loose) {
            // no pause: nobody may be there to answer, and the build can go on without them (what can only be reached
            // with temporary blocks is skipped and listed at the end); blocks put in a container later are taken at the
            // next visit
            boolean cutOff = mcb.bot.ModView.stranded(builder);
            // whoever watches the build gets more, and twice as many each time
            // (only while much is left: a small build, or the end of a big one, is finished sooner without them than fetching takes)
            Map<Integer, Integer> left = MORE_TEMP && setup.fetchesTemp().getAsBoolean() ? site.stillNeeded(mcb.mc.Convert.view(mc.level)) : Map.of();
            if (moreTemp(cutOff, left.values().stream().mapToInt(Integer::intValue).sum(), looseFetches) && setup.fetchesTemp().getAsBoolean()) {
                int n = Math.min(128, 32 << looseFetches++);
                Map<Integer, Integer> need = new java.util.LinkedHashMap<>(left);
                need.merge(item, n, Integer::sum);
                restockNeed = need; restockCount = n; restockItem = item; restockTemp = true;
                String ask = "out of " + itemName(item) + ": " + n + " more needed as temporary blocks.";
                mc.execute(() -> pause(ask));
                client.releaseKeys();
                client.holdAttack(false);
                waitResumed();
                if (builder.count(item) > 0) return true;   // (none got: on without them, as below)
            }
            McbcMod.event("out of temporary blocks (" + itemName(item) + " and every other kind it can use: moss, dirt, coarse dirt, netherrack, cobblestone, ... that the build does not use)"
                + (cutOff ? ", and no safe way down to the supply containers without them" : "")
                + ": it goes on without them, and cells it cannot reach from the ground or the build are skipped (listed at the end)."
                + " More in a supply container are taken at its next visit.");
            return false;
        } else {
            Map<Integer, Integer> need = site.stillNeeded(mcb.mc.Convert.view(mc.level));
            int still = stillShort(item);
            if (still == 0) return false;   // (its last cell was filled meanwhile)
            msg = "out of " + itemName(item) + ": " + still + " more needed. Put them in a supply container (or your inventory), then /mcbc resume.";
            if (setup.unwatched()) { restockNeed = need; restockCount = still; restockItem = item; }
        }
        mc.execute(() -> pause(msg));
        // the pause takes effect at the next tick: tick until the owner resumes (the bot does nothing meanwhile)
        client.releaseKeys();
        client.holdAttack(false);
        waitResumed();
        return !doWithout.contains(item);
    }

    /** How many of the item the cells left still take. */
    private int stillShort(int item) {
        int still = site.stillNeeded(mcb.mc.Convert.view(mc.level)).getOrDefault(item, 0);
        if (still == 0 && toolFor(item) != 0 && site.toolCells(mcb.mc.Convert.view(mc.level))[toolFor(item)] > 0) still = 1;   // (a hoe or shovel worn out: no cell asks for it by itself)
        return still;
    }

    /** Bot thread, after {@link #pause} was asked for: ticks until the build runs again. */
    private void waitResumed() {
        long t0 = System.currentTimeMillis();
        while (true) {
            builder.idle(1);
            if (state == State.RUNNING && System.currentTimeMillis() - t0 > 200) { takeNewChests(); return; }
        }
    }

    /** How often the build has had more temporary blocks fetched. */
    volatile int looseFetches;
    static final int LOOSE_FETCHES = 4, MORE_TEMP_FROM = 256;
    /** Whether temporary blocks are fetched: not from a place the bot has no safe way down from ({@code cutOff}); it builds on without them there, as before. */
    static boolean moreTemp(boolean cutOff, int left, int fetches) { return !cutOff && left >= MORE_TEMP_FROM && fetches < LOOSE_FETCHES; }
    private static final boolean MORE_TEMP = !"off".equals(System.getProperty("mcbc.moreTemp"));

    private static int toolFor(int item) { String n = mcb.build.ItemInfo.name(item); return n.endsWith("_hoe") ? 4 : n.endsWith("_shovel") ? 3 : 0; }

    static String itemName(int it) { return new ItemStack(mcb.mc.BlockFacts.item(it)).getHoverName().getString(); }

    // ------------------------------------------------------------------ status
    String status() {
        StringBuilder sb = new StringBuilder();
        sb.append(name).append(": ").append(state == State.PAUSED ? "PAUSED (" + pauseReason + ")" : state.toString().toLowerCase()).append(", ").append(phase);
        if (builder != null) sb.append(" / ").append(ModView.phase(builder)).append("; placed ").append(builder.placed).append(", broken ").append(builder.broken)
            .append(", scaffolding standing ").append(ModView.scaffold(builder));
        if (client != null) {
            sb.append("; ticks ").append(client.realTicks).append(" (bot ").append(client.ticks).append(", turn-first ").append(client.settleTicks).append(", waiting for the server ").append(client.ackWaitTicks).append(")");
            if (builder != null && builder.placed > 0) sb.append(", ").append(String.format(java.util.Locale.ROOT, "%.1f", client.realTicks / (double) builder.placed)).append(" ticks a block");
            sb.append("; clicks dropped ").append(client.droppedClicks).append(", setbacks ").append(setbacks).append(", rejected by the server ").append(rejected).append(", late ticks ").append(lateTicks);
        }
        sb.append("; timer ").append(Compat.timerState());
        return sb.toString();
    }

    String statsLine() {
        long wall = (endMs > 0 ? endMs : System.currentTimeMillis()) - startMs;
        return "name=" + name + " origin=" + ox + "," + oy + "," + oz + " status=" + (builder == null ? phase : builder.status)
            + " pass=" + (result == null ? "n/a" : result.pass) + " failedSections=" + (result == null ? -1 : result.failedSections) + " sections=" + (result == null ? -1 : result.sections)
            + " missing=" + (result == null ? -1 : result.missing) + " wrong=" + (result == null ? -1 : result.wrong) + " leftover=" + (result == null ? -1 : result.leftover)
            + " placed=" + (builder == null ? 0 : builder.placed) + " broken=" + (builder == null ? 0 : builder.broken) + " refusedBreaks=" + (builder == null ? 0 : builder.refusedBreaks) + " fallBreaksRefused=" + (builder == null ? 0 : builder.fallBreaksRefused)
            + " realTicks=" + (client == null ? 0 : client.realTicks) + " botTicks=" + (client == null ? 0 : client.ticks)
            + " settleTicks=" + (client == null ? 0 : client.settleTicks) + " ackWaitTicks=" + (client == null ? 0 : client.ackWaitTicks)
            + " droppedClicks=" + (client == null ? 0 : client.droppedClicks) + " breakHolds=" + (client == null ? 0 : client.breakHolds) + " uses=" + (client == null ? 0 : client.uses)
            + " setbacks=" + setbacks + " rejected=" + rejected + " edgeGuards=" + edgeGuards + " lateTicks=" + lateTicks + " thinkMs=" + (client == null ? 0 : client.thinkNanos / 1_000_000)
            + " deaths=" + deaths + " wallMs=" + wall + " timer=" + timerAtStart + " notCleared=" + notCleared.size() + " scaffoldLeft=" + (builder == null ? 0 : ModView.scaffold(builder))
            + (builder == null ? "" : " " + ModView.supplyStats(builder))
            + " end=\"" + endText + "\"";
    }
}
