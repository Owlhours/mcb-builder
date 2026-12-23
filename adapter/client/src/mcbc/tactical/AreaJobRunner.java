package mcbc.tactical;

import mcbc.Keys;
import mcbc.TacticalWatch;
import mcbc.tactical.jobs.AreaJobs;
import mcbc.tactical.jobs.JobProgress;
import mcbc.tactical.jobs.JobRunId;
import mcbc.tactical.jobs.JobRunStatus;
import mcbc.tactical.jobs.JobRunView;

import mcbc.tactical.Log;
import mcbc.tactical.model.BlockRegion;
import mcbc.tactical.model.WorldRef;
import mcbc.tactical.operation.MinePredicate;
import mcbc.tactical.operation.MineSpec;
import mcbc.tactical.operation.OperationCatalog;
import mcbc.tactical.operation.OperationKey;
import mcbc.tactical.ops.AreaTask;
import mcbc.tactical.ops.AreaTasks;
import mcbc.tactical.ops.MineTask;
import mcbc.tactical.order.AreaOperationKind;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import mcbc.tactical.ui.Gfx;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/**
 * Runs confirmed area jobs on this client, one at a time, in confirmation order. Every state change (start, progress,
 * pause, end) is recorded in {@link AreaJobs}, so the Jobs panel and its history show real state. Only jobs confirmed in
 * this session run; jobs left over from an earlier session stay queued until started or cancelled from the Jobs panel.
 *
 * <p>Taking control back: outside Tactical View's watch mode a fresh press of a movement, jump, sneak, attack or
 * use key pauses the job (the player has the controls at once); in watch mode Esc pauses it. Pause is recorded as
 * BLOCKED, resume as RUNNING. Client thread only.</p>
 */
public final class AreaJobRunner {
    public static final AreaJobRunner INSTANCE = new AreaJobRunner();
    private static final int REPORT_TICKS = 40;

    private final ArrayDeque<JobRunId> queue = new ArrayDeque<>();
    private JobRunId current;
    private AreaOperationKind currentKind;
    private AreaTask task;
    private BlockPos min;
    private BlockPos max;
    private boolean paused;
    private String pauseReason = "";
    private long reportedPermille = -1;
    private int ticksSinceReport;
    private final Set<KeyMapping> heldAtStart = new HashSet<>();
    private String lastOutcome;

    private AreaJobRunner() {
    }

    // ---- queries for the GUI ----------------------------------------------------------------------------------------
    /** The job this client is working on (running or paused), or null. */
    public JobRunId current() { return current; }

    public boolean active() { return current != null && !paused; }

    public boolean paused() { return current != null && paused; }

    public String pauseReason() { return pauseReason; }

    public boolean owns(JobRunId id) { return id != null && (id.equals(current) || queue.contains(id)); }

    public int waiting() { return queue.size(); }

    AreaOperationKind currentKind() { return currentKind; }

    /** The current job's operation name ("Clear"), or "An area job". */
    String currentName() { return currentKind == null ? "An area job" : currentKind.displayName(); }

    public String status() { return task == null ? "" : task.status(); }

    public float progress() { return task == null ? -1 : task.progress(); }

    /** The last finished job's one-line outcome, once; null when there is nothing new. */
    String takeOutcome() {
        String out = lastOutcome;
        lastOutcome = null;
        return out;
    }

    /** Executors exist for this operation in this build. */
    static boolean available(OperationKey key) {
        try {
            return AreaTasks.available(AreaOperationAdapter.kind(key));
        }
        catch (IllegalArgumentException unknown) {
            return false;
        }
    }

    // ---- commands -----------------------------------------------------------------------------------------------------
    /** Queue a run that was just confirmed (or a leftover queued run the player starts). */
    public void enqueue(JobRunId id) {
        if (!owns(id)) queue.addLast(id);
    }

    public void pause(String why) {
        if (current == null || paused) return;
        Minecraft mc = Minecraft.getInstance();
        task.stop(mc);
        paused = true;
        pauseReason = why;
        AreaJobs.block(current, why.startsWith("paused") ? why : "paused: " + why);
    }

