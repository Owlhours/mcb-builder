package mcbc.tactical;

import mcbc.tactical.model.BlockPoint;
import mcbc.tactical.model.WorldRef;
import mcbc.tactical.operation.AnchorProvenance;
import mcbc.tactical.operation.AreaAnchorSnapshot;
import mcbc.tactical.operation.AreaOperationSpec;
import mcbc.tactical.operation.MineSpec;
import mcbc.tactical.operation.OperationCatalog;
import mcbc.tactical.operation.OperationKey;
import mcbc.tactical.planning.MinePlan;
import mcbc.tactical.planning.MinePlanRequest;
import mcbc.tactical.area.AreaAnchor;
import mcbc.tactical.area.AreaSelection;
import mcbc.tactical.area.AnchorSource;
import mcbc.tactical.order.AreaOperationKind;

/** The one exhaustive boundary from Minecraft tactical DTOs into automation-core. */
final class AreaOperationAdapter {
    private AreaOperationAdapter() {
    }

    static OperationKey key(AreaOperationKind kind) {
        return switch (kind) {
            case MINE -> OperationCatalog.MINE;
            case FLATTEN -> OperationCatalog.FLATTEN;
            case CHOP_TREES -> OperationCatalog.CHOP_TREES;
            case DIG_PATH -> OperationCatalog.DIG_PATH;
            case CREATE_FARM -> OperationCatalog.CREATE_FARM;
            case BUILD -> OperationCatalog.BUILD;
            case CLEAR -> OperationCatalog.CLEAR;
        };
    }

    static AreaOperationKind kind(OperationKey key) {
        if (key.equals(OperationCatalog.MINE)) return AreaOperationKind.MINE;
        if (key.equals(OperationCatalog.FLATTEN)) return AreaOperationKind.FLATTEN;
        if (key.equals(OperationCatalog.CHOP_TREES)) return AreaOperationKind.CHOP_TREES;
        if (key.equals(OperationCatalog.DIG_PATH)) return AreaOperationKind.DIG_PATH;
        if (key.equals(OperationCatalog.CREATE_FARM)) return AreaOperationKind.CREATE_FARM;
        if (key.equals(OperationCatalog.BUILD)) return AreaOperationKind.BUILD;
        if (key.equals(OperationCatalog.CLEAR)) return AreaOperationKind.CLEAR;
        throw new IllegalArgumentException("unknown exact area operation key: " + key);
    }

    /** Generic area intent. Planned Mine never takes this path: it must carry a confirmed plan. */
    static AreaOperationSpec spec(AreaSelection selection, OperationKey key, WorldRef world) {
        if (key.equals(OperationCatalog.MINE)) throw new IllegalArgumentException("Mine requires a plan");
        requireSameDimension(selection, world);
        return AreaOperationSpec.between(key, world, anchor(selection.firstAnchor()), anchor(selection.secondAnchor()));
    }

    static MinePlanRequest mineRequest(AreaSelection selection, WorldRef world, MinePlanRequest.PredicateChoice choice) {
        requireSameDimension(selection, world);
        return MinePlanRequest.between(world, anchor(selection.firstAnchor()), anchor(selection.secondAnchor()), choice);
    }

    /** Freeze exactly the plan that was confirmed; never a plan for another request. */
    static MineSpec mineSpec(MinePlanRequest request, MinePlan plan) {
        if (!plan.ready() || !plan.request().equals(request)) {
            throw new IllegalArgumentException("only a ready plan for this exact request can be recorded");
        }
        return new MineSpec(OperationCatalog.MINE, request.world(), request.first(), request.second(), request.region(),
            plan.predicate().orElseThrow(), plan.estimate().orElseThrow());
    }

    private static void requireSameDimension(AreaSelection selection, WorldRef world) {
        if (!selection.dimension().toString().equals(world.dimensionKey())) {
            throw new IllegalArgumentException("selection and resolved world dimension differ");
        }
    }

    private static AreaAnchorSnapshot anchor(AreaAnchor anchor) {
        return new AreaAnchorSnapshot(
            new BlockPoint(anchor.position().getX(), anchor.position().getY(), anchor.position().getZ()),
            anchor.source() == AnchorSource.LOADED_GEOMETRY
                ? AnchorProvenance.LOADED_GEOMETRY
                : AnchorProvenance.REFERENCE_PLANE
        );
    }
}
