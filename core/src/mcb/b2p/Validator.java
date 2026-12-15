package mcb.b2p;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The plan validator of SPEC §8: an independent replay of a B2P trace that never reads any planner state. It
 * recomputes what it needs (slices for V-P4, gate boxes, the walk graph, the openness flood) from the header.
 *
 * <p>Two modes: {@link Mode#FAIL_FAST} ends at the first failure (the result lists at most one), and
 * {@link Mode#COUNT_ALL} keeps going, best effort, and counts the failures per check id. The advisory check V-L3 is a
 * warning unless {@code strict}, where it counts as a failure.
 *
 * <p>Order of the checks inside one step (the tamper suite pins the first failing id, SPEC §9.6): the lift grammar's
 * sequence rules first (V-G1 count, V-G2, V-G3), then the step's own preconditions in id order, then its
 * postconditions (V-P5, V-P7, V-S4, V-S6, V-U3) after the step is applied. V-P8 is a precondition checked after
 * V-P6. The geometric grammar rules (V-G1 "same column", V-G4 "at the feet") are implied by V-S3 and are checked
 * after it. Intake: V-0.3 first (a header that is not consistent makes the other intake checks meaningless), then
 * V-0.2, V-0.1, V-0.4. See /work/spec/QUESTIONS.md WQ-1.
 *
 * <p>MCB extensions for execution traces: {@code BREAK} of a cell that is not a standing lift cell fails V-U1
 * (INV-2, add-only) and is applied; {@code PLACE} puts a stray durable block (V-F3 at the end).
 */
public final class Validator {
    public enum Mode { FAIL_FAST, COUNT_ALL }

    /** One failure (or warning): SPEC §8.6. */
    public static final class Failure {
        public final String step, kind, check, msg;
        public final long cell, feet;
        public final boolean hasCell;
        Failure(String step, String kind, String check, boolean hasCell, long cell, long feet, String msg) {
            this.step = step; this.kind = kind; this.check = check; this.hasCell = hasCell; this.cell = cell; this.feet = feet; this.msg = msg;
        }
        @Override public String toString() {
            return "PLANCHECK FAIL step=" + step + " kind=" + kind + " check=" + check + " cell=" + (hasCell ? B2p.str(cell) : "-")
                + " feet=" + B2p.str(feet) + " msg=\"" + msg + "\"";
        }
    }

    public static final class Result {
        public final List<Failure> failures = new ArrayList<>(), warnings = new ArrayList<>();
        /** failures per check id (count-all: every failure; the lists keep the first {@link #KEEP}) */
        public final Map<String, Integer> counts = new TreeMap<>(), warnCounts = new TreeMap<>();
        public final Metrics metrics = new Metrics();
        public int stepsReplayed;
        public boolean ok() { return counts.isEmpty(); }
        public int failCount() { int n = 0; for (int v : counts.values()) n += v; return n; }
        public Failure first() { return failures.isEmpty() ? null : failures.get(0); }
        /** "PLANCHECK SUMMARY steps=n fails=k first=V-id@step" */
        public String summary() {
            Failure f = first();
            return "PLANCHECK SUMMARY steps=" + stepsReplayed + " fails=" + failCount() + " first=" + (f == null ? "-" : f.check + "@" + f.step);
        }
    }
    static final int KEEP = 10_000;

    public static Result check(B2p t, Mode mode, boolean strict) {
        Validator v = new Validator(t, mode, strict);
        v.run();
        return v.res;
    }

    // ---------------------------------------------------------------- replay state (§8.2)
    private final B2p t;
    private final Mode mode;
    private final boolean strict;
    private final Result res = new Result();
    private Model m;
    private World w;
    private byte[] initial;
    private int fx, fy, fz;
    private boolean stop;
    private enum Lift { IDLE, RAISING, DRAINING }
    private Lift lift = Lift.IDLE;
    /** the current lift's cells, bottom first */
    private final List<Long> col = new ArrayList<>();
    /** every standing lift cell (equals col unless count-all went on after a grammar failure) */
    private final HashSet<Long> standing = new HashSet<>();
    /** the last PUT's cell while only ATTACH steps followed it, else null (V-A1) */
    private Long lastPut;
    private String label = "intake", kindName = "-";

    private Validator(B2p t, Mode mode, boolean strict) { this.t = t; this.mode = mode; this.strict = strict; }

    private long feetKey() { return B2p.key(fx, fy, fz); }

    private void fail(String check, long cell, String msg) { record(check, true, cell, msg, false); }
    private void failNoCell(String check, String msg) { record(check, false, 0, msg, false); }
    private void record(String check, boolean hasCell, long cell, String msg, boolean warning) {
        Failure f = new Failure(label, kindName, check, hasCell, cell, feetKey(), msg);
        if (warning) { res.warnCounts.merge(check, 1, Integer::sum); if (res.warnings.size() < KEEP) res.warnings.add(f); return; }
        res.counts.merge(check, 1, Integer::sum);
        if (res.failures.size() < KEEP) res.failures.add(f);
        if (mode == Mode.FAIL_FAST) stop = true;
    }

    private void run() {
        if (!intake() || stop) return;
        res.metrics.feet(fy);
        for (B2p.Step s : t.steps) {
            label = String.valueOf(s.index);
            kindName = s.kind.name();
            step(s);
            res.stepsReplayed++;
            res.metrics.steps++;
            res.metrics.feet(fy);
            if (stop) return;
        }
        label = "final"; kindName = "-";
        fin();
    }

    // ---------------------------------------------------------------- intake (once)
    private boolean intake() {
        if (t.start != null) { fx = t.start[0]; fy = t.start[1]; fz = t.start[2]; }
        if (t.box == null) { failNoCell("V-0.3", "no box record"); return false; }
        if (t.start == null) { failNoCell("V-0.3", "no start record"); return false; }
        // V-0.3 the header is consistent
        for (String d : t.duplicates) if (!d.endsWith("with two roles")) { failNoCell("V-0.3", "duplicate " + d); if (stop) return false; }
        if (!t.inBox(fx, fy, fz)) { fail("V-0.3", feetKey(), "start outside the box"); if (stop) return false; }
        List<Long> all = new ArrayList<>(t.cells.keySet());
        all.addAll(t.attach.keySet()); all.addAll(t.attach.values()); all.addAll(t.excl); all.addAll(t.terrain);
        for (long k : all) if (!t.inBox(B2p.kx(k), B2p.ky(k), B2p.kz(k))) { fail("V-0.3", k, "cell outside the box"); if (stop) return false; }
        for (int[] p : t.plates) if (!t.inBox(p[1], p[0], p[2]) || !t.inBox(p[3], p[0], p[4]) || p[1] > p[3] || p[2] > p[4]) { failNoCell("V-0.3", "plate outside the box or empty"); if (stop) return false; }
        for (long k : t.attach.keySet()) if (t.cells.containsKey(k) || t.excl.contains(k)) { fail("V-0.3", k, "attached cell is also a shape or excluded cell"); if (stop) return false; }
        for (long k : t.excl) if (t.cells.containsKey(k)) { fail("V-0.3", k, "excluded cell is also a shape cell"); if (stop) return false; }
        try { m = new Model(t); } catch (IllegalArgumentException e) { failNoCell("V-0.3", e.getMessage()); return false; }
        w = m.w;
        initial = w.g.clone();
        // V-0.2 shape and attached cells are air; no structural cell is a schematic cell; supports are shape cells,
        // face-adjacent and not above
        for (String d : t.duplicates) if (d.endsWith("with two roles")) { failNoCell("V-0.2", d + " (a structural cell that is a schematic cell)"); if (stop) return false; }
        for (long k : t.cells.keySet()) if (w.solid(B2p.kx(k), B2p.ky(k), B2p.kz(k))) { fail("V-0.2", k, "shape cell solid at start"); if (stop) return false; }
        for (var e : t.attach.entrySet()) {
            long a = e.getKey(), s = e.getValue();
            if (w.solid(B2p.kx(a), B2p.ky(a), B2p.kz(a))) { fail("V-0.2", a, "attached cell solid at start"); if (stop) return false; }
            int d = Math.abs(B2p.kx(a) - B2p.kx(s)) + Math.abs(B2p.ky(a) - B2p.ky(s)) + Math.abs(B2p.kz(a) - B2p.kz(s));
            if (!t.cells.containsKey(s)) fail("V-0.2", a, "support " + B2p.str(s) + " is not a shape cell");
            else if (d != 1) fail("V-0.2", a, "support " + B2p.str(s) + " is not face-adjacent");
            else if (B2p.ky(s) > B2p.ky(a)) fail("V-0.2", a, "support " + B2p.str(s) + " is above the attached cell");
            if (stop) return false;
        }
        // V-0.1 the start is a stance
        if (!w.stance(fx, fy, fz)) { fail("V-0.1", feetKey(), "start is not a stance"); if (stop) return false; }
        // V-0.4 open sky at start: no solid cell in the sky box of a shape or attached cell
        List<Long> sky = new ArrayList<>(t.cells.keySet());
        sky.addAll(t.attach.keySet());
        sky.sort(Model::canon);
        for (long k : sky) for (long c : World.skyBox(B2p.kx(k), B2p.ky(k), B2p.kz(k)))
            if (w.solid(B2p.kx(c), B2p.ky(c), B2p.kz(c))) { fail("V-0.4", k, "solid " + B2p.str(c) + " in its sky box at start"); if (stop) return false; }
        return true;
    }

    // ---------------------------------------------------------------- one step
    private void step(B2p.Step s) {
        grammar(s);
        if (stop) return;
        switch (s.kind) {
            case MOVE -> move(s);
            case PUT -> put(s);
            case ATTACH -> attach(s);
            case LIFT_UP -> liftUp(s);
            case LIFT_DOWN -> liftDown(s);
            case RETURN -> ret(s);
            case BREAK -> brk(s);
            case PLACE -> place(s);
        }
        if (s.kind != B2p.Kind.PUT && s.kind != B2p.Kind.ATTACH) lastPut = null;
    }

    /** The lift grammar's sequence rules (V-G1 count, V-G2, V-G3), before the step's own checks. */
    private void grammar(B2p.Step s) {
        switch (lift) {
            case RAISING -> {
                if (s.kind == B2p.Kind.LIFT_UP) { if (col.size() >= 2) fail("V-G1", s.cell(), "a third LIFT_UP in one lift"); }
                else if (s.kind != B2p.Kind.PUT) { fail("V-G2", s.cell(), s.kind + " while raising a lift"); lift = Lift.IDLE; col.clear(); }
            }
            case DRAINING -> {
                if (s.kind == B2p.Kind.LIFT_UP) { fail("V-G3", s.cell(), "a new lift before the last one is drained"); lift = Lift.IDLE; col.clear(); }
                else if (s.kind != B2p.Kind.LIFT_DOWN) { fail("V-G2", s.cell(), s.kind + " before the lift is drained"); lift = Lift.IDLE; col.clear(); }
            }
            case IDLE -> { }
        }
    }

    private void move(B2p.Step s) {
        res.metrics.moves++;
        if (!w.stance(s.x, s.y, s.z)) { fail("V-M1", s.cell(), "target not a stance"); if (stop) return; }
        else {
            int d = w.distance(fx, fy, fz, s.x, s.y, s.z, 0);
            if (d < 0) { fail("V-M2", s.cell(), "target not connected"); if (stop) return; }
            else res.metrics.walkDist += d;
        }
        fx = s.x; fy = s.y; fz = s.z;
    }

    private void put(B2p.Step s) {
        long x = s.cell();
        int px = s.x, py = s.y, pz = s.z;
        if (w.solid(px, py, pz)) { fail("V-P1", x, "cell not air"); if (stop) return; }
        boolean legal = isLegalStance(px, py, pz, fx, fy, fz);
        if (!legal) { fail("V-P2", x, "feet not a legal stance of the cell"); if (stop) return; }
        else if (!w.stance(fx, fy, fz)) { fail("V-P2", x, "feet not a stance"); if (stop) return; }
        if (!supported(px, py, pz)) { fail("V-P3", x, "no support"); if (stop) return; }
        if (!standing.isEmpty() && m.sliceOf.containsKey(x) && m.slicePlaced[m.sliceOf.get(x)] > 0) { fail("V-P4", x, "lift serves a cell whose slice has a placed cell"); if (stop) return; }
        List<Long> pend = m.pendingInGate(px, py, pz);
        if (!pend.isEmpty()) { fail("V-P6", x, "pending " + B2p.str(pend.get(0)) + " in its gate box"); if (stop) return; }
        if (m.shape.get(x) != s.role) { fail("V-P8", x, m.shape.containsKey(x) ? "role is " + m.shape.get(x) + ", step says " + s.role : "not a shape cell"); if (stop) return; }
        else if (m.placedShape.contains(x)) { fail("V-P8", x, "placed before"); if (stop) return; }
        // metrics
        if (s.role == B2p.Role.STRUCT) res.metrics.putStruct++; else res.metrics.putSchem++;
        if (fx == px && fy == py && fz == pz) res.metrics.jumpPlaces++; else res.metrics.edgePlaces++;
        if (lift == Lift.RAISING) {
            res.metrics.lifts++;
            if (col.size() >= 2) res.metrics.liftsSide2++;
            else if (!col.isEmpty() && col.get(0) == B2p.key(px, py - 1, pz)) res.metrics.liftsUnder++;
            else res.metrics.liftsSide1++;
            lift = Lift.DRAINING;
        }
        // apply
        if (!w.solid(px, py, pz)) m.placeShape(x, m.shape.containsKey(x) ? World.SHAPE : World.STRAY);
        lastPut = x;
        fx = px; fy = py + 1; fz = pz;
        // postconditions
        if (!w.stance(fx, fy, fz)) { fail("V-P5", x, "top of the cell not a stance"); if (stop) return; }
        if (!w.open(fx, fy, fz)) { fail("V-P7", x, "player sealed in after the placement"); if (stop) return; }
        for (long c : m.sealSweep(fx, fy, fz)) { record("V-L3", true, c, "pending cell sealed", !strict); if (stop) return; }
    }

    private void attach(B2p.Step s) {
        long a = s.cell(), sup = B2p.key(s.sx, s.sy, s.sz);
        res.metrics.attach++;
        if (lastPut == null || lastPut != sup) { fail("V-A1", a, "not right after the PUT of its support"); if (stop) return; }
        boolean reach = false;
        if (sup == B2p.key(fx, fy - 1, fz)) {
            if (a == feetKey()) reach = true;
            for (int d = 0; d < 4 && !reach; d++) {
                int ax = fx + World.DX[d], az = fz + World.DZ[d];
                if (a == B2p.key(ax, fy - 1, az) && !w.solid(ax, fy, az) && !w.solid(ax, fy + 1, az)) reach = true;
            }
        }
        if (!reach) { fail("V-A2", a, "out of reach from the feet"); if (stop) return; }
        Long want = m.attach.get(a);
        if (want == null || want != sup) { fail("V-A3", a, want == null ? "not an attached cell" : "support differs from the header"); if (stop) return; }
        else if (w.solid(s.x, s.y, s.z)) { fail("V-A3", a, "cell not air"); if (stop) return; }
        else if (m.placedAttach.contains(a)) { fail("V-A3", a, "placed before"); if (stop) return; }
        if (want != null) m.placeAttach(a);
    }

    private void liftUp(B2p.Step s) {
        long c = s.cell();
        res.metrics.liftUp++;
        res.metrics.liftUpAt(c);
        if (w.solid(s.x, s.y, s.z)) { fail("V-S1", c, "cell not air"); if (stop) return; }
        if (m.schematic.contains(c) || m.shape.containsKey(c)) { fail("V-S2", c, "a schematic cell"); if (stop) return; }
        boolean atFeet = c == feetKey();
        if (!atFeet) { fail("V-S3", c, "not at the feet"); if (stop) return; }
        else if (lift == Lift.RAISING && !col.isEmpty() && c != B2p.key(B2p.kx(col.get(col.size() - 1)), B2p.ky(col.get(col.size() - 1)) + 1, B2p.kz(col.get(col.size() - 1)))) {
            fail("V-G4", c, "lift cells not one column"); if (stop) return;
        }
        List<Long> pend = m.pendingInGate(s.x, s.y, s.z);
        if (!pend.isEmpty()) { fail("V-S5", c, "pending " + B2p.str(pend.get(0)) + " in its gate box"); if (stop) return; }
        if (!w.solid(s.x, s.y, s.z)) { w.set(s.x, s.y, s.z, World.LIFT); standing.add(c); }
        if (lift == Lift.IDLE) { lift = Lift.RAISING; col.clear(); }
        col.add(c);
        fx = s.x; fy = s.y + 1; fz = s.z;
        if (!w.stance(fx, fy, fz)) { fail("V-S4", c, "top not a stance"); if (stop) return; }
        if (!w.open(fx, fy, fz)) { fail("V-S6", c, "player sealed in after the lift block"); }
    }

    private void liftDown(B2p.Step s) {
        long c = s.cell();
        res.metrics.liftDown++;
        boolean isLift = standing.contains(c);
        if (!isLift) { fail("V-U1", c, w.solid(s.x, s.y, s.z) ? "removes a durable block" : "no lift cell there"); if (stop) return; }
        if (!removalReach(s.x, s.y, s.z)) { fail("V-U2", c, "out of reach or sight"); if (stop) return; }
        if (isLift) { standing.remove(c); col.remove(Long.valueOf(c)); w.set(s.x, s.y, s.z, World.AIR); }
        if (lift == Lift.DRAINING && col.isEmpty()) { lift = Lift.IDLE; col.clear(); }
        if (!w.stance(fx, fy, fz)) { fail("V-U3", c, "feet no longer a stance"); }
    }

    private void ret(B2p.Step s) {
        long r = s.cell();
        int plane = s.drop ? s.y + 1 : s.y;
        res.metrics.returns++;
        if (s.drop) res.metrics.returnsDrop++; else res.metrics.returnsFlat++;
        int drop = fy - plane;
        res.metrics.dropSum += drop;
        if (drop > res.metrics.dropMax) res.metrics.dropMax = drop;
        if (!standing.isEmpty()) { fail("V-R1", r, "a lift cell stands"); if (stop) return; }
        if (!w.stance(s.x, s.y, s.z)) { fail("V-R2", r, "arrival not a stance"); if (stop) return; }
        else if (w.distance(fx, fy, fz, s.x, s.y, s.z, 0) >= 0) { fail("V-R3", r, "arrival connected to the feet (a MOVE would do)"); if (stop) return; }
        if (plane > fy) { fail("V-R4", r, "arrival plane " + plane + " above the feet"); if (stop) return; }
        if (!w.open(fx, fy, fz)) { fail("V-R5", r, "feet sealed in before the return"); if (stop) return; }
        if (!w.open(s.x, plane, s.z)) { fail("V-R6", r, "arrival sealed in"); if (stop) return; }
        fx = s.x; fy = s.y; fz = s.z;
    }

    private void brk(B2p.Step s) {
        long c = s.cell();
        if (standing.contains(c)) { standing.remove(c); col.remove(Long.valueOf(c)); w.set(s.x, s.y, s.z, World.AIR); return; }
        if (m.placedAttach.contains(c)) { fail("V-U1", c, "durable attached block broken (BREAK)"); m.unplaceAttach(c); return; }
        if (!w.solid(s.x, s.y, s.z)) return;
        fail("V-U1", c, "durable block broken (BREAK)");
        if (m.placedShape.contains(c)) m.unplaceShape(c);
        w.set(s.x, s.y, s.z, World.AIR);
        m.dirty(s.y);
    }

    private void place(B2p.Step s) {
        if (!w.in(s.x, s.y, s.z) || w.solid(s.x, s.y, s.z)) return;
        w.set(s.x, s.y, s.z, World.STRAY);
        m.dirty(s.y);
    }

    // ---------------------------------------------------------------- final
    private void fin() {
        if (!standing.isEmpty() || lift != Lift.IDLE) {
            long c = standing.isEmpty() ? (col.isEmpty() ? feetKey() : col.get(0)) : standing.stream().sorted(Model::canon).findFirst().get();
            fail("V-F1", c, standing.size() + " lift cell(s) standing at the end"); if (stop) return;
        }
        List<Long> cells = new ArrayList<>(m.shape.keySet()); cells.addAll(m.attach.keySet());
        cells.sort(Model::canon);
        for (long c : cells) if (m.pending(c)) { fail("V-F2", c, "never placed"); if (stop) return; }
        for (int i = 0; i < initial.length; i++) {
            byte a = initial[i], b = w.g[i];
            if (a == b) continue;
            int x = w.x0 + i % w.nx, z = w.z0 + (i / w.nx) % w.nz, y = w.y0 + i / (w.nx * w.nz);
            long k = B2p.key(x, y, z);
            if (a == World.TERRAIN) fail("V-F3", k, "terrain changed");
            else if (b == World.STRAY || (b == World.SHAPE && !m.shape.containsKey(k))) fail("V-F3", k, "stray solid cell");
            if (stop) return;
        }
        for (var e : m.shape.entrySet())
            if (e.getValue() == B2p.Role.STRUCT && !w.solid(B2p.kx(e.getKey()), B2p.ky(e.getKey()), B2p.kz(e.getKey()))) { fail("V-F4", e.getKey(), "structural cell not solid"); if (stop) return; }
    }

    // ---------------------------------------------------------------- geometry
    /** Feet f is one of X's legal stances: X itself, or X+up+d for a cardinal d. */
    static boolean isLegalStance(int x, int y, int z, int fx, int fy, int fz) {
        if (fx == x && fy == y && fz == z) return true;
        if (fy != y + 1) return false;
        for (int d = 0; d < 4; d++) if (fx == x + World.DX[d] && fz == z + World.DZ[d]) return true;
        return false;
    }

    /** V-P3: a solid face neighbour that is not above. */
    private boolean supported(int x, int y, int z) {
        if (w.solid(x, y - 1, z)) return true;
        for (int d = 0; d < 4; d++) if (w.solid(x + World.DX[d], y, z + World.DZ[d])) return true;
        return false;
    }

    /** V-U2 (§1.4): C is F+d-1 (F+d, F+d+up air), F+d-2 (also F+d-1 air), or F-2 (some d with F+d+up, F+d, F+d-1,
     *  F+d-2 air). */
    private boolean removalReach(int cx, int cy, int cz) {
        for (int d = 0; d < 4; d++) {
            int ax = fx + World.DX[d], az = fz + World.DZ[d];
            if (cx != ax || cz != az) continue;
            boolean sight = !w.solid(ax, fy, az) && !w.solid(ax, fy + 1, az);
            if (cy == fy - 1 && sight) return true;
            if (cy == fy - 2 && sight && !w.solid(ax, fy - 1, az)) return true;
        }
        if (cx == fx && cz == fz && cy == fy - 2) {
            for (int d = 0; d < 4; d++) {
                int ax = fx + World.DX[d], az = fz + World.DZ[d];
                if (!w.solid(ax, fy + 1, az) && !w.solid(ax, fy, az) && !w.solid(ax, fy - 1, az) && !w.solid(ax, fy - 2, az)) return true;
            }
        }
        return false;
    }
}
