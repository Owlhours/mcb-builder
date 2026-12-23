package mcbc.tactical.ops;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.pathing.goals.Goal;
import baritone.api.process.IBuilderProcess;
import baritone.api.utils.input.Input;
import baritone.api.schematic.ISchematic;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalNear;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The few Baritone calls the area tasks need. Baritone is a compile-only dependency, so only touch this class after
 * {@link #available()} said yes; nothing else in the tasks names a Baritone type.
 */
final class Bari {
    private Bari() {
    }

    static boolean available() {
        return mcbc.Baritones.present();
    }

    private static IBaritone b() {
        return BaritoneAPI.getProvider().getPrimaryBaritone();
    }

    static void build(String name, ISchematic schematic, Vec3i origin) {
        b().getBuilderProcess().build(name, fenced(schematic, origin), origin);
    }

    /**
     * The schematic as the running task's {@link AreaFence} wants Baritone to see it (unchanged when no fence is up).
     * Baritone asks the schematic about every cell its paths touch, also far outside the schematic's own size; each
     * cell the fence protects is answered "in the schematic and already right", and breaking an already-right block
     * costs {@link SettingsSnapshot#fence breakCorrectBlockPenaltyMultiplier}, which the fence sets past Baritone's
     * "impossible". So no path digs through a protected cell, and the builder never treats one as work. Cells the
     * fence allows get the task's own answer.
     */
    static ISchematic fenced(ISchematic schematic, Vec3i origin) {
        AreaFence fence = AreaFence.active();
        if (fence == null) return schematic;
        // Building: dig only where the fence says (the schematic wrapper prices the rest out).
        Settings s = BaritoneAPI.getSettings();
        s.allowBreak.value = true;
        s.allowBreakAnyway.value = new ArrayList<>();
        int ox = origin.getX(), oy = origin.getY(), oz = origin.getZ();
        return new ISchematic() {
            @Override
            public boolean inSchematic(int x, int y, int z, BlockState current) {
                if (guarded(x, y, z, current)) return true;
                return schematic.inSchematic(x, y, z, current);
            }

            @Override
            public BlockState desiredState(int x, int y, int z, BlockState current, List<BlockState> approxPlaceable) {
                if (guarded(x, y, z, current)) return current;
                return schematic.desiredState(x, y, z, current, approxPlaceable);
            }

            /**
             * Only a solid thing needs guarding: air, plants, water and the like are never broken to get anywhere,
             * and calling them "already right" would make every scaffold block placed into them cost the
             * wrong-placement penalty, which slows Baritone's path search until it times out.
             */
            private boolean guarded(int x, int y, int z, BlockState current) {
                return !current.canBeReplaced() && !fence.mayBreak(ox + x, oy + y, oz + z, current);
            }

            @Override
            public void reset() {
                schematic.reset();
            }

            @Override
            public int widthX() {
                return schematic.widthX();
            }

            @Override
            public int heightY() {
                return schematic.heightY();
            }

            @Override
            public int lengthZ() {
                return schematic.lengthZ();
            }
        };
    }

    /** What a sparse build wants at an absolute position, given what is there now; null leaves the position alone. */
    @FunctionalInterface
    interface Want {
        BlockState at(int x, int y, int z, BlockState current);
    }

    /** Build only the positions {@code want} cares about, inside the inclusive box min..max. */
    static void buildSparse(String name, BlockPos min, BlockPos max, Want want) {
        build(name, new Sparse(min, max, want), min);
    }

    private static final class Sparse implements ISchematic {
        private final BlockPos min;
        private final int w, h, l;
        private final Want want;

        Sparse(BlockPos min, BlockPos max, Want want) {
            this.min = min;
            this.w = max.getX() - min.getX() + 1;
            this.h = max.getY() - min.getY() + 1;
            this.l = max.getZ() - min.getZ() + 1;
            this.want = want;
        }

        @Override
        public boolean inSchematic(int x, int y, int z, BlockState current) {
            return x >= 0 && x < w && y >= 0 && y < h && z >= 0 && z < l
                && want.at(min.getX() + x, min.getY() + y, min.getZ() + z, current) != null;
        }

        @Override
        public BlockState desiredState(int x, int y, int z, BlockState current, List<BlockState> approxPlaceable) {
            BlockState state = want.at(min.getX() + x, min.getY() + y, min.getZ() + z, current);
            return state != null ? state : current;
        }

        @Override
        public int widthX() {
            return w;
        }

        @Override
        public int heightY() {
            return h;
        }

        @Override
        public int lengthZ() {
            return l;
        }
    }

    /** The Baritone settings the tasks change, as they are now (test hooks: proves they come back). */
    static java.util.Map<String, Object> settingsNow() {
        Settings s = BaritoneAPI.getSettings();
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("allowBreak", s.allowBreak.value);
        m.put("allowPlace", s.allowPlace.value);
        m.put("allowInventory", s.allowInventory.value);
        m.put("allowBreakAnyway", s.allowBreakAnyway.value.size());
        m.put("breakCorrectBlockPenaltyMultiplier", s.breakCorrectBlockPenaltyMultiplier.value);
        m.put("buildInLayers", s.buildInLayers.value);
        m.put("acceptableThrowawayItems", s.acceptableThrowawayItems.value.size());
        return m;
    }

    static boolean builderActive() {
        return b().getBuilderProcess().isActive();
    }

    static boolean builderPaused() {
        IBuilderProcess builder = b().getBuilderProcess();
        return builder.isActive() && builder.isPaused();
    }

    private static void walkTo(Goal goal) {
        fenceWalk();
        b().getCustomGoalProcess().setGoalAndPath(goal);
    }

    /**
     * Before a plain walk under a fence: plain walks have no schematic to steer them, so they may dig only through the
     * fence's scaffold types (a pillar to climb down), and the fence's break guard keeps even those to its cells.
     * A walk that would need more fails, and the task reports it. Walk-only settings stay as they are.
     */
    static void fenceWalk() {
        AreaFence fence = AreaFence.active();
        Settings s = BaritoneAPI.getSettings();
        if (fence == null || !s.allowBreak.value) return;
        s.allowBreak.value = false;
        s.allowBreakAnyway.value = new ArrayList<>(fence.walkBreakable());
    }

    /** Walk until within {@code range} blocks of {@code pos}. */
    static void walkNear(BlockPos pos, int range) {
        walkTo(new GoalNear(pos, range));
    }

    /**
     * Walk to an item on the ground, close enough to pick it up. An item resting on farmland or a slab sits inside
     * that block's cell, so aim half a block higher for where feet can go.
     */
    static void walkToItem(net.minecraft.world.entity.item.ItemEntity item) {
        walkNear(BlockPos.containing(item.getX(), item.getY() + 0.5, item.getZ()), 1);
    }

    /** Walk until standing with feet in {@code pos}. */
    static void walkInto(BlockPos pos) {
        walkTo(new GoalBlock(pos));
    }

    /** Whether the custom-goal process still has a goal (it drops it on arrival and on a failed path). */
    static boolean walking() {
        return b().getCustomGoalProcess().isActive();
    }

    static boolean pathing() {
        return b().getPathingBehavior().isPathing();
    }

    /** The blocks of the items Baritone may currently scaffold with. */
    static List<Block> throwawayBlocks() {
        List<Block> blocks = new ArrayList<>();
        for (Item item : BaritoneAPI.getSettings().acceptableThrowawayItems.value) blocks.add(Block.byItem(item));
        return blocks;
    }

    /**
     * Hold or release left click through Baritone's input override. Vanilla cancels a client-side block break on every
     * tick the attack key is up; Baritone's break helper is built to survive that, so manual mining goes through it.
     * The break targets whatever the player's own look ray hits.
     */
    static void leftClick(boolean down) {
        b().getInputOverrideHandler().setInputForceState(Input.CLICK_LEFT, down);
    }

    /** Cancel every Baritone process and release every key Baritone holds. Safe to call repeatedly. */
    static void cancel() {
        IBaritone baritone = b();
        baritone.getPathingBehavior().cancelEverything();
        baritone.getInputOverrideHandler().clearAllKeys();
    }

    /**
     * Baritone settings a task changes for its run; {@link #restore} puts the user's values back. Start from
     * {@link #take()} (the shared task defaults), adjust with the chained methods, and restore when done or paused.
     */
    static final class SettingsSnapshot {
        private final boolean allowInventory, buildIgnoreExisting, allowPlace, allowBreak, buildInLayers, layerOrder;
        private final int layerHeight, startAtLayer;
        private final List<Item> throwaway;
        private final List<Block> breakAnyway;
        private final double breakCorrectPenalty;
        private AreaFence fence;

        private SettingsSnapshot() {
            Settings s = BaritoneAPI.getSettings();
            allowInventory = s.allowInventory.value;
            buildIgnoreExisting = s.buildIgnoreExisting.value;
            allowPlace = s.allowPlace.value;
            allowBreak = s.allowBreak.value;
            buildInLayers = s.buildInLayers.value;
            layerOrder = s.layerOrder.value;
            layerHeight = s.layerHeight.value;
            startAtLayer = s.startAtLayer.value;
            throwaway = new ArrayList<>(s.acceptableThrowawayItems.value);
            breakAnyway = new ArrayList<>(s.allowBreakAnyway.value);
            breakCorrectPenalty = s.breakCorrectBlockPenaltyMultiplier.value;
        }

        /** Snapshot the user's settings without changing any (for tasks that run on the user's own settings). */
        static SettingsSnapshot untouched() {
            return new SettingsSnapshot();
        }

        /** Snapshot the user's settings and apply the task defaults. */
        static SettingsSnapshot take() {
            SettingsSnapshot snap = new SettingsSnapshot();
            Settings s = BaritoneAPI.getSettings();
            // Let the builder move blocks/saplings/tools from the main inventory onto the hotbar as stacks run out.
            s.allowInventory.value = true;
            s.buildIgnoreExisting.value = false;
            s.buildInLayers.value = false;
            s.startAtLayer.value = 0;
            s.allowPlace.value = true;
            s.allowBreak.value = true;
            return snap;
        }

        /** Also let Baritone scaffold with these items, on top of the user's own throwaway list. */
        SettingsSnapshot scaffold(List<Item> items) {
            List<Item> list = new ArrayList<>(throwaway);
            for (Item item : items) if (!list.contains(item)) list.add(item);
            BaritoneAPI.getSettings().acceptableThrowawayItems.value = list;
            return this;
        }

        /**
         * Make breaking a block the schematic already has right (a "keep as is" position) cost so much that Baritone
         * paths around it instead of through it.
         */
        SettingsSnapshot keepCorrectBlocks() {
            BaritoneAPI.getSettings().breakCorrectBlockPenaltyMultiplier.value = 1000d;
            return this;
        }

        /** For plain walking among work done and things the player owns: place nothing, break nothing. */
        SettingsSnapshot walkOnly() {
            BaritoneAPI.getSettings().allowPlace.value = false;
            BaritoneAPI.getSettings().allowBreak.value = false;
            return this;
        }

        /** For filling a volume: one layer at a time from the bottom, so the player never walls itself into a pocket. */
        SettingsSnapshot bottomUp() {
            Settings s = BaritoneAPI.getSettings();
            s.buildInLayers.value = true;
            s.layerOrder.value = false;
            s.layerHeight.value = 1;
            return this;
        }

        /**
         * Keep this run inside {@code min..max} (inclusive), plus the cells {@code also} allows (null: none) and the
         * scaffold recorded in {@code placed}. Call after the other adjustments ({@link #scaffold} decides which block
         * types count as scaffold). {@link #restore} takes the fence down.
         */
        SettingsSnapshot fence(BlockPos min, BlockPos max, java.util.function.BiPredicate<BlockPos, BlockState> also,
                               java.util.Set<Long> placed, List<Block> extraWalkBreakable) {
            List<Block> walk = new ArrayList<>(throwawayBlocks());
            for (Block b : extraWalkBreakable) if (!walk.contains(b)) walk.add(b);
            walk.remove(net.minecraft.world.level.block.Blocks.AIR);
            fence = new AreaFence(min, max, also, placed, walk);
            fence.activate();
            // Past MovementHelper's COST_INF (1e6): breaking a cell the fenced schematic calls "already right" is
            // impossible, not merely expensive.
            BaritoneAPI.getSettings().breakCorrectBlockPenaltyMultiplier.value = 1e7;
            return this;
        }

        void restore() {
            if (fence != null) {
                fence.deactivate();
                fence = null;
            }
            Settings s = BaritoneAPI.getSettings();
            s.allowInventory.value = allowInventory;
            s.buildIgnoreExisting.value = buildIgnoreExisting;
            s.allowPlace.value = allowPlace;
            s.allowBreak.value = allowBreak;
            s.buildInLayers.value = buildInLayers;
            s.layerOrder.value = layerOrder;
            s.layerHeight.value = layerHeight;
            s.startAtLayer.value = startAtLayer;
            s.acceptableThrowawayItems.value = throwaway;
            s.allowBreakAnyway.value = breakAnyway;
            s.breakCorrectBlockPenaltyMultiplier.value = breakCorrectPenalty;
        }
    }
}
