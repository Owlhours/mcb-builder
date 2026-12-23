package mcbc.tactical.operation;

import mcbc.tactical.model.BlockRegion;
import mcbc.tactical.model.WorldRef;
import mcbc.tactical.planning.MinePlanPolicy;
import mcbc.tactical.planning.MinePlanner;
import java.util.Objects;

/**
 * Frozen planned Mine intent (operation schema 2): world, ordered loaded anchors, normalized bounds,
 * the resolved predicate and the confirmed estimate. Candidate positions are never stored; a later
 * executor re-plans and must reproduce {@link AreaWorkEstimate#digest()}.
 */
public record MineSpec(
    OperationKey operationKey,
    WorldRef world,
    AreaAnchorSnapshot firstAnchor,
    AreaAnchorSnapshot secondAnchor,
    BlockRegion region,
    MinePredicate predicate,
    AreaWorkEstimate estimate
) implements OperationSpecSnapshot, AreaScopedSpec {
    public MineSpec {
        Objects.requireNonNull(operationKey, "operationKey");
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(firstAnchor, "firstAnchor");
        Objects.requireNonNull(secondAnchor, "secondAnchor");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(predicate, "predicate");
        Objects.requireNonNull(estimate, "estimate");
        if (!operationKey.equals(OperationCatalog.MINE)) {
            throw new IllegalArgumentException("a Mine plan requires operation " + OperationCatalog.MINE);
        }
        if (!region.equals(BlockRegion.between(firstAnchor.point(), secondAnchor.point()))) {
            throw new IllegalArgumentException("region must be the normalized inclusive anchor bounds");
        }
        if (firstAnchor.provenance() != AnchorProvenance.LOADED_GEOMETRY
            || secondAnchor.provenance() != AnchorProvenance.LOADED_GEOMETRY) {
            throw new IllegalArgumentException("a Mine plan never uses a projected anchor");
        }
        long volume = region.volumeSaturated();
        if (volume > MinePlanPolicy.MAX_REGION_VOLUME) {
            throw new IllegalArgumentException("Mine region exceeds " + MinePlanPolicy.MAX_REGION_VOLUME + " blocks");
        }
        if (volume != estimate.regionVolume()) throw new IllegalArgumentException("estimate volume differs from region");
        if (estimate.unknown() != 0) throw new IllegalArgumentException("a Mine plan with unknown terrain is not recordable");
        if (estimate.targets() < 1) throw new IllegalArgumentException("a Mine plan needs at least one target");
        if (estimate.plannerVersion() != MinePlanner.VERSION) {
            throw new IllegalArgumentException("unsupported Mine planner version " + estimate.plannerVersion());
        }
    }
}
