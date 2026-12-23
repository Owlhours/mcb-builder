package mcbc.tactical;

import mcbc.tactical.jobs.AreaJobs;
import mcbc.tactical.jobs.JobRunView;

import mcbc.tactical.model.WorldRef;
import mcbc.tactical.operation.OperationCatalog;
import mcbc.tactical.operation.OperationKey;
import mcbc.tactical.operation.OperationType;
import mcbc.tactical.planning.MinePlan;
import mcbc.tactical.planning.MinePlanBlocker;
import mcbc.tactical.planning.MinePlanPolicy;
import mcbc.tactical.planning.MinePlanRequest;
import mcbc.tactical.area.AreaSelection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Pure draft/ready/confirm state. The queued job itself lives in {@link AreaJobs}.
 *
 * <p>Order: operation first, then the area, then Confirm. Confirming consumes the operation.</p>
 *
 * <p>Choosing Mine plans the selection against observed terrain. CONFIRM is enabled only for
 * a READY plan whose terrain generation is unchanged, and confirmation re-plans and records only when
 * the fresh digest equals the one on screen, so the recorded counts are exactly the counts shown.</p>
 */
final class TacticalJobWorkflow {
    enum BackResult {
        CLEARED_OPERATION,
        CLEAR_SELECTION,
        CLOSE
    }

    enum MineState {
        PLANNING,
        READY,
        BLOCKED,
        STALE
    }

    /** What the Mine preview shows. {@code plan} is null only when no request could be formed. */
    record MinePreview(MineState state, MinePlan plan, MinePlanBlocker blocker, long detail,
                       MinePlanRequest.PredicateChoice choice) {
    }

    static final String PLAN_CHANGED = "terrain or plan changed since preview; review the updated counts and confirm again";

    private final OperationCatalog catalog;
    private final MinePlanSource planSource;
    private final TerrainChangeTracker tracker;
    private final MinePlanOverlay overlay = new MinePlanOverlay();
    private AreaSelection selectionIdentity;
    private OperationKey selectedOperation;

    private MinePlanRequest.PredicateChoice mineChoice = MinePlanRequest.PredicateChoice.ALL_BREAKABLE;
    private MinePlan minePlan;
    private MinePlanBlocker unplannedBlocker;
    private boolean planned;
    private boolean stale;
    private long planGeneration;
    private long seenGeneration;
    private int currentTick;
    private int plannedAtTick;
    private int lastChangeTick;
    private String pendingTrigger = "select";

    TacticalJobWorkflow(OperationCatalog catalog) {
        this(catalog, MinePlanSource.UNAVAILABLE, new TerrainChangeTracker());
    }

