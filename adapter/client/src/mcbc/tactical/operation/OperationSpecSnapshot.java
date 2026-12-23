package mcbc.tactical.operation;

/** The frozen description of a confirmed area job: a generic area operation or a planned Mine. */
public sealed interface OperationSpecSnapshot permits AreaOperationSpec, MineSpec {
    OperationKey operationKey();
}
