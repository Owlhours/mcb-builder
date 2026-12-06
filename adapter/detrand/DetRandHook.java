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
    public static void reset(long seed) { R.setSeed(seed); draws = 0; entitySeed = seed; }
}
