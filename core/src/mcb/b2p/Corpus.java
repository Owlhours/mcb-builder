package mcb.b2p;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;

/**
 * The fuzz corpus generators of SPEC §9.1, families F1-F5 (the parity scope). Each case is a pure function of
 * (family, seed): the seed is scrambled with a fixed per-family affine mix and seeds a {@link Random} (whose
 * sequence Java fixes). The world is a terrain plate at y = 0 over the whole working box, so yMin = 1; coordinates
 * are relative to the plate. A case is a B2P trace with no steps (a planning input); {@link #generate} returns null
 * for a skipped seed (nothing generated, or no start).
 *
 * <p>Readings of the spec where it leaves a choice are logged in /work/spec/QUESTIONS.md (WQ-3..WQ-8): the affine
 * constants, tower and feature columns drawn without repetition, the F1 start (first column inside the working box
 * whose cells at y 1 and 2 are free), the F3 start (the minimum corner of the margin), the F4/F5 start (the minimum corner of the margin at
 * y = 1), F5's cell range (x, z in 1..14, y in 2..11), a growth step that cannot be taken is redrawn (at most 2000
 * draws without progress).
 *
 * <pre>
 *   java -cp CLASSES mcb.b2p.Corpus F1..F5 SEED0 COUNT OUTDIR
 * </pre>
 * writes OUTDIR/&lt;family&gt;-&lt;seed&gt;.b2p for each seed in SEED0 .. SEED0+COUNT-1 and lists the skipped seeds on
 * stdout ("skipped F2 17").
 */
public final class Corpus {
    private Corpus() { }

    public static final String[] FAMILIES = {"F1", "F2", "F3", "F4", "F5"};

    /** The per-family affine mix of the seed (§9.1). */
    static long mix(String family, long seed) {
        int f = family.charAt(1) - '0';
        return seed * 0x9E3779B97F4A7C15L + 0x632BE59BD9B4E019L * f + 0x2545F4914F6CDD1DL;
    }

    public static B2p generate(String family, long seed) {
        Random r = new Random(mix(family, seed));
        return switch (family) {
            case "F1" -> f1(r);
            case "F2" -> f2(r);
            case "F3" -> f3(r);
            case "F4" -> blob(r, 7, 4, 8, 52, 70, 100, 10);
            case "F5" -> blob(r, 11, 5, 12, 96, 50, 83, 14);
            default -> throw new IllegalArgumentException("unknown family " + family + " (F1..F5)");
        };
    }

    static int between(Random r, int lo, int hi) { return lo + r.nextInt(hi - lo + 1); }

    /** F1: cross-section, one cell deep (z = 0). */
    static B2p f1(Random r) {
        int width = between(r, 3, 8), target = between(r, 2, 15), cap = between(r, 3, 7), base = between(r, 1, 4);
        base = Math.min(base, width);
        int off = r.nextInt(width - base + 1);
        TreeSet<Long> cells = new TreeSet<>(Model::canon);
        for (int x = off; x < off + base; x++) cells.add(B2p.key(x, 1, 0));
        while (cells.size() < target) {
            TreeSet<Long> cand = new TreeSet<>(Model::canon);
            for (long c : cells) for (int dx = -1; dx <= 1; dx++) for (int dy = 1; dy <= 2; dy++) {
                int x = B2p.kx(c) + dx, y = B2p.ky(c) + dy;
                if (x < 0 || x >= width || y < 2 || y > cap) continue;
                long k = B2p.key(x, y, 0);
                if (!cells.contains(k)) cand.add(k);
            }
            if (cand.isEmpty()) break;
            cells.add(new ArrayList<>(cand).get(r.nextInt(cand.size())));
        }
        // the first free ground column (cells at y 1 and 2 free, so it is a stance) inside the working box (§1.1)
        int minX = Integer.MAX_VALUE;
        for (long c : cells) minX = Math.min(minX, B2p.kx(c));
        int[] start = null;
        for (int x = Math.max(0, minX - 2); x < width && start == null; x++)
            if (!cells.contains(B2p.key(x, 1, 0)) && !cells.contains(B2p.key(x, 2, 0))) start = new int[] {x, 1, 0};
        return input(cells, start);
    }

    /** F2: scattered towers, one deep. */
    static B2p f2(Random r) {
        int width = between(r, 8, 19);
        TreeSet<Long> cells = new TreeSet<>(Model::canon);
        for (int x = 0; x < width - 1; x++) cells.add(B2p.key(x, 1, 0));
        int towers = between(r, 2, 6);
        List<Integer> free = new ArrayList<>();
        for (int x = 0; x < width - 1; x++) free.add(x);
        boolean[] used = new boolean[width];
        List<int[]> ts = new ArrayList<>();
        for (int i = 0; i < towers && !free.isEmpty(); i++) {
            int x = free.remove(r.nextInt(free.size()));
            int top = between(r, 2, 10);
            used[x] = true;
            ts.add(new int[] {x, top});
            for (int y = 2; y <= top; y++) cells.add(B2p.key(x, y, 0));
        }
        for (int[] tw : ts) {
            if (r.nextInt(3) >= 2) continue;               // a shoulder with probability 2/3
            int side = r.nextBoolean() ? 1 : -1, shorter = between(r, 1, 2);
            int x = tw[0] + side, top = tw[1] - shorter;
            if (x < 0 || x >= width - 1 || used[x] || top < 2) continue;
            used[x] = true;
            for (int y = 2; y <= top; y++) cells.add(B2p.key(x, y, 0));
        }
        return input(cells, new int[] {width - 1, 1, 0});
    }

