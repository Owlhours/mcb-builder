package mcbc.tactical.ops;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BaseTorchBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Create Farm: turn the ground in the area into hydrated, planted farmland.
 *
 * <p>Per column it finds the ground (grass, dirt, coarse/rooted dirt, path or farmland, under any grass or flowers).
 * Cells more than four blocks from water get water sources dug in with the carried water buckets, placed where each
 * one hydrates the most dry cells; then every remaining cell is cleared, tilled with the hoe and sown with the carried
 * seeds (wheat, beetroot, carrot, potato). Baritone walks; the clicks are the player's own, one per few ticks. What is
 * missing is said plainly in the status: no hoe refuses to start, no seeds tills only, no bucket leaves cells dry.</p>
 */
public final class CreateFarmTask implements AreaTask {
    private static final Set<String> TILLABLE = Set.of("grass_block", "dirt", "dirt_path", "coarse_dirt", "rooted_dirt");
    private static final Set<String> SEEDS = Set.of("wheat_seeds", "beetroot_seeds", "carrot", "potato");
    private static final int HYDRATION = 4;
    private static final double POUR_REACH = 2.9;
    private static final int ACTION_GAP = 4;
    private static final int WALK_TIMEOUT = 20 * 20;
    private static final int MINE_TIMEOUT = 20 * 8;

    private static final Predicate<ItemStack> HOE = s -> s.is(ItemTags.HOES);
    private static final Predicate<ItemStack> SHOVEL = s -> s.is(ItemTags.SHOVELS);
    private static final Predicate<ItemStack> WATER_BUCKET = s -> s.getItem() == Items.WATER_BUCKET;
    private static final Predicate<ItemStack> SEED = s -> SEEDS.contains(BuiltInRegistries.ITEM.getKey(s.getItem()).getPath());

    private enum Kind { FARM, WATER }

    private record Cell(BlockPos ground, Kind kind) {
    }

    private enum Action { CLEAR, DIG, POUR, TILL, PLANT, NONE }

    private final List<Cell> cells = new ArrayList<>();
    private final Set<BlockPos> skipped = new HashSet<>();
    private final Map<BlockPos, Integer> attempts = new LinkedHashMap<>();
    private State state = State.FAILED;
    private String status = "not started";
    private boolean paused;
    private int unfarmable, dryLeft, cursor, cooldown, walkTicks, mineTicks;
    private BlockPos walkingTo, mining;
    private Bari.SettingsSnapshot baritoneSettings;
    private boolean seedsRanOut, finalSweep;
    private BlockPos areaMin, areaMax;
    private final Set<Long> placed = AreaFence.newPlacedSet();
    private net.minecraft.world.entity.item.ItemEntity seedChase;
    private int seedChaseTicks, extraSweeps;
    private final Set<Integer> ignoredDrops = new HashSet<>();

    public CreateFarmTask() {
    }

