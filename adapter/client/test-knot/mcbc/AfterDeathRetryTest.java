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

/** (autoResumeAfterDeath) A restart that can't be is not tried on every tick. */
class AfterDeathRetryTest {
    @AfterEach void end() { Driver.job = null; }

    @Test void itWaitsBeforeItTriesAgain() {
        Minecraft mc = TestWorld.fresh(new BlockPos(8, 80, 8));
        mcb.mc.BlockFacts.install();
        mcb.build.StateInfo.init();
        Job job = new Job(mc, "t", new Schem(1, 1, 1, new char[] {(char) Block.getId(Blocks.GLASS.defaultBlockState())}), 12, mc.level.getMaxY(), 8, List.of());   // (does not fit under the top of the world)
        job.afterDeath();
        job.resumeAsked = true;   // (the same way as the automatic one, without the look for danger, which this world has no players for)
        job.afterDeath();
        assertEquals(-200, job.ticksSinceRespawn);
        job.afterDeath();
        assertEquals(-199, job.ticksSinceRespawn);
        job.resumeAsked = true;   // (the player's own /mcbc resume does not wait)
        job.afterDeath();
        assertEquals(-200, job.ticksSinceRespawn);
    }
}
