package mcb.bot;

import java.io.FileOutputStream;
import java.io.FileDescriptor;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

/**
 * The strategy numbers that used to be fixed in the bot's code, each settable from the environment as {@code MCB_T_<NAME>}
 * (whole numbers), read once when this class loads. With nothing set every one has the value the code had. A value out of its
 * range, one that is not a whole number, an unknown {@code MCB_T_} name, or two numbers in the wrong order end the
 * run with exit code 2 and a line {@code MCB_T: ...} on the error stream; nothing is printed otherwise. The range of a number is
 * where the code stays correct (no overflow of the search's packed keys, no index outside an array, no negative cost) and a build still comes to an end, not
 * where it is good. {@link #main} prints them all.
 */
public final class Tune {
    private Tune() { }
    private static final Map<String, int[]> KNOWN = new TreeMap<>();   // name -> default, lowest, highest, value

    // ---- Nav: what a step of a route costs (a walked block is 5)
    static final int C_WALK = num("C_WALK", 5, 1, 100);
    static final int C_JUMP = num("C_JUMP", 9, 1, 100);
    static final int C_DROP = num("C_DROP", 6, 1, 100);
    static final int DROP_DIV = num("DROP_DIV", 2, 1, 1000);
    static final int C_CLIMB = num("C_CLIMB", 9, 1, 100);
    static final int C_DESCEND = num("C_DESCEND", 7, 1, 100);
    static final int C_TOWER = num("C_TOWER", 13, 1, 500);
    static final int C_PILLAR = num("C_PILLAR", 12, 1, 500);
    static final int C_BRIDGE = num("C_BRIDGE", 22, 1, 500);
    static final int C_DIG = num("C_DIG", 2, 0, 500);
    static final int C_CLEAR = num("C_CLEAR", 12, 0, 500);
    static final int C_ABANDON = num("C_ABANDON", 45, 0, 1000);
    static final int C_PIT = num("C_PIT", 150, 0, 2000);
    static final int C_MINE = num("C_MINE", 400, 0, 20000);
    static final int PEN_TOWER = num("PEN_TOWER", 3, 0, 1000);
    static final int PEN_LOOSE = num("PEN_LOOSE", 40, 0, 1000);
    static final int PEN_PERCH = num("PEN_PERCH", 0, 0, 1000);
    static final int WING_LEN = num("WING_LEN", 6, 0, 6);   // (a piece at distance 7 falls: the game's rule)
    static final int GAP_PER = num("GAP_PER", 3, 0, 100);
    static final int GAP_DOWN_DIV = num("GAP_DOWN_DIV", 2, 1, 1000);
    // ---- Nav: the estimate of what is still to come, and how far a search may look
    static final int H_FLAT = num("H_FLAT", 2, 1, 20);
    static final int H_UP = num("H_UP", 100, 20, 1000);
    static final int H_DOWN = num("H_DOWN", 2, 0, 100);
    static final int H_MINE = num("H_MINE", 5, 1, 20);
    static final int SB_BASE = num("SB_BASE", 400, 50, 100000);
    static final int SB_STEP = num("SB_STEP", 80, 0, 500);
    static final int SB_UP = num("SB_UP", 3, 0, 20);
    static final int KEPT_SHARE = num("KEPT_SHARE", 8, 1, 1000000);
    static final int ASK_FIRST = num("ASK_FIRST", 1000, 1, 1000000);
    // ---- Moves: searches for a way
    static final int THR_TOWER = num("THR_TOWER", 120, 0, 1000);
    static final int THR_LOOSE = num("THR_LOOSE", 170, 0, 1000);
    static final int THR_EFFORT = num("THR_EFFORT", 4, 1, 100);
    static final int OUT_EFFORT = num("OUT_EFFORT", 4, 1, 100);
    static final int OUT_BUDGET = num("OUT_BUDGET", 20000, 1, 1000000);
    static final int OUT2_BUDGET = num("OUT2_BUDGET", 30000, 1, 1000000);
    static final int PLAIN_EFFORT = num("PLAIN_EFFORT", 8, 1, 100);
    static final int PLAIN_BUDGET = num("PLAIN_BUDGET", 20000, 1, 1000000);
    static final int MINE_EFFORT = num("MINE_EFFORT", 20, 1, 100);
    static final int MINE_BUDGET = num("MINE_BUDGET", 60000, 1, 1000000);
    static final int RELAX_MAX = num("RELAX_MAX", 400, 0, 1000000);
    static final int NOWHERE = num("NOWHERE", 12, 0, 1000000);
    static final int STUCK_MAX = num("STUCK_MAX", 3, 0, 1000000);
    static final int UNSTICK_WAIT = num("UNSTICK_WAIT", 200, 0, 1000000);
    static final int UNREACH_KEEP = num("UNREACH_KEEP", 30, 0, 1000000);
    static final int HAND_BREAK = num("HAND_BREAK", 1500, 1, 6000);
    static final int GOTO_BUDGET = num("GOTO_BUDGET", 20000, 1, 1000000);
    static final int LOOSE_SPARE = num("LOOSE_SPARE", 4, 0, 1000);
    // ---- Stances: where to stand for a cell
    static final int SELF_DIST = num("SELF_DIST", 3, 0, 1000);
    static final int SELF_BUDGET = num("SELF_BUDGET", 600, 1, 1000000);
    static final int SPOT_UP = num("SPOT_UP", 3, 0, 1000);
    static final int SPOT_TRIES = num("SPOT_TRIES", 4, 0, 1000);
    static final int SPOT_UNSAFE = num("SPOT_UNSAFE", 8, 0, 1000);
    static final int SPOT_BUDGET = num("SPOT_BUDGET", 6000, 1, 1000000);
    static final int LEAN_BUDGET = num("LEAN_BUDGET", 6000, 1, 1000000);
    static final int COL_R2 = num("COL_R2", 8, 1, 17);
    static final int COL_LOW = num("COL_LOW", 2, 1, 6);
    static final int CAP_MIN = num("CAP_MIN", 2, 2, 1000);
    static final int COL_EFFORT = num("COL_EFFORT", 400, 0, 100000);
    static final int COL_BUDGET = num("COL_BUDGET", 20000, 1, 1000000);
    static final int HUNG_TRIES = num("HUNG_TRIES", 12, 0, 24);   // (24: what the list of such places holds)
    static final int HUNG_FEW = num("HUNG_FEW", 2, 0, 24);
    static final int HUNG_EFFORT = num("HUNG_EFFORT", 6000, 0, 1000000);
    static final int HUNG_BUDGET = num("HUNG_BUDGET", 40000, 1, 1000000);
    static final int HUNG_FEW_BUDGET = num("HUNG_FEW_BUDGET", 6000, 1, 1000000);
    // ---- Builder: the next cell, the tour, giving up
    static final int PICK_UNATT = num("PICK_UNATT", 60, 0, 1000000);
    static final int PICK_UNATT_UP = num("PICK_UNATT_UP", 2, 0, 10000);
    static final int PICK_NOTCARRIED = num("PICK_NOTCARRIED", 400, 0, 1000000);
    static final int TRIES_OFF = num("TRIES_OFF", 12, 1, 1000000);
    static final int STUCK_TICKS = num("STUCK_TICKS", 4000, 200, 1000000);
    static final int CELL_TRIES = num("CELL_TRIES", 3, 1, 100);
    static final int COVER_W = num("COVER_W", 8, 0, 10000);
    static final int COVER_K = num("COVER_K", 3, 1, 10000);
    static final int COVER_R = num("COVER_R", 4, 0, 16);
    static final int COVER_DY = num("COVER_DY", 3, 0, 16);
    static final int COVER_UP = num("COVER_UP", 2, 0, 10000);
    static final int COVER_DOWN = num("COVER_DOWN", 1, 0, 10000);
    static final int COVER_DIST = num("COVER_DIST", 4, 0, 10000);
    static final int COVER_SPOTS = num("COVER_SPOTS", 3, 1, 100);
    static final int COVER_BUDGET = num("COVER_BUDGET", 4000, 1, 1000000);
    static final int COVER_DUD = num("COVER_DUD", 20000, 0, 10000000);
    static final int STRAND_WAIT = num("STRAND_WAIT", 1200, 0, 1000000);
    static final int TS_BASE = num("TS_BASE", 40000, 0, 1000000);
    static final int EG_ROUNDS = num("EG_ROUNDS", 3, 0, 100);
    static final int DEFER_UP = num("DEFER_UP", 2, 0, 1000);
    // ---- Scaffolds: taking temporary blocks away
    static final int RESCUE_R = num("RESCUE_R", 4, 0, 16);
    static final int RESCUE_DOWN = num("RESCUE_DOWN", 12, 0, 1000);
    static final int ROPE_FAR = num("ROPE_FAR", 6, 1, 1000);
    static final int ROPE_BUDGET = num("ROPE_BUDGET", 3000, 1, 1000000);
    static final int UNDO_AIR = num("UNDO_AIR", 3, 0, 1000);
    static final int UNDO_BUDGET = num("UNDO_BUDGET", 400, 1, 1000000);
    static final int HUNG_BACK = num("HUNG_BACK", 6000, 1, 1000000);
    static final int HUNG_WORTH = num("HUNG_WORTH", 64, 0, 1000000);
    static final int FOOT_D = num("FOOT_D", 12, 0, 1000);
    static final int FOOT_MAX = num("FOOT_MAX", 40, 0, 100000);
    static final int FOOT_BUDGET = num("FOOT_BUDGET", 60000, 1, 1000000);
    static final int CLEAN_STALL = num("CLEAN_STALL", 24, 1, 100000);
    static final int CLEAN_STALL_DIV = num("CLEAN_STALL_DIV", 4, 1, 100000);
    static final int CLEAN_LOW = num("CLEAN_LOW", 24, 0, 384);
    static final int CLEAN_RS_WAIT = num("CLEAN_RS_WAIT", 600, 20, 1000000);
    static final int COMES_BACK = num("COMES_BACK", 3, 1, 1000);
    static final int SERVE_MIN = num("SERVE_MIN", 6, 1, 100000);
    static final int SERVE_W = num("SERVE_W", 4, 0, 16);
    static final int SERVE_MAX = num("SERVE_MAX", 48, 0, 100000);
    static final int SERVE_UP = num("SERVE_UP", 2, 0, 1000);
    // ---- Supplies: when to fetch, and what
    static final int RS_LOW = num("RS_LOW", 12, 0, 256);
    static final int LOAD_LOOSE = num("LOAD_LOOSE", 64, 1, 768);
    static final int LOAD_LOOSE_STEP = num("LOAD_LOOSE_STEP", 64, 0, 768);
    static final int LOAD_LOOSE_MAX = num("LOAD_LOOSE_MAX", 4, 1, 12);
    static final int LOAD_TOWER = num("LOAD_TOWER", 128, 1, 768);
    static final int LOAD_TOWER_STEP = num("LOAD_TOWER_STEP", 64, 0, 768);
    static final int LOAD_TOWER_MAX = num("LOAD_TOWER_MAX", 6, 1, 12);
    static final int RAN_LOW = num("RAN_LOW", 16, 0, 768);
    static final int DEFER_SLOTS = num("DEFER_SLOTS", 16, 0, 36);
    static final int PLAN_LOADS = num("PLAN_LOADS", 3, 1, 1000);
    static final int AHEAD_NEAR = num("AHEAD_NEAR", 4, 1, 80);
    static final int AHEAD_FAR = num("AHEAD_FAR", 10, 1, 80);
    static final int TIDY_FREE = num("TIDY_FREE", 6, 0, 36);
    static final int URGENT = num("URGENT", 8, 0, 1000);

