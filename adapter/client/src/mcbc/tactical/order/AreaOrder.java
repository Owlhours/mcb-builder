package mcbc.tactical.order;

import mcbc.tactical.area.AreaSelection;
import java.util.Objects;
import net.minecraft.resources.Identifier;

/** A typed, preview-only area intent. It is not executable by an order sink. */
public record AreaOrder(
    AreaSelection selection,
    AreaOperationKind operation,
    TacticalTargetScope targetScope
) implements TacticalOrder {
    public AreaOrder {
        Objects.requireNonNull(selection, "selection");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(targetScope, "targetScope");
    }

    /** The dimension is part of the world-space order through its selection. */
    public Identifier dimension() {
        return selection.dimension();
    }

    /** Area operations in this milestone are intentionally incapable of execution. */
    public boolean previewOnly() {
        return true;
    }
}