    /** Resume the paused job; returns why it cannot resume now (one driver at a time), or null. */
    public String resume() {
        if (current == null || !paused) return null;
        String blocked = PlayerDrive.areaJobBlocker();
        if (blocked != null) return "Not resumed: " + blocked + ".";
        PlayerDrive.cancelMove();
        Minecraft mc = Minecraft.getInstance();
        paused = false;
        pauseReason = "";
        rememberHeldKeys(mc);
        AreaJobs.start(current, "resumed");
        String refused = task.start(mc, min, max);
        if (refused != null) finish(false, refused);
        return null;
    }

    /** Cancel a run this runner owns: queued ones leave the queue; the current one stops at once. */
    public JobRunView cancel(JobRunId id) {
        queue.remove(id);
        if (id.equals(current)) {
            task.stop(Minecraft.getInstance());
            lastOutcome = name() + " cancelled";
            clear();
        }
        return AreaJobs.cancel(id, "cancelled by the player");
    }

    // ---- tick ------------------------------------------------------------------------------------------------------------
    public void tick(Minecraft mc) {
        try {
            if (current == null) {
                // one driver at a time: queued jobs wait while a schematic build holds the player
                if (mc.player != null && mc.level != null && PlayerDrive.areaJobBlocker() == null) startNext(mc);
                return;
            }
            JobRunView run = AreaJobs.find(current).orElse(null);
            if (run == null || run.status().terminal()) {
                task.stop(mc);
                clear();
                return;
            }
            if (paused) return;
            if (mcbc.McbcPort.botDriving()) {
                // a build started some other way (/mcbc in chat): the builder cancels Baritone, so hand over cleanly
                pause("a schematic build took over");
                return;
            }
            if (playerTookControl(mc)) {
                pause("you took control");
                return;
            }
            AreaTask.State state = task.tick(mc);
            switch (state) {
                case DONE -> finish(true, task.status());
                case FAILED -> finish(false, task.status());
                case RUNNING -> report(false);
            }
        }
        catch (RuntimeException failure) {
            // A refused durable append or an executor bug must never reach Minecraft's tick loop.
            Log.LOG.error("mcb-client area job runner", failure);
            if (task != null) {
                try { task.stop(mc); } catch (RuntimeException ignored) { }
            }
            if (current != null) {
                lastOutcome = "Job stopped: " + failure.getMessage();
                try { AreaJobs.complete(current, false, "error: " + failure.getMessage(), null); }
                catch (RuntimeException ignored) { }
            }
            clear();
        }
    }

    private void startNext(Minecraft mc) {
        while (!queue.isEmpty()) {
            JobRunId id = queue.pollFirst();
            JobRunView run = AreaJobs.find(id).orElse(null);
            if (run == null || run.status() != JobRunStatus.QUEUED) continue;
            begin(mc, run);
            return;
        }
    }

    private void begin(Minecraft mc, JobRunView run) {
        current = run.id();
        currentKind = AreaOperationAdapter.kind(run.operationKey());
        paused = false;
        pauseReason = "";
        reportedPermille = -1;
        ticksSinceReport = 0;
        AreaJobs.start(current, "starting");
        task = AreaTasks.create(currentKind);
        if (task == null) {
            finish(false, currentKind.displayName() + " is " + AreaTasks.NOT_AVAILABLE);
            return;
        }
        WorldRef here = TacticalWorldResolver.resolve(mc);
        if (here == null || run.world().isEmpty() || !run.world().get().equals(here)) {
            finish(false, "this job belongs to another world or dimension");
            return;
        }
        if (task instanceof MineTask mine) {
            AreaJobs.operationSpec(run.id()).filter(MineSpec.class::isInstance).map(MineSpec.class::cast)
                .map(MineSpec::predicate).filter(p -> p.mode() == MinePredicate.Mode.BLOCK_IDS)
                .ifPresent(p -> mine.filter(Set.copyOf(p.blockIds())));
        }
        BlockRegion region = run.region().orElse(null);
        if (region == null) {
            finish(false, "job has no area");
            return;
        }
        min = new BlockPos(region.min().x(), region.min().y(), region.min().z());
        max = new BlockPos(region.max().x(), region.max().y(), region.max().z());
        AreaJobs.start(current, "running");
        if (PlayerDrive.cancelMove()) Log.LOG.info("mcb-client area job: cancelled the move order in progress");
        rememberHeldKeys(mc);
        String refused = task.start(mc, min, max);
        if (refused != null) finish(false, refused);
        else Log.LOG.info("mcb-client area job started run={} op={} min={} max={}", current.value(), currentKind, min, max);
    }

