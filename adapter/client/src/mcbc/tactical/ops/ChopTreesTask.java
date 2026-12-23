package mcbc.tactical.ops;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * Chop Trees: fell every natural tree whose trunk is rooted inside the area, then pick up what dropped and replant
 * a sapling on each stump if one is carried.
 *
 * <p>A tree is a group of connected, same-species, unstripped logs that grows up from a soil block and touches
 * natural (non-persistent) leaves. Player-built log walls have no natural leaves, so they are left alone; so are
 * logs that only connect to a tree rooted outside the area. Baritone's builder does the felling (it walks, climbs,
 * picks the axe and breaks only the listed logs); the pickup and replanting are done here.</p>
 */
public final class ChopTreesTask implements AreaTask {
    private static final Set<String> SOILS = Set.of("grass_block", "dirt", "coarse_dirt", "rooted_dirt", "podzol",
        "mycelium", "moss_block", "pale_moss_block", "mud", "muddy_mangrove_roots", "farmland", "dirt_path");
    /** How far above/below the selected box a stump may sit (anchors are clicked on the ground). */
    private static final int ROOT_SLACK_Y = 6;
    private static final int MAX_TRUNK_SPREAD = 8;
    private static final int MAX_LOGS_PER_TREE = 600;
    private static final int MIN_NATURAL_LEAVES = 3;
    private static final int STALL_TICKS = 20 * 30;
    private static final int MAX_FELL_ROUNDS = 4;
    private static final int CLIMB_STEP_TICKS = 20 * 10;
    /** How far beside the trunks Baritone's pillars may stand and still be taken down afterwards. */
    private static final int SCAFFOLD_MARGIN = 8;
    private static final int ITEM_TICKS = 20 * 10;
    private static final int SETTLE_TICKS = 30;

    private enum Phase { FELL, CLIMB, CLEANUP, SETTLE, COLLECT, REPLANT, END }

    private enum Climb { APPROACH, WORK, DESCEND }

    private record Tree(Block log, List<BlockPos> roots, Set<BlockPos> logs) {
    }

    private final List<Tree> trees = new ArrayList<>();
    private final Set<BlockPos> allLogs = new HashSet<>();
    /** Air, leaves and grass around the trunks at the start: scaffold Baritone puts there must come down again. */
    private final Set<BlockPos> wasOpen = new HashSet<>();
    private final Set<Block> scaffoldBlocks = new HashSet<>();
    private final List<Item> scaffoldItems = new ArrayList<>();
    /** Wood that is not part of a felled tree (log houses, fences of logs): Baritone must not path through it. */
    private final Set<BlockPos> keepWood = new HashSet<>();
    private int fellRounds, roundStartRemaining, treeIndex;
    private final Set<Integer> climbed = new HashSet<>();
    private final Set<BlockPos> climbSkipped = new HashSet<>();
    private Climb climbStage = Climb.APPROACH;
    private BlockPos climbFeet, climbMining;
    private int climbTicks;
    /** Pillar requests in a row that did not raise the player, and the whole climb's length: either ends the climb. */
    private int climbNoRise, climbTotalTicks, climbLastY;
    private static final int CLIMB_MAX_NO_RISE = 3;
    private static final int CLIMB_MAX_TICKS = 20 * 120;
    private boolean refell;
    private Phase phase = Phase.END;
    private State state = State.FAILED;
    private String status = "not started";
    private Bari.SettingsSnapshot baritoneSettings;
    /**
     * The fence (see {@link AreaFence}): the selected columns at any height, plus each
     * felled tree whole (its logs, and natural leaves within {@link #CANOPY_REACH} of them, wherever they stand),
     * plus scaffold placed during this job. A tree is one thing: leaving its top floating because the canopy
     * crosses the selection's edge would be worse than taking it. Nothing else outside is broken.
     */
    private BlockPos areaMin, areaMax;
    private final Set<Long> canopy = new HashSet<>();
    private final Set<Long> placed = AreaFence.newPlacedSet();
    private static final int CANOPY_REACH = 3;
    private BlockPos fellMin, fellMax;
    private int remainingLogs, lastRemaining, ticksSinceProgress, phaseTicks, ticks;
    private int itemsPicked;
    private ItemEntity chasing;
    private int chaseTicks;
    private final Set<Integer> givenUpItems = new HashSet<>();
    private final ArrayDeque<BlockPos> toPlant = new ArrayDeque<>();
    private final Map<BlockPos, Block> plantSpecies = new HashMap<>();
    private BlockPos planting;
    private int plantTicks, planted;
    private String note = "";
    private boolean paused;

