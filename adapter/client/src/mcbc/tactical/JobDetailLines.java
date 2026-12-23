package mcbc.tactical;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import mcbc.tactical.jobs.JobRunView;
import mcbc.tactical.operation.AreaWorkEstimate;

/** Pure text for the selected-job details panel, formatted from one {@link JobRunView}. */
final class JobDetailLines {
    /** Compact details must fit the nine lines the compact queue panel guarantees. */
    static final int COMPACT_LINES = 9;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
        .withZone(ZoneId.systemDefault());

    private JobDetailLines() {
    }

    static List<String> of(JobRunView run, boolean compact, Instant now) {
        String progress = run.progress().map(p -> p.completed() / 10 + "%" + (p.checkpoint().isEmpty() ? "" : " - " + p.checkpoint())).orElse("none yet");
        String eta = run.remainingMillis().isPresent() ? duration(run.remainingMillis().getAsLong()) : "unknown";
        String state = run.status().name().toLowerCase() + (run.fromEarlierSession() ? " (earlier session)" : "");
        String area = run.region().map(r -> r.min().x() + " " + r.min().y() + " " + r.min().z() + " to "
            + r.max().x() + " " + r.max().y() + " " + r.max().z()).orElse("none");
        ArrayList<String> lines = new ArrayList<>();
        if (compact) {
            lines.add("job: " + brief(run.id().value()) + "  " + run.operationKey().typeId().value() + "/" + state);
            lines.add("reason: " + run.reason());
            lines.add("issue: " + (run.latestIssue().isEmpty() ? "none" : run.latestIssue()));
            lines.add("area: " + area);
            lines.add("progress: " + progress + "  ETA " + eta);
            lines.add("started/ended: " + run.startedAt().map(TIME::format).orElse("-") + "/" + run.terminalAt().map(TIME::format).orElse("-"));
            lines.add("time wall/active/paused: " + duration(run.wallRuntimeMillis()) + "/" + duration(run.activeRuntimeMillis())
                + "/" + duration(run.blockedRuntimeMillis()));
        }
        else {
            lines.add("job: " + run.id().value());
            lines.add("operation: " + run.operationKey().typeId().value());
            lines.add("state: " + state + " - " + run.reason());
            lines.add("area: " + area);
            lines.add("created: " + TIME.format(run.createdAt()) + "  updated: " + TIME.format(run.updatedAt()));
            lines.add("started: " + run.startedAt().map(TIME::format).orElse("not started")
                + "  ended: " + run.terminalAt().map(TIME::format).orElse("not ended"));
            lines.add("time wall/active/paused: " + duration(run.wallRuntimeMillis()) + "/"
                + duration(run.activeRuntimeMillis()) + "/" + duration(run.blockedRuntimeMillis()));
            lines.add("attempt: " + run.attempt() + "  progress: " + progress + "  ETA " + eta);
            lines.add("latest pause/failure: " + (run.latestIssue().isEmpty() ? "none" : run.latestIssue()));
        }
        ArrayList<String> inserted = new ArrayList<>();
        run.executionUnavailable().ifPresent(reason -> inserted.add("cannot run here: " + reason));
        run.estimate().ifPresent(e -> {
            inserted.add("work (known targets): " + e.pending() + " | unknown " + e.unknown());
            if (!compact) {
                inserted.add("not targeted: protected " + e.protectedTotal() + " (be " + e.protectedBlockEntity()
                    + ", unbreakable " + e.protectedUnbreakable() + ", deny " + e.protectedDenylisted() + ", fluid/leaves "
                    + e.protectedEnvironment() + ") | skipped " + e.skippedTotal() + " (clearance " + e.skippedClearance()
                    + ", gravity " + e.skippedGravity() + ", support " + e.skippedSupport() + ") | empty " + e.empty()
                    + " | other " + e.nonMatching());
                inserted.add("needs the right tool for " + e.toolRequiredTargets() + " blocks");
                inserted.add("plan: " + basis(e) + " " + TIME.format(e.observedAt()) + " | planner v"
                    + e.plannerVersion() + " | " + e.digest().substring(0, 8));
            }
        });
        lines.addAll(Math.min(3, lines.size()), inserted);
        if (compact) while (lines.size() > COMPACT_LINES) lines.removeLast();
        return List.copyOf(lines);
    }

    private static String basis(AreaWorkEstimate estimate) {
        return switch (estimate.basis()) {
            case LOADED_CHUNKS -> "loaded chunks";
        };
    }

    static String brief(String value) {
        return value.length() <= 8 ? value : value.substring(0, 8);
    }

    static String duration(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        return "%d:%02d".formatted(seconds / 60, seconds % 60);
    }
}
