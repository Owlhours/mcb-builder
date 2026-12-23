package mcbc.tactical.ops;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.pathing.goals.GoalRunAway;
import baritone.api.process.IBuilderProcess;
import baritone.api.schematic.ISchematic;
import mcbc.tactical.planning.MinePlanPolicy;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Fallable;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

/**
 * Shared engine for the area operations that turn a box of cells into "air" or "solid": Mine, Clear, Dig Path and
 * Flatten. Each subclass says, per cell, what it wants ({@link Want}); this class hands that to Baritone's builder
 * as a schematic whose ignored cells are outside the schematic ({@code inSchematic} false), so Baritone does the
 * walking, tool choice, mining order, scaffolding and hazard avoidance (it will not break a block that would let
 * lava or water in, and it limits falls). Progress and success are judged from the world itself, never from what
 * Baritone says: a job is done only when every wanted cell is in its wanted state.
 *
 * <p>Survival only: no commands. Holes are filled from blocks the player carries (Baritone's own choice of
 * placeable blocks; cobblestone, dirt and other plain full blocks are preferred).</p>
 */
public abstract class BaritoneAreaTask implements AreaTask {
    /** Largest work box this executor scans each check (cells). */
    public static final long MAX_WORK_VOLUME = 65_536;
    private static final int RECOUNT_TICKS = 10;
    private static final int STUCK_TICKS = 20 * 60;
    /** No cell finished for this long: step aside (if standing where a block must go) and restart the builder. */
    private static final int STALL_TICKS = 20 * 15;
    private static final int MAX_STALL_RECOVERIES = 3;
    private static final int MAX_BUILDER_RETRIES = 3;

    protected enum Want { IGNORE, AIR, SOLID }

    private BlockPos workMin;
    private BlockPos workMax;
    private State state = State.RUNNING;
    private String status = "starting";
    private int total = -1;
    private int remaining = -1;
    private int bestRemaining = Integer.MAX_VALUE;
    private int lastImprovementTick;
    private int ticks;
    private int retries;
    private int pausedSince = -1;
    private int stallRecoveries;
    private int escapeUntil = -1;
    private boolean started;
    private String sample;
    /** The user's Baritone settings while this task runs with its own; null when nothing is changed. */
    private Bari.SettingsSnapshot settings;
    /** Scaffold the player placed during this job (kept across pauses): it may come down again even outside. */
    private final java.util.Set<Long> placed = AreaFence.newPlacedSet();

    /** Short noun for the HUD ("Mine"). */
    protected abstract String title();

    /**
     * Choose the work box from the selection (inclusive) and validate it. Return null if fine, else a reason.
     * Call {@link #setWorkBox} from here.
     */
    protected abstract String prepare(Minecraft mc, BlockPos selMin, BlockPos selMax);

    /** What this cell must become. Called with the live state. */
    protected abstract Want want(ClientLevel level, BlockPos pos, BlockState current);

    protected final void setWorkBox(BlockPos min, BlockPos max) {
        workMin = min;
        workMax = max;
    }

    protected final BlockPos workMin() { return workMin; }
    protected final BlockPos workMax() { return workMax; }

    @Override
    public String start(Minecraft mc, BlockPos min, BlockPos max) {
        if (mc.player == null || mc.level == null) return "not in a world";
        if (mc.player.isCreative() || mc.player.isSpectator()) return "switch to survival first (operations use real tools)";
        IBaritone baritone = baritone();
        if (baritone == null) return "Baritone is not installed";
        if (!BaritoneAPI.getSettings().allowBreak.value) return "Baritone's allowBreak setting is off";
        String refused = prepare(mc, min, max);
        if (refused != null) return refused;
        long volume = (long) (workMax.getX() - workMin.getX() + 1) * (workMax.getY() - workMin.getY() + 1)
            * (workMax.getZ() - workMin.getZ() + 1);
        if (volume > MAX_WORK_VOLUME) return String.format(Locale.ROOT, "area too big (%,d blocks; at most %,d)", volume, MAX_WORK_VOLUME);
        if (workMin.getY() < mc.level.getMinY() || workMax.getY() > mc.level.getMaxY()) return "area is outside the build height";
        if (!loaded(mc.level)) return "part of the area is not loaded; move closer";
        state = State.RUNNING;
        ticks = 0;
        retries = 0;
        pausedSince = -1;
        stallRecoveries = 0;
        escapeUntil = -1;
        recount(mc.level);
        if (total < 0) total = remaining;
        bestRemaining = remaining;
        lastImprovementTick = 0;
        if (remaining == 0) {
            state = State.DONE;
            status = "nothing to do: the area is already done";
            return null;
        }
        build(baritone);
        started = true;
        updateStatus();
        return null;
    }

