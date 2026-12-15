package mcb.b2p;

import java.nio.file.Path;
import java.util.Map;

/**
 * CLI: validates one B2P trace and prints one line to stdout, the outcome and every plan metric (SPEC §10.1):
 * <pre>
 *   java -cp CLASSES mcb.b2p.Check TRACE.b2p [--count-all] [--strict] [--quiet]
 *   VALID steps=4 put_schem=3 ... warn_l3=0
 *   INVALID check=V-P6 step=17 kind=PUT cell=(4,2,5) feet=(1,3,1) msg="..." steps=... fails=1
 * </pre>
 * Fail-fast (the default) stops at the first failure and exits 1 on INVALID. {@code --count-all} goes on after a
 * failure, prints every failure line (SPEC §8.6) and the summary to stderr (unless {@code --quiet}), adds
 * {@code fails=k} and {@code fail.<check>=n} per check id to the line, and exits 0. {@code --strict} makes the
 * advisory V-L3 a failure. A trace that cannot be read exits 2. A {@code .gz} file is read through gzip.
 */
public final class Check {
    private Check() { }

    public static void main(String[] args) throws Exception {
        String file = null;
        boolean all = false, strict = false, quiet = false;
        for (String a : args) {
            switch (a) {
                case "--count-all" -> all = true;
                case "--strict" -> strict = true;
                case "--quiet" -> quiet = true;
                default -> { if (a.startsWith("--") || file != null) usage(); file = a; }
            }
        }
        if (file == null) usage();
        B2p t;
        try { t = B2p.read(Path.of(file)); }
        catch (Exception e) { System.err.println("b2p: " + file + ": " + e.getMessage()); System.exit(2); return; }
        Validator.Result r = Validator.check(t, all ? Validator.Mode.COUNT_ALL : Validator.Mode.FAIL_FAST, strict);
        if (all && !quiet) {
            for (Validator.Failure f : r.failures) System.err.println(f);
            System.err.println(r.summary());
        }
        System.out.println(line(r, all));
        if (!all && !r.ok()) System.exit(1);
    }

    /** The one output line. */
    public static String line(Validator.Result r, boolean all) {
        StringBuilder b = new StringBuilder();
        Validator.Failure f = r.first();
        if (r.ok()) b.append("VALID");
        else b.append("INVALID check=").append(f.check).append(" step=").append(f.step).append(" kind=").append(f.kind)
            .append(" cell=").append(f.hasCell ? B2p.str(f.cell) : "-").append(" feet=").append(B2p.str(f.feet))
            .append(" msg=\"").append(f.msg).append('"');
        b.append(' ').append(r.metrics);
        int w = r.warnCounts.getOrDefault("V-L3", 0);
        b.append(" warn_l3=").append(w);
        if (all) {
            b.append(" fails=").append(r.failCount());
            for (Map.Entry<String, Integer> e : r.counts.entrySet()) b.append(" fail.").append(e.getKey()).append('=').append(e.getValue());
        }
        return b.toString();
    }

    private static void usage() {
        System.err.println("usage: mcb.b2p.Check TRACE.b2p [--count-all] [--strict] [--quiet]");
        System.exit(2);
    }
}
