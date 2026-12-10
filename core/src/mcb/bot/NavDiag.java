package mcb.bot;

/**
 * (javaspeed, MCBX_STAT diagnostics only; nothing here changes what the planner does) Where the route searches come
 * from and what they cost: per asking method (the first two frames outside Nav), searches, cells expanded, nanoseconds,
 * found / ran dry / out of budget. For wayOut's second question (scaffold rule): how early it expands a place on the
 * remembered way out (exitNodes), and how often sealsIn asks the same question again (same real world, same block in
 * thought, same bot cell and state). Written with PerfSw.stat at the end of each build.
 */
final class NavDiag {
    private NavDiag() {}
    static final boolean ON = PerfSw.STAT_ON;

    private static final class Agg { long n, ns, exp, found, dry, budget; }
    private static final java.util.HashMap<String, Agg> byCaller = new java.util.HashMap<>();
    private static final StackWalker SW = ON ? StackWalker.getInstance() : null;

    static void search(Nav nav, long ns, boolean found) {
        String who = SW.walk(s -> s.filter(f -> !f.getClassName().equals("mcb.bot.Nav") && !f.getClassName().equals("mcb.bot.NavDiag"))
            .limit(2).map(f -> f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1) + "." + f.getMethodName())
            .reduce((a, b) -> a + "<" + b).orElse("?"));
        Agg a = byCaller.computeIfAbsent(who, k -> new Agg());
        a.n++; a.ns += ns; a.exp += nav.expanded;
        if (found) a.found++; else if (nav.exhausted) a.dry++; else a.budget++;
    }

    // --- wayOut q2: the first expansion of a place on the remembered way out
    static it.unimi.dsi.fastutil.ints.IntOpenHashSet watch;
    static final it.unimi.dsi.fastutil.ints.IntOpenHashSet EMPTY = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    static int watchFirst = -1;
    static void seen(int i, int expanded, boolean once, int open, int max) {
        if (watchFirst < 0 && watch.contains(i)) watchFirst = expanded;
        if (boundFirst < 0 && once && expanded + open > max) boundFirst = expanded;
    }
    /** (once mode) the first expansion at which expanded + open entries > budget: the search cannot run dry any more */
    static int boundFirst = -1;
    static long[] boundN = new long[3], boundSaved = new long[3], boundExp = new long[3];
    /** [watched?0/1][found, dry, budget] counts; expansions of watched budget runs after the first hit; dry runs with a hit */
    static final long[][] q2 = new long[2][3];
    static long q2HitBudget, q2HitFound, q2AfterHitExp, q2BudgetExp, q2HitDry, q2HitIdxSum;
    static void q2Done(boolean found, boolean exhausted, int expanded, boolean watched) {
        int k = found ? 0 : exhausted ? 1 : 2;
        q2[watched ? 1 : 0][k]++;
        if (k == 2) q2BudgetExp += expanded;
        if (watched && watchFirst >= 0) {
            q2HitIdxSum += watchFirst;
            if (k == 2) { q2HitBudget++; q2AfterHitExp += expanded - watchFirst; }
            else if (k == 0) q2HitFound++;
            else q2HitDry++;
        }
        if (floodLastOver >= 0) { floodOutcome[floodLastOver][k]++; if (floodLastOver == 1 && k == 2) floodOverBudgetExp += expanded; }
        floodLastOver = -1;
        if (boundFirst >= 0) { boundN[k]++; boundSaved[k] += expanded - boundFirst; }
        boundExp[k] += expanded;
        watch = null; watchFirst = -1; boundFirst = -1;
    }

    // --- sealsIn: the same question again
    private static final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap seenKeys = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
    static long sealAsks, sealRepeats, sealRepeatExp, sealExp;
    static long sealKey;
    static void sealAsk(long key) { sealKey = key; sealRepeat = seenKeys.containsKey(key); }
    static boolean sealRepeat, inSeal;
    static void sealDone(int q2expanded) {
        sealAsks++; sealExp += q2expanded;
        if (seenKeys.addTo(sealKey, 1) > 0) { sealRepeats++; sealRepeatExp += q2expanded; }
    }
    static int q2Exp;   // cells expanded by q2 in the last wayOut (0: no q2)

    // --- open-air flood at the once switch (q2): is its size alone > budget?
    static boolean towersPossible = true;
    static long floodN, floodSkip, floodTowers, floodOver, floodSeeds, floodCells, floodVisits, floodNs;
    static int floodLastOver = -1;
    static void flood(int seeds, int cells, int visits, int max, boolean towers, long ns) {
        lastFloodCells = cells;
        floodN++; if (towers) floodTowers++; floodSeeds += seeds; floodCells += cells; floodVisits += visits; floodNs += ns;
        floodLastOver = cells > max ? 1 : 0; if (cells > max) floodOver++;
    }
    /** outcome of q2 by flood verdict: [over?][found, dry, budget]; dry with over = the bound is WRONG */
    static final long[][] floodOutcome = new long[2][3];
    static long floodOverBudgetExp;

    // --- MCBX_Q2LOG=<file> (with MCBX_STAT): one line per wayOut second question
    private static final String Q2LOG = ON ? System.getenv("MCBX_Q2LOG") : null;
    static final boolean LOG = Q2LOG != null;
    private static java.io.PrintWriter q2w;
    static int lastFloodCells = -1;
    static void q2Log(boolean found, boolean exhausted, int expanded, int budget, int searches, long ns, int open, int scaf,
                      int x, int y, int z, int ax, int ay, int az, boolean breaking) {
        try {
            if (q2w == null) { q2w = new java.io.PrintWriter(new java.io.BufferedWriter(new java.io.FileWriter(Q2LOG, true), 1 << 16));
                q2w.println("#cols outcome expanded budget searches us open343 scaf dist caller repeat breaking towers watched watchFirst boundFirst flood"); }
            String o = found ? "f" : exhausted ? "d" : "b";
            int dist = Math.abs(ax - x) + Math.abs(az - z) + 3 * Math.abs(ay - y);
            q2w.println(o + " " + expanded + " " + budget + " " + searches + " " + ns / 1000 + " " + open + " " + scaf + " " + dist + " "
                + (inSeal ? "seal" : "other") + " " + (inSeal && sealRepeat ? 1 : 0) + " " + (breaking ? 1 : 0) + " " + (towersPossible ? 1 : 0) + " "
                + (watch != EMPTY && watch != null ? 1 : 0) + " " + watchFirst + " " + boundFirst + " " + lastFloodCells);
        } catch (java.io.IOException e) { /* (diagnostics only) */ }
        lastFloodCells = -1;
    }
    static void q2LogBuild(String build) { if (q2w != null) { q2w.println("#end " + build); q2w.flush(); } }

    // --- MCBX_PFREPLAY hits (diagnostics): [in q2?][dry?] count and cells of the stored search
    static final long[][] rplHitN = new long[2][2], rplHitExp = new long[2][2];
    static void rplHit(int exp, boolean dry, boolean q2) { rplHitN[q2 ? 1 : 0][dry ? 1 : 0]++; rplHitExp[q2 ? 1 : 0][dry ? 1 : 0] += exp; }

    // --- the open list: pops, stale pops, size seen at pops
    static long heapPops, heapStale, heapSizeSum; static int heapSizeMax;
    static void heapPop(int size) { heapPops++; heapSizeSum += size; if (size > heapSizeMax) heapSizeMax = size; }

    static String report() {
        StringBuilder sb = new StringBuilder();
        sb.append(" | q2 unwatched f/d/b=").append(java.util.Arrays.toString(q2[0])).append(" watched f/d/b=").append(java.util.Arrays.toString(q2[1]))
          .append(" hit: budget=").append(q2HitBudget).append(" found=").append(q2HitFound).append(" DRY=").append(q2HitDry)
          .append(" hitIdxSum=").append(q2HitIdxSum).append(" afterHitExp(budget)=").append(q2AfterHitExp).append(" budgetExp=").append(q2BudgetExp)
          .append(" | bound n f/d/b=").append(java.util.Arrays.toString(boundN)).append(" saved=").append(java.util.Arrays.toString(boundSaved)).append(" of exp=").append(java.util.Arrays.toString(boundExp))
          .append(" | flood n=").append(floodN).append(" skip=").append(floodSkip).append(" towers=").append(floodTowers).append(" over=").append(floodOver)
          .append(" seeds=").append(floodSeeds).append(" cells=").append(floodCells).append(" visits=").append(floodVisits).append(" ms=").append(floodNs / 1_000_000)
          .append(" outcome[notover|over][f,d,b]=").append(java.util.Arrays.deepToString(floodOutcome)).append(" overBudgetExp=").append(floodOverBudgetExp)
          .append(" | rplHits [other|q2][budget|dry] n=").append(java.util.Arrays.deepToString(rplHitN)).append(" exp=").append(java.util.Arrays.deepToString(rplHitExp))
          .append(" | heap pops=").append(heapPops).append(" stale=").append(heapStale).append(" avgSize=").append(heapPops == 0 ? 0 : heapSizeSum / heapPops).append(" maxSize=").append(heapSizeMax)
          .append(" | seal asks=").append(sealAsks).append(" repeats=").append(sealRepeats).append(" exp=").append(sealExp).append(" repeatExp=").append(sealRepeatExp)
          .append(" | callers n/ms/exp/found/dry/budget:");
        byCaller.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue().ns, x.getValue().ns)).limit(30).forEach(e -> {
            Agg a = e.getValue();
            sb.append(' ').append(e.getKey()).append('=').append(a.n).append('/').append(a.ns / 1_000_000).append('/').append(a.exp).append('/').append(a.found).append('/').append(a.dry).append('/').append(a.budget);
        });
        return sb.toString();
    }
}
