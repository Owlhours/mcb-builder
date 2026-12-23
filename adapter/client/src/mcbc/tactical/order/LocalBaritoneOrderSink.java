package mcbc.tactical.order;


/** Executes tactical orders on the player in this Minecraft client. */
public final class LocalBaritoneOrderSink implements TacticalOrderSink {
    @Override
    public boolean submit(TacticalOrder order) {
        if (!mcbc.Baritones.present()) return false;

        if (order instanceof TacticalOrder.Move move) {
            mcbc.tactical.BaritoneMoves.moveTo(move.destination(), move.ignoreY());
            return true;
        }

        return false;
    }
}
