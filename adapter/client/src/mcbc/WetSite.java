package mcbc;

import mcb.schem.Schem;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/** A build site under water is refused at the start; -Dmcbc.wetSite=off: it is not. */
public final class WetSite {
    private WetSite() { }

    private static final boolean WET_SITE = !"off".equalsIgnoreCase(System.getProperty("mcbc.wetSite", "on"));

    /**
     * Why nothing is built (or gathered for a build) here: the site is under water, and that is said at the start. Nobody could stand
     * there and breathe. Only where more than half of the box's floor has water three deep or more (two deep: the swimmer's head is
     * out, and it builds there) and no column in the box has air at head height: a site on the bank and shallow water stay as they
     * are. Null: it may, or the site is not loaded.
     */
    public static String problem(Minecraft mc, Schem schem, BlockPos origin) {
        if (!WET_SITE) return null;
        int wet = 0, all = schem.sx * schem.sz;
        for (int x = 0; x < schem.sx; x++) for (int z = 0; z < schem.sz; z++) {
            BlockPos head = origin.offset(x, 1, z);
            if (!LocalClient.loaded(mc.level, head.getX(), head.getZ())) return null;
            BlockState s = mc.level.getBlockState(head);
            if (!s.getFluidState().is(net.minecraft.tags.FluidTags.WATER)) {
                if (s.getCollisionShape(mc.level, head).isEmpty()) return null;   // (air to breathe)
            } else if (mc.level.getFluidState(head.below()).is(net.minecraft.tags.FluidTags.WATER)
                && mc.level.getFluidState(head.above()).is(net.minecraft.tags.FluidTags.WATER) && !ownWater(mc, schem, origin, x, z)) wet++;
        }
        return wet * 2 <= all ? null : "the build site is under water (over head height on " + wet + " of the " + all + " blocks of its floor): choose dry ground";
    }

    /** The water in this column of the box is the build's own (a pool it filled, and is started again): the schematic wants it at head height, and
     *  above what it wants there is no more. More of it on top is a sea or a lake the site lies in, whatever water the build has itself. */
    private static boolean ownWater(Minecraft mc, Schem schem, BlockPos origin, int x, int z) {
        int y = 1;
        while (y < schem.sy && mcb.mc.BlockFacts.state(schem.get(x, y, z)).getFluidState().is(net.minecraft.tags.FluidTags.WATER)) y++;
        return y > 1 && !mc.level.getFluidState(origin.offset(x, y, z)).is(net.minecraft.tags.FluidTags.WATER);
    }
}