    @Override
    public State tick(Minecraft mc) {
        if (state != State.RUNNING) return state;
        if (mc.player == null || mc.level == null) return fail("left the world");
        if (mc.player.isDeadOrDying()) return fail("you died");
        IBaritone baritone = baritone();
        if (baritone == null) return fail("Baritone is not available");
        ticks++;
        if (ticks % RECOUNT_TICKS == 0) {
            if (!loaded(mc.level)) return fail("part of the area unloaded; move closer and resume");
            recount(mc.level);
            if (remaining < bestRemaining) {
                bestRemaining = remaining;
                lastImprovementTick = ticks;
            }
            updateStatus();
        }
        if (remaining == 0) {
            halt(baritone);
            release();
            state = State.DONE;
            status = done() + " - done";
            return state;
        }
        if (escapeUntil >= 0) {
            // Stepping out of the work (see stall recovery below); then the builder starts over.
            if (ticks < escapeUntil && baritone.getCustomGoalProcess().isActive()) return state;
            escapeUntil = -1;
            halt(baritone);
            build(baritone);
            lastImprovementTick = ticks;
            return state;
        }
        IBuilderProcess builder = baritone.getBuilderProcess();
        if (!builder.isActive()) {
            // Baritone thinks it is finished (or someone cancelled it); the world says there is work left.
            recount(mc.level);
            if (remaining == 0) return tick(mc);
            if (++retries > MAX_BUILDER_RETRIES) return fail(reason(mc.level, "Baritone stopped"));
            build(baritone);
            return state;
        }
        if (builder.isPaused()) {
            // "Unable to do it": nothing reachable right now. Give falling blocks and fluids a moment, then retry.
            if (pausedSince < 0) pausedSince = ticks;
            else if (ticks - pausedSince >= 40) {
                pausedSince = -1;
                if (++retries > MAX_BUILDER_RETRIES) return fail(reason(mc.level, "can't reach the rest"));
                builder.resume();
            }
            return state;
        }
        pausedSince = -1;
        if (ticks - lastImprovementTick > STALL_TICKS) {
            // Baritone can wedge itself, e.g. standing in the very cell it has to fill. Step aside, start over.
            if (++stallRecoveries > MAX_STALL_RECOVERIES) return fail(reason(mc.level, "no progress for 60 s"));
            halt(baritone);
            BlockPos feet = mc.player.blockPosition();
            if (inWork(feet) || inWork(feet.below())) {
                Bari.fenceWalk();
                baritone.getCustomGoalProcess().setGoalAndPath(new GoalRunAway(3, feet));
                escapeUntil = ticks + 100;
            }
            else build(baritone);
            lastImprovementTick = ticks;
        }
        return state;
    }

    @Override
    public void stop(Minecraft mc) {
        if (started) {
            IBaritone baritone = baritone();
            if (baritone != null) halt(baritone);
        }
        started = false;
        release();
    }

    @Override
    public String status() {
        return status;
    }

