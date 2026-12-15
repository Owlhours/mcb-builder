package mcb.b2p;

import java.util.HashMap;
import java.util.Map;

/**
 * The plan metrics of SPEC §10.1: one shared counter for every planner's plans (both are converted to B2P first).
 * The counts are taken during the validator's replay ({@link Validator}), so "the replayed feet" and "the replayed
 * walk graph" are exactly the validator's. {@link #of} replays a trace in count-all mode and returns its metrics.
 *
 * <p>{@code outcome} is SOLVED for every trace: a B2P trace carries a plan, and a refusal has no trace (§10.1 leaves
 * every other metric empty for a refusal). Whether the plan is valid is the validator's verdict, printed next to it.
 */
public final class Metrics {
    public int steps, putSchem, putStruct, attach, liftUp, liftDown, lifts, liftsUnder, liftsSide1, liftsSide2;
    public int liftCellsReused, jumpPlaces, edgePlaces, moves, returns, returnsDrop, returnsFlat;
    public long walkDist, dropSum;
    public int dropMax, peakY = Integer.MIN_VALUE, finalY = Integer.MIN_VALUE;
    public String outcome = "SOLVED";
    /** LIFT_UP count per cell, for lift_cells_reused */
    final Map<Long, Integer> liftUpsAt = new HashMap<>();

    public static Metrics of(B2p t) { return Validator.check(t, Validator.Mode.COUNT_ALL, false).metrics; }

    void feet(int y) { if (y > peakY) peakY = y; finalY = y; }
    void liftUpAt(long c) { if (liftUpsAt.merge(c, 1, Integer::sum) == 2) liftCellsReused++; }

    /** "key=value ..." in the order of §10.1. */
    @Override public String toString() {
        return "steps=" + steps + " put_schem=" + putSchem + " put_struct=" + putStruct + " attach=" + attach
            + " lift_up=" + liftUp + " lift_down=" + liftDown + " lifts=" + lifts + " lifts_under=" + liftsUnder
            + " lifts_side1=" + liftsSide1 + " lifts_side2=" + liftsSide2 + " lift_cells_reused=" + liftCellsReused
            + " jump_places=" + jumpPlaces + " edge_places=" + edgePlaces + " moves=" + moves + " walk_dist=" + walkDist
            + " returns=" + returns + " returns_drop=" + returnsDrop + " returns_flat=" + returnsFlat
            + " drop_sum=" + dropSum + " drop_max=" + dropMax
            + " peak_y=" + (peakY == Integer.MIN_VALUE ? "-" : String.valueOf(peakY))
            + " final_y=" + (finalY == Integer.MIN_VALUE ? "-" : String.valueOf(finalY)) + " outcome=" + outcome;
    }
}
