package mcbc.tactical.operation;

/** Exact operation compatibility identity: stable namespaced type plus independent schema version. */
public record OperationKey(OperationTypeId typeId, int schemaVersion) {
    public OperationKey {
        if (typeId == null) throw new NullPointerException("typeId");
        if (schemaVersion < 1) throw new IllegalArgumentException("schemaVersion must be positive");
    }

    public OperationKey(String typeId, int schemaVersion) {
        this(new OperationTypeId(typeId), schemaVersion);
    }
}
