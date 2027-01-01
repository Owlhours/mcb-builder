package mcb.bot;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The switches and numbers that were found on big builds in December 2026 (the search and the failure hunt in the Rust simulator, then measured on builds neither had seen, and in client mode).
 * They are the defaults of a client world ({@link Sw#clientWorld()}); the depot keeps its own. Each can be set or turned off by its own name, {@code MCB_BIGSET=off} turns all of them off:
 * the bot then builds as it did before. What each does stands in docs/SWITCHES.md.
 */
final class BigSet {
    private BigSet() { }
    static final Map<String, String> VALUES = of(
        // ways home, mending, the clean-up
        "MCB_KEEPWAYS", "24", "MCB_LASTMEND", "1", "MCB_SWEEPLAVA", "1", "MCB_CLEANFREE", "1", "MCB_MAINFREE", "64", "MCB_FIRSTSTEP", "1", "MCB_FOOTING", "1", "MCB_BACKFIRST", "1",
        "MCB_TS_PER", "30", "MCB_LASTLOOK", "1", "MCB_SANDSTRING", "1", "MCB_CHESTWAY", "1", "MCB_LOADSIM", "1", "MCB_CHESTTOUR", "1", "MCB_STRAIGHT", "1", "MCB_WALKPLACE", "1",
        "MCB_RUNJUMP", "1", "MCB_TOUROUT", "1", "MCB_FOOTTRAP", "1", "MCB_POUROUT", "1", "MCB_CLEANEST", "30", "MCB_CLEANWING", "1", "MCB_CLEANWORTH", "3000", "MCB_DRYCLIMB", "1",
        "MCB_HOLDSME", "1", "MCB_KEEPWALKS", "1", "MCB_LAVALATE", "1", "MCB_LOOSEFIRST", "1", "MCB_OWNLAST", "1", "MCB_RODORDER", "1", "MCB_SANDCHAIN", "1", "MCB_SCARCE", "10,50,60,60,70",
        "MCB_SIGNORDER", "1", "MCB_TALLGO", "24", "MCB_UNSAFEMAX", "8", "MCB_BREAKWORTH", "32", "MCB_COLTRIES", "4", "MCB_BACKMAX", "6", "MCB_AGAIN", "4", "MCB_ENOUGH", "3",
        "MCB_WEBSINK", "1", "MCB_DRYDIG", "1",
        // getting unstuck, lava, chests
        "MCB_WHILEFULL", "50", "MCB_STEPSTUCK", "1", "MCB_LAVAOUT", "1", "MCB_LAVAWALL", "1", "MCB_TOWATER", "1", "MCB_TRIPONCE", "1", "MCB_DOORSNEAK", "1", "MCB_SURESTEP", "1",
        "MCB_HOMELOOK", "1", "MCB_FARLOOK", "16", "MCB_ROPEPIT", "1", "MCB_CALMCLEAN", "1", "MCB_OUTWAYS", "1", "MCB_FULLBAG", "1", "MCB_WEDGED", "1", "MCB_EYEWEB", "1", "MCB_PICKPAYS", "1", "MCB_AFLOAT", "1", "MCB_STALLPAUSE", "5",
        // falls: narrow tops, hanging pieces, ledges; the ways down and out
        "MCB_FOOTSIDE", "1", "MCB_COLSAFE", "1", "MCB_THINUP", "1", "MCB_THINCATCH", "1", "MCB_HUNGWALK", "2", "MCB_FOOTOUT", "2", "MCB_HANGUP", "1", "MCB_LASTFAR", "1",
        "MCB_PIECEHOLD", "1", "MCB_SHAFTSAFE", "1", "MCB_THINWALK", "2", "MCB_PUSHSTOP", "1", "MCB_CATCHSINK", "1", "MCB_LAVANEAR", "1", "MCB_WEBSTAND", "1", "MCB_KEEPEXIT", "1",
        "MCB_AIRSTEER", "1", "MCB_SEALFAR", "1", "MCB_LOADWAY", "1", "MCB_PICK_ROOM", "2", "MCB_HANGDOWN", "1", "MCB_CATCHSTAY", "1", "MCB_DOWNNOW", "1", "MCB_HIGHSTEP", "1",
        "MCB_HANGTALL", "1", "MCB_BANLIFT", "1",
        "MCB_MOBREST", "1",   // (a build that fights: Builder.meetCreepers)
        // numbers
        "MCB_GAP_MAX", "16", "MCB_T_C_WALK", "2", "MCB_T_LOAD_LOOSE", "32", "MCB_T_H_DOWN", "3", "MCB_T_SERVE_UP", "1", "MCB_T_C_BRIDGE", "44", "MCB_T_PEN_TOWER", "2");

    private static Map<String, String> of(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int k = 0; k < kv.length; k += 2) if (m.put(kv[k], kv[k + 1]) != null) throw new IllegalArgumentException(kv[k] + " twice");
        return java.util.Collections.unmodifiableMap(m);
    }
}
