package mcbc.tactical.planning;

import mcbc.tactical.model.BlockRegion;
import mcbc.tactical.model.WorldRef;
import mcbc.tactical.operation.AreaAnchorSnapshot;
import java.util.Objects;

/** What the user asked to plan: world, ordered anchors, normalized bounds and the filter choice. */
public record MinePlanRequest(
    WorldRef world,
    AreaAnchorSnapshot first,
    AreaAnchorSnapshot second,
    BlockRegion region,
    PredicateChoice choice
) {
    public enum PredicateChoice {
        ALL_BREAKABLE,
        MATCH_FIRST_ANCHOR
    }

    public MinePlanRequest {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(choice, "choice");
        if (!region.equals(BlockRegion.between(first.point(), second.point()))) {
            throw new IllegalArgumentException("region must be the normalized inclusive anchor bounds");
        }
    }

    public static MinePlanRequest between(
        WorldRef world,
        AreaAnchorSnapshot first,
        AreaAnchorSnapshot second,
        PredicateChoice choice
    ) {
        return new MinePlanRequest(world, first, second, BlockRegion.between(first.point(), second.point()), choice);
    }
}
