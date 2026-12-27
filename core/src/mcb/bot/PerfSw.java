package mcb.bot;

/**
 * (javaspeed) The switches of the exact speed-ups ported back from the Rust simulator (mcsim). Each is read once from
 * the environment, under an MCBX_ name: not MCB_, and not through {@link Sw#env}, because every MCB_ variable and
 * every Sw default is written into the trace header and its file name, and these switches must not change a trace.
 * Values: "0" the old code, "1" the new code, "check" both, with an IllegalStateException at the first difference.
 * Unset: the new code for the fourteen that were played with "check" on a whole build (a 5,000-block house: same
 * tick on, off and with check, 14 % less computing there, 1 to 6 % at a 2,262-block one); the old code for the rest (PFREPLAY, PFUNK, PFFLOOD,
 * DEFERSORT). MCBX_PF=0: every one that is not set by itself is the old code.
 */
final class PerfSw {
    private PerfSw() {}
    static final int OFF = 0, ON = 1, CHECK = 2;

    private static final boolean ALL_OFF = "0".equals(System.getenv("MCBX_PF"));
    /** One that is on by itself. */
    private static int modeOn(String name) { return System.getenv(name) == null && !ALL_OFF ? ON : mode(name); }

    static int mode(String name) {
        String v = System.getenv(name);
        if (v == null || v.equals("0")) return OFF;
        if (v.equals("1")) return ON;
        if (v.equals("check")) return CHECK;
        throw new IllegalArgumentException(name + "=" + v + ": expected unset, 0, 1 or check");
    }

    /** MCBX_PFCORE (mcsim e66bdde, "pfcore"): the route search's cell costs (NavQueue's front entry and pop, the
     *  search's index arithmetic and footing-memo cell without the general bounds tests). */
    static final int PFCORE = modeOn("MCBX_PFCORE");
    /** MCBX_PFDRY (mcsim 9fa2369, "pfdry"): dry pockets of the plain route search remembered. */
    static final int PFDRY = modeOn("MCBX_PFDRY");
    /** MCBX_DEFERSORT (mcsim e394a35 + bb16f35): the put-off pass picks from a sorted list while the bot stays put. */
    static final int DEFERSORT = mode("MCBX_DEFERSORT");
    /** MCBX_PFDRYOUT (with MCBX_PFDRY): dry pockets also with an outside world (the client env), see Nav.DRY_OUT. */
    static final int PFDRYOUT = modeOn("MCBX_PFDRYOUT");
    /** MCBX_PFMEMO: the route search's footing memo read by neighbour index from the expanded cell, narrowExposed
     *  remembered per search (see Nav.PFM). */
    static final int PFMEMO = modeOn("MCBX_PFMEMO");
    /** MCBX_PFREPLAY: a search that found nothing is replayed while everything it read holds (see Nav.RPL). */
    static final int PFREPLAY = mode("MCBX_PFREPLAY");
    /** MCBX_PFCELL: the route search's cell reads by index from a column known to be inside the grid (Grid.getAt). */
    static final int PFCELL = modeOn("MCBX_PFCELL");
    /** MCBX_PFRULE: the scaffold and tower rules' answers remembered per search (see Nav.PFR). */
    static final int PFRULE = modeOn("MCBX_PFRULE");
    /** MCBX_PFLAND (with PFMEMO): Nav.landing's column scan by memo index (see Nav.PFL). */
    static final int PFLAND = modeOn("MCBX_PFLAND");
    /** MCBX_PFUNK: wayOut's second question stops once it cannot run dry any more (see Nav.UNK). Refuses to start with MCBX_PFREPLAY. */
    static final int PFUNK = mode("MCBX_PFUNK");
    /** MCBX_PFOCACHE: Grid's outside cache in one array (see Grid.OC2). */
    static final int PFOCACHE = modeOn("MCBX_PFOCACHE");
    /** MCBX_PFCLEAR: Nav.clear by index (see Nav.PFCL). */
    static final int PFCLEAR = modeOn("MCBX_PFCLEAR");
    /** MCBX_PFFLOOD: wayOut's second question stops when an open-air flood shows it cannot run dry (see Nav.FLD). Refuses to start with MCBX_PFREPLAY. */
    static final int PFFLOOD = mode("MCBX_PFFLOOD");
    /** MCBX_PFQ2MEMO: dry answers of wayOut's second question replayed while everything they read holds (see Nav.QM). */
    static final int PFQ2MEMO = modeOn("MCBX_PFQ2MEMO");
    /** MCBX_PFOUTMEMO: the footing memo for cells outside the grid (see Nav.OUTM). */
    static final int PFOUTMEMO = modeOn("MCBX_PFOUTMEMO");
    /** MCBX_PFSCAFBITS: the scaffold set as a per-search bitset, the flood's rule answers per flood (see Nav.SB). */
    static final int PFSCAFBITS = modeOn("MCBX_PFSCAFBITS");
    /** MCBX_PFLAVA: Grid.lavaNear answered from per-search block bits where the neighbourhood is inside the grid (see Grid.LVB). */
    static final int PFLAVA = modeOn("MCBX_PFLAVA");
    /** MCBX_PFCLEARMEMO: clear() inside the grid once per cell and search (see Nav.CLM). */
    static final int PFCLEARMEMO = modeOn("MCBX_PFCLEARMEMO");

