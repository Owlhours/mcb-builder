package mcbc.tactical.operation;

import java.util.Objects;

/** Shared display metadata. Text is presentation only and is never operation identity. */
public record OperationPresentation(int hotbarSlot, String name, String shortName, String description) {
    public OperationPresentation {
        if (hotbarSlot < 1 || hotbarSlot > 9) throw new IllegalArgumentException("hotbarSlot out of range");
        name = requireText(name, "name");
        shortName = requireText(shortName, "shortName");
        description = requireText(description, "description");
    }

    private static String requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) throw new IllegalArgumentException(field + " must not be blank");
        return trimmed;
    }
}
