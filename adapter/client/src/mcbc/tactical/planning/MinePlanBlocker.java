package mcbc.tactical.planning;

/** Every reason a Mine plan is refused. Nothing is inferred to get past one of these. */
public enum MinePlanBlocker {
    NO_WORLD("no world id", "server/save identity unresolved"),
    PROJECTED_ANCHOR("projected anchor", "projected anchor; select loaded blocks"),
    WRONG_DIMENSION("wrong dimension", "wrong dimension"),
    COORDINATE_LIMIT("world limit", "beyond world limit"),
    VOLUME_CAP("too large", "%d > 32768 blocks"),
    OUTSIDE_BUILD_HEIGHT("build height", "outside build height"),
    SAMPLE_CAP("check area", "check area %d > 524288 cells"),
    UNKNOWN_TERRAIN("unloaded", "unloaded terrain (%d cells)"),
    PREDICTION_PENDING("breaking", "local block break in progress"),
    ATTACHED_ENTITY("frame/painting", "item frame/painting near area"),
    PREDICATE_UNAVAILABLE("anchor not minable", "first anchor not minable"),
    NO_TARGETS("nothing to mine", "nothing to mine");

    private final String shortText;
    private final String longText;

    MinePlanBlocker(String shortText, String longText) {
        this.shortText = shortText;
        this.longText = longText;
    }

    /** Stable log/test code. */
    public String code() {
        return name();
    }

    public String shortText() {
        return shortText;
    }

    public String longText(long detail) {
        return longText.contains("%d") ? longText.formatted(detail) : longText;
    }
}
