package mcb.b2p;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * A B2P trace (SPEC §2.3): a header (working box, start, terrain, shape cells with their role, attached cells with
 * their support, excluded cells) and an ordered list of steps. Meta lines are kept as text (for tools that want
 * them) but the validator never reads them. A trace with no steps is a planning input (what {@link Corpus} writes).
 *
 * <p>Text form, one record per line, fields separated by single spaces; blank lines and lines starting with '#' are
 * ignored, as is anything after " #" on a line:
 * <pre>
 * B2P 1
 * box x0 y0 z0 x1 y1 z1
 * start x y z
 * terrain x y z            (or: plate y x0 z0 x1 z1)
 * cell x y z SCHEM|STRUCT
 * attach x y z sx sy sz
 * excl x y z
 * step i MOVE|PUT|ATTACH|LIFT_UP|LIFT_DOWN|RETURN|BREAK|PLACE ...
 * meta i key=value ...
 * </pre>
 * {@code BREAK x y z} (a durable block taken down) and {@code PLACE x y z} (a durable block put into a cell that is
 * no schematic cell) are MCB extensions for execution traces of the old planner ({@code tools/b2p_fromtrace.py});
 * a plan never contains them.
 */
public final class B2p {
    public enum Kind { MOVE, PUT, ATTACH, LIFT_UP, LIFT_DOWN, RETURN, BREAK, PLACE }
    public enum Role { SCHEM, STRUCT }

    /** One step. Fields not used by the kind are 0 / null / false. */
    public static final class Step {
        public final int index;
        public final Kind kind;
        public final int x, y, z;
        public final Role role;          // PUT
        public final int sx, sy, sz;     // ATTACH: the support
        public final boolean drop;       // RETURN: DROP (true) or FLAT

        public Step(int index, Kind kind, int x, int y, int z, Role role, int sx, int sy, int sz, boolean drop) {
            this.index = index; this.kind = kind; this.x = x; this.y = y; this.z = z; this.role = role;
            this.sx = sx; this.sy = sy; this.sz = sz; this.drop = drop;
        }
        public static Step move(int i, int x, int y, int z) { return new Step(i, Kind.MOVE, x, y, z, null, 0, 0, 0, false); }
        public static Step put(int i, int x, int y, int z, Role r) { return new Step(i, Kind.PUT, x, y, z, r, 0, 0, 0, false); }
        public static Step attach(int i, int x, int y, int z, int sx, int sy, int sz) { return new Step(i, Kind.ATTACH, x, y, z, null, sx, sy, sz, false); }
        public static Step liftUp(int i, int x, int y, int z) { return new Step(i, Kind.LIFT_UP, x, y, z, null, 0, 0, 0, false); }
        public static Step liftDown(int i, int x, int y, int z) { return new Step(i, Kind.LIFT_DOWN, x, y, z, null, 0, 0, 0, false); }
        public static Step ret(int i, int x, int y, int z, boolean drop) { return new Step(i, Kind.RETURN, x, y, z, null, 0, 0, 0, drop); }
        public static Step brk(int i, int x, int y, int z) { return new Step(i, Kind.BREAK, x, y, z, null, 0, 0, 0, false); }
        public static Step place(int i, int x, int y, int z) { return new Step(i, Kind.PLACE, x, y, z, null, 0, 0, 0, false); }

        /** The same step with another index. */
        public Step withIndex(int i) { return new Step(i, kind, x, y, z, role, sx, sy, sz, drop); }
        public long cell() { return key(x, y, z); }

        @Override public String toString() {
            StringBuilder b = new StringBuilder("step ").append(index).append(' ').append(kind).append(' ')
                .append(x).append(' ').append(y).append(' ').append(z);
            switch (kind) {
                case PUT -> b.append(' ').append(role);
                case ATTACH -> b.append(' ').append(sx).append(' ').append(sy).append(' ').append(sz);
                case RETURN -> b.append(drop ? " DROP" : " FLAT");
                default -> { }
            }
            return b.toString();
        }
    }

    // ---------------------------------------------------------------- cell keys
    /** Packs a cell into a long (21 bits a coordinate, two's complement), times an odd constant so that the keys
     *  spread in hash tables (Long.hashCode of the plain packing collides badly); {@link #kx} etc. unpack it. */
    public static long key(int x, int y, int z) {
        return (((long) (x & 0x1fffff) << 42) | ((long) (y & 0x1fffff) << 21) | (z & 0x1fffff)) * MIX;
    }
    private static final long MIX = 0x9E3779B97F4A7C15L, UNMIX = 0xF1DE83E19937733DL;
    public static int kx(long k) { return (int) (k * UNMIX << 1 >> 43); }
    public static int ky(long k) { return (int) (k * UNMIX << 22 >> 43); }
    public static int kz(long k) { return (int) (k * UNMIX << 43 >> 43); }
    public static String str(long k) { return "(" + kx(k) + "," + ky(k) + "," + kz(k) + ")"; }