    /** F3: walled courtyard. */
    static B2p f3(Random r) {
        int a = between(r, 5, 8), b = between(r, 5, 8), h = between(r, 1, 3);
        TreeSet<Long> cells = new TreeSet<>(Model::canon);
        for (int x = 0; x < a; x++) for (int z = 0; z < b; z++) {
            cells.add(B2p.key(x, 1, z));
            if (x == 0 || z == 0 || x == a - 1 || z == b - 1) for (int y = 2; y <= 1 + h; y++) cells.add(B2p.key(x, y, z));
        }
        List<long[]> interior = new ArrayList<>();
        for (int z = 1; z <= b - 2; z++) for (int x = 1; x <= a - 2; x++) interior.add(new long[] {x, z});
        int features = between(r, 1, 3);
        for (int i = 0; i < features; i++) {
            long[] c = interior.remove(r.nextInt(interior.size()));
            int x = (int) c[0], z = (int) c[1];
            if (r.nextInt(3) == 0) cells.add(B2p.key(x, 3, z));          // one air gap over the floor
            else { int n = between(r, 1, h + 2); for (int y = 2; y < 2 + n; y++) cells.add(B2p.key(x, y, z)); }
        }
        return input(cells, new int[] {-2, 1, -2});
    }

    /**
     * F4 / F5: 3D blobs on a 12 x 12 (16 x 16) grid: cells within [1, lim] in x and z and y in [2, cap] (the slab at
     * y = 1 excepted); a slab of 1..slabMax by 1..slabMax at y = 1; target in [tLo, tHi]; growth kind by a draw d in
     * [0,100): d &lt; pSup supported, d &lt; pCant cantilever, else hang down.
     */
    static B2p blob(Random r, int cap, int slabMax, int tLo, int tHi, int pSup, int pCant, int lim) {
        int sx = between(r, 1, slabMax), sz = between(r, 1, slabMax);
        int ox = between(r, 1, lim - sx + 1), oz = between(r, 1, lim - sz + 1);
        int target = between(r, tLo, tHi);
        TreeSet<Long> cells = new TreeSet<>(Model::canon);
        List<Long> order = new ArrayList<>();
        for (int z = oz; z < oz + sz; z++) for (int x = ox; x < ox + sx; x++) { long k = B2p.key(x, 1, z); cells.add(k); order.add(k); }
        int misses = 0;
        while (cells.size() < target && misses < 2000) {
            long c = order.get(r.nextInt(order.size()));
            int x = B2p.kx(c), y = B2p.ky(c), z = B2p.kz(c);
            int d = r.nextInt(100);
            long n;
            if (d < pSup) {
                int k = r.nextInt(5), dy = between(r, 1, 2);
                n = k == 4 ? B2p.key(x, y + dy, z) : B2p.key(x + World.DX[k], y + dy, z + World.DZ[k]);
            } else if (d < pCant) {
                if (y < 2) { misses++; continue; }
                int k = r.nextInt(4);
                n = B2p.key(x + World.DX[k], y, z + World.DZ[k]);
            } else {
                if (y < 3) { misses++; continue; }
                int k = r.nextInt(4);
                n = B2p.key(x + World.DX[k], y - 1, z + World.DZ[k]);
            }
            int nx = B2p.kx(n), ny = B2p.ky(n), nz = B2p.kz(n);
            if (nx < 1 || nx > lim || nz < 1 || nz > lim || ny < 2 || ny > cap || cells.contains(n)) { misses++; continue; }
            cells.add(n); order.add(n); misses = 0;
        }
        // the minimum corner of the margin at y = 1
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        for (long k : cells) { minX = Math.min(minX, B2p.kx(k)); minZ = Math.min(minZ, B2p.kz(k)); }
        return input(cells, new int[] {minX - 2, 1, minZ - 2});
    }

    /** A planning input: the working box of §1.1 around these cells, a plate at y = 0 over the box, the start.
     *  Null when there are no cells or no start. */
    public static B2p input(Iterable<Long> cells, int[] start) {
        B2p t = new B2p();
        int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE;
        for (long k : cells) {
            t.cells.put(k, B2p.Role.SCHEM);
            x0 = Math.min(x0, B2p.kx(k)); x1 = Math.max(x1, B2p.kx(k)); z0 = Math.min(z0, B2p.kz(k)); z1 = Math.max(z1, B2p.kz(k));
            y0 = Math.min(y0, B2p.ky(k)); y1 = Math.max(y1, B2p.ky(k));
        }
        if (t.cells.isEmpty() || start == null) return null;
        t.box = new int[] {x0 - 2, y0 - 1, z0 - 2, x1 + 2, y1 + 3, z1 + 2};
        t.start = start.clone();
        t.plates.add(new int[] {0, x0 - 2, z0 - 2, x1 + 2, z1 + 2});
        return t;
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 4) { System.err.println("usage: mcb.b2p.Corpus F1..F5 SEED0 COUNT OUTDIR"); System.exit(2); }
        String fam = args[0];
        long s0 = Long.parseLong(args[1]);
        int n = Integer.parseInt(args[2]);
        Path out = Path.of(args[3]);
        Files.createDirectories(out);
        int written = 0, skipped = 0;
        for (long s = s0; s < s0 + n; s++) {
            B2p t = generate(fam, s);
            if (t == null) { System.out.println("skipped " + fam + " " + s); skipped++; continue; }
            t.write(out.resolve(fam + "-" + s + ".b2p"));
            written++;
        }
        System.out.println("wrote " + written + ", skipped " + skipped);
    }
}
