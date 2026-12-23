package mcbc.tactical.area;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;

/**
 * An immutable world-space area selection.
 *
 * <p>The original anchors retain how they were resolved. {@link #min()} and {@link #max()} expose
 * normalized, inclusive bounds without making anchor order significant.</p>
 */
public record AreaSelection(
    Identifier dimension,
    AreaSelectionMode mode,
    AreaAnchor firstAnchor,
    AreaAnchor secondAnchor
) {
    public AreaSelection {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(firstAnchor, "firstAnchor");
        Objects.requireNonNull(secondAnchor, "secondAnchor");
    }

    /** The inclusive lower corner on all three axes. */
    public BlockPos min() {
        BlockPos first = firstAnchor.position();
        BlockPos second = secondAnchor.position();
        return new BlockPos(
            Math.min(first.getX(), second.getX()),
            Math.min(first.getY(), second.getY()),
            Math.min(first.getZ(), second.getZ())
        );
    }

    /** The inclusive upper corner on all three axes. */
    public BlockPos max() {
        BlockPos first = firstAnchor.position();
        BlockPos second = secondAnchor.position();
        return new BlockPos(
            Math.max(first.getX(), second.getX()),
            Math.max(first.getY(), second.getY()),
            Math.max(first.getZ(), second.getZ())
        );
    }

    /** @return whether either anchor was projected beyond loaded geometry */
    public boolean hasProjectedAnchor() {
        return firstAnchor.projected() || secondAnchor.projected();
    }
}
