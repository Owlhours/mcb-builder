package mcbc.tactical.operation;

import mcbc.tactical.model.BlockPoint;
import java.util.Objects;

/** Immutable endpoint plus provenance; anchor order is retained separately from normalized bounds. */
public record AreaAnchorSnapshot(BlockPoint point, AnchorProvenance provenance) {
    public AreaAnchorSnapshot {
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(provenance, "provenance");
    }
}
