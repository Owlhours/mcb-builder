package mcb.mc;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

/** Where a falling player lands: the client mod's fall pause (mcbc.Safety) and the survival harness's
 *  model of it (SurvivalRun's safety columns) read the same rule from either side's blocks (a level, or the harness's
 *  read-only view of the server's loaded chunks). Read-only. */
public final class Falls {
    private Falls() { }

    /** How far the entity still falls before it lands on something that does not catch it (0 if it is caught).
     *  {@code sliding}: sneaking into a scaffolding column's top lets the player in (a catch). */
    public static double landingDrop(BlockGetter level, Entity p, boolean sliding) {
        // every column the player's box is over: it lands on the highest thing under any of them
        double best = 64;
        var bb = p.getBoundingBox();
        for (int x = net.minecraft.util.Mth.floor(bb.minX); x <= net.minecraft.util.Mth.floor(bb.maxX - 1e-7); x++)
            for (int z = net.minecraft.util.Mth.floor(bb.minZ); z <= net.minecraft.util.Mth.floor(bb.maxZ - 1e-7); z++)
                best = Math.min(best, columnDrop(level, p.getY(), x, z, sliding));
        return best;
    }

    public static double columnDrop(BlockGetter level, double feet, int x, int z, boolean sliding) {
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (int y = net.minecraft.util.Mth.floor(feet); y > feet - 64 && y > level.getMinY(); y--) {
            BlockState s = level.getBlockState(q.set(x, y, z));
            if (!s.getFluidState().isEmpty()) return 0;
            // (a ladder or vines catch a fall; scaffolding does not: from above one lands on its top)
            if (s.getBlock() instanceof net.minecraft.world.level.block.ScaffoldingBlock) return sliding ? 0 : Math.max(0, feet - (y + 1));
            if (s.is(net.minecraft.tags.BlockTags.CLIMBABLE)
                || s.getBlock() instanceof net.minecraft.world.level.block.BedBlock || s.getBlock() instanceof net.minecraft.world.level.block.SlimeBlock
                || s.getBlock() instanceof net.minecraft.world.level.block.HayBlock || s.getBlock() instanceof net.minecraft.world.level.block.PowderSnowBlock) return 0;
            var shape = s.getCollisionShape(level, q);
            if (!shape.isEmpty()) return Math.max(0, feet - (y + shape.max(net.minecraft.core.Direction.Axis.Y)));
        }
        return 64;
    }
}
