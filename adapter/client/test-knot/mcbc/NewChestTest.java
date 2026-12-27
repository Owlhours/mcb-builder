package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import mcb.schem.Schem;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A chest the bot puts down at the site while its build waits for a fetch is the build's when it goes on (seen: the bag's
 *  718 cobblestone lay in one the build did not know, and it waited for them for good). */
class NewChestTest {
    private static final BlockPos FEET = new BlockPos(8, 80, 8), BOX = FEET.offset(3, 0, 0), KNOWN = FEET.offset(0, 0, 3), NEW = FEET.offset(0, 0, -2), PLAYERS = FEET.offset(-2, 0, 0);

    @AfterEach void end() { Driver.supplies.clear(); }

    private static List<BlockPos> found(Job job) { return job.newChests().stream().map(c -> c.pos).toList(); }

    private static Job job(Minecraft mc, boolean unwatched) {
        mcb.mc.BlockFacts.install();
        mcb.build.StateInfo.init();
        char glass = (char) Block.getId(Blocks.GLASS.defaultBlockState());
        return new Job(mc, "t", new Schem(2, 1, 2, new char[] {glass, glass, glass, glass}), BOX.getX(), BOX.getY(), BOX.getZ(), Driver.supplies,
            unwatched ? new BuildSetup(32, false, false, false, 1, false, true, true, true, true, false, () -> false, b -> { }) : BuildSetup.PLAYER);
    }

    @Test
    void theBotsNewChestIsTakenInAndNoOther() {
        Minecraft mc = TestWorld.fresh(FEET);
        Driver.supplies.clear();
        for (BlockPos p : List.of(KNOWN, PLAYERS)) TestWorld.put(p, Blocks.CHEST.defaultBlockState());
        SupplyBook.addOwn(KNOWN);
        Job job = job(mc, true);
        assertEquals(List.of(), found(job), "nothing new yet");
        TestWorld.put(NEW, Blocks.CHEST.defaultBlockState());
        SupplyBook.addOwn(NEW);
        Driver.supplies.add(PLAYERS);   // (named by the player while it builds: not the bot's)
        assertEquals(List.of(NEW), found(job));
        TestWorld.put(NEW, Blocks.AIR.defaultBlockState());
        assertEquals(List.of(), found(job), "gone again");
    }

    @Test
    void aBuildThatWasNotGatheredForIsLeftAsItIs() {
        Minecraft mc = TestWorld.fresh(FEET);
        Driver.supplies.clear();
        Job job = job(mc, false);
        TestWorld.put(NEW, Blocks.CHEST.defaultBlockState());
        SupplyBook.addOwn(NEW);
        assertEquals(List.of(), found(job));
    }

    /** Over low ground the site's chests stood on a tree's crown, the bot beside them on leaves; the build found no floor
     *  there, left them out and ended "not started: short of" all that lay in them. */
    @Test
    void aChestOnATreeTopIsTheBuilds() {
        Minecraft mc = TestWorld.fresh(FEET);
        Driver.supplies.clear();
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) for (int y = -5; y <= -1; y++)
            TestWorld.put(KNOWN.offset(x, y, z), (y == -1 && Math.abs(x) + Math.abs(z) <= 1 ? Blocks.OAK_LEAVES : Blocks.AIR).defaultBlockState());
        TestWorld.put(KNOWN, Blocks.CHEST.defaultBlockState());
        SupplyBook.addOwn(KNOWN);
        assertEquals(List.of(KNOWN), job(mc, true).containers.stream().map(c -> c.pos).toList());
    }
}