    @Override
    public float progress() {
        if (total <= 0) return state == State.DONE ? 1 : -1;
        return Math.max(0, Math.min(1, (total - Math.max(remaining, 0)) / (float) total));
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------
    private State fail(String why) {
        state = State.FAILED;
        status = why;
        IBaritone baritone = baritone();
        if (baritone != null && started) halt(baritone);
        started = false;
        release();
        return state;
    }

    private String done() {
        return String.format(Locale.ROOT, "%,d / %,d blocks", Math.max(0, total - Math.max(remaining, 0)), Math.max(total, 0));
    }

    private void updateStatus() {
        status = done();
    }

    private static IBaritone baritone() {
        try {
            return BaritoneAPI.getProvider().getPrimaryBaritone();
        }
        catch (LinkageError | RuntimeException absent) {
            return null;
        }
    }

    private static void halt(IBaritone baritone) {
        baritone.getPathingBehavior().cancelEverything();
        baritone.getInputOverrideHandler().clearAllKeys();
    }

    /**
     * Put this task's fence up (if it is not already): nothing outside the work box is broken, except scaffold the
     * player placed during the job. Taken down with the user's settings by {@link #release}.
     */
    private void fence() {
        if (settings == null) settings = Bari.SettingsSnapshot.untouched().fence(workMin, workMax, null, placed, List.of());
    }

    private void release() {
        if (settings != null) {
            settings.restore();
            settings = null;
        }
    }

    private void build(IBaritone baritone) {
        fence();
        int sx = workMax.getX() - workMin.getX() + 1, sy = workMax.getY() - workMin.getY() + 1, sz = workMax.getZ() - workMin.getZ() + 1;
        BlockPos origin = workMin;
        // Baritone asks from its path-finding threads as well as the client thread: no shared mutable state here.
        ISchematic schematic = new ISchematic() {
            private Want at(int x, int y, int z, BlockState current) {
                // Baritone asks about every cell around the player, not only ones inside the box: outside is "not ours".
                if (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) return Want.IGNORE;
                ClientLevel level = Minecraft.getInstance().level;
                if (level == null) return Want.IGNORE;
                return want(level, new BlockPos(origin.getX() + x, origin.getY() + y, origin.getZ() + z), current);
            }

            @Override
            public boolean inSchematic(int x, int y, int z, BlockState current) {
                return at(x, y, z, current) != Want.IGNORE;
            }

            @Override
            public BlockState desiredState(int x, int y, int z, BlockState current, List<BlockState> placeable) {
                return switch (at(x, y, z, current)) {
                    case AIR -> Blocks.AIR.defaultBlockState();
                    case SOLID -> solid(current) ? current : fill(placeable, current);
                    case IGNORE -> current;
                };
            }

            @Override public int widthX() { return sx; }
            @Override public int heightY() { return sy; }
            @Override public int lengthZ() { return sz; }
        };
        baritone.getBuilderProcess().build("tactical " + title().toLowerCase(Locale.ROOT), Bari.fenced(schematic, origin), origin);
    }

    private static final List<String> PREFERRED_FILL = List.of("minecraft:cobblestone", "minecraft:cobbled_deepslate",
        "minecraft:dirt", "minecraft:netherrack", "minecraft:stone", "minecraft:andesite", "minecraft:diorite",
        "minecraft:granite", "minecraft:deepslate", "minecraft:tuff", "minecraft:blackstone", "minecraft:end_stone");

    /** A plain full block the player carries, or {@code current} (unchanged) when there is none. */
    private static BlockState fill(List<BlockState> placeable, BlockState current) {
        for (String id : PREFERRED_FILL) {
            for (BlockState s : placeable) if (BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString().equals(id)) return s.getBlock().defaultBlockState();
        }
        for (BlockState s : placeable) {
            BlockState d = s.getBlock().defaultBlockState();
            if (!d.hasBlockEntity() && !(d.getBlock() instanceof Fallable) && d.isCollisionShapeFullBlock(Minecraft.getInstance().level, BlockPos.ZERO)) return d;
        }
        return current;
    }

    private boolean inWork(BlockPos p) {
        return p.getX() >= workMin.getX() && p.getX() <= workMax.getX() && p.getY() >= workMin.getY() && p.getY() <= workMax.getY()
            && p.getZ() >= workMin.getZ() && p.getZ() <= workMax.getZ();
    }

    private boolean loaded(ClientLevel level) {
        for (int cx = workMin.getX() >> 4; cx <= workMax.getX() >> 4; cx++) {
            for (int cz = workMin.getZ() >> 4; cz <= workMax.getZ() >> 4; cz++) {
                if (!level.getChunkSource().hasChunk(cx, cz)) return false;
            }
        }
        return true;
    }

    private void recount(ClientLevel level) {
        int left = 0;
        sample = null;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int y = workMax.getY(); y >= workMin.getY(); y--) {
            for (int z = workMin.getZ(); z <= workMax.getZ(); z++) {
                for (int x = workMin.getX(); x <= workMax.getX(); x++) {
                    p.set(x, y, z);
                    BlockState s = level.getBlockState(p);
                    Want w = want(level, p, s);
                    boolean ok = switch (w) {
                        case IGNORE -> true;
                        case AIR -> s.isAir();
                        case SOLID -> solid(s);
                    };
                    if (!ok) {
                        left++;
                        if (sample == null) sample = x + " " + y + " " + z;
                    }
                }
            }
        }
        remaining = left;
    }

