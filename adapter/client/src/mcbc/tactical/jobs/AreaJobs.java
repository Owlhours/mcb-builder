package mcbc.tactical.jobs;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.TypeAdapter;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import mcbc.tactical.Log;
import mcbc.tactical.operation.AreaOperationSpec;
import mcbc.tactical.operation.AreaScopedSpec;
import mcbc.tactical.operation.MineSpec;
import mcbc.tactical.operation.OperationCatalog;
import mcbc.tactical.operation.OperationSpecSnapshot;

/**
 * The area-job queue and history of this client, kept in {@code config/mcb-client/area-jobs.json} so a restart shows
 * what happened. Every change is written at once. A job that was running or paused when the game stopped comes back
 * queued and is not started by itself. Client thread only.
 */
public final class AreaJobs {
    private static final int KEEP_FINISHED = 64;

    /** One job as stored. */
    private static final class Entry {
        String id;
        JobRunStatus status;
        AreaOperationSpec area;
        MineSpec mine;
        Instant createdAt;
        Instant updatedAt;
        Instant startedAt;
        Instant terminalAt;
        Instant activeSince;
        Instant blockedSince;
        long activeMillis;
        long blockedMillis;
        int attempt;
        JobProgress progress;
        String reason = "";
        String latestIssue = "";
        boolean earlier;

        OperationSpecSnapshot spec() {
            return mine != null ? mine : area;
        }
    }

    private static final Map<String, Entry> JOBS = new LinkedHashMap<>();
    private static Path file;
    private static String unavailable = "not initialised";

    private AreaJobs() { }

