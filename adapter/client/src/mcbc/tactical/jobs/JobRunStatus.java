package mcbc.tactical.jobs;

/** Lifecycle of an area job. BLOCKED = paused (by the player, or because something else took the player). */
public enum JobRunStatus {
    QUEUED,
    RUNNING,
    BLOCKED,
    SUCCEEDED,
    FAILED,
    CANCELLED;

    public boolean terminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED;
    }
}
