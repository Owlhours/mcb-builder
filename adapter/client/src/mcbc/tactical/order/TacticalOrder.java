package mcbc.tactical.order;

import net.minecraft.core.BlockPos;

/**
 * An intent produced by the tactical UI.
 *
 * <p>The view emits orders instead of calling Baritone itself; an {@link TacticalOrderSink} decides
 * who carries them out (today: the local player, through Baritone).</p>
 */
public sealed interface TacticalOrder permits TacticalOrder.Move, AreaOrder {
    /** Move to a world column. Y is retained for feedback, but Baritone may ignore it. */
    record Move(BlockPos destination, boolean ignoreY) implements TacticalOrder {
    }
}
