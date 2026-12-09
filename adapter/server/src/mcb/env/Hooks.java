package mcb.env;

import net.minecraft.core.BlockPos;

/**
 * (javaspeed) Where patched server code reports changes to the headless {@link Env} (MCBX_HOPPERINC: the harness'
 * speed agent makes LevelChunk.setBlockState / setBlockEntity / removeBlockEntity and BlockEntity.setChanged call
 * these). Nothing calls them in the mods or without the agent; with no Env listening they return at once.
 */
public final class Hooks {
    private Hooks() { }
    /** The headless Env that keeps a memo depending on block and container contents (null: none). */
    static volatile Env env;

    public static void blockChanged(net.minecraft.world.level.chunk.LevelChunk chunk, BlockPos pos) {
        Env e = env;
        if (e != null && chunk.getLevel() == e.level) e.changedAt(pos.getX(), pos.getY(), pos.getZ());
    }
    public static void blockEntitySet(net.minecraft.world.level.chunk.LevelChunk chunk, net.minecraft.world.level.block.entity.BlockEntity be) {
        Env e = env;
        if (e != null && chunk.getLevel() == e.level) { BlockPos pos = be.getBlockPos(); e.changedAt(pos.getX(), pos.getY(), pos.getZ()); }
    }
    public static void beChanged(net.minecraft.world.level.block.entity.BlockEntity be) {
        Env e = env;
        if (e != null && be.getLevel() == e.level) { BlockPos pos = be.getBlockPos(); e.changedAt(pos.getX(), pos.getY(), pos.getZ()); }
    }
    public static void beChangedAt(net.minecraft.world.level.Level level, BlockPos pos) {
        Env e = env;
        if (e != null && level == e.level) e.changedAt(pos.getX(), pos.getY(), pos.getZ());
    }
}
