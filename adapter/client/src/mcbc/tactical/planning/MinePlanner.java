package mcbc.tactical.planning;

import mcbc.tactical.model.BlockPoint;
import mcbc.tactical.model.BlockRegion;
import mcbc.tactical.operation.AreaWorkEstimate;
import mcbc.tactical.operation.EstimateBasis;
import mcbc.tactical.operation.MinePredicate;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Pure bounded Mine planner (algorithm version {@link #VERSION}). Given one immutable observation it
 * classifies every region cell exactly once and returns the explicit allowed target set.
 *
 * <p>Collateral is contained by skipping: a tentative target is skipped when breaking it could move or
 * break something that remains, or when fluid/decaying leaves are within {@link MinePlanPolicy#CLEARANCE}.
 * Breaking a block neighbour-updates all six neighbours, and a falling block falls when the cell below
 * it is free. So a target is skipped when any remaining face neighbour is fallable with a free cell
 * below it (GRAVITY), where "free" means observed fall-through (air, fire, liquid, replaceable) or a
 * member of the candidate set fixed before the worklist (it may be mined first); or when a remaining
 * neighbour is non-full or update-sensitive (SUPPORT). A fallable candidate already resting on a
 * fall-through cell is skipped up front (GRAVITY). Every "free" input is fixed before iteration and
 * skipping only adds remaining cells, so the rules are monotone and the worklist reaches the unique
 * least skip set regardless of order. Any change to this algorithm requires a new {@link #VERSION}.</p>
 */
public final class MinePlanner {
    public static final int VERSION = 1;

    private static final byte TENTATIVE = 1;
    private static final byte CLASS_EMPTY = 2;
    private static final byte CLASS_PROTECTED = 3;
    private static final byte CLASS_OTHER = 4;
    private static final byte CLASS_SKIPPED = 5;

    private MinePlanner() {
    }

    /**
     * Precheck bounds, then sample, then plan. The sampler is never called for a refused request, so no
     * observation work happens for projected, oversized or out-of-world selections.
     */
    public static MinePlan plan(
        MinePlanRequest request,
        String observedDimension,
        int buildMinY,
        int buildMaxY,
        Supplier<TerrainSnapshot> sampler
    ) {
        Optional<MinePlanPolicy.Refusal> refusal = MinePlanPolicy.precheck(request, observedDimension, buildMinY, buildMaxY);
        if (refusal.isPresent()) return blocked(request, refusal.get().blocker(), refusal.get().detail());
        return plan(request, Objects.requireNonNull(sampler.get(), "snapshot"));
    }

    public static MinePlan blocked(MinePlanRequest request, MinePlanBlocker blocker, long detail) {
        Objects.requireNonNull(blocker, "blocker");
        return new MinePlan(request, blocker, detail, 0, 0, null, null, null,
            null, null, null, null, null, null);
    }

    public static MinePlan plan(MinePlanRequest request, TerrainSnapshot snapshot) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(snapshot, "snapshot");
        Optional<MinePlanPolicy.Refusal> refusal = MinePlanPolicy.precheck(
            request, snapshot.dimensionKey(), snapshot.buildMinY(), snapshot.buildMaxY());
        if (refusal.isPresent()) return blocked(request, refusal.get().blocker(), refusal.get().detail());
        BlockRegion region = request.region();
        BlockRegion box = MinePlanPolicy.sampleBox(region);
        if (!snapshot.box().equals(box)) throw new IllegalArgumentException("snapshot box is not the plan sample box");

        Geometry g = new Geometry(region, box);
        int cells = snapshot.cellCount();

        // Observation: any unknown cell in region + margin blocks. Markers favour the region.
        int unknownRegion = 0;
        int unknownMargin = 0;
        int[] regionMarkers = new int[MinePlanPolicy.MAX_UNKNOWN_MARKERS];
        int[] marginMarkers = new int[MinePlanPolicy.MAX_UNKNOWN_MARKERS];
        for (int b = 0; b < cells; b++) {
            if ((snapshot.flags(b) & TerrainSnapshot.KNOWN) != 0) continue;
            if (g.inRegion(b)) {
                if (unknownRegion < regionMarkers.length) regionMarkers[unknownRegion] = b;
                unknownRegion++;
            }
            else {
                if (unknownMargin < marginMarkers.length) marginMarkers[unknownMargin] = b;
                unknownMargin++;
            }
        }
        if (unknownRegion + unknownMargin > 0) {
            int fromRegion = Math.min(unknownRegion, MinePlanPolicy.MAX_UNKNOWN_MARKERS);
            int fromMargin = Math.min(unknownMargin, MinePlanPolicy.MAX_UNKNOWN_MARKERS - fromRegion);
            int[] markers = new int[fromRegion + fromMargin];
            System.arraycopy(regionMarkers, 0, markers, 0, fromRegion);
            System.arraycopy(marginMarkers, 0, markers, fromRegion, fromMargin);
            return new MinePlan(request, MinePlanBlocker.UNKNOWN_TERRAIN, (long) unknownRegion + unknownMargin,
                unknownRegion, unknownMargin, null, null, box, null, null, null, null, null, markers);
        }
        if (snapshot.localBreakInProgress()) {
            return new MinePlan(request, MinePlanBlocker.PREDICTION_PENDING, 0, 0, 0, null, null, box,
                null, null, null, null, null, null);
        }
        if (snapshot.attachedEntities() > 0) {
            return new MinePlan(request, MinePlanBlocker.ATTACHED_ENTITY, snapshot.attachedEntities(), 0, 0,
                null, null, box, null, null, null, null, null, null);
        }

        List<String> palette = snapshot.palette();
        boolean[] denylisted = new boolean[palette.size()];
        boolean[] sensitive = new boolean[palette.size()];
        for (int i = 0; i < palette.size(); i++) {
            denylisted[i] = MinePlanPolicy.PROTECTED_IDS.contains(palette.get(i));
            sensitive[i] = MinePlanPolicy.UPDATE_SENSITIVE_IDS.contains(palette.get(i));
        }

        // Predicate: resolved from what is observed, then frozen.
        MinePredicate predicate;
        if (request.choice() == MinePlanRequest.PredicateChoice.ALL_BREAKABLE) {
            predicate = MinePredicate.ALL;
        }
        else {
            BlockPoint anchor = request.first().point();
            int b = snapshot.index(anchor.x(), anchor.y(), anchor.z());
            int f = snapshot.flags(b);
            if ((f & TerrainSnapshot.AIR) != 0 || protectReason(f, denylisted[snapshot.paletteIndex(b)]) != 0) {
                return new MinePlan(request, MinePlanBlocker.PREDICATE_UNAVAILABLE, 0, 0, 0, null, null, box,
                    null, null, null, null, null, null);
            }
            try {
                predicate = MinePredicate.blockIds(List.of(snapshot.id(b)));
            }
            catch (IllegalArgumentException malformed) {
                return new MinePlan(request, MinePlanBlocker.PREDICATE_UNAVAILABLE, 0, 0, 0, null, null, box,
                    null, null, null, null, null, null);
            }
        }
        boolean[] matches = new boolean[palette.size()];
        for (int i = 0; i < palette.size(); i++) matches[i] = predicate.matches(palette.get(i));

        byte[] near = dilateClearance(snapshot, g);

        // Classify every region cell once, in canonical order.
        byte[] state = new byte[cells];
        byte[] reason = new byte[cells];
        int tentative = 0;
        for (int local = 0; local < g.regionCells; local++) {
            int b = g.boxIndex(local);
            int f = snapshot.flags(b);
            int paletteId = snapshot.paletteIndex(b);
            if ((f & TerrainSnapshot.AIR) != 0) {
                state[b] = CLASS_EMPTY;
            }
            else if ((reason[b] = protectReason(f, denylisted[paletteId])) != 0) {
                state[b] = CLASS_PROTECTED;
            }
            else if (!matches[paletteId]) {
                state[b] = CLASS_OTHER;
            }
            else if (near[b] != 0) {
                state[b] = CLASS_SKIPPED;
                reason[b] = MinePlan.SKIP_CLEARANCE;
            }
            else {
                state[b] = TENTATIVE;
                tentative++;
            }
        }

        // The candidate set is frozen here: "free below" never depends on the evolving target set.
        boolean[] candidate = new boolean[cells];
        for (int b = 0; b < cells; b++) candidate[b] = state[b] == TENTATIVE;
        // A fallable candidate already resting on a fall-through cell would fall at the first update.
        for (int local = 0; local < g.regionCells; local++) {
            int b = g.boxIndex(local);
            if (state[b] == TENTATIVE && floating(snapshot, g, b)) {
                state[b] = CLASS_SKIPPED;
                tentative--;
            }
        }

        // Fixed point: skip any tentative target whose removal could disturb what remains.
        int[] queue = new int[tentative + 1];
        boolean[] queued = new boolean[cells];
        int head = 0;
        int tail = 0;
        int size = 0;
        for (int local = 0; local < g.regionCells; local++) {
            int b = g.boxIndex(local);
            if (state[b] != TENTATIVE) continue;
            queue[tail] = b;
            tail = (tail + 1) % queue.length;
            size++;
            queued[b] = true;
        }
        while (size > 0) {
            int c = queue[head];
            head = (head + 1) % queue.length;
            size--;
            queued[c] = false;
            if (state[c] != TENTATIVE || !hazard(snapshot, g, state, candidate, sensitive, c)) continue;
            state[c] = CLASS_SKIPPED;
            for (int offset : g.faces) {
                int n = c + offset;
                if (state[n] == TENTATIVE && !queued[n]) {
                    queue[tail] = n;
                    tail = (tail + 1) % queue.length;
                    size++;
                    queued[n] = true;
                }
            }
        }

        // Reasons from the final state, precedence CLEARANCE > GRAVITY > SUPPORT; then counts and lists.
        int targets = 0;
        int skippedTotal = 0;
        int protectedTotal = 0;
        int empty = 0;
        int other = 0;
        int toolRequired = 0;
        int[] protectedByReason = new int[5];
        int[] skippedByReason = new int[4];
        for (int local = 0; local < g.regionCells; local++) {
            int b = g.boxIndex(local);
            switch (state[b]) {
                case TENTATIVE -> {
                    targets++;
                    if ((snapshot.flags(b) & TerrainSnapshot.TOOL_REQUIRED) != 0) toolRequired++;
                }
                case CLASS_EMPTY -> empty++;
                case CLASS_OTHER -> other++;
                case CLASS_PROTECTED -> {
                    protectedTotal++;
                    protectedByReason[reason[b]]++;
                }
                case CLASS_SKIPPED -> {
                    if (reason[b] != MinePlan.SKIP_CLEARANCE) {
                        reason[b] = floating(snapshot, g, b) || gravityHazard(snapshot, g, state, candidate, b)
                            ? MinePlan.SKIP_GRAVITY : MinePlan.SKIP_SUPPORT;
                    }
                    skippedTotal++;
                    skippedByReason[reason[b]]++;
                }
                default -> throw new IllegalStateException("unclassified region cell");
            }
        }
        int[] targetCells = new int[targets];
        int[] skippedCells = new int[skippedTotal];
        byte[] skipReasons = new byte[skippedTotal];
        int[] protectedCells = new int[protectedTotal];
        byte[] protectReasons = new byte[protectedTotal];
        int t = 0;
        int s = 0;
        int p = 0;
        for (int local = 0; local < g.regionCells; local++) {
            int b = g.boxIndex(local);
            switch (state[b]) {
                case TENTATIVE -> targetCells[t++] = local;
                case CLASS_SKIPPED -> {
                    skippedCells[s] = local;
                    skipReasons[s++] = reason[b];
                }
                case CLASS_PROTECTED -> {
                    protectedCells[p] = local;
                    protectReasons[p++] = reason[b];
                }
                default -> { }
            }
        }

        String[] targetIds = new String[targets];
        for (int i = 0; i < targets; i++) targetIds[i] = snapshot.id(g.boxIndex(targetCells[i]));
        String digest = digest(request, predicate, g, targets, protectedByReason, skippedByReason, empty, other,
            toolRequired, targetCells, targetIds, skippedCells, skipReasons, protectedCells, protectReasons);
        AreaWorkEstimate estimate = new AreaWorkEstimate(VERSION, g.regionCells, targets, 0,
            protectedByReason[MinePlan.PROTECT_BLOCK_ENTITY], protectedByReason[MinePlan.PROTECT_UNBREAKABLE],
            protectedByReason[MinePlan.PROTECT_DENYLISTED], protectedByReason[MinePlan.PROTECT_ENVIRONMENT],
            skippedByReason[MinePlan.SKIP_CLEARANCE], skippedByReason[MinePlan.SKIP_GRAVITY],
            skippedByReason[MinePlan.SKIP_SUPPORT], empty, other, toolRequired,
            EstimateBasis.LOADED_CHUNKS, snapshot.observedAt(), digest);
        return new MinePlan(request, targets == 0 ? MinePlanBlocker.NO_TARGETS : null, 0, 0, 0, predicate,
            estimate, box, targetCells, skippedCells, skipReasons, protectedCells, protectReasons, null);
    }

    /** Protection beats the predicate. Reported in fixed priority; 0 means not protected. */
    private static byte protectReason(int flags, boolean denylisted) {
        if ((flags & TerrainSnapshot.BLOCK_ENTITY) != 0) return MinePlan.PROTECT_BLOCK_ENTITY;
        if ((flags & TerrainSnapshot.UNBREAKABLE) != 0) return MinePlan.PROTECT_UNBREAKABLE;
        if ((flags & TerrainSnapshot.CLEARANCE) != 0) return MinePlan.PROTECT_ENVIRONMENT;
        if (denylisted) return MinePlan.PROTECT_DENYLISTED;
        return 0;
    }

    private static boolean hazard(TerrainSnapshot snapshot, Geometry g, byte[] state, boolean[] candidate,
                                  boolean[] sensitive, int c) {
        if (gravityHazard(snapshot, g, state, candidate, c)) return true;
        for (int offset : g.faces) {
            int n = c + offset;
            if (state[n] == TENTATIVE) continue;
            int f = snapshot.flags(n);
            if ((f & TerrainSnapshot.AIR) != 0) continue;
            if ((f & TerrainSnapshot.FULL_CUBE) == 0 || sensitive[snapshot.paletteIndex(n)]) return true;
        }
        return false;
    }

    /** A remaining fallable face neighbour whose cell below is free would fall when {@code c} is broken. */
    private static boolean gravityHazard(TerrainSnapshot snapshot, Geometry g, byte[] state, boolean[] candidate, int c) {
        for (int offset : g.faces) {
            int n = c + offset;
            if (state[n] == TENTATIVE || (snapshot.flags(n) & TerrainSnapshot.FALLABLE) == 0) continue;
            int below = n + g.down;
            if (fallThrough(snapshot.flags(below)) || candidate[below]) return true;
        }
        return false;
    }

    /** Fallable and resting on an observed fall-through cell. */
    private static boolean floating(TerrainSnapshot snapshot, Geometry g, int b) {
        return (snapshot.flags(b) & TerrainSnapshot.FALLABLE) != 0 && fallThrough(snapshot.flags(b + g.down));
    }

    private static boolean fallThrough(int flags) {
        return (flags & (TerrainSnapshot.AIR | TerrainSnapshot.FALL_THROUGH)) != 0;
    }

    /** Chebyshev dilation of CLEARANCE cells by the clearance radius: three separable prefix-sum passes. */
    private static byte[] dilateClearance(TerrainSnapshot snapshot, Geometry g) {
        int cells = snapshot.cellCount();
        byte[] a = new byte[cells];
        boolean any = false;
        for (int b = 0; b < cells; b++) {
            if ((snapshot.flags(b) & TerrainSnapshot.CLEARANCE) != 0) {
                a[b] = 1;
                any = true;
            }
        }
        if (!any) return a;
        byte[] c = new byte[cells];
        int r = MinePlanPolicy.CLEARANCE;
        int[] prefix = new int[Math.max(g.sx, Math.max(g.sy, g.sz)) + 1];
        int layer = g.sx * g.sz;
        for (int y = 0; y < g.sy; y++) {
            for (int z = 0; z < g.sz; z++) dilateLine(a, c, y * layer + z * g.sx, 1, g.sx, r, prefix);
        }
        for (int y = 0; y < g.sy; y++) {
            for (int x = 0; x < g.sx; x++) dilateLine(c, a, y * layer + x, g.sx, g.sz, r, prefix);
        }
        for (int z = 0; z < g.sz; z++) {
            for (int x = 0; x < g.sx; x++) dilateLine(a, c, z * g.sx + x, layer, g.sy, r, prefix);
        }
        return c;
    }

    private static void dilateLine(byte[] src, byte[] dst, int start, int stride, int length, int radius, int[] prefix) {
        prefix[0] = 0;
        for (int k = 0; k < length; k++) prefix[k + 1] = prefix[k] + src[start + k * stride];
        for (int k = 0; k < length; k++) {
            int from = Math.max(0, k - radius);
            int to = Math.min(length - 1, k + radius);
            dst[start + k * stride] = (byte) (prefix[to + 1] - prefix[from] > 0 ? 1 : 0);
        }
    }

    private static String digest(
        MinePlanRequest request,
        MinePredicate predicate,
        Geometry g,
        int targets,
        int[] protectedByReason,
        int[] skippedByReason,
        int empty,
        int other,
        int toolRequired,
        int[] targetCells,
        String[] targetIds,
        int[] skippedCells,
        byte[] skipReasons,
        int[] protectedCells,
        byte[] protectReasons
    ) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            BlockRegion region = request.region();
            out.writeUTF("mcbc:mine-plan");
            out.writeInt(VERSION);
            out.writeUTF(request.world().serverKey());
            out.writeUTF(request.world().dimensionKey());
            out.writeInt(region.min().x()); out.writeInt(region.min().y()); out.writeInt(region.min().z());
            out.writeInt(region.max().x()); out.writeInt(region.max().y()); out.writeInt(region.max().z());
            out.writeUTF(predicate.canonical());
            out.writeLong(g.regionCells);
            int[] counts = {targets, 0, protectedByReason[MinePlan.PROTECT_BLOCK_ENTITY],
                protectedByReason[MinePlan.PROTECT_UNBREAKABLE], protectedByReason[MinePlan.PROTECT_DENYLISTED],
                protectedByReason[MinePlan.PROTECT_ENVIRONMENT], skippedByReason[MinePlan.SKIP_CLEARANCE],
                skippedByReason[MinePlan.SKIP_GRAVITY], skippedByReason[MinePlan.SKIP_SUPPORT], empty, other, toolRequired};
            for (int count : counts) out.writeInt(count);
            out.writeInt(targetCells.length);
            for (int i = 0; i < targetCells.length; i++) {
                // The observed id binds the digest to what would be broken, not only where.
                writeCell(out, g, targetCells[i]);
                out.writeUTF(targetIds[i]);
            }
            out.writeInt(skippedCells.length);
            for (int i = 0; i < skippedCells.length; i++) {
                writeCell(out, g, skippedCells[i]);
                out.writeByte(skipReasons[i]);
            }
            out.writeInt(protectedCells.length);
            for (int i = 0; i < protectedCells.length; i++) {
                writeCell(out, g, protectedCells[i]);
                out.writeByte(protectReasons[i]);
            }
            out.flush();
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        }
        catch (IOException | NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void writeCell(DataOutputStream out, Geometry g, int local) throws IOException {
        out.writeInt(g.region.min().x() + local % g.rx);
        out.writeInt(g.region.max().y() - local / (g.rx * g.rz));
        out.writeInt(g.region.min().z() + (local / g.rx) % g.rz);
    }

    /** Index arithmetic shared by the region (local canonical) and the sample box (snapshot canonical). */
    private static final class Geometry {
        final BlockRegion region;
        final int rx;
        final int rz;
        final int regionCells;
        final int sx;
        final int sy;
        final int sz;
        final int up;
        final int down;
        final int[] faces;
        private final int offsetX;
        private final int offsetY;
        private final int offsetZ;
        private final int ry;

        Geometry(BlockRegion region, BlockRegion box) {
            this.region = region;
            rx = region.max().x() - region.min().x() + 1;
            ry = region.max().y() - region.min().y() + 1;
            rz = region.max().z() - region.min().z() + 1;
            regionCells = rx * ry * rz;
            sx = box.max().x() - box.min().x() + 1;
            sy = box.max().y() - box.min().y() + 1;
            sz = box.max().z() - box.min().z() + 1;
            offsetX = region.min().x() - box.min().x();
            offsetY = box.max().y() - region.max().y();
            offsetZ = region.min().z() - box.min().z();
            up = -sx * sz;
            down = sx * sz;
            faces = new int[] {up, down, 1, -1, sx, -sx};
        }

        int boxIndex(int local) {
            int x = local % rx;
            int z = (local / rx) % rz;
            int y = local / (rx * rz);
            return ((y + offsetY) * sz + (z + offsetZ)) * sx + (x + offsetX);
        }

        boolean inRegion(int b) {
            int x = b % sx - offsetX;
            int z = (b / sx) % sz - offsetZ;
            int y = b / (sx * sz) - offsetY;
            return x >= 0 && x < rx && z >= 0 && z < rz && y >= 0 && y < ry;
        }
    }
}
