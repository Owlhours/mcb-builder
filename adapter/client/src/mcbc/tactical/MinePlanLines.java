package mcbc.tactical;

import mcbc.tactical.jobs.JobRunView;
import mcbc.tactical.operation.AreaWorkEstimate;
import mcbc.tactical.planning.MinePlan;
import mcbc.tactical.planning.MinePlanBlocker;
import mcbc.tactical.planning.MinePlanRequest;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Pure text for the Mine plan preview. Counts come only from the displayed {@link MinePlan}; no line
 * turns a target count into a duration, and every line says plainly that nothing is mined.
 */
final class MinePlanLines {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private MinePlanLines() {
    }

    static String hotbarTitle(TacticalJobWorkflow.MinePreview preview, boolean compact) {
        AreaWorkEstimate e = estimate(preview);
        if (compact) {
            return switch (preview.state()) {
                case READY -> "MINE T" + e.targets() + " P" + e.protectedTotal() + " S" + e.skippedTotal() + " U"
                    + e.unknown() + " - plan only";
                case BLOCKED -> "MINE BLOCKED: " + shortReason(preview);
                case STALE -> "MINE STALE: replanning";
                case PLANNING -> "MINE PLANNING";
            };
        }
        return switch (preview.state()) {
            case READY -> "MINE PLAN - READY TO RECORD (never mines in this build)";
            case BLOCKED -> "MINE PLAN - BLOCKED";
            case STALE -> "MINE PLAN - STALE, REPLANNING";
            case PLANNING -> "MINE PLAN - PLANNING";
        };
    }

    /** Replaces the compact HUD mode line while Mine is selected. */
    static String hudLine(TacticalJobWorkflow.MinePreview preview) {
        String filter = preview.choice() == MinePlanRequest.PredicateChoice.ALL_BREAKABLE ? "all" : "match";
        return "F filter:" + filter + " | Enter records plan (no mining)";
    }

    /** Two lines for the full-density plan strip above the hotbar. */
    static List<String> strip(TacticalJobWorkflow.MinePreview preview, int overlayCount, int overlayTotal) {
        AreaWorkEstimate e = estimate(preview);
        String filter = "filter [F]: " + filter(preview);
        return switch (preview.state()) {
            case READY -> List.of(
                counts(e),
                filter + " | seen " + TIME.format(e.observedAt()) + " | plan " + e.digest().substring(0, 8)
                    + " | overlay " + overlayCount + "/" + overlayTotal);
            case BLOCKED -> List.of(
                "BLOCKED: " + longReason(preview),
                "unknown " + unknownTotal(preview) + " (region " + unknownRegion(preview) + ", margin "
                    + unknownMargin(preview) + ") | " + filter);
            case STALE -> List.of(
                "STALE: terrain changed; re-planning after 10 quiet ticks (CONFIRM disabled)",
                (e == null ? "no previous counts" : "previous " + counts(e)) + " | " + filter);
            case PLANNING -> List.of("PLANNING: observing loaded terrain", filter);
        };
    }

    static String queuedFeedback(JobRunView run) {
        if (run.estimate().isEmpty()) return "Queued " + run.operationKey().typeId().value() + ".";
        AreaWorkEstimate e = run.estimate().get();
        return "Mine queued: " + e.targets() + " targets, " + e.protectedTotal() + " protected, "
            + e.skippedTotal() + " skipped, " + e.unknown() + " unknown.";
    }

    static String filter(TacticalJobWorkflow.MinePreview preview) {
        if (preview.choice() == MinePlanRequest.PredicateChoice.ALL_BREAKABLE) return "all breakable";
        MinePlan plan = preview.plan();
        if (plan != null && plan.predicate().isPresent()) return "match " + String.join("+", plan.predicate().get().blockIds());
        return "match first anchor";
    }

    private static String counts(AreaWorkEstimate e) {
        return "targets " + e.targets() + " | protected " + e.protectedTotal() + " | skipped " + e.skippedTotal()
            + " | unknown " + e.unknown() + " | ETA unknown";
    }

    private static AreaWorkEstimate estimate(TacticalJobWorkflow.MinePreview preview) {
        return preview.plan() == null ? null : preview.plan().estimate().orElse(null);
    }

    private static String shortReason(TacticalJobWorkflow.MinePreview preview) {
        MinePlanBlocker blocker = preview.blocker();
        return blocker == null ? "unknown" : blocker.shortText();
    }

    private static String longReason(TacticalJobWorkflow.MinePreview preview) {
        MinePlanBlocker blocker = preview.blocker();
        return blocker == null ? "unknown" : blocker.longText(preview.detail());
    }

    private static int unknownTotal(TacticalJobWorkflow.MinePreview preview) {
        return preview.plan() == null ? 0 : preview.plan().unknownTotal();
    }

    private static int unknownRegion(TacticalJobWorkflow.MinePreview preview) {
        return preview.plan() == null ? 0 : preview.plan().unknownRegion();
    }

    private static int unknownMargin(TacticalJobWorkflow.MinePreview preview) {
        return preview.plan() == null ? 0 : preview.plan().unknownMargin();
    }
}
