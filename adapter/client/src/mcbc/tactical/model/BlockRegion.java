package mcbc.tactical.model;

import java.util.Objects;

/** Inclusive normalized bounds; this value never enumerates its volume. */
public record BlockRegion(BlockPoint min, BlockPoint max) {
    public BlockRegion {
        Objects.requireNonNull(min, "min");
        Objects.requireNonNull(max, "max");
        if (min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) {
            throw new IllegalArgumentException("region bounds must be normalized");
        }
    }

    public static BlockRegion between(BlockPoint first, BlockPoint second) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        return new BlockRegion(
            new BlockPoint(Math.min(first.x(), second.x()), Math.min(first.y(), second.y()), Math.min(first.z(), second.z())),
            new BlockPoint(Math.max(first.x(), second.x()), Math.max(first.y(), second.y()), Math.max(first.z(), second.z()))
        );
    }

    /** Inclusive cell count, computed in long arithmetic; {@link Long#MAX_VALUE} when even that overflows. */
    public long volumeSaturated() {
        long dx = (long) max.x() - min.x() + 1;
        long dy = (long) max.y() - min.y() + 1;
        long dz = (long) max.z() - min.z() + 1;
        try {
            return Math.multiplyExact(Math.multiplyExact(dx, dy), dz);
        }
        catch (ArithmeticException overflow) {
            return Long.MAX_VALUE;
        }
    }

    public boolean contains(BlockPoint point) {
        Objects.requireNonNull(point, "point");
        return point.x() >= min.x() && point.x() <= max.x()
            && point.y() >= min.y() && point.y() <= max.y()
            && point.z() >= min.z() && point.z() <= max.z();
    }

    /** Grow every face by {@code margin}; overflow throws, so callers bound coordinates first. */
    public BlockRegion expand(int margin) {
        if (margin < 0) throw new IllegalArgumentException("margin must not be negative");
        return new BlockRegion(
            new BlockPoint(Math.subtractExact(min.x(), margin), Math.subtractExact(min.y(), margin),
                Math.subtractExact(min.z(), margin)),
            new BlockPoint(Math.addExact(max.x(), margin), Math.addExact(max.y(), margin),
                Math.addExact(max.z(), margin))
        );
    }
}
