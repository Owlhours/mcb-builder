package mcbc.tactical.operation;

import java.util.List;
import java.util.Objects;

/**
 * Frozen Mine block filter. {@code ALL_BREAKABLE} targets every non-protected non-air block;
 * {@code BLOCK_IDS} is 1-16 sorted, unique, namespaced block ids resolved at plan time. Protection
 * always beats the predicate; the predicate never widens the area.
 */
public record MinePredicate(Mode mode, List<String> blockIds) {
    public static final int MAX_BLOCK_IDS = 16;
    public static final MinePredicate ALL = new MinePredicate(Mode.ALL_BREAKABLE, List.of());

    public enum Mode {
        ALL_BREAKABLE,
        BLOCK_IDS
    }

    public MinePredicate {
        Objects.requireNonNull(mode, "mode");
        blockIds = List.copyOf(Objects.requireNonNull(blockIds, "blockIds"));
        if (mode == Mode.ALL_BREAKABLE && !blockIds.isEmpty()) {
            throw new IllegalArgumentException("all-breakable predicate carries no block ids");
        }
        if (mode == Mode.BLOCK_IDS) {
            if (blockIds.isEmpty() || blockIds.size() > MAX_BLOCK_IDS) {
                throw new IllegalArgumentException("block-id predicate needs 1-" + MAX_BLOCK_IDS + " ids");
            }
            String previous = null;
            for (String id : blockIds) {
                if (!id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
                    throw new IllegalArgumentException("block id must be a lowercase namespaced identifier: " + id);
                }
                if (previous != null && previous.compareTo(id) >= 0) {
                    throw new IllegalArgumentException("block ids must be sorted and unique");
                }
                previous = id;
            }
        }
    }

    public static MinePredicate blockIds(List<String> ids) {
        return new MinePredicate(Mode.BLOCK_IDS, ids);
    }

    public boolean matches(String id) {
        return mode == Mode.ALL_BREAKABLE || blockIds.contains(id);
    }

    /** Stable text used by the plan digest and logs: {@code all} or {@code a+b}. */
    public String canonical() {
        return mode == Mode.ALL_BREAKABLE ? "all" : String.join("+", blockIds);
    }
}
