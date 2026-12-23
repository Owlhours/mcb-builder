package mcbc.tactical.jobs;

import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;
import mcbc.tactical.model.BlockRegion;
import mcbc.tactical.model.WorldRef;
import mcbc.tactical.operation.AreaWorkEstimate;
import mcbc.tactical.operation.OperationKey;

/** Immutable snapshot of one area job, for the GUI. */
public record JobRunView(
    JobRunId id,
    JobRunStatus status,
    OperationKey operationKey,
    Optional<WorldRef> world,
    Optional<BlockRegion> region,
    Instant createdAt,
    Instant updatedAt,
    Optional<Instant> startedAt,
    Optional<Instant> terminalAt,
    int attempt,
    Optional<JobProgress> progress,
    long wallRuntimeMillis,
    long activeRuntimeMillis,
    long blockedRuntimeMillis,
    OptionalLong remainingMillis,
    String reason,
    String latestIssue,
    Optional<AreaWorkEstimate> estimate,
    Optional<String> executionUnavailable,
    boolean fromEarlierSession
) {
}
