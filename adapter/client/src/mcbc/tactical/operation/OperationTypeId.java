package mcbc.tactical.operation;

import java.util.Objects;

/** Stable serialized identity, deliberately separate from enum names and display text. */
public record OperationTypeId(String value) {
    public OperationTypeId {
        Objects.requireNonNull(value, "value");
        value = value.trim();
        if (!value.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
            throw new IllegalArgumentException("operation type must be a lowercase namespaced identifier");
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
