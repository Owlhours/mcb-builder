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
    final String name;
    /** The whole target (what the result is judged against), and what the build works from: less what it leaves out ({@link LeftOut}). */
    final Target target;
    Target wanted;
    /** The cells the builder's grid wants: {@link LeftOut#gridIds}. */
    private char[] gridIds;
    final int ox, oy, oz;
    // the grid (the bot's whole site), inclusive bounds
    final int gx0, gz0, gx1, gz1, gy1;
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
    int wetTicks, swamAt, dryTicks;
    Site site;
    Grid grid;
    Thread thread;
    volatile String phase = "not started", pauseReason;
    volatile boolean finished;
    boolean late;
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
    /** What whoever started it asks of it. */
    final BuildSetup setup;

    static final class Container {
        BlockPos pos, other;
        int ax, ay, az;
        double px, py, pz;
        boolean reachable;
    }

    // ------------------------------------------------------------------ layout (game thread)
    private static final boolean GRASS_DIRT = mcb.bot.Sw.env("MCB_GRASSDIRT") != null, TOOL_WORK = mcb.bot.Sw.env("MCB_TOOLWORK") != null,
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
        this.supplies = new ArrayList<>(supplies);
        this.dimension = mc.level.dimension();
        this.startLevel = mc.level;
        this.target = wanted = new Target(schem);
        gridIds = target.ids;
        this.ox = ox; this.oy = oy; this.oz = oz;
        ClientLevel level = mc.level;
        int x0 = ox, z0 = oz, x1 = ox + target.sx - 1, z1 = oz + target.sz - 1;
        String problem = null;
        for (BlockPos p : supplies) {
            Container c = new Container();
            c.pos = p;
            BlockState s = level.getBlockState(p);
            if (s.getBlock() instanceof ChestBlock && s.getValue(ChestBlock.TYPE) != ChestType.SINGLE) c.other = p.relative(ChestBlock.getConnectedDirection(s));
            containers.add(c);
            x0 = Math.min(x0, p.getX() - 2); z0 = Math.min(z0, p.getZ() - 2); x1 = Math.max(x1, p.getX() + 2); z1 = Math.max(z1, p.getZ() + 2);
            if (c.other != null) { x0 = Math.min(x0, c.other.getX() - 2); z0 = Math.min(z0, c.other.getZ() - 2); x1 = Math.max(x1, c.other.getX() + 2); z1 = Math.max(z1, c.other.getZ() + 2); }
            if (p.getY() < oy - 1 || p.getY() > oy + target.sy + 4) problem = "the chest at " + p.getX() + " " + p.getY() + " " + p.getZ() + " is " + (p.getY() < oy ? (oy - p.getY()) + " blocks lower" : (p.getY() - oy) + " blocks higher") + " than the bottom of the build. The build starts at the height you're standing at: stand level with the chest and try again, or move the chest.";
        }
        int m = 6;
        gx0 = x0 - m; gz0 = z0 - m; gx1 = x1 + m; gz1 = z1 + m;
        int top = Math.min(8, level.getMaxY() - (oy + target.sy));
        gy1 = oy - 1 + target.sy + 1 + Math.max(0, top) - 1;
        if (oy - 1 < level.getMinY() || oy + target.sy + 2 > level.getMaxY()) problem = "the build does not fit between the bottom and the top of the world here";
        long vol = (long) (gx1 - gx0 + 1) * (gz1 - gz0 + 1) * (gy1 - oy + 2);
        if (vol > 60_000_000L) problem = "the site is too large (" + vol + " cells)";
        for (Container c : containers) {
            findAccess(level, c);
            if (!c.reachable && problem == null) { problem = Blocked.message(level, c.pos, c.other); unreachable = c; }
        }
        layoutProblem = problem;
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
            double ex = s.getX() + 0.5, ey = s.getY() + 1.62, ez = s.getZ() + 0.5;
            double nx = Math.max(b.getX(), Math.min(b.getX() + 1, ex)), ny = Math.max(b.getY(), Math.min(b.getY() + 1, ey)), nz = Math.max(b.getZ(), Math.min(b.getZ() + 1, ez));
            double dist = Math.sqrt((ex - nx) * (ex - nx) + (ey - ny) * (ey - ny) + (ez - nz) * (ez - nz));
            if (dist > 4.2) continue;
            double score = dist + (Math.abs(dx) + Math.abs(dz) > 1 ? 0.3 : 0) + (s.getY() != oy ? 0.2 : 0);
            if (score < best) {
                best = score;
                c.ax = s.getX(); c.ay = s.getY(); c.az = s.getZ();
                c.px = b.getX() + 0.5; c.py = b.getY() + 0.45; c.pz = b.getZ() + 0.5; c.reachable = true;
            }
        }
    }

    private static boolean standable(ClientLevel level, BlockPos s) {
        BlockState feet = level.getBlockState(s), head = level.getBlockState(s.above()), floor = level.getBlockState(s.below());
        return feet.getCollisionShape(level, s).isEmpty() && head.getCollisionShape(level, s.above()).isEmpty()
            && floor.isFaceSturdy(level, s.below(), Direction.UP) && feet.getFluidState().isEmpty();
    }

    boolean running() { return state == State.RUNNING; }

    String boxText() {
        return "(" + ox + " " + oy + " " + oz + ") to (" + (ox + target.sx - 1) + " " + (oy + target.sy - 1) + " " + (oz + target.sz - 1) + "), " + target.sx + " x " + target.sy + " x " + target.sz;
    }
    String siteText() {
        return "(" + gx0 + " " + (oy - 1) + " " + gz0 + ") to (" + gx1 + " " + gy1 + " " + gz1 + ")";
    }

    /** The supply containers hold some of the item as far as this client knows, or are filled with it at the start. */
    private boolean supplied(int item) {
        if (containers.isEmpty()) return false;
        return setup.autoFill() && AutoFill.allowed(mc) || SupplyStock.stock().count(mcb.mc.BlockFacts.item(item)) > 0;
    }

    /** What the build leaves out, the box as it is now: {@code had} says which items the player has any of. */
    private LeftOut leftOut(net.minecraft.world.level.Level level, java.util.function.IntPredicate had) {
        return LeftOut.of(work(level), new Site(target, ox, oy, oz, null).snapshot(mcb.mc.Convert.view(level)), had, new mcb.mc.GameSurvival(level));
    }

    /** What a build that takes dirt there ({@link BuildSetup#grassDirt}) is built from: {@code t} with dirt for the grass that turns to dirt anyway (MCB_GRASSDIRT). */
    static Target work(Target t, char[] now) { return GRASS_DIRT ? t.withDirtForCoveredGrass(now) : t; }
    /** With what stands there now: grass already in such a cell stays. */
    Target work(net.minecraft.world.level.Level level) { return setup.grassDirt() ? work(target, new Site(target, ox, oy, oz, null).snapshot(mcb.mc.Convert.view(level))) : target; }

    Preview.Plan plan() { return plan(this::supplied); }

    /** What is in the box now that the target does not want: count, and those too hard to break by hand; and what the build
     *  needs, less what it leaves out ({@code stored}: which items the player has somewhere, besides those carried). */
    Preview.Plan plan(java.util.function.IntPredicate stored) {
        ClientLevel level = mc.level;
        Preview.Plan p = new Preview.Plan();
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        Map<Integer, Integer> carried = carried();
        LeftOut out = leftOut(level, it -> carried.containsKey(it) || stored.test(it));
        p.leftOut = out.text(Job::itemName);
        int i = 0;
        for (int y = 0; y < target.sy; y++) for (int z = 0; z < target.sz; z++) for (int x = 0; x < target.sx; x++, i++) {
            q.set(ox + x, oy + y, oz + z);
            if (!LocalClient.loaded(level, q.getX(), q.getZ())) { p.unloaded++; continue; }
            BlockState s = level.getBlockState(q);
            int w = Block.getId(s), t = out.gridIds()[i];
            if (StateInfo.air[w]) continue;
            if (t != 0 && (Judge.rightCell(t, w) || StateInfo.loose[w] == StateInfo.loose[t])) { if (Judge.rightCell(t, w)) p.alreadyRight++; continue; }
            if (!s.getFluidState().isEmpty() && s.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) { p.fluids.add(q.immutable()); continue; }
            if (isContainerBlock(q)) { p.containersInBox++; continue; }
            if (t != 0 && StateInfo.workBase(w, StateInfo.workTool[t])) continue;   // (the tool is used on what is there)
            int bt = breakTicks(w);
            if (bt < 0 || bt > Config.maxClearTicks) p.tooHard.add(q.immutable());
            else p.toBreak.add(q.immutable());
        }
        // what the build still needs, against what the player carries (the containers are read at the start)
        Site site = new Site(out.target, ox, oy, oz, null);
        Map<Integer, Integer> need = site.stillNeeded(mcb.mc.Convert.view(level));
        p.toolCells = site.toolCells(mcb.mc.Convert.view(level));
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

    void pause(String why) {
        if (state != State.RUNNING) return;
        state = State.PAUSED;
        pauseReason = why;
        resumeAsked = false;
        restoreInput();
        if (!Safety.CHAT.equals(why)) Driver.say("paused: " + why + ". You have control. /mcbc resume to go on, /mcbc stop to end.");
        else McbcMod.event("paused: " + why);
    }

    void resume() {
        if (state != State.PAUSED) return;
        resumeAsked = true;
    }

    private void doResume() {
        resumeAsked = false;
        wetTicks = swamAt = 0;
        setbackTimes.clear();   // (the owner looked and said go on: the count starts again)
        lastHealth = mc.player.getHealth();
        appliedYaw = Float.NaN;
        installInput();
        state = State.RUNNING;
        if (!Safety.CHAT.equals(pauseReason)) Driver.say("resumed");
        pauseReason = null;
    }

    void stop(String why) {
        if (state == State.DONE) return;
        McbcMod.event("stop: " + why);
        if (client != null) client.stopAsked = true;
        if (client != null && thread != null && thread.isAlive()) {
            if (!late) client.giveTurn();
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
            else return;
        }
        if (state != State.RUNNING) return;
        // the owner turned the view (the mouse)
        if (Config.pauseOnOwnerInput && !Float.isNaN(appliedYaw) && !serverMoved && (mc.player.getYRot() != appliedYaw || mc.player.getXRot() != appliedPitch)) { pause("you turned the view"); return; }
        serverMoved = false;
        String why = Safety.check(mc, this);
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
    private void afterDeath() {
        if (!waitingAfterDeath) {
            waitingAfterDeath = true;
            deaths++;
            ticksSinceRespawn = 0;
            dropsNow = new mcb.game.GameTimers.Drops(GameTime.CLOCK);
            if (client != null) {
                client.stopAsked = true;
                if (thread != null && thread.isAlive()) {
                    if (!late) client.giveTurn();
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
        boolean go = resumeAsked;
        if (!go && Config.autoResumeAfterDeath && ticksSinceRespawn > 40) {
            lastHealth = mc.player.getHealth();
            go = Safety.check(mc, this) == null;
        }
        if (!go) return;
        resumeAsked = false;
        Job next = new Job(mc, name, schem, ox, oy, oz, supplies, setup);
        if (next.layoutProblem != null) { if (next.unreachable != null) Blocked.show(mc, next.unreachable.pos, next.unreachable.other); Driver.say("cannot start again: " + next.layoutProblem); return; }
        if (next.plan().unloadedChunks > 0) { Driver.say("cannot start again yet: parts of the site are not loaded; come closer, then /mcbc resume"); return; }
        next.deaths = deaths;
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
        int nx = x1 - x0 + 1, nz = z1 - z0 + 1, ny = gy1 - (oy - 1) + 1;
        int stone = Block.getId(Blocks.STONE.defaultBlockState());
        Grid gr = new Grid(ox, oy, oz, target.sx, target.sy, target.sz, gridIds, x0, z0, nx, nz, ny, Block.getId(Blocks.GRASS_BLOCK.defaultBlockState()), false);
        gr.outside = (x, y, z) -> {
            if (!LocalClient.loaded(level, x, z)) return stone;
            int id = Block.getId(level.getBlockState(new BlockPos(x, y, z)));
            return StateInfo.air[id] ? 0 : id;
        };
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int y = oy - 1; y <= gy1; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) {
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
            site = new Site(wanted, ox, oy, oz, have);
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
            if (loose < setup.tempLeast()) shortList.add((setup.tempLeast() - loose) + " " + itemName(site.scaffoldItem) + " (temporary blocks: any of moss, dirt, netherrack, cobblestone ... the build does not use)");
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
        if (diedAt != null && reader != null || out.cells > 0 || gridIds != target.ids) {
            // (the reader moved about on a grid of its own, or the grid still wants the cells left out: read afresh)
            grid = readGrid(level, 0);
            client.clearChanges();
            client.takeLoadedChunks();
        }
        if (!shortList.isEmpty()) {
            endText = "not started: short of " + String.join(", ", shortList) + ". Put them in your inventory or a supply container, then /mcbc build again.";
            phase = "short of materials";
            return;
        }
        if (out.cells > 0) Driver.say("left out of the build: " + out.text(Job::itemName));

        builder = new Builder(client, grid, site, oracle, Rules.client(Config.maxFall16));
        builder.maxTicks = Long.MAX_VALUE;
        addFoods(builder.foods);   // (MCB_EAT, on by default) what the bot may eat from its inventory
        builder.shortage = item -> askFor(item);
        builder.verbose = Boolean.getBoolean("mcbc.verbose");
        builder.grassDirtHere = setup.grassDirt();
        setup.builder().accept(builder);

        // what is in the box and not wanted there: out first
        phase = "clearing the box";
        java.util.function.IntPredicate unwanted = i -> {
            int w = grid.cur[i];
            int bt = breakTicks(w);
            if (bt < 0 || bt > Config.maxClearTicks) return false;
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
        if (!notCleared.isEmpty()) Driver.say(notCleared.size() + " blocks in the box could not be cleared (first at " + notCleared.get(0)[0] + " " + notCleared.get(0)[1] + " " + notCleared.get(0)[2] + ")" + clearedKinds() + "; the build goes round them");

        phase = "building";
        builder.run();
        phase = "finished: " + builder.status;
        // (judge parity 12-12) the layer above the box, as the survival harness gives it; none above the build height
        result = Judge.judge(target, site.snapshot(mcb.mc.Convert.view(level)), new mcb.mc.GameSurvival(level),
            level.isOutsideBuildHeight(site.oy + target.sy) ? null : site.aboveLayer(mcb.mc.Convert.view(level)));
        // (BuildSetup.strict) every cell right, not 3 % per section; the section count stays the judge's, for reference
        if (setup.strict()) result.pass = result.passStrict;
        endText = name + ": " + builder.status + " - " + (result.pass ? "PASS" : "FAIL") + " (" + result.failedSections + " of " + result.sections + " sections fail; missing " + result.missing + ", wrong " + result.wrong + ", left behind " + result.leftover + "); "
            + builder.placed + " placed, " + client.realTicks + " ticks (" + String.format(java.util.Locale.ROOT, "%.1f", client.realTicks / Math.max(1.0, builder.placed)) + " a block), " + setbacks + " setbacks."
            + skippedText() + " /mcbc status for more.";
    }

    /** (MCB_EAT) Every item with food properties, except those that harm or teleport (rotten flesh, spider eye,
     *  poisonous potato, pufferfish, raw chicken, chorus fruit, suspicious stew) and the enchanted golden apple. */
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

    private void addPlaceholders(Site s) {
        for (Container c : containers) {
            Site.Stock st = new Site.Stock(mcb.build.ItemInfo.AIR, 0, c.pos.getX(), c.pos.getY(), c.pos.getZ(), 0);
            st.ax = c.ax; st.ay = c.ay; st.az = c.az; st.px = c.px; st.py = c.py; st.pz = c.pz;
            s.stock.add(st);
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
    private boolean askFor(int item) {
        // first look again: the bot's picture of the containers comes from reading them and from what it took since,
        // and a container read wrong once (a slot looked empty) must not stop the build. The planner reads them again
        // itself after a true answer.
        if (!site.stock.isEmpty() && !containers.isEmpty() && !mcb.bot.ModView.stranded(builder)) {
            phase = "reading the supply containers again";
            builder.survey();
            phase = "building";
            for (Site.Stock s : site.stock) if (s.item == item && s.count > 0) { McbcMod.event("the containers had more " + itemName(item) + " than the bot knew of"); return true; }
        }
        String msg;
        if (item == mcb.bot.ModView.looseItem(builder)) {
            // no pause: nobody may be there to answer, and the build can go on without them (what can only be reached
            // with temporary blocks is skipped and listed at the end); blocks put in a container later are taken at the
            // next visit
            boolean cutOff = mcb.bot.ModView.stranded(builder);
            McbcMod.event("out of temporary blocks (" + itemName(item) + " and every other kind it can use: moss, dirt, coarse dirt, netherrack, cobblestone, ... that the build does not use)"
                + (cutOff ? ", and no safe way down to the supply containers without them" : "")
                + ": it goes on without them, and cells it cannot reach from the ground or the build are skipped (listed at the end)."
                + " More in a supply container are taken at its next visit.");
            return false;
        } else {
            Map<Integer, Integer> need = site.stillNeeded(mcb.mc.Convert.view(mc.level));
            int still = need.getOrDefault(item, 0);
            msg = "out of " + itemName(item) + ": " + still + " more needed. Put them in a supply container (or your inventory), then /mcbc resume.";
        }
        mc.execute(() -> pause(msg));
        // the pause takes effect at the next tick: tick until the owner resumes (the bot does nothing meanwhile)
        client.releaseKeys();
        client.holdAttack(false);
        long t0 = System.currentTimeMillis();
        while (true) {
            builder.idle(1);
            if (state == State.RUNNING && System.currentTimeMillis() - t0 > 200) return true;
        }
    }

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
