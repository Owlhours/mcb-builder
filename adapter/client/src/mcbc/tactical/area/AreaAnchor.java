package mcbc.tactical.area;

import java.util.Objects;
import net.minecraft.core.BlockPos;

/** One world-space endpoint of an area selection. */
public record AreaAnchor(BlockPos position, AnchorSource source) {
    public AreaAnchor {
        position = Objects.requireNonNull(position, "position").immutable();
        Objects.requireNonNull(source, "source");
    }

    /** @return whether this anchor is a projection rather than a loaded-geometry hit */
    public boolean projected() {
        return source == AnchorSource.REFERENCE_PLANE;
    }
}