    // ---------------------------------------------------------------- the header
    public int version = 1;
    /** Working box, inclusive: x0 y0 z0 x1 y1 z1; null until read. */
    public int[] box;
    /** The start stance; null until read. */
    public int[] start;
    /** terrain cells given one by one (in file order) */
    public final LinkedHashSet<Long> terrain = new LinkedHashSet<>();
    /** plates: y x0 z0 x1 z1 */
    public final List<int[]> plates = new ArrayList<>();
    /** shape cells and their role, in file order */
    public final LinkedHashMap<Long, Role> cells = new LinkedHashMap<>();
    /** attached cell -> its support, in file order */
    public final LinkedHashMap<Long, Long> attach = new LinkedHashMap<>();
    public final LinkedHashSet<Long> excl = new LinkedHashSet<>();
    public final List<Step> steps = new ArrayList<>();
    /** meta lines by step index (text after "meta i "); never read by the validator */
    public final Map<Integer, List<String>> meta = new LinkedHashMap<>();
    /** header records that appeared more than once (for V-0.3) */
    public final List<String> duplicates = new ArrayList<>();

    /** Is (x,y,z) terrain by this header (a terrain line or a plate)? Cells outside the box are never terrain. */
    public boolean isTerrain(int x, int y, int z) {
        if (terrain.contains(key(x, y, z))) return true;
        for (int[] p : plates) if (y == p[0] && x >= p[1] && x <= p[3] && z >= p[2] && z <= p[4]) return true;
        return false;
    }
    public boolean inBox(int x, int y, int z) {
        return box != null && x >= box[0] && x <= box[3] && y >= box[1] && y <= box[4] && z >= box[2] && z <= box[5];
    }

    // ---------------------------------------------------------------- reading
    public static B2p read(Path p) throws IOException {
        try (InputStream in = Files.newInputStream(p)) {
            InputStream s = p.toString().endsWith(".gz") ? new GZIPInputStream(in, 1 << 16) : in;
            return read(new BufferedReader(new InputStreamReader(s, StandardCharsets.UTF_8), 1 << 16));
        }
    }
    public static B2p parse(String text) {
        try { return read(new BufferedReader(new StringReader(text))); } catch (IOException e) { throw new IllegalStateException(e); }
    }

