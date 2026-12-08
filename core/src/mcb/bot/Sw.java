package mcb.bot;

import java.util.Map;

/**
 * Switch defaults recommended by the 2026-12-02 combined experiment (experiments/combined/REPORT.md), baked in.
 * An environment variable that is set always wins; {@code MCB_<X>=off} turns one of these off, and {@code MCB_STOCK=1}
 * restores the 7dc6b91 defaults for all of them (every new switch off, TAKE_BACK on). MCB_EG_HOPE stays off: it cost
 * passes on large builds. The scaffold experiment (2026-12-03) adds ANYFACE, ANYNEAR, FASTTOWER, WINGS and STILT;
 * ANYLAST and RECYCLE stay off.
 * The climb experiment (2026-12-03) adds ROPESTAY, SAFEUNDO, CLIMBSWEEP and MINEFIX; ROPESEAL and COLREUSE stay off.
 * int2 (2026-12-06) adds the deaths fixes (client only) and the hugefix supply upkeep (finite supply only).
 * default3 (2026-12-08) adds survival3's recommended survival set (round 2's best set + survival3's switches), on by
 * default in a survival world only ({@link #SURVIVAL_ONLY}, {@link #survivalWorld()}).
 */
public final class Sw {
    private Sw() { }
    static final boolean STOCK = System.getenv("MCB_STOCK") != null;
    static final Map<String, String> DEFAULTS = Map.ofEntries(
        Map.entry("MCB_NO_TAKEBACK", "1"), Map.entry("MCB_KEEP2", "1"), Map.entry("MCB_KEEP2_BACK", "1"),
        Map.entry("MCB_EG_SF2", "5"), Map.entry("MCB_EG_CAP", "1"), Map.entry("MCB_EG_SWEEP", "1"),
        // leftovers 2026-12-03: rope piece underfoot can come down (EG_CAP=1 now uses the narrowed stop rule)
        Map.entry("MCB_STEPOFF", "1"),
        // scaffold experiment 2026-12-03 (/work/REPORT.md): no sight requirement + four scaffolding behaviours
        Map.entry("MCB_ANYFACE", "1"), Map.entry("MCB_ANYNEAR", "1"), Map.entry("MCB_FASTTOWER", "1"),
        Map.entry("MCB_WINGS", "1"), Map.entry("MCB_STILT", "1"),
        // climb experiment 2026-12-03 (/work/REPORT.md): keep the rope between nearby stands, safe hung-bridge undo,
        // place from pillar tops mid-climb, no mining down through air; ROPESTAY/CLIMBSWEEP act only on finite supply
        Map.entry("MCB_ROPESTAY", "1"), Map.entry("MCB_SAFEUNDO", "1"), Map.entry("MCB_CLIMBSWEEP", "1"),
        Map.entry("MCB_MINEFIX", "1"),
        // bridging experiment 2026-12-04 (/work/REPORT.md): build hanging cells outward from structure
        Map.entry("MCB_ATTACHFIRST", "1"), Map.entry("MCB_ATTACH_PEN", "1000"), Map.entry("MCB_ATTACH_MINH", "3"),
        // microint 2026-12-04 (/work/REPORT.md): client-only fall guard for hanging walkway pieces
        Map.entry("MCB_HANGGUARD", "1"),
        // owner 2026-12-04: gap jumps on by default (gaps worker: client env x0.958 ticks, fewer deaths; depot neutral)
        Map.entry("MCB_GAP", "1"),
        // deaths experiment 2026-12-05 (int2 /work/REPORT.md): client-only fall fixes, the worker's fl2 arm. They act only
        // where falls hurt (client sites). MCB_CATCH (a scaffolding block placed under a fall that would hurt) on by
        // measurement (int2 REPORT.md: client dev130 x3, real-client pauses 102 -> 53, passes 172 -> 175, ticks +3.6%)
        Map.entry("MCB_CATCH", "1"),
        Map.entry("MCB_SAFEPUSH", "1"), Map.entry("MCB_EDGEGUARD", "1"), Map.entry("MCB_NARROWGUARD", "1"),
        Map.entry("MCB_HANGBREAK", "1"), Map.entry("MCB_STEPSAFE", "1"), Map.entry("MCB_FOOTFIX", "1"),
        Map.entry("MCB_LEANFIX", "1"),
        // hugefix experiment 2026-12-05 (int2 /work/REPORT.md): supply upkeep. Each acts only with a finite supply
        // (Supplies.finiteSupply: client sites, the capped depot), so the singleplayer depot is unchanged. ROPEROOF,
        // FALLGUARD, FUTILE and STARVE stay off. The pillar worker's MCB_CLIMBH=12 is on, scoped by MCB_CLIMBH_SCOPE to a
        // finite supply without fall damage (the capped depot: helped there; lost builds on client sites)
        Map.entry("MCB_BOUND", "1"), Map.entry("MCB_BOUND_IDLE", "1"), Map.entry("MCB_DROPWATCH", "1"),
        Map.entry("MCB_QUARRY", "1"), Map.entry("MCB_UNDOPICK", "1"),
        Map.entry("MCB_CLIMBH", "12"), Map.entry("MCB_CLIMBH_SCOPE", "1"),
        // int2 2026-12-06 (client only): a clean-up break refused for fall damage marks that stand bad (TOPBAD_PLAIN: the way
        // to the next stance places nothing); the quarry walks
        // its planned way instead of heading straight for the cell (a fall to death)
        Map.entry("MCB_TOPBAD", "1"), Map.entry("MCB_TOPBAD_PLAIN", "1"),
        Map.entry("MCB_QUARRYWALK", "1"),
        // int3 2026-12-07 (/work/REPORT.md): survival behaviours that need what only a survival run or the client mod
        // hands the planner (food items, kit tools, the hut, a death to recover from); without it they do nothing, so the
        // depot and client lists are unchanged. MCB_EAT on in the client mod by the owner's decision (12-06).
        Map.entry("MCB_EAT", "1"), Map.entry("MCB_TOOLS", "1"), Map.entry("MCB_HUTNIGHT", "1"),
        Map.entry("MCB_RECOVER", "1"), Map.entry("MCB_RECOVER_WAIT", "1"), Map.entry("MCB_SILK", "1"),
        // default3 2026-12-08 (owner: "Make it default now"): survival3's recommended survival set (survival3 REPORT.md:
        // 98 survival runs 71 pass / 40 deaths with round 2's set -> 80 / 0). Round 2's best set (survival2, no SLEEP: 9b9t
        // has none):
        Map.entry("MCB_STRAYBOX", "1"), Map.entry("MCB_LAVAGUARD", "1"), Map.entry("MCB_SNOWGUARD", "1"),
        Map.entry("MCB_SWIM", "1"), Map.entry("MCB_CLEARSTOCK", "1"), Map.entry("MCB_FLOODSEAL", "1"),
        Map.entry("MCB_CELLCLEAR", "1"), Map.entry("MCB_SNOWDIG", "last"),
        // survival3: sword fights, kit slack (harness kit), tilling, eat when hurt, harvest natural blocks when out of
        // stock, dirt for grass under a grass killer, level the dips under the footprint. Not MCB_ROPENIGHT (owner 12-08:
        // no benefit; without it survival mid 5 -> 7)
        Map.entry("MCB_FIGHT", "1"), Map.entry("MCB_SURV_SLACK", "3%,1"),
        Map.entry("MCB_TILL", "1"), Map.entry("MCB_EAT_HP", "18"), Map.entry("MCB_HARVEST", "1"),
        Map.entry("MCB_GRASSDIRT", "1"), Map.entry("MCB_LEVEL", "4"));

