package mcbc.tactical.planning;

import mcbc.tactical.model.BlockRegion;
import mcbc.tactical.operation.AnchorProvenance;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Hard caps and the fixed protection policy for phase-05a Mine planning. Every cap is checked from
 * bounds alone, before any terrain is sampled or any cell is enumerated.
 */
public final class MinePlanPolicy {
    /** Vanilla fill / execute-if-blocks limit, so the gate oracle can compare any plannable region at once. */
    public static final long MAX_REGION_VOLUME = 32_768;
    /** Observed ring around the region; equals the fluid/leaf clearance radius. */
    public static final int MARGIN = 6;
    public static final int CLEARANCE = 6;
    public static final long MAX_SAMPLE_CELLS = 524_288;
    public static final int COORDINATE_LIMIT = 30_000_000;
    public static final int MAX_PREDICATE_IDS = 16;
    public static final int OVERLAY_DRAW_CAP = 2_048;
    public static final int MAX_UNKNOWN_MARKERS = 256;
    public static final int QUIET_TICKS = 10;
    public static final int MAX_PREVIEW_AGE_TICKS = 100;
    public static final Duration MAX_CREATE_AGE = Duration.ofSeconds(5);
    public static final Duration MAX_FUTURE_SKEW = Duration.ofSeconds(2);

    /** Never a target regardless of predicate. */
    public static final Set<String> PROTECTED_IDS = Set.of(
        "minecraft:nether_portal", "minecraft:end_portal", "minecraft:end_gateway", "minecraft:budding_amethyst",
        "minecraft:reinforced_deepslate",
        "minecraft:infested_stone", "minecraft:infested_cobblestone", "minecraft:infested_stone_bricks",
        "minecraft:infested_mossy_stone_bricks", "minecraft:infested_cracked_stone_bricks",
        "minecraft:infested_chiseled_stone_bricks", "minecraft:infested_deepslate",
        "minecraft:tnt", "minecraft:observer", "minecraft:piston", "minecraft:sticky_piston",
        "minecraft:piston_head", "minecraft:moving_piston", "minecraft:redstone_block",
        // Breaking ice without silk touch leaves water: fluid collateral the planner cannot contain.
        "minecraft:ice", "minecraft:frosted_ice"
    );

    /** Full cubes that still react to a neighbour change; a target beside one is skipped. */
    public static final Set<String> UPDATE_SENSITIVE_IDS = Set.of(
        "minecraft:observer", "minecraft:piston", "minecraft:sticky_piston", "minecraft:tnt"
    );

    /** A bounds-only refusal and its numeric detail (volume, cells) for display. */
    public record Refusal(MinePlanBlocker blocker, long detail) {
        public Refusal {
            Objects.requireNonNull(blocker, "blocker");
        }
    }

    private MinePlanPolicy() {
    }

    public static BlockRegion sampleBox(BlockRegion region) {
        return region.expand(MARGIN);
    }

    /** Bounds-only checks in fixed order; allocates nothing proportional to the volume. */
    public static Optional<Refusal> precheck(MinePlanRequest request, String observedDimension, int buildMinY, int buildMaxY) {
        Objects.requireNonNull(request, "request");
        if (request.first().provenance() == AnchorProvenance.REFERENCE_PLANE
            || request.second().provenance() == AnchorProvenance.REFERENCE_PLANE) {
            return refuse(MinePlanBlocker.PROJECTED_ANCHOR, 0);
        }
        if (observedDimension == null || !observedDimension.equals(request.world().dimensionKey())) {
            return refuse(MinePlanBlocker.WRONG_DIMENSION, 0);
        }
        BlockRegion region = request.region();
        if (Math.abs((long) region.min().x()) > COORDINATE_LIMIT || Math.abs((long) region.max().x()) > COORDINATE_LIMIT
            || Math.abs((long) region.min().z()) > COORDINATE_LIMIT || Math.abs((long) region.max().z()) > COORDINATE_LIMIT) {
            return refuse(MinePlanBlocker.COORDINATE_LIMIT, 0);
        }
        long volume = region.volumeSaturated();
        if (volume > MAX_REGION_VOLUME) return refuse(MinePlanBlocker.VOLUME_CAP, volume);
        if (region.min().y() < buildMinY || region.max().y() > buildMaxY) {
            return refuse(MinePlanBlocker.OUTSIDE_BUILD_HEIGHT, 0);
        }
        long cells = sampleBox(region).volumeSaturated();
        if (cells > MAX_SAMPLE_CELLS) return refuse(MinePlanBlocker.SAMPLE_CAP, cells);
        return Optional.empty();
    }

    private static Optional<Refusal> refuse(MinePlanBlocker blocker, long detail) {
        return Optional.of(new Refusal(blocker, detail));
    }
}
