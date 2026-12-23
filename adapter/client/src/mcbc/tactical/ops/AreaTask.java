package mcbc.tactical.ops;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/**
 * One area operation running on this client. All calls are on the client thread.
 * The runner owns at most one task at a time and calls {@link #tick} once per client tick.
 */
public interface AreaTask {
    enum State { RUNNING, DONE, FAILED }

    /** Begin work in the inclusive box min..max. Return null if started, else a short reason for the user. */
    String start(Minecraft mc, BlockPos min, BlockPos max);

    State tick(Minecraft mc);

    /** Release keys, cancel pathing, forget state. Also used for pause; must be idempotent. */
    void stop(Minecraft mc);

    /** Short line for the Jobs panel and HUD, e.g. "312 / 2,592 blocks", or the failure reason once FAILED. */
    String status();

    /** 0..1, or a negative number if unknown. */
    float progress();
}
