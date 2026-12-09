package mcb.bot;

/**
 * (javaspeed) The switches of the exact speed-ups ported back from the Rust simulator (mcsim). Each is read once from
 * the environment, under an MCBX_ name: not MCB_, and not through {@link Sw#env}, because every MCB_ variable and
 * every Sw default is written into the trace header and its file name, and these switches must not change a trace.
 * Values: unset or "0" the old code, "1" the new code, "check" both, with an IllegalStateException at the first
 * difference.
 */
final class PerfSw {
    private PerfSw() {}
    static final int OFF = 0, ON = 1, CHECK = 2;

    static int mode(String name) {
        String v = System.getenv(name);
        if (v == null || v.equals("0")) return OFF;
        if (v.equals("1")) return ON;
        if (v.equals("check")) return CHECK;
        throw new IllegalArgumentException(name + "=" + v + ": expected unset, 0, 1 or check");
    }

    /** MCBX_PFCORE (mcsim e66bdde, "pfcore"): the route search's cell costs (NavQueue's front entry and pop, the
     *  search's index arithmetic and footing-memo cell without the general bounds tests). */
    static final int PFCORE = mode("MCBX_PFCORE");
    /** MCBX_PFDRY (mcsim 9fa2369, "pfdry"): dry pockets of the plain route search remembered. */
    static final int PFDRY = mode("MCBX_PFDRY");
    /** MCBX_DEFERSORT (mcsim e394a35 + bb16f35): the put-off pass picks from a sorted list while the bot stays put. */
    static final int DEFERSORT = mode("MCBX_DEFERSORT");
}
