import net.minecraft.util.RandomSource;
/** The random that item drops are spawned with (position offset, initial motion) once DetRandAgent is loaded. */
public final class DetRandHook {
    private DetRandHook() { }
    static final RandomSource R = RandomSource.create(1L);
    public static long draws;
    public static RandomSource rng() { draws++; return R; }
    static long entitySeed = 1;
    /** Entity.<init>'s own random: seeded from a counter only entity construction moves (server thread). */
    public static RandomSource entityRandom() { entitySeed = entitySeed * 6364136223846793005L + 1442695040888963407L; return RandomSource.create(entitySeed); }
    /** (simsurv) MCB_SURV_DET: the server's background and IO executors (net.minecraft.TracingExecutor) run every task at
     *  once on the submitting thread (a direct executor), so that world generation, lighting, chunk loading and saving
     *  happen in a fixed order on the server thread instead of on worker threads at times that vary run to run. Tasks
     *  may join other tasks' futures (IOWorker, Blender), which then simply run nested. One exception keeps the stack
     *  flat: a runnable that re-submits itself while it runs (a ConsecutiveExecutor polling its next task) is run again
     *  after it returns instead of nested. */
    public static final boolean SYNC = System.getenv("MCB_SURV_DET") != null;
    public static long syncTasks;
    static final ThreadLocal<java.util.Map<Runnable, int[]>> ACTIVE = ThreadLocal.withInitial(java.util.IdentityHashMap::new);
    public static void exec(java.util.concurrent.ExecutorService s, Runnable r) {
        if (!SYNC) { s.execute(r); return; }
        java.util.Map<Runnable, int[]> act = ACTIVE.get();
        int[] again = act.get(r);
        if (again != null) { again[0] = 1; return; }
        again = new int[1];
        act.put(r, again);
        try {
            do {
                again[0] = 0;
                syncTasks++;
                try { r.run(); } catch (Throwable t) { System.err.println("detrand: sync task failed: " + t); t.printStackTrace(); }
            } while (again[0] != 0);
        } finally { act.remove(r); }
    }
    /** (simsurv, MCB_SURV_DET) In place of RandomSource.createThreadLocalInstance() (PlayerSpawnFinder, Level.<init>):
     *  a random seeded from a counter, the same in every run. */
    static long fixedSeed = 0x6A09E667F3BCC908L;
    public static RandomSource fixedRandom() { fixedSeed = fixedSeed * 6364136223846793005L + 1442695040888963407L; return RandomSource.create(fixedSeed); }
    // ---- (simsurv DET diagnostics) identity hashes asked for per traced call (MCB_DET_HTRACE), from the native
    // xorshift state of the thread (found as in mcb.env.DetHash)
    static sun.misc.Unsafe U; static long hbase = -1; static Thread howner;
    static final int[][] hstack = new int[4096][]; static int hdepth;
    static int[] hstate() {
        if (hbase == -1) {
            try {
                java.lang.reflect.Field uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); uf.setAccessible(true); U = (sun.misc.Unsafe) uf.get(null);
                long eetop = U.getLong(Thread.currentThread(), U.objectFieldOffset(Thread.class.getDeclaredField("eetop")));
                int n = 4096; int[] b = new int[n], a = new int[n];
                for (int i = 0; i < n; i++) b[i] = U.getInt(eetop + 4L * i);
                int h = System.identityHashCode(new Object());
                for (int i = 0; i < n; i++) a[i] = U.getInt(eetop + 4L * i);
                for (int k = 0; k + 3 < n; k++) if (a[k + 1] == b[k + 2] && a[k + 2] == b[k + 3] && a[k + 3] == b[k] && a[k] != b[k] && (a[k] & 0x7FFFFFFF) == h) hbase = eetop + 4L * k;
                howner = Thread.currentThread();
            } catch (Throwable t) { hbase = -2; }
        }
        if (hbase < 0 || Thread.currentThread() != howner) return null;
        return new int[] { U.getInt(hbase), U.getInt(hbase + 4), U.getInt(hbase + 8), U.getInt(hbase + 12) };
    }
    /** xorshift steps from state a (W,X,Y,Z) to state b; -1 if not within 1e6. */
    static int hsteps(int[] a, int[] b) {
        int w = a[0], x = a[1], y = a[2], z = a[3];
        for (int i = 0; i <= 1000000; i++) {
            if (w == b[0] && x == b[1] && y == b[2] && z == b[3]) return i;
            int t = x; t ^= (t << 11); x = y; y = z; z = w; int v = w; v = (v ^ (v >>> 19)) ^ (t ^ (t >>> 8)); w = v;
        }
        return -1;
    }
    static java.io.PrintStream HOUT;
    public static void hEnter() { int[] s = hstate(); if (s != null && hdepth < hstack.length) hstack[hdepth] = s; hdepth++; }
    public static void hExit(String label) {
        hdepth--;
        int[] s = hstate();
        if (s == null || hdepth < 0 || hdepth >= hstack.length || hstack[hdepth] == null) return;
        int st = hsteps(hstack[hdepth], s);
        if (HOUT == null) HOUT = new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.err), true);
        HOUT.println("htrace " + hdepth + " " + label + " " + st);
    }
    /** (MCBX_DETSHUFFLE, model change) the random of vanilla's unseeded Collections.shuffle(List) calls; reseeded per server. */
    static final java.util.Random SHUF = new java.util.Random(0x5EED5EEDL);
    public static void shuffle(java.util.List<?> l) { java.util.Collections.shuffle(l, SHUF); }
    public static void resetShuffle(long seed) { SHUF.setSeed(seed); }
    public static void reset(long seed) { R.setSeed(seed); draws = 0; entitySeed = seed; }
}
