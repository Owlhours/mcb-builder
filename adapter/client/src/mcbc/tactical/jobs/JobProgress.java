package mcbc.tactical.jobs;

import java.util.Objects;

/** Work done so far: {@code completed} of {@code total} in {@code unit}, with the executor's status line. */
public record JobProgress(long completed, long total, String unit, String checkpoint) {
    public JobProgress {
        if (completed < 0 || total < 0 || completed > total) {
            throw new IllegalArgumentException("progress must satisfy 0 <= completed <= total");
        }
        Objects.requireNonNull(unit, "unit");
        Objects.requireNonNull(checkpoint, "checkpoint");
    }
}
