package mcbc.tactical.ops;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Clear: the whole selected box becomes air, plants and leaves included. Protected blocks (chests and other block
 * entities, bedrock, portals) stay. Water and lava cannot be mined and stay; a block holding a fluid back is still
 * attempted, and if Baritone refuses it for safety the job ends with "water/lava next to it".
 */
public final class ClearTask extends BaritoneAreaTask {
    public ClearTask() {
    }

    @Override
    protected String title() {
        return "Clear";
    }

    @Override
    protected String prepare(Minecraft mc, BlockPos selMin, BlockPos selMax) {
        setWorkBox(selMin, selMax);
        return null;
    }

    @Override
    protected Want want(ClientLevel level, BlockPos pos, BlockState current) {
        return removable(level, pos, current) ? Want.AIR : Want.IGNORE;
    }
}
