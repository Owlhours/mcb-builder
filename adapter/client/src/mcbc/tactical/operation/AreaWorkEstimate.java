package mcbc.tactical.operation;

import java.time.Instant;
import java.util.Objects;

/**
 * Frozen work quantity of one area plan: every region cell is counted exactly once. It carries no
 * candidate positions, no resource consumption and no duration; target count is not a time estimate.
 */
public record AreaWorkEstimate(
    int plannerVersion,
    long regionVolume,
    int targets,
    int unknown,
    int protectedBlockEntity,
    int protectedUnbreakable,
    int protectedDenylisted,
    int protectedEnvironment,
    int skippedClearance,
    int skippedGravity,
    int skippedSupport,
    int empty,
    int nonMatching,
    int toolRequiredTargets,
    EstimateBasis basis,
    Instant observedAt,
    String digest
) {
    public AreaWorkEstimate {
        if (plannerVersion < 1) throw new IllegalArgumentException("planner version must be positive");
        if (regionVolume < 1) throw new IllegalArgumentException("region volume must be positive");
        int[] counts = {targets, unknown, protectedBlockEntity, protectedUnbreakable, protectedDenylisted,
            protectedEnvironment, skippedClearance, skippedGravity, skippedSupport, empty, nonMatching,
            toolRequiredTargets};
        for (int count : counts) {
            if (count < 0) throw new IllegalArgumentException("estimate counts must not be negative");
        }
        long sum = (long) targets + unknown + protectedBlockEntity + protectedUnbreakable + protectedDenylisted
            + protectedEnvironment + skippedClearance + skippedGravity + skippedSupport + empty + nonMatching;
        if (sum != regionVolume) throw new IllegalArgumentException("estimate categories must sum to the region volume");
        if (toolRequiredTargets > targets) throw new IllegalArgumentException("tool-required targets exceed targets");
        Objects.requireNonNull(basis, "basis");
        Objects.requireNonNull(observedAt, "observedAt");
        Objects.requireNonNull(digest, "digest");
        if (!digest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("digest must be 64 lowercase hex");
    }

    public int protectedTotal() {
        return protectedBlockEntity + protectedUnbreakable + protectedDenylisted + protectedEnvironment;
    }

    public int skippedTotal() {
        return skippedClearance + skippedGravity + skippedSupport;
    }

    /** Known targets not yet done. Nothing executes in 05a, so this is always the target count. */
    public int pending() {
        return targets;
    }
}