    static {
        for (Map.Entry<String, String> e : new TreeMap<>(System.getenv()).entrySet())
            if (e.getKey().startsWith("MCB_T_") && !KNOWN.containsKey(e.getKey().substring(6))) refuse("unknown name " + e.getKey());
        order("AHEAD_NEAR", AHEAD_NEAR, "AHEAD_FAR", AHEAD_FAR);
        // (a load smaller than what counts as "low" would send the bot back to the chests for ever)
        int looseLoad = Math.min(64 * LOAD_LOOSE_MAX, LOAD_LOOSE), towerLoad = Math.min(64 * LOAD_TOWER_MAX, LOAD_TOWER);
        order("RS_LOW", RS_LOW, "the first load of loose blocks (LOAD_LOOSE, LOAD_LOOSE_MAX stacks)", looseLoad);
        order("CLEAN_LOW", CLEAN_LOW, "the first load of loose blocks (LOAD_LOOSE, LOAD_LOOSE_MAX stacks)", looseLoad);
        order("CLEAN_LOW", CLEAN_LOW, "the first load of scaffolding (LOAD_TOWER, LOAD_TOWER_MAX stacks)", towerLoad);
        // (35 slots, less these, are left for the build's own blocks)
        order("LOAD_LOOSE_MAX + LOAD_TOWER_MAX", LOAD_LOOSE_MAX + LOAD_TOWER_MAX, "24 stacks", 24);
    }

