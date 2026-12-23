package mcbc.tactical;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.pathing.goals.GoalGetToBlock;
import baritone.api.pathing.goals.GoalXZ;
import mcbc.Baritones;
import net.minecraft.core.BlockPos;

/** The few Baritone calls Tactical View makes itself. Load only when {@link Baritones#present()}. */
public final class BaritoneMoves {
    private BaritoneMoves() { }

    private static IBaritone primary() {
        return BaritoneAPI.getProvider().getPrimaryBaritone();
    }

    public static boolean busy() {
        IBaritone b = primary();
        return b.getCustomGoalProcess().isActive() || b.getPathingBehavior().isPathing();
    }

    public static boolean pathing() {
        return primary().getPathingBehavior().isPathing();
    }

    public static void cancelEverything() {
        primary().getPathingBehavior().cancelEverything();
    }

    public static void moveTo(BlockPos destination, boolean ignoreY) {
        primary().getCustomGoalProcess().setGoalAndPath(ignoreY
            ? new GoalXZ(destination.getX(), destination.getZ())
            : new GoalGetToBlock(destination));
    }
}
