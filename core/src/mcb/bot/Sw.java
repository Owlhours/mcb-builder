package mcb.bot;

import java.util.Map;

/**
 * Switch defaults recommended by the 2026-12-02 combined experiment (experiments/combined/REPORT.md), baked in.
 * An environment variable that is set always wins; {@code MCB_<X>=off} turns one of these off, and {@code MCB_STOCK=1}
 * restores the 7dc6b91 defaults for all of them (every new switch off, TAKE_BACK on). MCB_EG_HOPE stays off: it cost
 * passes on large builds.
 */
public final class Sw {
    private Sw() { }
    static final boolean STOCK = System.getenv("MCB_STOCK") != null;
    static final Map<String, String> DEFAULTS = Map.of(
        "MCB_NO_TAKEBACK", "1", "MCB_KEEP2", "1", "MCB_KEEP2_BACK", "1",
        "MCB_EG_SF2", "5", "MCB_EG_CAP", "1", "MCB_EG_SWEEP", "1",
        "MCB_STEPOFF", "1");

    /** Like System.getenv, with the baked-in defaults; null = off. */
    public static String env(String name) {
        String v = System.getenv(name);
        if (v != null) return "off".equals(v) ? null : v;
        return STOCK ? null : DEFAULTS.get(name);
    }
}