    private static int num(String name, int dflt, int lo, int hi) {
        String s = System.getenv("MCB_T_" + name);
        if (s == null) s = Sw.env("MCB_T_" + name);   // (a client world: BigSet)
        long v = dflt;
        if (s != null) {
            try { v = Long.parseLong(s.trim()); } catch (NumberFormatException e) { refuse("MCB_T_" + name + "=" + s + " is not a whole number"); }
            if (v < lo || v > hi) refuse("MCB_T_" + name + "=" + s + " is out of range (" + lo + " to " + hi + ", default " + dflt + ")");
        }
        KNOWN.put(name, new int[] {dflt, lo, hi, (int) v});
        return (int) v;
    }

    private static void order(String a, int va, String b, int vb) {
        if (va > vb) refuse(a + " (" + va + ") must not be more than " + b + " (" + vb + ")");
    }

    /** Ends the run at once (an exception could be caught on the way, and the build go on with half the numbers read). */
    private static void refuse(String why) {
        try (FileOutputStream err = new FileOutputStream(FileDescriptor.err)) { err.write(("MCB_T: " + why + "\n").getBytes(StandardCharsets.UTF_8)); } catch (java.io.IOException e) { /* nowhere to say it */ }
        Runtime.getRuntime().halt(2);
    }

    /** MCB_T table: name, default, lowest, highest - one line each, for the search and the Rust port (tune/kit/numbers.sh). */
    public static void main(String[] a) {
        KNOWN.forEach((k, v) -> System.out.println(k + "\t" + v[0] + "\t" + v[1] + "\t" + v[2]));
    }
}
