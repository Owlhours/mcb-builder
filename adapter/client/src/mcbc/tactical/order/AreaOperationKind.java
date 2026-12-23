package mcbc.tactical.order;

/** Descriptive area-operation vocabulary. No value in this enum executes work. */
public enum AreaOperationKind {
    MINE("Mine"),
    FLATTEN("Flatten"),
    CHOP_TREES("Chop Trees"),
    DIG_PATH("Dig Path"),
    CREATE_FARM("Create Farm"),
    BUILD("Build"),
    CLEAR("Clear");

    private final String displayName;

    AreaOperationKind(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }
}