    /** MCBX_STAT=<file>: the ports' counts so far (how often each new path was taken; totals over the JVM's builds)
     *  appended to the file at the end of each build (Builder.run). */
    static long deferSorts, deferSortedPicks, deferScans;
    private static final String STAT = System.getenv("MCBX_STAT");
    /** (MCBX_STAT, diagnostics only) Moves.wayOut's questions: [question 0/1][found / ran dry / out of budget] count,
     *  nanoseconds, cells expanded; q2 runs dry with a second search in askLast; q2 runs dry within a quarter budget */
    static final long[][] wq = new long[2][9];
    static long wq2again, wq2small;
    static final boolean STAT_ON = System.getenv("MCBX_STAT") != null;
    static void wayQ(int q, boolean found, boolean exhausted, long ns, int expanded) {
        int k = found ? 0 : exhausted ? 1 : 2;
        wq[q][k]++; wq[q][3 + k] += ns; wq[q][6 + k] += expanded;
    }
    static void stat(String build) {
        if (STAT == null) return;
        if (NavDiag.LOG) NavDiag.q2LogBuild(build);
        try (java.io.FileWriter w = new java.io.FileWriter(STAT, true)) {
            w.write(build + " pfcore=" + PFCORE + " pfdry=" + PFDRY + " defersort=" + DEFERSORT
                + " | pfdry asks=" + Nav.dryAsks + " hits=" + Nav.dryHits + " stores=" + Nav.dryStores + " given_up=" + Nav.dryGivenUp + " stale=" + Nav.dryStale + " probes=" + Nav.dryProbes
                + " | defersort sorts=" + deferSorts + " sorted_picks=" + deferSortedPicks + " scans=" + deferScans
                + " | pfreplay asks=" + Nav.rplAsks + " hits=" + Nav.rplHits + " stores=" + Nav.rplStores + " stale=" + Nav.rplStale
                + " | wayOut q1 n/ms/exp found,dry,budget=" + java.util.Arrays.toString(wq[0]) + " q2=" + java.util.Arrays.toString(wq[1]) + " unkStops=" + Nav.unkStops + " flood floods/cuts/visits=" + Nav.fldFloods + "/" + Nav.fldCuts + "/" + Nav.fldVisits + " q2again=" + wq2again + " q2small=" + wq2small + (NavDiag.ON ? NavDiag.report() : "") + "\n");
        } catch (java.io.IOException e) { /* (counts only) */ }
    }
}
