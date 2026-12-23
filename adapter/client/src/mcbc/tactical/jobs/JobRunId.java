package mcbc.tactical.jobs;

import java.util.Objects;

/** Identity of one confirmed area job. */
public record JobRunId(String value) {
    public JobRunId {
        Objects.requireNonNull(value, "value");
    }
}
