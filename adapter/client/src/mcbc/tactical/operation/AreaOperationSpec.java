package mcbc.tactical.operation;

import mcbc.tactical.model.BlockRegion;
import mcbc.tactical.model.WorldRef;
import java.util.Objects;

/**
 * Frozen phase-02 area intent. Bounds and original ordered anchors are both retained. Only generic area
 * keys may use it; planned Mine (schema 2) must carry a {@link MineSpec}.
 */
public record AreaOperationSpec(
    OperationKey operationKey,
    WorldRef world,
    AreaAnchorSnapshot firstAnchor,
    AreaAnchorSnapshot secondAnchor,
    BlockRegion region
) implements OperationSpecSnapshot, AreaScopedSpec {
    public AreaOperationSpec {
        Objects.requireNonNull(operationKey, "operationKey");
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(firstAnchor, "firstAnchor");
        Objects.requireNonNull(secondAnchor, "secondAnchor");
        Objects.requireNonNull(region, "region");
        if (!OperationCatalog.genericAreaKey(operationKey)) {
            throw new IllegalArgumentException("operation " + operationKey + " is not a generic area operation");
        }
        if (!region.equals(BlockRegion.between(firstAnchor.point(), secondAnchor.point()))) {
            throw new IllegalArgumentException("region must be the normalized inclusive anchor bounds");
        }
    }

    public static AreaOperationSpec between(
        OperationKey operationKey,
        WorldRef world,
        AreaAnchorSnapshot firstAnchor,
        AreaAnchorSnapshot secondAnchor
    ) {
        return new AreaOperationSpec(
            operationKey,
            world,
            firstAnchor,
            secondAnchor,
            BlockRegion.between(firstAnchor.point(), secondAnchor.point())
        );
    }
}
