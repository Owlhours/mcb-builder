package mcbc.tactical.planning;

import mcbc.tactical.model.BlockPoint;
import mcbc.tactical.model.BlockRegion;
import mcbc.tactical.operation.AreaWorkEstimate;
import mcbc.tactical.operation.MinePredicate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Result of one Mine planning pass. Cell lists are packed canonical indices (y descending, z ascending,
 * x ascending): targets, skipped and protected cells index the region; unknown markers index the sample
 * box. A plan is either READY (at least one target) or BLOCKED with a reason; only a NO_TARGETS block
 * keeps its estimate, for display.
 */
public final class MinePlan {
    public enum Status {
        READY,
        BLOCKED
    }

    public static final byte SKIP_CLEARANCE = 1;
    public static final byte SKIP_GRAVITY = 2;
    public static final byte SKIP_SUPPORT = 3;
    public static final byte PROTECT_BLOCK_ENTITY = 1;
    public static final byte PROTECT_UNBREAKABLE = 2;
    public static final byte PROTECT_DENYLISTED = 3;
    public static final byte PROTECT_ENVIRONMENT = 4;

    private static final int[] NO_CELLS = new int[0];
    private static final byte[] NO_REASONS = new byte[0];

    private final MinePlanRequest request;
    private final Status status;
    private final MinePlanBlocker blocker;
    private final long blockerDetail;
    private final int unknownRegion;
    private final int unknownMargin;
    private final MinePredicate predicate;
    private final AreaWorkEstimate estimate;
    private final BlockRegion sampleBox;
    private final int[] targets;
    private final int[] skipped;
    private final byte[] skipReason;
    private final int[] protectedCells;
    private final byte[] protectReason;
    private final int[] unknownMarkers;

    MinePlan(
        MinePlanRequest request,
        MinePlanBlocker blocker,
        long blockerDetail,
        int unknownRegion,
        int unknownMargin,
        MinePredicate predicate,
        AreaWorkEstimate estimate,
        BlockRegion sampleBox,
        int[] targets,
        int[] skipped,
        byte[] skipReason,
        int[] protectedCells,
        byte[] protectReason,
        int[] unknownMarkers
    ) {
        this.request = Objects.requireNonNull(request, "request");
        this.status = blocker == null ? Status.READY : Status.BLOCKED;
        this.blocker = blocker;
        this.blockerDetail = blockerDetail;
        this.unknownRegion = unknownRegion;
        this.unknownMargin = unknownMargin;
        this.predicate = predicate;
        this.estimate = estimate;
        this.sampleBox = sampleBox;
        this.targets = targets == null ? NO_CELLS : targets;
        this.skipped = skipped == null ? NO_CELLS : skipped;
        this.skipReason = skipReason == null ? NO_REASONS : skipReason;
        this.protectedCells = protectedCells == null ? NO_CELLS : protectedCells;
        this.protectReason = protectReason == null ? NO_REASONS : protectReason;
        this.unknownMarkers = unknownMarkers == null ? NO_CELLS : unknownMarkers;
        if (status == Status.READY && (estimate == null || this.targets.length == 0)) {
            throw new IllegalArgumentException("a ready plan needs an estimate and targets");
        }
        if (estimate != null && blocker != null && blocker != MinePlanBlocker.NO_TARGETS) {
            throw new IllegalArgumentException("only an empty plan keeps its estimate while blocked");
        }
    }

    public MinePlanRequest request() { return request; }
    public Status status() { return status; }
    public boolean ready() { return status == Status.READY; }
    public Optional<MinePlanBlocker> blocker() { return Optional.ofNullable(blocker); }
    public long blockerDetail() { return blockerDetail; }
    public int unknownRegion() { return unknownRegion; }
    public int unknownMargin() { return unknownMargin; }
    public int unknownTotal() { return unknownRegion + unknownMargin; }
    public Optional<MinePredicate> predicate() { return Optional.ofNullable(predicate); }
    public Optional<AreaWorkEstimate> estimate() { return Optional.ofNullable(estimate); }
    /** The observed box, or empty when the plan was refused before sampling. */
    public Optional<BlockRegion> sampleBox() { return Optional.ofNullable(sampleBox); }

    public int targetCount() { return targets.length; }
    public int target(int i) { return targets[i]; }
    public int skippedCount() { return skipped.length; }
    public int skipped(int i) { return skipped[i]; }
    public byte skipReason(int i) { return skipReason[i]; }
    public int protectedCount() { return protectedCells.length; }
    public int protectedCell(int i) { return protectedCells[i]; }
    public byte protectReason(int i) { return protectReason[i]; }
    public int unknownMarkerCount() { return unknownMarkers.length; }
    public int unknownMarker(int i) { return unknownMarkers[i]; }

    public String digest() {
        return estimate == null ? "" : estimate.digest();
    }

    /** Region-local canonical index to world coordinates. */
    public int regionX(int local) { return request.region().min().x() + local % sizeX(request.region()); }
    public int regionZ(int local) { return request.region().min().z() + (local / sizeX(request.region())) % sizeZ(request.region()); }
    public int regionY(int local) {
        BlockRegion region = request.region();
        return region.max().y() - local / (sizeX(region) * sizeZ(region));
    }

    /** Sample-box canonical index (unknown markers) to world coordinates. */
    public int boxX(int index) { return sampleBox.min().x() + index % sizeX(sampleBox); }
    public int boxZ(int index) { return sampleBox.min().z() + (index / sizeX(sampleBox)) % sizeZ(sampleBox); }
    public int boxY(int index) { return sampleBox.max().y() - index / (sizeX(sampleBox) * sizeZ(sampleBox)); }

    public List<BlockPoint> targetPoints() { return regionPoints(targets); }
    public List<BlockPoint> skippedPoints() { return regionPoints(skipped); }
    public List<BlockPoint> protectedPoints() { return regionPoints(protectedCells); }

    public List<BlockPoint> unknownPoints() {
        ArrayList<BlockPoint> points = new ArrayList<>(unknownMarkers.length);
        for (int index : unknownMarkers) points.add(new BlockPoint(boxX(index), boxY(index), boxZ(index)));
        return List.copyOf(points);
    }

    private List<BlockPoint> regionPoints(int[] cells) {
        ArrayList<BlockPoint> points = new ArrayList<>(cells.length);
        for (int local : cells) points.add(new BlockPoint(regionX(local), regionY(local), regionZ(local)));
        return List.copyOf(points);
    }

    private static int sizeX(BlockRegion region) {
        return region.max().x() - region.min().x() + 1;
    }

    private static int sizeZ(BlockRegion region) {
        return region.max().z() - region.min().z() + 1;
    }
}
