package mcbc.tactical.model;

import java.util.Objects;

/** Stable logical world identity. Both components are required; unresolved worlds fail closed. */
public record WorldRef(String serverKey, String dimensionKey) {
    public WorldRef {
        serverKey = requireCanonical(serverKey, "serverKey");
        dimensionKey = requireCanonical(dimensionKey, "dimensionKey");
    }

    private static String requireCanonical(String value, String name) {
        Objects.requireNonNull(value, name);
        String normalized = value.trim();
        if (normalized.isEmpty()) throw new IllegalArgumentException(name + " must not be blank");
        return normalized;
    }
}