    TacticalJobWorkflow(OperationCatalog catalog, MinePlanSource planSource, TerrainChangeTracker tracker) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.planSource = Objects.requireNonNull(planSource, "planSource");
        this.tracker = Objects.requireNonNull(tracker, "tracker");
    }

    /**
     * The operation is chosen first and the area second, so a new or cleared selection keeps the chosen operation
     * (it only drops a plan made for the old area).
     */
    void synchronize(AreaSelection selection) {
        if (selectionIdentity != selection) {
            selectionIdentity = selection;
            dropPlan("select");
        }
    }

    void choose(OperationKey key) {
        catalog.require(key);
        select(key);
    }

    void chooseSlot(int slot) {
        OperationType type = catalog.atHotbarSlot(slot);
        if (type != null) choose(type.key());
    }

    void cycle(int direction) {
        if (direction == 0) return;
        List<OperationType> entries = catalog.entries();
        int index = -1;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).key().equals(selectedOperation)) index = i;
        }
        int step = direction > 0 ? -1 : 1;
        int next = index < 0 ? (step > 0 ? 0 : entries.size() - 1) : Math.floorMod(index + step, entries.size());
        select(entries.get(next).key());
    }

    /** Switch the Mine filter; the previous plan is dropped and re-planned on the next tick. */
    void togglePredicate() {
        if (!mineSelected()) return;
        mineChoice = mineChoice == MinePlanRequest.PredicateChoice.ALL_BREAKABLE
            ? MinePlanRequest.PredicateChoice.MATCH_FIRST_ANCHOR
            : MinePlanRequest.PredicateChoice.ALL_BREAKABLE;
        dropPlan("filter");
    }

    /**
     * Client-tick driver. Plans on selection, re-plans after {@link MinePlanPolicy#QUIET_TICKS} quiet
     * ticks following a terrain change, and unconditionally once a plan is
     * {@link MinePlanPolicy#MAX_PREVIEW_AGE_TICKS} old (covers chunk unloads, which post no event).
     */
    void tick(int tick, Supplier<WorldRef> world) {
        currentTick = tick;
        if (!mineSelected()) return;
        long generation = tracker.generation();
        if (generation != seenGeneration) {
            seenGeneration = generation;
            if (planned) {
                stale = true;
                lastChangeTick = tick;
            }
        }
        if (!planned) replan(pendingTrigger, world.get());
        else if (stale && tick - lastChangeTick >= MinePlanPolicy.QUIET_TICKS) replan("change", world.get());
        else if (tick - plannedAtTick >= MinePlanPolicy.MAX_PREVIEW_AGE_TICKS) replan("age", world.get());
    }

    JobRunView confirm(AreaSelection currentSelection, WorldRef world) {
        if (!ready() || currentSelection != selectionIdentity) return null;
        if (world == null) return null;
        if (selectedOperation.equals(OperationCatalog.MINE)) return confirmMine(currentSelection, world);
        JobRunView result = AreaJobs.create(AreaOperationAdapter.spec(currentSelection, selectedOperation, world));
        // Confirmation consumes the draft. A repeated click/release cannot enqueue another run.
        selectedOperation = null;
        return result;
    }

    private JobRunView confirmMine(AreaSelection currentSelection, WorldRef world) {
        MinePlan shown = minePlan;
        MinePlanRequest request = AreaOperationAdapter.mineRequest(currentSelection, world, mineChoice);
        MinePlan fresh = planSource.plan(request, "confirm");
        adopt(fresh);
        if (!fresh.ready() || !fresh.request().equals(shown.request()) || !fresh.digest().equals(shown.digest())) {
            planSource.report(fresh, "confirm", "rejected", null);
            throw new IllegalStateException(PLAN_CHANGED);
        }
        JobRunView result = AreaJobs.create(AreaOperationAdapter.mineSpec(request, fresh));
        planSource.report(fresh, "confirm", "recorded", result.id().value());
        selectedOperation = null;
        dropPlan("select");
        return result;
    }

    /** Esc undoes the steps in reverse: the area first (the operation stays armed), then the operation. */
    BackResult back(boolean hasSelection) {
        if (hasSelection) return BackResult.CLEAR_SELECTION;
        if (selectedOperation != null) {
            selectedOperation = null;
            dropPlan("select");
            return BackResult.CLEARED_OPERATION;
        }
        return BackResult.CLOSE;
    }

    void clearOperation() {
        selectedOperation = null;
        dropPlan("select");
    }

    boolean ready() {
        if (selectionIdentity == null || selectedOperation == null) return false;
        if (!selectedOperation.equals(OperationCatalog.MINE)) return true;
        return mineState() == MineState.READY;
    }

    OperationKey selectedOperation() {
        return selectedOperation;
    }

    boolean mineSelected() {
        return selectionIdentity != null && OperationCatalog.MINE.equals(selectedOperation);
    }

    /** Null unless Mine is the selected operation. */
    MineState mineState() {
        if (!mineSelected()) return null;
        if (!planned) return MineState.PLANNING;
        if (stale || tracker.generation() != planGeneration) return MineState.STALE;
        return minePlan != null && minePlan.ready() ? MineState.READY : MineState.BLOCKED;
    }

    MinePreview minePreview() {
        MineState state = mineState();
        if (state == null) return null;
        MinePlanBlocker blocker = minePlan == null ? unplannedBlocker : minePlan.blocker().orElse(null);
        long detail = minePlan == null ? 0 : minePlan.blockerDetail();
        return new MinePreview(state, minePlan, blocker, detail, mineChoice);
    }

    MinePlan minePlan() {
        return minePlan;
    }

    MinePlanRequest.PredicateChoice mineChoice() {
        return mineChoice;
    }

    MinePlanOverlay overlay() {
        return overlay;
    }

    private void select(OperationKey key) {
        if (!key.equals(selectedOperation)) {
            selectedOperation = key;
            dropPlan("select");
        }
    }

    private void replan(String trigger, WorldRef world) {
        if (world == null) {
            adoptUnplanned(MinePlanBlocker.NO_WORLD);
            return;
        }
        MinePlanRequest request;
        try {
            request = AreaOperationAdapter.mineRequest(selectionIdentity, world, mineChoice);
        }
        catch (IllegalArgumentException mismatch) {
            adoptUnplanned(MinePlanBlocker.WRONG_DIMENSION);
            return;
        }
        adopt(planSource.plan(request, trigger));
    }

    private void adopt(MinePlan plan) {
        minePlan = plan;
        unplannedBlocker = null;
        planned = true;
        stale = false;
        plannedAtTick = currentTick;
        if (plan.sampleBox().isPresent()) tracker.watch(plan.sampleBox().get());
        else tracker.clear();
        planGeneration = tracker.generation();
        seenGeneration = planGeneration;
        overlay.fill(plan);
    }

    private void adoptUnplanned(MinePlanBlocker blocker) {
        minePlan = null;
        unplannedBlocker = blocker;
        planned = true;
        stale = false;
        plannedAtTick = currentTick;
        tracker.clear();
        planGeneration = tracker.generation();
        seenGeneration = planGeneration;
        overlay.clear();
    }

    private void dropPlan(String nextTrigger) {
        minePlan = null;
        unplannedBlocker = null;
        planned = false;
        stale = false;
        pendingTrigger = nextTrigger;
        tracker.clear();
        overlay.clear();
    }
}
