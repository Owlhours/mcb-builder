package mcbc.tactical;

import mcbc.tactical.planning.MinePlan;
import mcbc.tactical.planning.MinePlanPolicy;

/**
 * Bounded per-plan draw list. Arrays are allocated once per workflow and refilled only when the plan
 * changes, so rendering allocates nothing per frame. Categories are filled in priority order (unknown
 * markers, protected, skipped, then targets), each in canonical order, until the draw cap.
 */
final class MinePlanOverlay {
    static final byte TARGET = 0;
    static final byte PROTECTED = 1;
    static final byte SKIPPED = 2;
    static final byte UNKNOWN = 3;

    private final int[] x = new int[MinePlanPolicy.OVERLAY_DRAW_CAP];
    private final int[] y = new int[MinePlanPolicy.OVERLAY_DRAW_CAP];
    private final int[] z = new int[MinePlanPolicy.OVERLAY_DRAW_CAP];
    private final byte[] category = new byte[MinePlanPolicy.OVERLAY_DRAW_CAP];
    private int count;
    private int total;

    void clear() {
        count = 0;
        total = 0;
    }

    void fill(MinePlan plan) {
        clear();
        if (plan == null) return;
        total = plan.unknownMarkerCount() + plan.protectedCount() + plan.skippedCount() + plan.targetCount();
        for (int i = 0; i < plan.unknownMarkerCount(); i++) {
            int b = plan.unknownMarker(i);
            if (!add(plan.boxX(b), plan.boxY(b), plan.boxZ(b), UNKNOWN)) return;
        }
        for (int i = 0; i < plan.protectedCount(); i++) {
            if (!addRegion(plan, plan.protectedCell(i), PROTECTED)) return;
        }
        for (int i = 0; i < plan.skippedCount(); i++) {
            if (!addRegion(plan, plan.skipped(i), SKIPPED)) return;
        }
        for (int i = 0; i < plan.targetCount(); i++) {
            if (!addRegion(plan, plan.target(i), TARGET)) return;
        }
    }

    private boolean addRegion(MinePlan plan, int local, byte kind) {
        return add(plan.regionX(local), plan.regionY(local), plan.regionZ(local), kind);
    }

    private boolean add(int bx, int by, int bz, byte kind) {
        if (count == category.length) return false;
        x[count] = bx;
        y[count] = by;
        z[count] = bz;
        category[count] = kind;
        count++;
        return true;
    }

    int count() { return count; }
    int total() { return total; }
    int x(int i) { return x[i]; }
    int y(int i) { return y[i]; }
    int z(int i) { return z[i]; }
    byte category(int i) { return category[i]; }

    /** Identity of the backing storage, so tests can prove refills reuse it. */
    Object storage() {
        return category;
    }
}
