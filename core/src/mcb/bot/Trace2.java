package mcb.bot;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * (huge round 2) Where the ticks of a build go, event by event: MCB_TRACE2=prefix writes
 *   prefix.routes.tsv  one line per route walked (Moves.travel): start/end tick, from/to, steps, ok, the activity that
 *                      asked for it, restocking, phase
 *   prefix.cells.tsv   one line per target cell that came right (+) or went wrong again (-) in the bot's picture, and
 *                      per cell attempt (doCell: A with its result code)
 * Phase: M main pass, D passes over put-off cells, E end game (after "built"), C clean-up. Measurement only: nothing
 * here is read by a decision. Off (no cost) without the variable.
 */
public final class Trace2 {
    private Trace2() { }
    static final String PREFIX = System.getenv("MCB_TRACE2");
    public static final boolean ON = PREFIX != null;
    private static PrintWriter routes, cells;

    public static void reset() {
        if (routes != null) routes.close();
        if (cells != null) cells.close();
        routes = cells = null;
    }

    private static boolean hooked;
    /** What is still in the buffers is written when the process ends (System.exit too). Flushed, not closed: another thread may still trace. */
    private static void flush() {
        PrintWriter r = routes, c = cells;
        if (r != null) r.flush();
        if (c != null) c.flush();
    }

    static void open() {
        if (routes != null) return;
        if (!hooked) { hooked = true; Runtime.getRuntime().addShutdownHook(new Thread(Trace2::flush)); }
        try {
            routes = new PrintWriter(Files.newBufferedWriter(Paths.get(PREFIX + ".routes.tsv")));
            cells = new PrintWriter(Files.newBufferedWriter(Paths.get(PREFIX + ".cells.tsv")));
            routes.println("t0\tt1\tph\tcaller\trestock\tx0\ty0\tz0\tx1\ty1\tz1\tsteps\tok");
            cells.println("t\tph\tev\tx\ty\tz\tcode");
        } catch (IOException e) { throw new IllegalStateException(e); }
    }

    static char phase(Builder b) {
        if (b.cleaning) return 'C';
        if (!b.mainDone) return 'M';
        if (b.status.equals("built")) return 'E';
        return 'D';
    }

    static void route(Builder b, long t0, String caller, int x0, int y0, int z0, int steps, boolean ok) {
        open();
        Grid g = b.g;
        routes.println(t0 + "\t" + b.ticks + "\t" + phase(b) + "\t" + caller + "\t" + (b.restocking ? 1 : 0) + "\t" + (x0 - g.ox) + "\t" + (y0 - g.oy) + "\t" + (z0 - g.oz)
            + "\t" + (b.cx() - g.ox) + "\t" + (b.cy() - g.oy) + "\t" + (b.cz() - g.oz) + "\t" + steps + "\t" + (ok ? 1 : 0));
    }

    static void cell(Builder b, char ev, int i, int code) {
        open();
        Grid g = b.g;
        cells.println(b.ticks + "\t" + phase(b) + "\t" + ev + "\t" + (g.xOf(i) - g.ox) + "\t" + (g.yOf(i) - g.oy) + "\t" + (g.zOf(i) - g.oz) + "\t" + code);
    }

    static void fail(Builder b, int i, int code, String why) {
        open();
        Grid g = b.g;
        cells.println(b.ticks + "\t" + phase(b) + "\tF\t" + (g.xOf(i) - g.ox) + "\t" + (g.yOf(i) - g.oy) + "\t" + (g.zOf(i) - g.oz) + "\t" + code + "\t" + String.valueOf(why).replace('\t', ' '));
    }

    public static void close() { if (routes != null) { routes.flush(); cells.flush(); } reset(); }
}
