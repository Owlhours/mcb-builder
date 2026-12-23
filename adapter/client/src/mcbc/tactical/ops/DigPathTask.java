package mcbc.tactical.ops;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Dig Path: a walkable corridor over the selection's footprint. The lowest selected layer is the floor: it is kept,
 * and any gap in it (air, water, lava, a plant) is filled with a plain block from the hotbar. Everything above the
 * floor is dug out, at least two blocks high (head room) or up to the top of the selection if that is higher.
 */
public final class DigPathTask extends BaritoneAreaTask {
    private int floorY;

    public DigPathTask() {
    }

    @Override
    protected String title() {
        return "Dig Path";
    }

    @Override
    protected String prepare(Minecraft mc, BlockPos selMin, BlockPos selMax) {
        floorY = selMin.getY();
        setWorkBox(selMin, new BlockPos(selMax.getX(), Math.max(selMax.getY(), floorY + 2), selMax.getZ()));
        return null;
    }

    @Override
    protected Want want(ClientLevel level, BlockPos pos, BlockState current) {
        if (pos.getY() == floorY) {
            if (solid(current) || protectedBlock(level, pos, current)) return Want.IGNORE;
            return Want.SOLID;
        }
        return removable(level, pos, current) ? Want.AIR : Want.IGNORE;
    }
}
