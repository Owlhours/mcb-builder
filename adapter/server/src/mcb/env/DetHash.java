package mcb.env;

/**
 * (simsurv, MCB_SURV_DET) Repeatable identity hash codes on the server thread.
 *
 * <p>Object.hashCode / System.identityHashCode (and so the iteration order of every hash set / map keyed by objects
 * without a hashCode of their own: holders, activities, memory module types, POI types, enum constants, chunk holders
 * ...) come in HotSpot (hashCode mode 5, the default) from a per-thread xorshift generator. Its state starts the same
 * in every run, but library initialisation (logging, netty, pack discovery) asks for a varying number of hashes, about
 * every other run, and every hash after that differs. This sets the server thread's generator state (four ints in the
 * native thread, {@code _hashStateW.._hashStateZ}) to values derived from a seed. The state's place in the native
 * thread is found at run time, not hard-coded: the thread's memory is compared before and after one identity hash and
 * the four ints that moved the way the xorshift step moves them are taken. Without them found, it reports and does
 * nothing.
 */
public final class DetHash {
    private DetHash() { }
    private static sun.misc.Unsafe U;
    private static Thread owner;
    private static long base = -1;  // address of _hashStateW in the owner's native thread
    public static int resets;
    public static String status = "off";

    /** Finds the generator state of the current thread (once) and sets it from the seed. */
    public static synchronized void reset(long seed) {
        if (base == -2) return;
        try {
            if (base == -1) find();
            if (base < 0 || Thread.currentThread() != owner) return;
            java.util.SplittableRandom r = new java.util.SplittableRandom(seed ^ 0x5DEECE66DL);
            for (int i = 0; i < 4; i++) { int v; do v = r.nextInt(); while (v == 0); U.putInt(base + 4L * i, v); }
            resets++;
        } catch (Throwable t) { base = -2; status = "failed: " + t; System.err.println("DetHash: " + status); }
    }

    private static void find() throws Exception {
        java.lang.reflect.Field uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        uf.setAccessible(true);
        U = (sun.misc.Unsafe) uf.get(null);
        java.lang.reflect.Field ef = Thread.class.getDeclaredField("eetop");
        long eetop = U.getLong(Thread.currentThread(), U.objectFieldOffset(ef));
        if (eetop == 0) { base = -2; status = "no native thread"; return; }
        int n = 4096;
        int[] before = new int[n], after = new int[n];
        for (int i = 0; i < n; i++) before[i] = U.getInt(eetop + 4L * i);
        int h = System.identityHashCode(new Object());
        for (int i = 0; i < n; i++) after[i] = U.getInt(eetop + 4L * i);
        // memory order W, X, Y, Z; one step: W' = new value (the hash), X' = Y, Y' = Z, Z' = W
        int found = -1, count = 0;
        for (int k = 0; k + 3 < n; k++)
            if (after[k + 1] == before[k + 2] && after[k + 2] == before[k + 3] && after[k + 3] == before[k] && after[k] != before[k]
                && (after[k] & 0x7FFFFFFF) == h) { found = k; count++; }
        if (count != 1) { base = -2; status = "generator state not found (" + count + " candidates)"; System.err.println("DetHash: " + status); return; }
        base = eetop + 4L * found;
        owner = Thread.currentThread();
        status = "on (native thread + " + (4 * found) + ")";
    }
}