    @Override
    public String start(Minecraft mc, BlockPos min, BlockPos max) {
        if (mc.player == null || mc.level == null) return "not in a world";
        if (!Bari.available()) return "Baritone is not installed";
        if (Hands.count(mc.player, HOE) == 0) return "no hoe: carry a hoe to till";
        cells.clear();
        skipped.clear();
        ignoredDrops.clear();
        seedChase = null;
        areaMin = min;
        areaMax = max;
        attempts.clear();
        unfarmable = 0;
        ClientLevel level = mc.level;
        List<BlockPos> farm = new ArrayList<>();
        for (int x = min.getX(); x <= max.getX(); x++) {
            boolean back = ((x - min.getX()) & 1) == 1; // serpentine, so walking follows the rows
            for (int i = 0; i <= max.getZ() - min.getZ(); i++) {
                int z = back ? max.getZ() - i : min.getZ() + i;
                BlockPos ground = findGround(level, x, z, min.getY() - 3, max.getY() + 2);
                if (ground == null) unfarmable++;
                else if (!level.getFluidState(ground).isEmpty()) {
                    // already water
                }
                else farm.add(ground);
            }
        }
        if (farm.isEmpty()) return "no dirt or grass in the area to farm";
        // Water: greedily place carried buckets where each hydrates the most still-dry cells.
        Set<BlockPos> dry = new HashSet<>();
        for (BlockPos g : farm) if (!hydrated(level, g, Set.of())) dry.add(g);
        int buckets = Hands.count(mc.player, WATER_BUCKET);
        Set<BlockPos> water = new HashSet<>();
        while (!dry.isEmpty() && water.size() < buckets) {
            BlockPos best = null;
            int bestCover = 0;
            for (BlockPos c : farm) {
                if (water.contains(c) || !level.getBlockState(c.below()).isFaceSturdy(level, c.below(), Direction.UP)) continue;
                int cover = 0;
                for (BlockPos d : dry) if (covers(c, d)) cover++;
                if (cover > bestCover) {
                    bestCover = cover;
                    best = c;
                }
            }
            if (best == null || bestCover <= 1) break; // a source for a single cell would replace that cell
            water.add(best);
            BlockPos w = best;
            dry.removeIf(d -> d.equals(w) || covers(w, d));
        }
        dryLeft = dry.size();
        for (BlockPos w : water) cells.add(new Cell(w, Kind.WATER));
        for (BlockPos g : farm) if (!water.contains(g)) cells.add(new Cell(g, Kind.FARM));
        baritoneSettings = Bari.SettingsSnapshot.take().walkOnly().fence(fenceMin(), fenceMax(), null, placed, List.of());
        cursor = 0;
        paused = false;
        seedsRanOut = false;
        finalSweep = false;
        extraSweeps = 0;
        state = State.RUNNING;
        status = "farming " + (cells.size() - water.size()) + " cells";
        return null;
    }

    /** Topmost tillable/farmland/water block in the column, looking through plants; null if the ground is something else. */
    private static BlockPos findGround(ClientLevel level, int x, int z, int bottom, int top) {
        for (int y = top; y >= bottom; y--) {
            BlockPos pos = new BlockPos(x, y, z);
            BlockState s = level.getBlockState(pos);
            if (s.isAir() || isClearable(level, pos, s) || s.getBlock() instanceof CropBlock) continue;
            if (!level.getFluidState(pos).isEmpty()) return level.getFluidState(pos).is(FluidTags.WATER) ? pos : null;
            String id = BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
            return TILLABLE.contains(id) || s.getBlock() == Blocks.FARMLAND ? pos : null;
        }
        return null;
    }

    /** Grass, flowers, ferns and the like: anything that breaks in one hit and stands where the hoe needs air. */
    private static boolean isClearable(ClientLevel level, BlockPos pos, BlockState s) {
        if (s.isAir() || !level.getFluidState(pos).isEmpty() || s.getBlock() instanceof CropBlock
            || s.getBlock() instanceof BaseTorchBlock) return false;
        return !s.blocksMotion() && s.getDestroySpeed(level, pos) == 0f;
    }

    private static boolean covers(BlockPos water, BlockPos farmland) {
        int dy = water.getY() - farmland.getY();
        return Math.abs(water.getX() - farmland.getX()) <= HYDRATION && Math.abs(water.getZ() - farmland.getZ()) <= HYDRATION
            && dy >= 0 && dy <= 1;
    }

    /** The fence: the selected columns, as deep and as high as the ground search looks (see {@link #start}). */
    private BlockPos fenceMin() {
        return new BlockPos(areaMin.getX(), areaMin.getY() - 3, areaMin.getZ());
    }

    private BlockPos fenceMax() {
        return new BlockPos(areaMax.getX(), areaMax.getY() + 3, areaMax.getZ());
    }

    /** Vanilla's farmland moisture test: water within 4 horizontally, level with it or one above. */
    private static boolean hydrated(ClientLevel level, BlockPos farmland, Set<BlockPos> planned) {
        for (int dx = -HYDRATION; dx <= HYDRATION; dx++) {
            for (int dz = -HYDRATION; dz <= HYDRATION; dz++) {
                for (int dy = 0; dy <= 1; dy++) {
                    BlockPos p = farmland.offset(dx, dy, dz);
                    if (planned.contains(p) || level.getFluidState(p).is(FluidTags.WATER)) return true;
                }
            }
        }
        return false;
    }

