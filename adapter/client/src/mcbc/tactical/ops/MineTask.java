package mcbc.tactical.ops;

import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Mine: break the blocks of the selected box that match the confirmed filter (every breakable block, or only the
 * block ids the plan resolved), never protected blocks (block entities, unbreakable, the planner's denylist) and
 * never a block touching water or lava (breaking it would let the fluid in; it is reported as left over).
 */
public final class MineTask extends BaritoneAreaTask {
    private Set<String> blockIds;

    public MineTask() {
    }

    /** Limit Mine to these namespaced block ids (the plan's "match first anchor" filter); null = every block. */
    public void filter(Set<String> ids) {
        blockIds = ids == null || ids.isEmpty() ? null : Set.copyOf(ids);
    }

    @Override
    protected String title() {
        return "Mine";
    }

    @Override
    protected String prepare(Minecraft mc, BlockPos selMin, BlockPos selMax) {
        setWorkBox(selMin, selMax);
        return null;
    }

    @Override
    protected Want want(ClientLevel level, BlockPos pos, BlockState current) {
        if (!removable(level, pos, current)) return Want.IGNORE;
        if (blockIds != null && !blockIds.contains(BuiltInRegistries.BLOCK.getKey(current.getBlock()).toString())) return Want.IGNORE;
        for (Direction d : Direction.values()) {
            if (fluid(level.getBlockState(pos.relative(d)))) return Want.IGNORE;
        }
        return Want.AIR;
    }
}
