package mcbc.tactical.operation;

import mcbc.tactical.model.BlockRegion;
import mcbc.tactical.model.WorldRef;

/** Any frozen spec bounded by an ordered anchor pair in one world; lets projections avoid per-spec branches. */
public interface AreaScopedSpec {
    WorldRef world();

    AreaAnchorSnapshot firstAnchor();

    AreaAnchorSnapshot secondAnchor();

    BlockRegion region();
}