    /** (default3) survival3's recommended set: these defaults apply only in a survival world, declared by
     *  {@link #survivalWorld()} (the survival env's boot, before the planner's classes load). Elsewhere (depot, capped,
     *  client env, the singleplayer and client mods) they stay off unless set, so those runs are unchanged; set in the
     *  environment they act everywhere, as before. */
    static final java.util.Set<String> SURVIVAL_ONLY = java.util.Set.of(
        "MCB_STRAYBOX", "MCB_LAVAGUARD", "MCB_SNOWGUARD", "MCB_SWIM", "MCB_CLEARSTOCK", "MCB_FLOODSEAL", "MCB_CELLCLEAR",
        "MCB_SNOWDIG", "MCB_FIGHT", "MCB_SURV_SLACK", "MCB_TILL", "MCB_EAT_HP", "MCB_HARVEST", "MCB_GRASSDIRT", "MCB_LEVEL");
    private static volatile boolean survival;
    /** Survival-only defaults asked for before {@link #survivalWorld()}: their readers would have the wrong value. */
    private static final java.util.Set<String> readOutside = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** (default3) This process runs a survival world: survival3's set (SURVIVAL_ONLY) takes its defaults from here on.
     *  Fails if one of them was already read (its reader would keep the non-survival value). */
    public static void survivalWorld() {
        if (!readOutside.isEmpty()) throw new IllegalStateException("survival-only switch defaults read before the survival world: " + readOutside);
        survival = true;
    }
    public static boolean survival() { return survival; }

    /** (MCB_REPLAY) The names of the switches with a baked-in default. */
    public static java.util.Set<String> defaultNames() { return DEFAULTS.keySet(); }

    /** Like System.getenv, with the baked-in defaults; null = off. */
    public static String env(String name) {
        String set = System.getenv(name);
        if (set == null && !STOCK && !survival && SURVIVAL_ONLY.contains(name)) readOutside.add(name);
        return resolve(name, set, STOCK, survival);
    }

    /** {@link #env}'s rule, without the process environment: `set` = the variable's value (null = not set), `stock` =
     *  MCB_STOCK set. (Unit tests: core/test/mcb/bot/SwTest.) */
    static String resolve(String name, String set, boolean stock) { return resolve(name, set, stock, true); }
    /** As above; `survival` = a survival world (SURVIVAL_ONLY defaults apply only there). */
    static String resolve(String name, String set, boolean stock, boolean survival) {
        if (set != null) return "off".equals(set) ? null : set;
        if (!survival && SURVIVAL_ONLY.contains(name)) return null;
        return stock ? null : DEFAULTS.get(name);
    }

    /** (survival3) A numeric switch value; d when unset or empty. */
    public static int envInt(String name, int d) { String v = env(name); try { return v == null || v.isBlank() ? d : Integer.parseInt(v.trim()); } catch (NumberFormatException e) { return d; } }
    public static double envDouble(String name, double d) { String v = env(name); try { return v == null || v.isBlank() ? d : Double.parseDouble(v.trim()); } catch (NumberFormatException e) { return d; } }
}
