package mcbc.tactical;

import mcbc.tactical.planning.MinePlan;
import mcbc.tactical.planning.MinePlanBlocker;
import mcbc.tactical.planning.MinePlanRequest;
import mcbc.tactical.planning.MinePlanner;

/** Observes current terrain and plans one Mine request. The production source samples this client's loaded chunks. */
interface MinePlanSource {
    /** Never plans: used by workflows that were built without an observer (tests, legacy constructors). */
    MinePlanSource UNAVAILABLE = (request, trigger) -> MinePlanner.blocked(request, MinePlanBlocker.NO_WORLD, 0);

    MinePlan plan(MinePlanRequest request, String trigger);

    /** Record the outcome of a confirmation attempt for evidence; {@code runId} is null unless recorded. */
    default void report(MinePlan plan, String trigger, String outcome, String runId) {
    }
}
