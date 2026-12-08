package mcb.bot;

import java.util.Map;

/**
 * Baked-in defaults of the switches still under test. An environment variable that is set always wins; {@code MCB_<X>=off}
 * turns one of these off, and {@code MCB_STOCK=1} turns all of them off (each one's behaviour without it).
 * Behaviours that proved themselves are permanent code, not switches (switches clean-up, 2026-12-08).
 */
public final class Sw {
    private Sw() { }
    static final boolean STOCK = System.getenv("MCB_STOCK") != null;
    static final Map<String, String> DEFAULTS = Map.ofEntries(
        // scaffold experiment 2026-12-03: no sight requirement for a placement (owner question open)
        Map.entry("MCB_ANYFACE", "1"),
        // bridging experiment 2026-12-04: build hanging cells outward from structure (owner question open)
        Map.entry("MCB_ATTACHFIRST", "1"), Map.entry("MCB_ATTACH_PEN", "1000"), Map.entry("MCB_ATTACH_MINH", "3"),
        // deaths experiment 2026-12-05 (int2 REPORT): a scaffolding block placed under a fall that would hurt (client
        // only; real-client pauses 164 -> 94, deaths 6 -> 1). Stays a switch for its fall pattern (anticheat).
        Map.entry("MCB_CATCH", "1"),
        // deaths fl2 set: refuse an unstuck push that could drop the bot (client only); int2's one real client loss
        // (0f7a3400) is this refusal, so it stays a switch
        Map.entry("MCB_SAFEPUSH", "1"),
        // pillar worker (int2): climb height 12, scoped by MCB_CLIMBH_SCOPE to a finite supply without fall damage
        // (the capped depot); huge3 re-measures it
        Map.entry("MCB_CLIMBH", "12"), Map.entry("MCB_CLIMBH_SCOPE", "1"),
        // int3 2026-12-07: survival behaviours that need what only a survival run or the client mod hands the planner
        // (food items, kit tools, the hut, a death to recover from); without it they do nothing. MCB_EAT on in the client
        // mod by the owner's decision (12-06; still needs a live check).
        Map.entry("MCB_EAT", "1"), Map.entry("MCB_TOOLS", "1"), Map.entry("MCB_HUTNIGHT", "1"),
        Map.entry("MCB_RECOVER", "1"), Map.entry("MCB_RECOVER_WAIT", "1"));

    /** (MCB_REPLAY) The names of the switches with a baked-in default. */
    public static java.util.Set<String> defaultNames() { return DEFAULTS.keySet(); }

    /** Like System.getenv, with the baked-in defaults; null = off. */
    public static String env(String name) {
        return resolve(name, System.getenv(name), STOCK);
    }

    /** {@link #env}'s rule, without the process environment: `set` = the variable's value (null = not set), `stock` =
     *  MCB_STOCK set. (Unit tests: core/test/mcb/bot/SwTest.) */
    static String resolve(String name, String set, boolean stock) {
        if (set != null) return "off".equals(set) ? null : set;
        return stock ? null : DEFAULTS.get(name);
    }
}
