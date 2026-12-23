package mcbc.tactical.ops;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Build: fill the selected region with the block in the player's hand (or, when the hand holds no block, the
 * first full block on the hotbar).
 *
 * <p>Every empty cell of the box (air, or something a placement replaces, like grass) gets the held block; existing
 * solid blocks are kept, never broken. When the box is all solid already, which is what two clicks on flat ground
 * select, it builds one layer on top of the selection instead (a floor, path or wall base). Baritone's builder walks,
 * climbs and places from the player's inventory, refilling the hotbar as stacks run out. Running out of blocks stops
 * the task with the count placed. Schematic builds are the separate schematic tool's job, not this one.</p>
 */
public final class BuildTask implements AreaTask {
    private static final int STALL_TICKS = 20 * 45;

    private final Set<BlockPos> targets = new HashSet<>();
    private Block block;
    private Item item;
    private BlockPos min, max;
    private State state = State.FAILED;
    private String status = "not started";
    private boolean paused, onTop;
    private int placed, lastPlaced, sinceProgress, ticks;
    private Bari.SettingsSnapshot baritoneSettings;
    /** Scaffold placed during this job: it may come down again even outside the box (nothing else outside may). */
    private final Set<Long> ownScaffold = AreaFence.newPlacedSet();

    public BuildTask() {
    }

    @Override
    public String start(Minecraft mc, BlockPos min, BlockPos max) {
        if (mc.player == null || mc.level == null) return "not in a world";
        if (!Bari.available()) return "Baritone is not installed";
        ItemStack held = mc.player.getMainHandItem();
        if (held.isEmpty() || !(held.getItem() instanceof BlockItem)) {
            // In Tactical View the number keys pick operations, so the player may not have the block in hand:
            // take the first full block on the hotbar.
            ClientLevel level = mc.level;
            int slot = -1;
            for (int i = 0; i < 9 && slot < 0; i++) {
                ItemStack s = mc.player.getInventory().getItem(i);
                if (!s.isEmpty() && s.getItem() instanceof BlockItem bi
                    && Block.isShapeFullBlock(bi.getBlock().defaultBlockState().getCollisionShape(level, BlockPos.ZERO))) slot = i;
            }
            if (slot < 0) return "hold the block to build with (no full block on the hotbar)";
            mc.player.getInventory().setSelectedSlot(slot);
            held = mc.player.getMainHandItem();
        }
        BlockItem blockItem = (BlockItem) held.getItem();
        item = held.getItem();
        block = blockItem.getBlock();
        targets.clear();
        collect(mc.level, min, max);
        onTop = false;
        if (targets.isEmpty()) {
            BlockPos lo = new BlockPos(min.getX(), max.getY() + 1, min.getZ());
            BlockPos hi = new BlockPos(max.getX(), max.getY() + 1, max.getZ());
            collect(mc.level, lo, hi);
            if (targets.isEmpty()) return "nothing to fill: the area and the layer above it are solid";
            min = lo;
            max = hi;
            onTop = true;
        }
        this.min = min;
        this.max = max;
        baritoneSettings = Bari.SettingsSnapshot.take().bottomUp().fence(this.min, this.max, null, ownScaffold, java.util.List.of());
        placed = lastPlaced = countPlaced(mc.level);
        startBuilder();
        paused = false;
        state = State.RUNNING;
        status = "building " + targets.size() + " " + name() + (onTop ? " on top of the area" : "");
        return null;
    }

    private void collect(ClientLevel level, BlockPos lo, BlockPos hi) {
        for (BlockPos p : BlockPos.betweenClosed(lo, hi)) {
            BlockState s = level.getBlockState(p);
            if (s.getBlock() == block || s.isAir() || (s.canBeReplaced() && level.getFluidState(p).isEmpty())) {
                targets.add(p.immutable());
            }
        }
    }

    private void startBuilder() {
        Set<BlockPos> want = Set.copyOf(targets);
        BlockState desired = block.defaultBlockState();
        Bari.buildSparse("tactical build", min, max, (x, y, z, current) -> want.contains(new BlockPos(x, y, z)) ? desired : null);
        sinceProgress = 0;
    }

    private int countPlaced(ClientLevel level) {
        int n = 0;
        for (BlockPos p : targets) if (level.getBlockState(p).getBlock() == block) n++;
        return n;
    }

    private String name() {
        return block.getName().getString();
    }

    @Override
    public State tick(Minecraft mc) {
        if (state != State.RUNNING) return state;
        if (mc.player == null || mc.level == null) return end(mc, State.FAILED, "left the world");
        if (paused) {
            paused = false;
            baritoneSettings = Bari.SettingsSnapshot.take().bottomUp().fence(this.min, this.max, null, ownScaffold, java.util.List.of());
            startBuilder();
        }
        ticks++;
        sinceProgress++;
        if (ticks % 10 == 0) {
            placed = countPlaced(mc.level);
            if (placed > lastPlaced) {
                lastPlaced = placed;
                sinceProgress = 0;
            }
            int have = Hands.count(mc.player, s -> s.getItem() == item);
            status = "placed " + placed + " / " + targets.size() + " " + name()
                + (have < targets.size() - placed ? " (carrying only " + have + ")" : "");
        }
        boolean finished = !Bari.builderActive();
        boolean stuck = Bari.builderPaused() || sinceProgress > STALL_TICKS;
        if (finished || stuck) {
            placed = countPlaced(mc.level);
            if (placed >= targets.size()) return end(mc, State.DONE, "built " + placed + " " + name() + (onTop ? " on top of the area" : ""));
            int have = Hands.count(mc.player, s -> s.getItem() == item);
            String why = have == 0 ? "out of " + name() : "could not reach " + (targets.size() - placed) + " cells";
            return end(mc, State.FAILED, why + ": placed " + placed + " / " + targets.size());
        }
        return state;
    }

    private State end(Minecraft mc, State result, String why) {
        release(mc);
        state = result;
        status = why;
        return state;
    }

    private void release(Minecraft mc) {
        Hands.stopMining(mc);
        if (Bari.available()) {
            Bari.cancel();
            if (baritoneSettings != null) {
                baritoneSettings.restore();
                baritoneSettings = null;
            }
        }
    }

    /** Releases everything. A later {@link #tick} carries on (the runner's resume). */
    @Override
    public void stop(Minecraft mc) {
        release(mc);
        if (state == State.RUNNING && !paused) {
            paused = true;
            status = "paused: " + status;
        }
    }

    @Override
    public String status() {
        return status;
    }

    @Override
    public float progress() {
        if (targets.isEmpty()) return -1;
        return Math.min(1f, placed / (float) targets.size());
    }
}
