package mcbc.tactical.order;

/** Destination for orders created by the tactical view. */
public interface TacticalOrderSink {
    /** @return true when the order was accepted */
    boolean submit(TacticalOrder order);
}
