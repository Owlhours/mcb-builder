package mcb.mc;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * (MCB_TOOLWORK) What using a hoe or a shovel on a block turns it into, by the 26.2 rules (HoeItem.useOn with its
 * tillables, ShovelItem.useOn with its flattenables): never on the bottom face; dirt, grass and dirt paths till to
 * farmland and coarse dirt to dirt with air above (rooted dirt to dirt always); a shovel flattens grass, dirt, podzol,
 * coarse dirt, mycelium and rooted dirt to a dirt path with air above. Lit campfires (the shovel dowses them) are left
 * out: the bot never uses a shovel on one. Answers with the state id, 0 if the use changes nothing.
 */
public final class ToolUse {
    private ToolUse() { }

    public static int predict(BlockGetter level, Item item, BlockHitResult hit) {
        if (hit.getDirection() == Direction.DOWN) return 0;
        BlockPos p = hit.getBlockPos();
        BlockState s = level.getBlockState(p);
        boolean airAbove = level.getBlockState(p.above()).isAir();
        String id = BuiltInRegistries.ITEM.getKey(item).getPath();   // by name: 26.3 has no HoeItem or ShovelItem class
        if (id.endsWith("_hoe")) {
            if (s.is(Blocks.DIRT) || s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT_PATH)) return airAbove ? Block.getId(Blocks.FARMLAND.defaultBlockState()) : 0;
            if (s.is(Blocks.COARSE_DIRT)) return airAbove ? Block.getId(Blocks.DIRT.defaultBlockState()) : 0;
            if (s.is(Blocks.ROOTED_DIRT)) return Block.getId(Blocks.DIRT.defaultBlockState());
            return 0;
        }
        if (id.endsWith("_shovel")) {
            boolean flat = s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.PODZOL) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.MYCELIUM) || s.is(Blocks.ROOTED_DIRT);
            return flat && airAbove ? Block.getId(Blocks.DIRT_PATH.defaultBlockState()) : 0;
        }
        return 0;
    }
}