    /** Plain-language failure: how much is left and the likely cause near an example cell. */
    private String reason(ClientLevel level, String what) {
        recount(level);
        String why = "";
        if (sample != null) {
            String[] c = sample.split(" ");
            BlockPos at = new BlockPos(Integer.parseInt(c[0]), Integer.parseInt(c[1]), Integer.parseInt(c[2]));
            BlockState s = level.getBlockState(at);
            Want w = want(level, at, s);
            if (w == Want.SOLID && fill(baritoneOrEmptyPlaceable(), Blocks.AIR.defaultBlockState()).isAir()) why = ", no blocks in the hotbar to fill holes";
            else {
                String fluid = fluidNear(level, at);
                if (fluid != null) why = ", " + fluid + " next to it";
            }
            if (why.isEmpty()) why = w == Want.SOLID ? ", found nowhere to stand to fill it without digging outside the selection"
                : ", probably no way to it without breaking blocks outside the selection";
            why += " (e.g. " + BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath() + " at " + sample + ")";
        }
        return String.format(Locale.ROOT, "%s: %,d left%s", what, remaining, why);
    }

    private static List<BlockState> baritoneOrEmptyPlaceable() {
        IBaritone b = baritone();
        return b == null ? List.of() : b.getBuilderProcess().getApproxPlaceable();
    }

    private static String fluidNear(ClientLevel level, BlockPos at) {
        for (Direction d : Direction.values()) {
            FluidState f = level.getFluidState(at.relative(d));
            if (f.is(Fluids.LAVA) || f.is(Fluids.FLOWING_LAVA)) return "lava";
        }
        for (Direction d : Direction.values()) {
            if (!level.getFluidState(at.relative(d)).isEmpty()) return "water";
        }
        return null;
    }

    // ---- cell classification shared by subclasses -----------------------------------------------------------------
    /** Solid enough to walk on: something with a collision box (full block, slab, path...) and no fluid in it. */
    protected static boolean solid(BlockState s) {
        ClientLevel level = Minecraft.getInstance().level;
        return !s.isAir() && s.getFluidState().isEmpty() && level != null && !s.getCollisionShape(level, BlockPos.ZERO).isEmpty();
    }

    /** A water or lava cell: mining cannot remove it (a waterlogged plant can be broken and leaves one behind). */
    protected static boolean fluid(BlockState s) {
        return s.getBlock() instanceof LiquidBlock;
    }

    /**
     * Never broken by any operation: unbreakable blocks, block entities (chests, furnaces, spawners, signs: their
     * contents would spill) and the Mine planner's denylist (portals, budding amethyst, infested stone).
     */
    protected static boolean protectedBlock(ClientLevel level, BlockPos pos, BlockState s) {
        if (s.hasBlockEntity()) return true;
        if (s.getDestroySpeed(level, pos) < 0) return true;
        return MinePlanPolicy.PROTECTED_IDS.contains(BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString());
    }

    /** True when this cell should become air for a "remove what's here" operation. */
    protected static boolean removable(ClientLevel level, BlockPos pos, BlockState s) {
        return !s.isAir() && !fluid(s) && !protectedBlock(level, pos, s);
    }
}
