package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import mcb.build.Site;
import mcb.schem.Schem;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

/** Without supply chests the player's cell stands in for the supply place, the end of every way out, and stays empty: so it must not be a
 *  cell of the build (seen: one block never placed). */
class ReturnCellTest {
    private static final BlockPos FEET = new BlockPos(8, 80, 8);

    /** The place that stands in for the supply chests, for a build of 2 x 1 x 2 glass blocks with its corner at {@code box}. */
    private static BlockPos place(Minecraft mc, BlockPos box) throws Exception {
        mcb.mc.BlockFacts.install();
        mcb.build.StateInfo.init();
        char glass = (char) Block.getId(Blocks.GLASS.defaultBlockState());
        Job job = new Job(mc, "t", new Schem(2, 1, 2, new char[] {glass, glass, glass, glass}), box.getX(), box.getY(), box.getZ(), List.of());
        Site s = new Site(job.target, box.getX(), box.getY(), box.getZ(), null);
        var m = Job.class.getDeclaredMethod("addPlaceholders", Site.class);
        m.setAccessible(true);
        m.invoke(job, s);
        assertEquals(1, s.stock.size());
        Site.Stock st = s.stock.get(0);
        assertEquals(st.ax + 0.5, st.px);
        assertEquals(st.az + 0.5, st.pz);
        return new BlockPos(st.ax, st.ay, st.az);
    }

    private static boolean inside(BlockPos p, BlockPos box) {
        return p.getX() >= box.getX() && p.getX() < box.getX() + 2 && p.getZ() >= box.getZ() && p.getZ() < box.getZ() + 2;
    }

    @Test
    void aPlayerInsideTheBuildReturnsToTheCellBesideIt() throws Exception {
        for (int dx = 0; dx < 2; dx++) for (int dz = 0; dz < 2; dz++) {
            Minecraft mc = TestWorld.fresh(FEET);
            BlockPos box = FEET.offset(-dx, 0, -dz), at = place(mc, box);
            assertFalse(inside(at, box), "in the build: " + at + ", box " + box);
            assertEquals(1, at.distManhattan(FEET), "not the nearest: " + at);
        }
    }

    @Test
    void itIsACellToStandIn() throws Exception {
        Minecraft mc = TestWorld.fresh(FEET);   // (the two cells next to the player outside the box: a wall)
        TestWorld.put(FEET.west(), Blocks.STONE.defaultBlockState());
        TestWorld.put(FEET.north(), Blocks.STONE.defaultBlockState());
        BlockPos at = place(mc, FEET);
        assertFalse(inside(at, FEET), "in the build: " + at);
        assertTrue(mc.level.getBlockState(at).isAir() && mc.level.getBlockState(at.above()).isAir(), "not free: " + at);
        assertEquals(Blocks.STONE, mc.level.getBlockState(at.below()).getBlock());
    }

    @Test
    void aPlayerBesideTheBuildReturnsToWhereItStood() throws Exception {
        assertEquals(FEET, place(TestWorld.fresh(FEET), FEET.offset(1, 0, 0)));
        assertEquals(FEET, place(TestWorld.fresh(FEET), FEET.offset(-3, 0, -3)));
    }
}
