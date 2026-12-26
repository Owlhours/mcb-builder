package mcb.env;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

/** The server's blocks, read from the chunks it holds without asking for any (ServerLevel.getBlockState adds a chunk
 *  ticket on a cache miss, and loads a missing chunk): a cell of a chunk not held reads as air. For measurements that
 *  must not change the run (the survival safety columns, the Grim linter). */
public final class ReadOnlyBlocks implements net.minecraft.world.level.BlockGetter {
    final ServerLevel level;
    public ReadOnlyBlocks(ServerLevel level) { this.level = level; }
    /** Whether the server holds the chunk of column (x, z). */
    public boolean held(int x, int z) { return level.getChunkSource().getChunkNow(x >> 4, z >> 4) != null; }
    @Override public BlockState getBlockState(BlockPos pos) {
        var ch = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return ch == null ? net.minecraft.world.level.block.Blocks.AIR.defaultBlockState() : ch.getBlockState(pos);
    }
    @Override public net.minecraft.world.level.material.FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
    @Override public net.minecraft.world.level.block.entity.BlockEntity getBlockEntity(BlockPos pos) { return null; }
    @Override public int getHeight() { return level.getHeight(); }
    @Override public int getMinY() { return level.getMinY(); }
}
