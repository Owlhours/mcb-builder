package mcbc.tactical.area;

/** Describes how a world-space selection anchor was resolved. */
public enum AnchorSource {
    /** The cursor ray hit geometry currently loaded by the client. */
    LOADED_GEOMETRY,
    /** The cursor ray was projected onto the tactical view's reference plane. */
    REFERENCE_PLANE
}