    private void finish(boolean success, String detail) {
        if (current == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (task != null) task.stop(mc);
        report(true);
        AreaJobs.complete(current, success, trim(detail), progressNow().orElse(null));
        lastOutcome = name() + (success ? " finished: " : " failed: ") + detail;
        Log.LOG.info("mcb-client area job {} run={} detail={}", success ? "succeeded" : "failed", current.value(), detail);
        clear();
    }

    private String name() {
        return currentKind == null ? "Job" : currentKind.displayName();
    }

    private void clear() {
        current = null;
        currentKind = null;
        task = null;
        paused = false;
        pauseReason = "";
    }

    // ---- facts -----------------------------------------------------------------------------------------------------------
    /** Progress is recorded in thousandths, never going back. */
    private Optional<JobProgress> progressNow() {
        if (task == null) return Optional.empty();
        float p = task.progress();
        if (p < 0) return reportedPermille < 0 ? Optional.empty() : Optional.of(new JobProgress(reportedPermille, 1000, "permille", ""));
        long permille = Math.max(reportedPermille, Math.min(1000, Math.round(p * 1000)));
        return Optional.of(new JobProgress(permille, 1000, "permille", trim(task.status())));
    }

    private void report(boolean force) {
        if (++ticksSinceReport < REPORT_TICKS && !force) return;
        ticksSinceReport = 0;
        Optional<JobProgress> progress = progressNow();
        if (progress.isEmpty() || progress.get().completed() <= reportedPermille && reportedPermille >= 0) return;
        JobRunView run = AreaJobs.find(current).orElse(null);
        if (run == null || run.status() != JobRunStatus.RUNNING) return;
        AreaJobs.progress(current, progress.get());
        reportedPermille = progress.get().completed();
    }

    private static String trim(String s) {
        if (s == null) return "";
        return s.length() > 300 ? s.substring(0, 300) : s;
    }

    // ---- taking control back ---------------------------------------------------------------------------------------------
    private KeyMapping[] controls(Minecraft mc) {
        return new KeyMapping[] {mc.options.keyUp, mc.options.keyDown, mc.options.keyLeft, mc.options.keyRight,
            mc.options.keyJump, mc.options.keyShift, mc.options.keyAttack, mc.options.keyUse};
    }

    private void rememberHeldKeys(Minecraft mc) {
        heldAtStart.clear();
        for (KeyMapping k : controls(mc)) if (Keys.isPressed(k)) heldAtStart.add(k);
    }

    /** A fresh physical press of a control while the player sees the world (no screen, not watching). */
    private boolean playerTookControl(Minecraft mc) {
        // In watch mode the keys drive the tactical camera, and a screen has the keyboard: neither is a takeover,
        // and a key still held when the player gets the world back must be released and pressed again.
        boolean elsewhere = TacticalWatch.pose() != null || mc.gui.screen() != null;
        for (KeyMapping k : controls(mc)) {
            boolean down = Keys.isPressed(k);
            if (!down) heldAtStart.remove(k);
            else if (elsewhere) heldAtStart.add(k);
            else if (!heldAtStart.contains(k)) return true;
        }
        return false;
    }

    /** Registered with {@link OperationCatalog#registerLocalExecutors}: this client can run these operations. */
    public static boolean executable(OperationKey key) {
        return available(key);
    }
}