    public ChopTreesTask() {
    }

    @Override
    public String start(Minecraft mc, BlockPos min, BlockPos max) {
        if (mc.player == null || mc.level == null) return "not in a world";
        if (!Bari.available()) return "Baritone is not installed";
        trees.clear();
        allLogs.clear();
        scan(mc.level, min, max);
        if (trees.isEmpty()) return "no trees rooted in the area";
        // The selection is clicked on the ground and trees are tall: the area is the selected columns, top to bottom.
        areaMin = new BlockPos(min.getX(), mc.level.getMinY(), min.getZ());
        areaMax = new BlockPos(max.getX(), mc.level.getMaxY(), max.getZ());
        canopy.clear();
        for (BlockPos log : allLogs) {
            for (BlockPos p : BlockPos.betweenClosed(log.offset(-CANOPY_REACH, -CANOPY_REACH, -CANOPY_REACH),
                log.offset(CANOPY_REACH, CANOPY_REACH, CANOPY_REACH))) canopy.add(p.asLong());
        }
        // Small trees first: their logs are scaffold for climbing the tall ones.
        trees.sort(Comparator.comparingInt(t -> t.logs().size()));
        treeIndex = 0;
        climbed.clear();
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos p : allLogs) {
            minX = Math.min(minX, p.getX()); minY = Math.min(minY, p.getY()); minZ = Math.min(minZ, p.getZ());
            maxX = Math.max(maxX, p.getX()); maxY = Math.max(maxY, p.getY()); maxZ = Math.max(maxZ, p.getZ());
        }
        fellMin = new BlockPos(minX - SCAFFOLD_MARGIN, minY, minZ - SCAFFOLD_MARGIN);
        fellMax = new BlockPos(maxX + SCAFFOLD_MARGIN, maxY + 1, maxZ + SCAFFOLD_MARGIN);
        // Tall trunks: let Baritone pillar with the logs it has just cut (and the usual dirt/cobble). Any such block
        // that turns up where there was air, leaves or grass at the start is scaffold, and the felling schematic
        // wants it gone again, so Baritone takes its pillars down before it reports done.
        wasOpen.clear();
        keepWood.clear();
        for (BlockPos p : BlockPos.betweenClosed(fellMin, fellMax)) {
            BlockState s = mc.level.getBlockState(p);
            if (s.isAir() || s.getBlock() instanceof LeavesBlock || (s.canBeReplaced() && mc.level.getFluidState(p).isEmpty())) {
                wasOpen.add(p.immutable());
            }
            else if (isWood(s) && !allLogs.contains(p)) keepWood.add(p.immutable());
        }
        scaffoldItems.clear();
        for (Tree tree : trees) {
            Item logItem = tree.log().asItem();
            if (!scaffoldItems.contains(logItem)) scaffoldItems.add(logItem);
        }
        scaffoldBlocks.clear();
        for (Item item : scaffoldItems) scaffoldBlocks.add(Block.byItem(item));
        scaffoldBlocks.addAll(Bari.throwawayBlocks());
        scaffoldBlocks.remove(Blocks.AIR);
        wasOpen.addAll(allLogs); // a cut trunk is open space too: scaffold left in it must come down
        remainingLogs = lastRemaining = allLogs.size();
        fellRounds = 0;
        refell = false;
        phase = Phase.FELL;
        applySettings();
        paused = false;
        startFelling();
        state = State.RUNNING;
        status = "felling " + trees.size() + " tree" + (trees.size() == 1 ? "" : "s");
        return null;
    }

    /**
     * One tree at a time: a small schematic keeps Baritone's goal search quick, which matters most when it has to
     * pillar up a tall trunk.
     */
    private void startFelling() {
        Tree tree = trees.get(treeIndex);
        Level level = Minecraft.getInstance().level;
        roundStartRemaining = remainingIn(level, tree);
        Set<BlockPos> logs = tree.logs();
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE;
        for (BlockPos p : logs) {
            minX = Math.min(minX, p.getX()); minY = Math.min(minY, p.getY()); minZ = Math.min(minZ, p.getZ());
            maxX = Math.max(maxX, p.getX()); maxY = Math.max(maxY, p.getY()); maxZ = Math.max(maxZ, p.getZ());
        }
        BlockPos lo = new BlockPos(minX - SCAFFOLD_MARGIN, minY, minZ - SCAFFOLD_MARGIN);
        BlockPos hi = new BlockPos(maxX + SCAFFOLD_MARGIN, maxY + 1, maxZ + SCAFFOLD_MARGIN);
        BlockState air = Blocks.AIR.defaultBlockState();
        Bari.buildSparse("tactical chop trees", lo, hi, (x, y, z, current) -> {
            BlockPos p = new BlockPos(x, y, z);
            if (logs.contains(p)) return air;
            if (wasOpen.contains(p) && (current.isAir() || scaffoldBlocks.contains(current.getBlock()))) return air;
            if (keepWood.contains(p) && !current.isAir()) return current; // "already right": very costly to break
            return null;
        });
        ticksSinceProgress = 0;
    }

    /** Find the trees rooted in the area. */
    private void scan(ClientLevel level, BlockPos min, BlockPos max) {
        for (int x = min.getX(); x <= max.getX(); x++) {
            for (int z = min.getZ(); z <= max.getZ(); z++) {
                for (int y = min.getY() - ROOT_SLACK_Y; y <= max.getY() + ROOT_SLACK_Y; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (allLogs.contains(pos)) continue;
                    BlockState state = level.getBlockState(pos);
                    if (!isNaturalLog(state) || !isSoil(level.getBlockState(pos.below()))) continue;
                    Tree tree = grow(level, pos, state.getBlock());
                    if (tree != null) {
                        trees.add(tree);
                        allLogs.addAll(tree.logs());
                    }
                }
            }
        }
    }

    /** Flood the trunk up from one stump; null if it is not a natural tree. */
    private Tree grow(ClientLevel level, BlockPos stump, Block log) {
        Set<BlockPos> logs = new LinkedHashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        queue.add(stump);
        logs.add(stump);
        Set<BlockPos> leaves = new HashSet<>();
        while (!queue.isEmpty()) {
            BlockPos at = queue.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        BlockPos next = at.offset(dx, dy, dz);
                        if (next.getY() < stump.getY() || logs.contains(next)) continue;
                        if (Math.abs(next.getX() - stump.getX()) > MAX_TRUNK_SPREAD
                            || Math.abs(next.getZ() - stump.getZ()) > MAX_TRUNK_SPREAD) continue;
                        BlockState s = level.getBlockState(next);
                        if (s.getBlock() == log) {
                            if (logs.size() >= MAX_LOGS_PER_TREE) return null; // a structure, not a tree
                            logs.add(next);
                            queue.add(next);
                        }
                        else if (s.getBlock() instanceof LeavesBlock && s.hasProperty(LeavesBlock.PERSISTENT)
                            && !s.getValue(LeavesBlock.PERSISTENT)) {
                            leaves.add(next);
                        }
                    }
                }
            }
        }
        if (leaves.size() < MIN_NATURAL_LEAVES) return null;
        List<BlockPos> roots = new ArrayList<>();
        for (BlockPos p : logs) if (isSoil(level.getBlockState(p.below()))) roots.add(p);
        return new Tree(log, roots, logs);
    }

    private static int remainingIn(Level level, Tree tree) {
        int n = 0;
        for (BlockPos p : tree.logs()) if (isNaturalLog(level.getBlockState(p))) n++;
        return n;
    }

    private static boolean isWood(BlockState state) {
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return id.endsWith("_log") || id.endsWith("_wood") || id.endsWith("_planks") || id.endsWith("_stem")
            || id.endsWith("_hyphae");
    }

    private static boolean isNaturalLog(BlockState state) {
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return id.endsWith("_log") && !id.startsWith("stripped_");
    }

    private static boolean isSoil(BlockState state) {
        return SOILS.contains(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath());
    }

    @Override
    public State tick(Minecraft mc) {
        if (state != State.RUNNING) return state;
        if (mc.player == null || mc.level == null) return fail(mc, "left the world");
        if (paused) resume();
        ticks++;
        phaseTicks++;
        switch (phase) {
            case FELL -> tickFell(mc);
            case CLIMB -> tickClimb(mc);
            case CLEANUP -> tickCleanup(mc);
            case SETTLE -> {
                if (phaseTicks >= SETTLE_TICKS) enter(Phase.COLLECT);
            }
            case COLLECT -> tickCollect(mc);
            case REPLANT -> tickReplant(mc);
            case END -> {
            }
        }
        return state;
    }

    private void tickFell(Minecraft mc) {
        if (ticks % 10 == 0) {
            remainingLogs = 0;
            for (BlockPos p : allLogs) if (isNaturalLog(mc.level.getBlockState(p))) remainingLogs++;
            if (remainingLogs < lastRemaining) {
                lastRemaining = remainingLogs;
                ticksSinceProgress = 0;
            }
            status = "felling: " + (allLogs.size() - remainingLogs) + " / " + allLogs.size() + " logs";
        }
        ticksSinceProgress++;
        boolean builderDone = !Bari.builderActive();
        boolean stuck = Bari.builderPaused() || ticksSinceProgress > STALL_TICKS;
        if (builderDone || stuck) {
            Bari.cancel();
            remainingLogs = 0;
            for (BlockPos p : allLogs) if (isNaturalLog(mc.level.getBlockState(p))) remainingLogs++;
            int left = remainingIn(mc.level, trees.get(treeIndex));
            if (left > 0 && fellRounds < MAX_FELL_ROUNDS) {
                // Stuck below a tall trunk. With blocks to stand on, climb it: pillar up beside the trunk, cut what is
                // in reach, and dig back down through the pillar.
                if (!climbed.contains(treeIndex) && countScaffold(mc) >= 4 && startClimb(mc, trees.get(treeIndex))) {
                    climbed.add(treeIndex);
                    fellRounds++;
                    return;
                }
                // Otherwise pick up the logs cut so far (they are the scaffold), then try again, while it gets somewhere.
                if (left < roundStartRemaining) {
                    refell = true;
                    status = "picking up logs to climb with (" + left + " logs left up there)";
                    enter(Phase.SETTLE);
                    return;
                }
            }
            fellRounds = 0;
            if (++treeIndex < trees.size()) {
                startFelling();
                return;
            }
            if (remainingLogs > 0) {
                note = remainingLogs + " log" + (remainingLogs == 1 ? "" : "s")
                    + " out of reach (carry dirt or cobblestone so Baritone can climb)";
            }
            if (scaffoldLeft(mc.level) > 0) {
                enter(Phase.CLEANUP);
                Set<BlockPos> open = wasOpen;
                Bari.buildSparse("tactical chop trees: scaffold", fellMin, fellMax, (x, y, z, current) -> {
                    BlockPos p = new BlockPos(x, y, z);
                    if (open.contains(p) && (current.isAir() || scaffoldBlocks.contains(current.getBlock()))) {
                        return Blocks.AIR.defaultBlockState();
                    }
                    return keepWood.contains(p) && !current.isAir() ? current : null;
                });
                ticksSinceProgress = 0;
                status = "taking down scaffold";
            }
            else enter(Phase.SETTLE);
        }
    }

    private int countScaffold(Minecraft mc) {
        return Hands.count(mc.player, s -> scaffoldBlocks.contains(Block.byItem(s.getItem())) && s.getItem() != Items.AIR);
    }

    /** Pick a column right beside the uncut trunk with ground under it, and walk there. False if there is none. */
    private boolean startClimb(Minecraft mc, Tree tree) {
        Level level = mc.level;
        List<BlockPos> left = new ArrayList<>();
        for (BlockPos p : tree.logs()) if (isNaturalLog(level.getBlockState(p))) left.add(p);
        if (left.isEmpty()) return false;
        int stumpY = tree.roots().isEmpty() ? left.get(0).getY() : tree.roots().get(0).getY();
        Set<Long> trunkColumns = new HashSet<>();
        for (BlockPos p : left) trunkColumns.add(((long) p.getX() << 32) ^ (p.getZ() & 0xffffffffL));
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (BlockPos p : left) {
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int x = p.getX() + d.getStepX(), z = p.getZ() + d.getStepZ();
                if (trunkColumns.contains(((long) x << 32) ^ (z & 0xffffffffL))) continue;
                for (int y = stumpY + 2; y >= stumpY - 4; y--) {
                    BlockPos ground = new BlockPos(x, y, z);
                    BlockState g = level.getBlockState(ground);
                    if (g.blocksMotion() && !isNaturalLog(g) && level.getBlockState(ground.above()).isAir()
                        && level.getBlockState(ground.above(2)).isAir()) {
                        double dist = ground.distSqr(mc.player.blockPosition());
                        if (dist < bestDist) {
                            bestDist = dist;
                            best = ground.above();
                        }
                        break;
                    }
                }
            }
        }
        if (best == null) return false;
        climbFeet = best;
        climbStage = Climb.APPROACH;
        climbTicks = 0;
        climbMining = null;
        climbSkipped.clear();
        climbNoRise = 0;
        climbTotalTicks = 0;
        climbLastY = Integer.MIN_VALUE;
        enter(Phase.CLIMB);
        Bari.walkInto(best);
        status = "climbing a tall trunk (" + left.size() + " logs up there)";
        return true;
    }

    private void tickClimb(Minecraft mc) {
        LocalPlayer player = mc.player;
        Tree tree = trees.get(treeIndex);
        climbTicks++;
        if (++climbTotalTicks > CLIMB_MAX_TICKS && climbStage != Climb.DESCEND) {
            // never spin here: a climb that has not finished in two minutes goes back down
            Hands.stopMining(mc);
            climbStage = Climb.DESCEND;
            climbTicks = 0;
            Bari.walkInto(climbFeet);
            status = "climbing back down";
            return;
        }
        switch (climbStage) {
            case APPROACH -> {
                BlockPos at = player.blockPosition();
                if (at.getX() == climbFeet.getX() && at.getZ() == climbFeet.getZ() && player.onGround()) {
                    Bari.cancel();
                    climbStage = Climb.WORK;
                    climbTicks = 0;
                }
                else if (climbTicks > CLIMB_STEP_TICKS * 2 || (climbTicks > 20 && !Bari.walking())) endClimb();
            }
            case WORK -> {
                if (climbMining != null) {
                    if (!isNaturalLog(mc.level.getBlockState(climbMining))) {
                        Hands.stopMining(mc);
                        climbMining = null;
                        climbTicks = 0;
                    }
                    else if (climbTicks > CLIMB_STEP_TICKS) {
                        Hands.stopMining(mc);
                        climbSkipped.add(climbMining);
                        climbMining = null;
                    }
                    else {
                        Hands.mine(mc, climbMining, Direction.UP);
                        return;
                    }
                }
                if (Bari.walking()) {
                    // Pillaring one block up; wait for it.
                    if (climbTicks > CLIMB_STEP_TICKS) endClimb();
                    return;
                }
                BlockPos next = null;
                double nextDist = Double.MAX_VALUE;
                int topY = Integer.MIN_VALUE;
                for (BlockPos p : tree.logs()) {
                    if (climbSkipped.contains(p) || !isNaturalLog(mc.level.getBlockState(p))) continue;
                    topY = Math.max(topY, p.getY());
                    double d = player.getEyePosition().distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(p));
                    if (d <= Hands.REACH * Hands.REACH && d < nextDist) {
                        nextDist = d;
                        next = p;
                    }
                }
                if (next != null) {
                    climbMining = next;
                    climbTicks = 0;
                    Hands.mine(mc, next, Direction.UP);
                }
                else if (topY != Integer.MIN_VALUE && player.blockPosition().getY() + 2 < topY && countScaffold(mc) > 0
                    && climbNoRise < CLIMB_MAX_NO_RISE) {
                    // Pillar one block up. Baritone can refuse at once (no path), so count requests that did not
                    // raise the player and stop after a few, rather than asking again every tick.
                    int y = player.blockPosition().getY();
                    climbNoRise = y > climbLastY ? 0 : climbNoRise + 1;
                    climbLastY = Math.max(climbLastY, y);
                    climbTicks = 0;
                    Bari.walkInto(player.blockPosition().above());
                }
                else {
                    climbStage = Climb.DESCEND;
                    climbTicks = 0;
                    Bari.walkInto(climbFeet);
                    status = "climbing back down";
                }
            }
            case DESCEND -> {
                if (player.blockPosition().equals(climbFeet) && player.onGround()
                    || climbTicks > CLIMB_STEP_TICKS * 3 || (climbTicks > 20 && !Bari.walking())) endClimb();
            }
        }
    }

    private void endClimb() {
        Hands.stopMining(Minecraft.getInstance());
        Bari.cancel();
        climbMining = null;
        enter(Phase.FELL); // another builder pass over this tree: stragglers and anything left of the pillar
    }

    /** One last builder pass over the whole felling site for scaffold the per-tree passes could not see. */
    private void tickCleanup(Minecraft mc) {
        ticksSinceProgress++;
        if (!Bari.builderActive() || Bari.builderPaused() || ticksSinceProgress > STALL_TICKS) {
            Bari.cancel();
            enter(Phase.SETTLE);
        }
    }

    private int scaffoldLeft(Level level) {
        int n = 0;
        for (BlockPos p : wasOpen) {
            BlockState s = level.getBlockState(p);
            if (scaffoldBlocks.contains(s.getBlock()) && mayTakeDown(p, s)) n++;
        }
        return n;
    }

    /** Inside the fence: a block outside the selection that this job did not place stays, even if it looks like scaffold. */
    private boolean mayTakeDown(BlockPos p, BlockState s) {
        return p.getX() >= areaMin.getX() && p.getX() <= areaMax.getX() && p.getY() >= areaMin.getY() && p.getY() <= areaMax.getY()
            && p.getZ() >= areaMin.getZ() && p.getZ() <= areaMax.getZ() || placed.contains(p.asLong()) || allLogs.contains(p);
    }

    private void tickCollect(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (chasing != null) {
            chaseTicks++;
            if (chasing.isRemoved()) {
                itemsPicked++;
                chasing = null;
            }
            else if (chaseTicks > ITEM_TICKS || (!Bari.walking() && chaseTicks > 20)) {
                givenUpItems.add(chasing.getId());
                Bari.cancel();
                chasing = null;
            }
            else return;
        }
        AABB zone = new AABB(fellMin.getX() - 2, fellMin.getY() - 4, fellMin.getZ() - 2,
            fellMax.getX() + 3, fellMax.getY() + 4, fellMax.getZ() + 3);
        List<ItemEntity> items = mc.level.getEntitiesOfClass(ItemEntity.class, zone,
            e -> !e.isRemoved() && !givenUpItems.contains(e.getId()));
        if (items.isEmpty()) {
            Bari.cancel();
            if (refell) {
                refell = false;
                fellRounds++;
                givenUpItems.clear();
                enter(Phase.FELL);
            }
            else enter(Phase.REPLANT);
            return;
        }
        chasing = items.stream().min(Comparator.comparingDouble(e -> e.distanceToSqr(player))).orElseThrow();
        chaseTicks = 0;
        Bari.walkToItem(chasing);
        status = "picking up drops (" + items.size() + " left)";
    }

    private void tickReplant(Minecraft mc) {
        if (planting == null) {
            if (toPlant.isEmpty()) {
                finish(mc);
                return;
            }
            planting = toPlant.poll();
            plantTicks = 0;
            if (!mc.level.getBlockState(planting).isAir() || !isSoil(mc.level.getBlockState(planting.below()))) {
                planting = null;
                return;
            }
            Bari.walkNear(planting, 2);
            status = "replanting (" + planted + " planted)";
            return;
        }
        plantTicks++;
        LocalPlayer player = mc.player;
        Block species = plantSpecies.get(planting);
        if (Hands.inReach(player, planting.below()) && player.onGround()) {
            if (Bari.walking()) Bari.cancel();
            if (!Hands.hold(mc, s -> isSaplingFor(s, species))) {
                mcbc.tactical.Log.LOG.info("Chop Trees: no {} sapling to hold for {}", species, planting.toShortString());
                planting = null;
                return;
            }
            boolean used = Hands.useOn(mc, planting.below(), Direction.UP);
            if (!mc.level.getBlockState(planting).isAir()) planted++;
            else mcbc.tactical.Log.LOG.info("Chop Trees: sapling at {} did not take (use {}, holding {}, player {})",
                planting.toShortString(), used, mc.player.getMainHandItem(), mc.player.position());
            planting = null;
            return;
        }
        if (plantTicks > ITEM_TICKS || (!Bari.walking() && plantTicks > 20)) {
            mcbc.tactical.Log.LOG.info("Chop Trees: could not get to the stump at {} (player {})", planting.toShortString(),
                mc.player.position());
            Bari.cancel();
            planting = null;
        }
    }

    private void enter(Phase next) {
        boolean wasBuilding = building(phase);
        phase = next;
        phaseTicks = 0;
        if (wasBuilding != building(next)) applySettings();
        if (next == Phase.FELL) startFelling();
        if (next == Phase.REPLANT) prepareReplant();
    }

    /**
     * Felling may scaffold with the cut logs (the schematic wants scaffold gone again); every other phase only walks,
     * so it must leave nothing behind. Wood that is not a felled tree is in the schematic as "already right", and
     * breaking an already-right block is priced out, so the felling paths go around log houses rather than through.
     */
    private void applySettings() {
        if (baritoneSettings != null) baritoneSettings.restore();
        baritoneSettings = Bari.SettingsSnapshot.take().keepCorrectBlocks();
        if (building(phase)) baritoneSettings.scaffold(scaffoldItems);
        else baritoneSettings.walkOnly();
        List<Block> walkBreakable = new ArrayList<>(scaffoldBlocks);
        for (Block b : BuiltInRegistries.BLOCK) if (b instanceof LeavesBlock) walkBreakable.add(b);
        // allLogs and canopy are filled in start() and only read afterwards (also from Baritone's threads).
        Set<BlockPos> logs = allLogs;
        Set<Long> crown = canopy;
        baritoneSettings.fence(areaMin, areaMax, (p, current) -> logs.contains(p)
            || current.getBlock() instanceof LeavesBlock && current.hasProperty(LeavesBlock.PERSISTENT)
            && !current.getValue(LeavesBlock.PERSISTENT) && crown.contains(p.asLong()), placed, walkBreakable);
    }

    private static boolean building(Phase phase) {
        return phase == Phase.FELL || phase == Phase.CLIMB || phase == Phase.CLEANUP;
    }

    /** One sapling per stump column; big (2x2) trees only get all four if there are enough of that species. */
    private void prepareReplant() {
        toPlant.clear();
        plantSpecies.clear();
        LocalPlayer player = Minecraft.getInstance().player;
        Map<Block, Integer> budget = new HashMap<>();
        for (Tree tree : trees) {
            Block species = tree.log();
            int have = budget.computeIfAbsent(species, b -> Hands.count(player, s -> isSaplingFor(s, b)));
            if (have <= 0) continue;
            List<BlockPos> roots = tree.roots().size() <= have ? tree.roots() : tree.roots().subList(0, 1);
            for (BlockPos root : roots) {
                toPlant.add(root);
                plantSpecies.put(root, species);
            }
            budget.put(species, have - roots.size());
        }
        if (toPlant.isEmpty() && Hands.count(player, s -> s.getItem() != null && isAnySapling(s)) == 0) {
            note = (note.isEmpty() ? "" : note + "; ") + "no saplings carried, not replanted";
        }
    }

    private static boolean isAnySapling(ItemStack stack) {
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        return id.endsWith("_sapling") || id.equals("mangrove_propagule");
    }

    private static boolean isSaplingFor(ItemStack stack, Block log) {
        String logId = BuiltInRegistries.BLOCK.getKey(log).getPath();
        String wood = logId.substring(0, logId.length() - "_log".length());
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        return id.equals(wood + "_sapling") || (wood.equals("mangrove") && id.equals("mangrove_propagule"));
    }

    private void finish(Minecraft mc) {
        release(mc);
        phase = Phase.END;
        int felled = 0;
        for (Tree tree : trees) {
            boolean gone = true;
            for (BlockPos p : tree.logs()) if (isNaturalLog(mc.level.getBlockState(p))) { gone = false; break; }
            if (gone) felled++;
        }
        int scaffold = scaffoldLeft(mc.level);
        if (scaffold > 0) note = (note.isEmpty() ? "" : note + "; ") + scaffold + " scaffold blocks left standing";
        String summary = "felled " + felled + " / " + trees.size() + " trees, picked up " + itemsPicked
            + " stacks, planted " + planted;
        if (felled == 0) {
            state = State.FAILED;
            status = "felled no trees" + (note.isEmpty() ? "" : ": " + note);
        }
        else {
            state = remainingLogs == 0 ? State.DONE : State.FAILED;
            status = summary + (note.isEmpty() ? "" : "; " + note);
        }
    }

    private State fail(Minecraft mc, String reason) {
        release(mc);
        phase = Phase.END;
        state = State.FAILED;
        status = reason;
        return state;
    }

    private void release(Minecraft mc) {
        if (Bari.available()) {
            Bari.cancel();
            if (baritoneSettings != null) {
                baritoneSettings.restore();
                baritoneSettings = null;
            }
        }
        Hands.stopMining(mc);
        chasing = null;
        planting = null;
    }

    /** Releases everything. A later {@link #tick} carries on from where it stopped (the runner's resume). */
    @Override
    public void stop(Minecraft mc) {
        if (planting != null) toPlant.addFirst(planting);
        release(mc);
        if (state == State.RUNNING && !paused) {
            paused = true;
            status = "paused: " + status;
        }
    }

    private void resume() {
        paused = false;
        applySettings();
        if (phase == Phase.FELL) startFelling();
    }

    @Override
    public String status() {
        return status;
    }

    @Override
    public float progress() {
        if (allLogs.isEmpty()) return -1;
        float fell = (allLogs.size() - remainingLogs) / (float) allLogs.size();
        return switch (phase) {
            case FELL -> 0.8f * fell;
            case CLIMB -> 0.8f * fell;
            case CLEANUP, SETTLE, COLLECT -> 0.85f;
            case REPLANT -> 0.95f;
            case END -> state == State.DONE ? 1f : 0.8f * fell;
        };
    }
}
