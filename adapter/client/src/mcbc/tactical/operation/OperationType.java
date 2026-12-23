package mcbc.tactical.operation;

import java.util.Objects;

/** One catalog entry. */
public record OperationType(OperationKey key, OperationPresentation presentation) {
    public OperationType {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(presentation, "presentation");
    }
}