    /** Loads the stored jobs (once). Jobs that were running or paused come back queued. */
    public static synchronized void initialize(Path configDir) {
        if (file != null) return;
        file = configDir.resolve("mcb-client").resolve("area-jobs.json");
        unavailable = null;
        try {
            if (Files.exists(file)) {
                List<Entry> stored = gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<List<Entry>>() { }.getType());
                if (stored != null) for (Entry e : stored) {
                    if (e == null || e.id == null || e.status == null || e.spec() == null) continue;
                    e.earlier = true;
                    if (e.status == JobRunStatus.RUNNING || e.status == JobRunStatus.BLOCKED) {
                        e.status = JobRunStatus.QUEUED;
                        e.reason = "interrupted when the game stopped; start it again from Jobs";
                        e.activeSince = null;
                        e.blockedSince = null;
                    }
                    JOBS.put(e.id, e);
                }
            }
        } catch (IOException | RuntimeException failure) {
            Log.LOG.warn("mcb-client: could not read {} ({}); starting with an empty job list", file, failure.toString());
        }
    }

    /** Null when jobs can be recorded, else why not. */
    public static synchronized String unavailable() {
        return unavailable;
    }

    public static synchronized void requireAvailable() {
        if (unavailable != null) throw new IllegalStateException(unavailable);
    }

    public static synchronized JobRunView create(OperationSpecSnapshot spec) {
        if (unavailable != null) throw new IllegalStateException(unavailable);
        Entry e = new Entry();
        e.id = UUID.randomUUID().toString();
        e.status = JobRunStatus.QUEUED;
        if (spec instanceof MineSpec m) e.mine = m;
        else e.area = (AreaOperationSpec) spec;
        e.createdAt = e.updatedAt = Instant.now();
        e.reason = "queued";
        JOBS.put(e.id, e);
        save();
        return view(e);
    }

    public static synchronized Optional<JobRunView> find(JobRunId id) {
        Entry e = id == null ? null : JOBS.get(id.value());
        return e == null ? Optional.empty() : Optional.of(view(e));
    }

    public static synchronized Optional<OperationSpecSnapshot> operationSpec(JobRunId id) {
        Entry e = id == null ? null : JOBS.get(id.value());
        return e == null ? Optional.empty() : Optional.of(e.spec());
    }

    /** Every job, oldest first. */
    public static synchronized List<JobRunView> projection() {
        List<JobRunView> out = new ArrayList<>(JOBS.size());
        for (Entry e : JOBS.values()) out.add(view(e));
        return out;
    }

    // ---- changes made by the runner and the GUI ----------------------------------------------------------------------
    public static synchronized void start(JobRunId id, String reason) {
        Entry e = live(id);
        if (e == null) return;
        Instant now = Instant.now();
        closeClocks(e, now);
        if (e.status == JobRunStatus.QUEUED) e.attempt++;
        if (e.startedAt == null) e.startedAt = now;
        e.status = JobRunStatus.RUNNING;
        e.activeSince = now;
        e.reason = reason;
        e.earlier = false;
        touch(e, now);
    }

    public static synchronized void progress(JobRunId id, JobProgress progress) {
        Entry e = live(id);
        if (e == null || progress == null) return;
        e.progress = progress;
        touch(e, Instant.now());
    }

    public static synchronized void block(JobRunId id, String reason) {
        Entry e = live(id);
        if (e == null) return;
        Instant now = Instant.now();
        closeClocks(e, now);
        e.status = JobRunStatus.BLOCKED;
        e.blockedSince = now;
        e.reason = reason;
        e.latestIssue = reason;
        touch(e, now);
    }

    public static synchronized void complete(JobRunId id, boolean success, String detail, JobProgress progress) {
        Entry e = live(id);
        if (e == null) return;
        Instant now = Instant.now();
        closeClocks(e, now);
        e.status = success ? JobRunStatus.SUCCEEDED : JobRunStatus.FAILED;
        if (progress != null) e.progress = progress;
        e.terminalAt = now;
        e.reason = detail == null || detail.isEmpty() ? (success ? "done" : "failed") : detail;
        if (!success) e.latestIssue = e.reason;
        touch(e, now);
    }

    public static synchronized JobRunView cancel(JobRunId id, String reason) {
        Entry e = JOBS.get(id.value());
        if (e == null) throw new IllegalArgumentException("no such job");
        if (!e.status.terminal()) {
            Instant now = Instant.now();
            closeClocks(e, now);
            e.status = JobRunStatus.CANCELLED;
            e.terminalAt = now;
            e.reason = reason;
            touch(e, now);
        }
        return view(e);
    }

    private static Entry live(JobRunId id) {
        Entry e = id == null ? null : JOBS.get(id.value());
        return e == null || e.status.terminal() ? null : e;
    }

    private static void closeClocks(Entry e, Instant now) {
        if (e.activeSince != null) e.activeMillis += Duration.between(e.activeSince, now).toMillis();
        if (e.blockedSince != null) e.blockedMillis += Duration.between(e.blockedSince, now).toMillis();
        e.activeSince = null;
        e.blockedSince = null;
    }

    private static void touch(Entry e, Instant now) {
        e.updatedAt = now;
        save();
    }

    private static JobRunView view(Entry e) {
        Instant now = Instant.now();
        long active = e.activeMillis + (e.activeSince == null ? 0 : Duration.between(e.activeSince, now).toMillis());
        long blocked = e.blockedMillis + (e.blockedSince == null ? 0 : Duration.between(e.blockedSince, now).toMillis());
        Instant end = e.terminalAt != null ? e.terminalAt : now;
        long wall = e.startedAt == null ? 0 : Duration.between(e.startedAt, end).toMillis();
        OptionalLong remaining = OptionalLong.empty();
        if (e.status == JobRunStatus.RUNNING && e.progress != null && e.progress.total() > 0 && e.progress.completed() > 0 && active > 5000) {
            double done = e.progress.completed() / (double) e.progress.total();
            remaining = OptionalLong.of(Math.round(active * (1 - done) / done));
        }
        OperationSpecSnapshot spec = e.spec();
        AreaScopedSpec area = spec instanceof AreaScopedSpec a ? a : null;
        boolean runnable = mcbc.tactical.AreaJobRunner.executable(spec.operationKey());
        return new JobRunView(new JobRunId(e.id), e.status, spec.operationKey(),
            Optional.ofNullable(area == null ? null : area.world()), Optional.ofNullable(area == null ? null : area.region()),
            e.createdAt, e.updatedAt, Optional.ofNullable(e.startedAt), Optional.ofNullable(e.terminalAt), e.attempt,
            Optional.ofNullable(e.progress), wall, active, blocked, remaining, e.reason == null ? "" : e.reason,
            e.latestIssue == null ? "" : e.latestIssue, Optional.ofNullable(e.mine == null ? null : e.mine.estimate()),
            runnable ? Optional.empty() : Optional.of(OperationCatalog.standard().require(spec.operationKey()).presentation().name()
                + " " + mcbc.tactical.ops.AreaTasks.NOT_AVAILABLE),
            e.earlier);
    }

    private static void save() {
        if (file == null) return;
        // finished jobs beyond the newest KEEP_FINISHED are dropped
        int finished = 0;
        for (Entry e : JOBS.values()) if (e.status.terminal()) finished++;
        var it = JOBS.values().iterator();
        while (finished > KEEP_FINISHED && it.hasNext()) {
            if (it.next().status.terminal()) {
                it.remove();
                finished--;
            }
        }
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, gson().toJson(new ArrayList<>(JOBS.values())), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException failure) {
            Log.LOG.warn("mcb-client: could not write {}: {}", file, failure.toString());
        }
    }

    private static Gson gson() {
        return new GsonBuilder().setPrettyPrinting().registerTypeAdapter(Instant.class, new TypeAdapter<Instant>() {
            @Override public void write(JsonWriter out, Instant value) throws IOException {
                if (value == null) out.nullValue(); else out.value(value.toString());
            }
            @Override public Instant read(JsonReader in) throws IOException {
                if (in.peek() == JsonToken.NULL) { in.nextNull(); return null; }
                return Instant.parse(in.nextString());
            }
        }).create();
    }
}