    /** What this cell needs next, judged from the world as it is now. */
    private Action next(Minecraft mc, Cell cell) {
        ClientLevel level = mc.level;
        BlockPos g = cell.ground();
        BlockPos above = g.above();
        BlockState aboveState = level.getBlockState(above);
        if (cell.kind() == Kind.WATER) {
            if (level.getFluidState(g).is(FluidTags.WATER)) return Action.NONE;
            if (isClearable(level, above, aboveState) || aboveState.getBlock() instanceof CropBlock) return Action.CLEAR;
            if (!level.getBlockState(g).isAir()) return Action.DIG;
            return Hands.count(mc.player, WATER_BUCKET) > 0 ? Action.POUR : Action.NONE;
        }
        if (isClearable(level, above, aboveState)) return Action.CLEAR;
        BlockState ground = level.getBlockState(g);
        if (ground.getBlock() != Blocks.FARMLAND) {
            String id = BuiltInRegistries.BLOCK.getKey(ground.getBlock()).getPath();
            return TILLABLE.contains(id) && aboveState.isAir() ? Action.TILL : Action.NONE;
        }
        if (aboveState.isAir() && Hands.count(mc.player, SEED) > 0) return Action.PLANT;
        return Action.NONE;
    }

    @Override
    public State tick(Minecraft mc) {
        if (state != State.RUNNING) return state;
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return end(mc, State.FAILED, "left the world");
        if (paused) {
            paused = false;
            baritoneSettings = Bari.SettingsSnapshot.take().walkOnly().fence(fenceMin(), fenceMax(), null, placed, List.of());
            walkingTo = null;
        }
        if (cooldown > 0) {
            cooldown--;
            return state;
        }
        // Find the next cell with work, from the cursor on (cells done earlier stay done unless the world changed).
        Cell cell = null;
        Action action = Action.NONE;
        while (cursor < cells.size()) {
            Cell c = cells.get(cursor);
            if (!skipped.contains(c.ground())) {
                action = next(mc, c);
                if (action != Action.NONE) {
                    cell = c;
                    break;
                }
            }
            cursor++;
            walkingTo = null;
        }
        if (cell == null) {
            // One more sweep from the start: pathing may have trodden on or broken an earlier cell.
            if (!finalSweep) {
                finalSweep = true;
                cursor = 0;
                return state;
            }
            if (pickUpSeeds(mc)) return state;
            if (extraSweeps < 3 && Hands.count(player, SEED) > 0 && bareFarmland(mc)) {
                extraSweeps++; // seeds came in late (picked up on the way): one more pass to sow them
                cursor = 0;
                return state;
            }
            return finish(mc);
        }
        if (mining != null && action != Action.DIG) {
            Hands.stopMining(mc);
            mining = null;
        }
        BlockPos target = action == Action.CLEAR ? cell.ground().above() : cell.ground();
        // A bucket aims along the look ray into a one-deep hole, so it needs to stand close; clicks reach further.
        boolean close = action == Action.POUR
            ? player.getEyePosition().distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(target)) <= POUR_REACH * POUR_REACH
            : Hands.inReach(player, target);
        if (close && player.onGround()) {
            if (walkingTo != null) {
                Bari.cancel();
                walkingTo = null;
            }
            act(mc, cell, action, target);
        }
        else walk(mc, cell);
        if (state == State.RUNNING) updateStatus(mc);
        return state;
    }

    /**
     * Out of seeds with farmland still bare: go and pick up the seeds the cleared grass dropped, then sweep again.
     * True while busy with that.
     */
    private boolean pickUpSeeds(Minecraft mc) {
        if (Hands.count(mc.player, SEED) > 0) return false;
        if (seedChase != null) {
            seedChaseTicks++;
            if (seedChase.isRemoved()) {
                seedChase = null;
                if (Hands.count(mc.player, SEED) > 0) {
                    Bari.cancel();
                    finalSweep = false;
                    cursor = 0;
                }
                return true;
            }
            if (seedChaseTicks < WALK_TIMEOUT && (seedChaseTicks <= 20 || Bari.walking())) return true;
            ignoredDrops.add(seedChase.getId());
            Bari.cancel();
            seedChase = null;
        }
        if (!bareFarmland(mc)) return false;
        net.minecraft.world.phys.AABB zone = new net.minecraft.world.phys.AABB(Vec3.atLowerCornerOf(areaMin), Vec3.atLowerCornerOf(areaMax).add(1, 1, 1)).inflate(3);
        var drops = mc.level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, zone,
            e -> !e.isRemoved() && SEED.test(e.getItem()) && !ignoredDrops.contains(e.getId()));
        if (drops.isEmpty()) return false;
        seedChase = drops.stream().min(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(mc.player))).orElseThrow();
        seedChaseTicks = 0;
        Bari.walkToItem(seedChase);
        status = "picking up dropped seeds";
        return true;
    }

    private boolean bareFarmland(Minecraft mc) {
        for (Cell c : cells) {
            if (c.kind() == Kind.FARM && !skipped.contains(c.ground())
                && mc.level.getBlockState(c.ground()).getBlock() == Blocks.FARMLAND
                && mc.level.getBlockState(c.ground().above()).isAir()) return true;
        }
        return false;
    }

    private void walk(Minecraft mc, Cell cell) {
        BlockPos g = cell.ground();
        if (!g.equals(walkingTo)) {
            walkingTo = g;
            walkTicks = 0;
            if (cell.kind() == Kind.WATER) {
                // Stand on the ground right beside the hole, on the side the player comes from.
                double dx = mc.player.getX() - (g.getX() + 0.5), dz = mc.player.getZ() - (g.getZ() + 0.5);
                Direction toward = Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? Direction.EAST : Direction.WEST)
                    : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
                Bari.walkInto(g.above().relative(toward));
            }
            else Bari.walkNear(g.above(), 2);
            return;
        }
        walkTicks++;
        if (walkTicks > WALK_TIMEOUT || (walkTicks > 20 && !Bari.walking())) {
            Bari.cancel();
            walkingTo = null;
            int tries = attempts.merge(g, 1, Integer::sum);
            if (tries >= 2) skip(mc, g, "no path (walked " + walkTicks + " ticks)");
        }
    }

    private void act(Minecraft mc, Cell cell, Action action, BlockPos target) {
        LocalPlayer player = mc.player;
        switch (action) {
            case CLEAR -> {
                if (mining != null) {
                    Hands.stopMining(mc);
                    mining = null;
                }
                // Grass and flowers break in one hit: break exactly this block, never what the look ray meets first
                // (a held click could take a freshly planted crop next door).
                Hands.breakInstant(mc, target);
                if (mc.level.getBlockState(target).getDestroySpeed(mc.level, target) > 0f && !mc.level.getBlockState(target).isAir()) {
                    skip(mc, cell.ground(), "not one-hit breakable: " + mc.level.getBlockState(target));
                }
                cooldown = 1;
                return;
            }
            case DIG -> {
                if (!target.equals(mining)) {
                    Hands.stopMining(mc);
                    mining = target;
                    mineTicks = 0;
                    if (action == Action.DIG) Hands.hold(mc, SHOVEL);
                }
                Hands.mine(mc, target, Direction.UP);
                if (++mineTicks > MINE_TIMEOUT) {
                    Hands.stopMining(mc);
                    mining = null;
                    skip(mc, cell.ground(), "could not break " + mc.level.getBlockState(target));
                }
                return; // mining runs every tick
            }
            case TILL -> {
                if (!Hands.hold(mc, HOE)) {
                    updateStatus(mc);
                    end(mc, State.FAILED, "no hoe left (it broke?): " + status);
                    return;
                }
                Hands.useOn(mc, target, Direction.UP);
            }
            case PLANT -> {
                if (!Hands.hold(mc, SEED)) {
                    seedsRanOut = true;
                    return;
                }
                Hands.useOn(mc, target, Direction.UP);
            }
            case POUR -> {
                if (!Hands.hold(mc, WATER_BUCKET)) return;
                pour(mc, target);
            }
            case NONE -> {
            }
        }
        int tries = attempts.merge(cell.ground(), 1, Integer::sum);
        if (tries > 12) skip(mc, cell.ground(), action + " keeps failing"); // the world keeps refusing this cell
        cooldown = ACTION_GAP;
    }

    private void skip(Minecraft mc, BlockPos cell, String why) {
        skipped.add(cell);
        mcbc.tactical.Log.LOG.info("Create Farm: skipping {} ({}), player at {}", cell.toShortString(), why,
            mc.player.blockPosition().toShortString());
    }

    /**
     * Empty the bucket into the dug hole. A bucket aims along the player's look (the server ray-traces it), so look at
     * the inner wall on the far side of the hole: the water lands in the hole, from any spot within reach.
     */
    private static void pour(Minecraft mc, BlockPos hole) {
        LocalPlayer player = mc.player;
        Vec3 eye = player.getEyePosition();
        double dx = hole.getX() + 0.5 - eye.x, dz = hole.getZ() + 0.5 - eye.z;
        Direction away = Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? Direction.EAST : Direction.WEST)
            : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
        BlockPos wall = hole.relative(away);
        Vec3 aim;
        if (mc.level.getBlockState(wall).blocksMotion()) {
            Direction face = away.getOpposite();
            aim = Hands.faceCentre(wall, face).add(0, 0.1, 0);
        }
        else aim = Hands.faceCentre(hole.below(), Direction.UP);
        Hands.face(player, aim);
        mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
    }

    private void updateStatus(Minecraft mc) {
        int farmland = 0, planted = 0, farmCells = 0;
        for (Cell c : cells) {
            if (c.kind() != Kind.FARM) continue;
            farmCells++;
            if (mc.level.getBlockState(c.ground()).getBlock() == Blocks.FARMLAND) {
                farmland++;
                if (mc.level.getBlockState(c.ground().above()).getBlock() instanceof CropBlock) planted++;
            }
        }
        lastFarmland = farmland;
        lastPlanted = planted;
        lastFarmCells = farmCells;
        status = "tilled " + farmland + " / " + farmCells + ", planted " + planted + missing(mc);
    }

    private int lastFarmland, lastPlanted, lastFarmCells;

    private String missing(Minecraft mc) {
        StringBuilder sb = new StringBuilder();
        if (Hands.count(mc.player, SEED) == 0) sb.append(seedsRanOut || lastPlanted > 0 ? "; ran out of seeds" : "; no seeds carried");
        if (dryLeft > 0) sb.append("; ").append(dryLeft).append(" cells too far from water (")
            .append(Hands.count(mc.player, WATER_BUCKET) == 0 ? "no water bucket" : "need more water buckets").append(")");
        if (unfarmable > 0) sb.append("; ").append(unfarmable).append(" columns not dirt/grass");
        if (!skipped.isEmpty()) sb.append("; ").append(skipped.size()).append(" cells unreachable");
        return sb.toString();
    }

    private State finish(Minecraft mc) {
        updateStatus(mc);
        boolean allTilled = lastFarmland == lastFarmCells;
        String summary = "farm: " + lastFarmland + " / " + lastFarmCells + " farmland, " + lastPlanted + " planted" + missing(mc);
        return end(mc, allTilled ? State.DONE : State.FAILED, summary);
    }

    private State end(Minecraft mc, State result, String why) {
        release(mc);
        state = result;
        status = why;
        return state;
    }

    private void release(Minecraft mc) {
        Hands.stopMining(mc);
        mining = null;
        walkingTo = null;
        seedChase = null;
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
        if (cells.isEmpty()) return -1;
        if (state == State.DONE) return 1f;
        return finalSweep ? 0.97f : 0.95f * Math.min(1f, cursor / (float) cells.size());
    }
}
