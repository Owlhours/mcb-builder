package mcbc.tactical;

import mcbc.tactical.model.BlockRegion;
import mcbc.tactical.planning.MinePlanPolicy;
import mcbc.tactical.planning.MinePlanRequest;
import mcbc.tactical.planning.TerrainSnapshot;
import java.time.Clock;
import java.util.IdentityHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.level.block.Fallable;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;

/**
 * Observes one Mine sample box from this client's loaded chunks, synchronously, on the client
 * thread. Only chunks the client already holds are read ({@code getChunk(..., false)}); anything else
 * stays UNKNOWN in the snapshot, so planning refuses instead of inferring. Each distinct block state is
 * classified once. Reusable by a later executor that must re-observe before acting.
 */
final class MineTerrainSampler {
    private MineTerrainSampler() {
    }

    /** Caller must have passed {@link MinePlanPolicy#precheck}; the box is bounded by the sample cap. */
    static TerrainSnapshot sample(Minecraft mc, MinePlanRequest request, Clock clock) {
        if (!mc.isSameThread()) throw new IllegalStateException("terrain sampling must run on the client thread");
        ClientLevel level = mc.level;
        if (level == null) throw new IllegalStateException("no client level to observe");
        BlockRegion box = MinePlanPolicy.sampleBox(request.region());
        int buildMinY = level.getMinY();
        int buildMaxY = level.getMaxY();
        TerrainSnapshot.Builder snapshot = TerrainSnapshot.builder(
            level.dimension().identifier().toString(), box, buildMinY, buildMaxY, clock.instant());
        IdentityHashMap<BlockState, Integer> classified = new IdentityHashMap<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int air = snapshot.intern(TerrainSnapshot.AIR_ID);
        int minY = Math.max(box.min().y(), buildMinY);
        int maxY = Math.min(box.max().y(), buildMaxY);

        for (int cx = box.min().x() >> 4; cx <= box.max().x() >> 4; cx++) {
            for (int cz = box.min().z() >> 4; cz <= box.max().z() >> 4; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                if (chunk == null || chunk.isEmpty()) continue; // not held: every cell stays UNKNOWN
                int x0 = Math.max(box.min().x(), cx << 4);
                int x1 = Math.min(box.max().x(), (cx << 4) + 15);
                int z0 = Math.max(box.min().z(), cz << 4);
                int z1 = Math.min(box.max().z(), (cz << 4) + 15);
                LevelChunkSection[] sections = chunk.getSections();
                for (int sy = minY >> 4; sy <= maxY >> 4; sy++) {
                    int index = chunk.getSectionIndexFromSectionY(sy);
                    if (index < 0 || index >= sections.length) continue;
                    LevelChunkSection section = sections[index];
                    int y0 = Math.max(minY, sy << 4);
                    int y1 = Math.min(maxY, (sy << 4) + 15);
                    boolean onlyAir = section == null || section.hasOnlyAir();
                    for (int y = y0; y <= y1; y++) {
                        for (int z = z0; z <= z1; z++) {
                            for (int x = x0; x <= x1; x++) {
                                if (onlyAir) {
                                    snapshot.setInterned(x, y, z, TerrainSnapshot.AIR | TerrainSnapshot.FALL_THROUGH, air);
                                    continue;
                                }
                                BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                                Integer packed = classified.get(state);
                                if (packed == null) {
                                    // First position seen stands for the state (position-dependent
                                    // shape/hardness offsets only affect non-full blocks in vanilla).
                                    pos.set(x, y, z);
                                    packed = (snapshot.intern(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString()) << 16)
                                        | classify(state, level, pos);
                                    classified.put(state, packed);
                                }
                                snapshot.setInterned(x, y, z, packed & 0xFFFF, packed >>> 16);
                            }
                        }
                    }
                }
            }
        }

        BlockRegion region = request.region();
        AABB near = new AABB(region.min().x() - 1, region.min().y() - 1, region.min().z() - 1,
            region.max().x() + 2.0, region.max().y() + 2.0, region.max().z() + 2.0);
        snapshot.attachedEntities(level.getEntitiesOfClass(BlockAttachedEntity.class, near).size());
        snapshot.localBreakInProgress(mc.gameMode != null && mc.gameMode.isDestroying());
        return snapshot.build();
    }

    private static int classify(BlockState state, ClientLevel level, BlockPos pos) {
        if (state.isAir()) return TerrainSnapshot.AIR | TerrainSnapshot.FALL_THROUGH;
        int flags = 0;
        // Vanilla's own test for "a falling block above would fall into this cell".
        if (FallingBlock.isFree(state)) flags |= TerrainSnapshot.FALL_THROUGH;
        if (!state.getFluidState().isEmpty()) flags |= TerrainSnapshot.CLEARANCE;
        if (state.getBlock() instanceof LeavesBlock && state.hasProperty(LeavesBlock.PERSISTENT)
            && !state.getValue(LeavesBlock.PERSISTENT)) {
            flags |= TerrainSnapshot.CLEARANCE;
        }
        if (state.hasBlockEntity()) flags |= TerrainSnapshot.BLOCK_ENTITY;
        if (state.getDestroySpeed(level, pos) < 0) flags |= TerrainSnapshot.UNBREAKABLE;
        if (state.getBlock() instanceof Fallable) flags |= TerrainSnapshot.FALLABLE;
        if (state.isCollisionShapeFullBlock(level, pos)) flags |= TerrainSnapshot.FULL_CUBE;
        if (state.requiresCorrectToolForDrops()) flags |= TerrainSnapshot.TOOL_REQUIRED;
        return flags;
    }
}
