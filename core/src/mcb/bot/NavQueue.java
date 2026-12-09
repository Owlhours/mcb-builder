package mcb.bot;

/**
 * The open list of a route search (Nav): entries (key << 32 | cell), always taken smallest first. The entries are
 * totally ordered and two equal entries are the same entry, so every correct priority queue hands them out in the same
 * order: how the queue is kept is a matter of speed only, never of the routes found.
 *
 * A 4-ary heap: half as many levels as the binary heap Nav had before, and the four children of an entry side by
 * side in memory. On a corpus build under the client's rules (ClientGate, rows identical) it took 4-5 % less CPU than
 * the binary heap; one small min-heap of cells per key (a bucket queue) took 1.5 % less. MCB_NAVQ_CHECK keeps a binary
 * heap of everything alongside and compares every entry taken.
 *
 * MCBX_PFCORE (mcsim e66bdde, `Nav::front`, `push_v`, `pop_f`): one entry is held in front of the heap when it is
 * smaller than everything in it (a cell just reached is often the next one to expand: it then never enters the heap),
 * and the pop lets the hole sink to the bottom along the smallest children before the last entry is lifted from there
 * (it mostly belongs near the bottom). The same entries come out in the same order (see above). MCBX_PFCORE=check
 * keeps the old 4-ary heap alongside and compares every entry taken and the size.
 */
final class NavQueue {
    static final boolean CHECK = System.getenv("MCB_NAVQ_CHECK") != null;

    private long[] heap = new long[256];
    private int size;
    private final boolean quad;
    private final NavQueue shadow;
    /** (PFCORE) the entry held in front (valid when hasFront): not larger than any entry in the heap */
    private final boolean pf;
    private boolean hasFront;
    private long front;

    NavQueue() { this(PerfSw.PFCORE != PerfSw.OFF); }
    /** (tests) with or without the PFCORE form */
    NavQueue(boolean pf) {
        quad = true; this.pf = pf;
        shadow = CHECK ? new NavQueue(false, false) : pf && PerfSw.PFCORE == PerfSw.CHECK ? new NavQueue(true, false) : null;
    }
    private NavQueue(boolean quad, boolean pf) { this.quad = quad; this.pf = pf; shadow = null; }

    int size() { return hasFront ? size + 1 : size; }
    /** (diagnostics) the k-th open entry, in no order, without changing anything */
    long peekAt(int k) { return hasFront ? (k == 0 ? front : heap[k - 1]) : heap[k]; }

    void clear() { size = 0; hasFront = false; if (shadow != null) shadow.clear(); }

    void push(long v) {
        if (shadow != null) shadow.push(v);
        if (pf) {
            if (hasFront) {
                if (v < front) { long f = front; front = v; heapPush(f); } else heapPush(v);
            } else if (size == 0 || v < heap[0]) { front = v; hasFront = true; } else heapPush(v);
            return;
        }
        heapPush(v);
    }

    private void heapPush(long v) {
        if (size == heap.length) heap = java.util.Arrays.copyOf(heap, heap.length * 2);
        int i = size++, sh = quad ? 2 : 1;
        while (i > 0) {
            int p = (i - 1) >> sh;
            if (heap[p] <= v) break;
            heap[i] = heap[p];
            i = p;
        }
        heap[i] = v;
    }

    long pop() {
        long top;
        if (pf) {
            if (hasFront) { hasFront = false; top = front; } else top = popSink();
        } else top = popOld();
        if (shadow != null) {
            long s = shadow.pop();
            if (s != top) throw new IllegalStateException((pf ? "MCBX_PFCORE=check: NavQueue took " : "NavQueue: took ") + Long.toHexString(top) + ", the reference heap " + Long.toHexString(s));
            if (shadow.size() != size()) throw new IllegalStateException("MCBX_PFCORE=check: NavQueue size " + size() + ", the reference heap " + shadow.size());
        }
        return top;
    }

    private long popOld() {
        long top = heap[0];
        int n = --size;
        long v = heap[n];
        int i = 0;
        if (quad) {
            while (true) {
                int c = 4 * i + 1;
                if (c >= n) break;
                int m = c;
                long mv = heap[c];
                for (int j = c + 1, e = Math.min(c + 4, n); j < e; j++) if (heap[j] < mv) { mv = heap[j]; m = j; }
                if (mv >= v) break;
                heap[i] = mv;
                i = m;
            }
        } else {
            while (true) {
                int l = 2 * i + 1;
                if (l >= n) break;
                int m = l + 1 < n && heap[l + 1] < heap[l] ? l + 1 : l;
                if (heap[m] >= v) break;
                heap[i] = heap[m];
                i = m;
            }
        }
        heap[i] = v;
        return top;
    }

    /** (PFCORE, 4-ary) the hole at the top sinks along the smallest children to the bottom (no comparison with the
     *  entry that will fill it), then the last entry is lifted from there. */
    private long popSink() {
        final long[] h = heap;
        long top = h[0];
        int n = --size;
        if (n == 0) return top;
        long v = h[n];
        int i = 0;
        while (true) {
            int c = 4 * i + 1;
            if (c >= n) break;
            int m = c;
            long mv = h[c];
            if (c + 3 < n) {
                long a = h[c + 1], b = h[c + 2], d = h[c + 3];
                if (a < mv) { mv = a; m = c + 1; }
                if (b < mv) { mv = b; m = c + 2; }
                if (d < mv) { mv = d; m = c + 3; }
            } else {
                for (int j = c + 1; j < n; j++) if (h[j] < mv) { mv = h[j]; m = j; }
            }
            h[i] = mv;
            i = m;
        }
        while (i > 0) {
            int p = (i - 1) >> 2;
            long pv = h[p];
            if (pv <= v) break;
            h[i] = pv;
            i = p;
        }
        h[i] = v;
        return top;
    }

    /** Every entry (in no particular order); the queue is empty afterwards. */
    long[] drain() {
        long[] all;
        if (hasFront) { all = java.util.Arrays.copyOf(heap, size + 1); all[size] = front; }
        else all = java.util.Arrays.copyOf(heap, size);
        if (shadow != null) {
            long[] s = shadow.drain();
            long[] a = all.clone(); java.util.Arrays.sort(a); java.util.Arrays.sort(s);
            if (!java.util.Arrays.equals(a, s)) throw new IllegalStateException("MCBX_PFCORE=check: NavQueue drain differs from the reference heap's (" + a.length + " vs " + s.length + " entries)");
        }
        size = 0; hasFront = false;
        return all;
    }
}
