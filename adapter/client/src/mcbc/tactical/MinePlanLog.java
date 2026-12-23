package mcbc.tactical;

import mcbc.tactical.model.BlockRegion;
import mcbc.tactical.operation.AreaWorkEstimate;
import mcbc.tactical.operation.OperationCatalog;
import mcbc.tactical.planning.MinePlan;
import mcbc.tactical.planning.MinePlanRequest;

/** One structured {@code key=value} evidence line per plan outcome, parsed by tools/gate/Scan-Logs.ps1. */
final class MinePlanLog {
    private MinePlanLog() {
    }

    static String line(MinePlan plan, String trigger, String outcome, String runId, long sampleCells, long sampleMs,
                       long planMs) {
        BlockRegion region = plan.request().region();
        AreaWorkEstimate e = plan.estimate().orElse(null);
        String predicate = plan.predicate().map(p -> p.canonical())
            .orElse(plan.request().choice() == MinePlanRequest.PredicateChoice.ALL_BREAKABLE ? "all" : "first-anchor");
        StringBuilder line = new StringBuilder(512);
        line.append("tactical-plan op=").append(OperationCatalog.MINE.typeId()).append('/')
            .append(OperationCatalog.MINE.schemaVersion())
            .append(" trigger=").append(trigger)
            .append(" status=").append(plan.status())
            .append(" blocker=").append(plan.blocker().map(b -> b.code()).orElse("-"))
            .append(" outcome=").append(outcome)
            .append(" run=").append(runId == null ? "-" : runId)
            .append(" dim=").append(plan.request().world().dimensionKey())
            .append(" region=").append(region.min().x()).append(',').append(region.min().y()).append(',')
            .append(region.min().z()).append("..").append(region.max().x()).append(',').append(region.max().y())
            .append(',').append(region.max().z())
            .append(" predicate=").append(predicate)
            .append(" volume=").append(region.volumeSaturated())
            .append(" targets=").append(e == null ? 0 : e.targets())
            .append(" protected=").append(e == null ? 0 : e.protectedTotal())
            .append(" skipped=").append(e == null ? 0 : e.skippedTotal())
            .append(" unknown=").append(e == null ? plan.unknownTotal() : e.unknown())
            .append(" empty=").append(e == null ? 0 : e.empty())
            .append(" other=").append(e == null ? 0 : e.nonMatching())
            .append(" detail=be").append(e == null ? 0 : e.protectedBlockEntity())
            .append(",unb").append(e == null ? 0 : e.protectedUnbreakable())
            .append(",deny").append(e == null ? 0 : e.protectedDenylisted())
            .append(",env").append(e == null ? 0 : e.protectedEnvironment())
            .append(",clr").append(e == null ? 0 : e.skippedClearance())
            .append(",grav").append(e == null ? 0 : e.skippedGravity())
            .append(",sup").append(e == null ? 0 : e.skippedSupport())
            .append(" toolReq=").append(e == null ? 0 : e.toolRequiredTargets())
            .append(" sampleCells=").append(sampleCells)
            .append(" sampleMs=").append(sampleMs)
            .append(" planMs=").append(planMs)
            .append(" observed=").append(e == null ? "-" : e.observedAt().toString())
            .append(" digest=").append(e == null ? "-" : e.digest().substring(0, 16));
        return line.toString();
    }
}
