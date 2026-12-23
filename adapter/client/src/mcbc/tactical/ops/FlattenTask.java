package mcbc.tactical.ops;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Flatten: level the selection's footprint to its lowest selected layer. That layer is the new ground: it is kept,
 * and gaps in it (air, water, lava, plants) are filled with a plain block from the hotbar. Everything above it is
 * removed, up to the selection's top or the highest block standing on the footprint (at most 32 above the ground),
 * whichever is higher, so a hill in the middle of the area is cut down too. Holes deeper than the ground layer are
 * bridged over, not filled.
 */
public final class FlattenTask extends BaritoneAreaTask {
    static final int MAX_CUT = 32;
    private int groundY;

    public FlattenTask() {
    }

    @Override
    protected String title() {
        return "Flatten";
    }

    @Override
    protected String prepare(Minecraft mc, BlockPos selMin, BlockPos selMax) {
        groundY = selMin.getY();
        int top = Math.max(selMax.getY(), groundY + 1);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int ceiling = Math.min(groundY + MAX_CUT, mc.level.getMaxY());
        for (int x = selMin.getX(); x <= selMax.getX(); x++) {
            for (int z = selMin.getZ(); z <= selMax.getZ(); z++) {
                for (int y = ceiling; y > top; y--) {
                    BlockState s = mc.level.getBlockState(p.set(x, y, z));
                    if (removable(mc.level, p, s)) {
                        top = y;
                        break;
                    }
                }
            }
        }
        setWorkBox(selMin, new BlockPos(selMax.getX(), top, selMax.getZ()));
        return null;
    }

    @Override
    protected Want want(ClientLevel level, BlockPos pos, BlockState current) {
        if (pos.getY() == groundY) {
            if (solid(current) || protectedBlock(level, pos, current)) return Want.IGNORE;
            return Want.SOLID;
        }
        return removable(level, pos, current) ? Want.AIR : Want.IGNORE;
    }
}