    /** Reads a trace; throws {@link IllegalArgumentException} with the line number on a malformed line. */
    public static B2p read(BufferedReader r) throws IOException {
        B2p t = new B2p();
        String line;
        int no = 0;
        boolean tag = false;
        while ((line = r.readLine()) != null) {
            no++;
            int hash = line.indexOf(" #");
            if (hash >= 0) line = line.substring(0, hash);
            line = line.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] f = line.split(" +");
            try {
                if (!tag) {
                    if (!f[0].equals("B2P") || f.length != 2) throw new IllegalArgumentException("expected 'B2P <version>'");
                    t.version = Integer.parseInt(f[1]);
                    if (t.version != 1) throw new IllegalArgumentException("unknown version " + t.version);
                    tag = true;
                    continue;
                }
                switch (f[0]) {
                    case "box" -> { need(f, 7); if (t.box != null) t.duplicates.add("box"); t.box = ints(f, 1, 6); }
                    case "start" -> { need(f, 4); if (t.start != null) t.duplicates.add("start"); t.start = ints(f, 1, 3); }
                    case "terrain" -> { need(f, 4); int[] c = ints(f, 1, 3); if (!t.terrain.add(key(c[0], c[1], c[2]))) t.duplicates.add("terrain " + str(key(c[0], c[1], c[2]))); }
                    case "plate" -> { need(f, 6); t.plates.add(ints(f, 1, 5)); }
                    case "cell" -> {
                        need(f, 5); int[] c = ints(f, 1, 3); long k = key(c[0], c[1], c[2]);
                        Role role = Role.valueOf(f[4]);
                        Role old = t.cells.putIfAbsent(k, role);
                        if (old != null) t.duplicates.add("cell " + str(k) + (old != role ? " with two roles" : ""));
                    }
                    case "attach" -> { need(f, 7); int[] c = ints(f, 1, 6); long k = key(c[0], c[1], c[2]); if (t.attach.putIfAbsent(k, key(c[3], c[4], c[5])) != null) t.duplicates.add("attach " + str(k)); }
                    case "excl" -> { need(f, 4); int[] c = ints(f, 1, 3); if (!t.excl.add(key(c[0], c[1], c[2]))) t.duplicates.add("excl " + str(key(c[0], c[1], c[2]))); }
                    case "step" -> t.steps.add(step(f));
                    case "meta" -> { if (f.length < 2) throw new IllegalArgumentException("meta without index"); t.meta.computeIfAbsent(Integer.parseInt(f[1]), k -> new ArrayList<>()).add(line.substring(line.indexOf(f[1], 5) + f[1].length()).strip()); }
                    default -> throw new IllegalArgumentException("unknown record '" + f[0] + "'");
                }
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("line " + no + ": " + e.getMessage() + ": " + line, e);
            }
        }
        if (!tag) throw new IllegalArgumentException("empty trace (no 'B2P 1' line)");
        return t;
    }

    private static Step step(String[] f) {
        if (f.length < 6) throw new IllegalArgumentException("short step");
        int i = Integer.parseInt(f[1]);
        Kind k = Kind.valueOf(f[2]);
        int x = Integer.parseInt(f[3]), y = Integer.parseInt(f[4]), z = Integer.parseInt(f[5]);
        return switch (k) {
            case PUT -> { need(f, 7); yield Step.put(i, x, y, z, Role.valueOf(f[6])); }
            case ATTACH -> { need(f, 9); yield Step.attach(i, x, y, z, Integer.parseInt(f[6]), Integer.parseInt(f[7]), Integer.parseInt(f[8])); }
            case RETURN -> {
                need(f, 7);
                if (!f[6].equals("DROP") && !f[6].equals("FLAT")) throw new IllegalArgumentException("RETURN flag must be DROP or FLAT");
                yield Step.ret(i, x, y, z, f[6].equals("DROP"));
            }
            default -> { need(f, 6); yield new Step(i, k, x, y, z, null, 0, 0, 0, false); }
        };
    }

    private static void need(String[] f, int n) { if (f.length != n) throw new IllegalArgumentException("expected " + (n - 1) + " fields after '" + f[0] + "', got " + (f.length - 1)); }
    private static int[] ints(String[] f, int from, int n) {
        int[] v = new int[n];
        for (int i = 0; i < n; i++) v[i] = Integer.parseInt(f[from + i]);
        return v;
    }

    // ---------------------------------------------------------------- writing
    /** The canonical text: header in the order of the format, then the steps, each step's meta lines after it. */
    public void write(Appendable w) throws IOException {
        w.append("B2P ").append(String.valueOf(version)).append('\n');
        if (box != null) w.append("box " + box[0] + " " + box[1] + " " + box[2] + " " + box[3] + " " + box[4] + " " + box[5] + "\n");
        if (start != null) w.append("start " + start[0] + " " + start[1] + " " + start[2] + "\n");
        for (int[] p : plates) w.append("plate " + p[0] + " " + p[1] + " " + p[2] + " " + p[3] + " " + p[4] + "\n");
        for (long k : terrain) w.append("terrain " + kx(k) + " " + ky(k) + " " + kz(k) + "\n");
        for (var e : cells.entrySet()) { long k = e.getKey(); w.append("cell " + kx(k) + " " + ky(k) + " " + kz(k) + " " + e.getValue() + "\n"); }
        for (var e : attach.entrySet()) { long k = e.getKey(), s = e.getValue(); w.append("attach " + kx(k) + " " + ky(k) + " " + kz(k) + " " + kx(s) + " " + ky(s) + " " + kz(s) + "\n"); }
        for (long k : excl) w.append("excl " + kx(k) + " " + ky(k) + " " + kz(k) + "\n");
        List<String> pre = meta.get(-1);
        if (pre != null) for (String m : pre) w.append("meta -1 ").append(m).append('\n');
        for (Step s : steps) {
            w.append(s.toString()).append('\n');
            List<String> m = meta.get(s.index);
            if (m != null) for (String line : m) w.append("meta ").append(String.valueOf(s.index)).append(' ').append(line).append('\n');
        }
    }
    public String text() {
        StringBuilder b = new StringBuilder();
        try { write(b); } catch (IOException e) { throw new IllegalStateException(e); }
        return b.toString();
    }
    public void write(Path p) throws IOException {
        try (Writer w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) { write(w); }
    }

    /** A copy of the header with these steps (indices renumbered 0..n-1), meta dropped. */
    public B2p withSteps(List<Step> s) {
        B2p t = new B2p();
        t.version = version; t.box = box == null ? null : box.clone(); t.start = start == null ? null : start.clone();
        t.terrain.addAll(terrain); for (int[] p : plates) t.plates.add(p.clone());
        t.cells.putAll(cells); t.attach.putAll(attach); t.excl.addAll(excl); t.duplicates.addAll(duplicates);
        for (int i = 0; i < s.size(); i++) t.steps.add(s.get(i).withIndex(i));
        return t;
    }
}
