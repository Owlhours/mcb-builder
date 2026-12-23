package mcbc.tactical.ops;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiPredicate;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The cells a running area operation may break: its own box, plus the exceptions a task names (Chop Trees: the logs
 * and natural leaves of the trees it fells), plus scaffold the player placed during the job. Nothing else.
 *
 * <p>Enforced twice. Baritone is steered around everything else (see {@link Bari#fenced}: outside cells are "already
 * right" and breaking those is priced out of every path), and as a last line {@code MultiPlayerGameModeMixin} refuses
 * any client block break outside the fence while it is active, whoever asks for it. The task owns the fence; it is
 * active only while the task runs (not while paused), through {@link Bari.SettingsSnapshot}.</p>
 *
 * <p>No Baritone types here: the mixin calls this class even when Baritone is not installed.</p>
 */
public final class AreaFence {
    private static volatile AreaFence active;
    /** Every break any fence refused since the game started (the per-fence count resets on resume). */
    private static final AtomicInteger TOTAL_REFUSED = new AtomicInteger();

    private final int x0, y0, z0, x1, y1, z1;
    private final BiPredicate<BlockPos, BlockState> also;
    private final Set<Long> placed;
    private final List<Block> walkBreakable;
    private final AtomicInteger refused = new AtomicInteger();
    private volatile BlockPos lastRefused;

    /**
     * @param also          extra cells outside the box that may be broken, judged with their current state; null for none.
     *                      Called from Baritone's path-finding threads: no shared mutable state.
     * @param placed        the task's record of cells it filled itself ({@link #newPlacedSet}); kept across pauses
     * @param walkBreakable block types plain walks may dig through (scaffold, mostly); the fence still decides where
     */
    AreaFence(BlockPos min, BlockPos max, BiPredicate<BlockPos, BlockState> also, Set<Long> placed, List<Block> walkBreakable) {
        x0 = min.getX(); y0 = min.getY(); z0 = min.getZ();
        x1 = max.getX(); y1 = max.getY(); z1 = max.getZ();
        this.also = also;
        this.placed = placed;
        this.walkBreakable = List.copyOf(walkBreakable);
    }

    static Set<Long> newPlacedSet() {
        return ConcurrentHashMap.newKeySet();
    }

    static AreaFence active() {
        return active;
    }

    void activate() {
        active = this;
    }

    void deactivate() {
        if (active == this) active = null;
    }

    List<Block> walkBreakable() {
        return walkBreakable;
    }

    boolean inside(int x, int y, int z) {
        return x >= x0 && x <= x1 && y >= y0 && y <= y1 && z >= z0 && z <= z1;
    }

    /** Whether this cell may be broken, given what is in it now. */
    boolean mayBreak(int x, int y, int z, BlockState current) {
        if (inside(x, y, z) || placed.contains(BlockPos.asLong(x, y, z))) return true;
        return also != null && also.test(new BlockPos(x, y, z), current);
    }

    /** Client breaks this fence refused so far, and the last such cell (null if none). */
    int refused() {
        return refused.get();
    }

    BlockPos lastRefused() {
        return lastRefused;
    }

    // ---- called from MultiPlayerGameModeMixin (client thread) ------------------------------------------------------

    /** False (and counted) when a fence is active and {@code pos} is outside it. */
    public static boolean allowsBreak(BlockPos pos) {
        AreaFence f = active;
        if (f == null) return true;
        Minecraft mc = Minecraft.getInstance();
        BlockState s = mc.level == null ? null : mc.level.getBlockState(pos);
        if (s == null || s.isAir() || f.mayBreak(pos.getX(), pos.getY(), pos.getZ(), s)) return true;
        if (f.refused.getAndIncrement() < 20) {
            mcbc.tactical.Log.LOG.info("Area fence: refused to break {} at {} (outside the selection)", s.getBlock(), pos.toShortString());
        }
        f.lastRefused = pos.immutable();
        TOTAL_REFUSED.incrementAndGet();
        return false;
    }

    /** A placement the player just made at {@code pos} (it was open before): the task may take it down again. */
    public static void placedBy(BlockPos pos) {
        AreaFence f = active;
        if (f != null) f.placed.add(pos.asLong());
    }

    public static boolean isActive() {
        return active != null;
    }

    /** For the test hooks: whether a fence is up, and what it refused. */
    public static java.util.Map<String, Object> describe() {
        AreaFence f = active;
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("active", f != null);
        m.put("refusedTotal", TOTAL_REFUSED.get());
        if (f != null) {
            m.put("min", List.of(f.x0, f.y0, f.z0));
            m.put("max", List.of(f.x1, f.y1, f.z1));
            m.put("refused", f.refused.get());
            BlockPos last = f.lastRefused;
            m.put("lastRefused", last == null ? null : List.of(last.getX(), last.getY(), last.getZ()));
            m.put("placed", f.placed.size());
        }
        return m;
    }
}
