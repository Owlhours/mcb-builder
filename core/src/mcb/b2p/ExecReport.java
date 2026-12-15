package mcb.b2p;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The "today" report: replays an <b>execution trace</b> (what MCB's old planner did in one run, converted to B2P by
 * {@code tools/b2p_fromtrace.py}) and counts, per build, how often that execution breaks the invariants of SPEC §3.
 * It is a count-all replay over the validator's model ({@link Model}, {@link World}), but with its own bookkeeping:
 * MCB's scaffold is no lift (several pieces stand at once, across moves), so the lift grammar is not run; each
 * scaffold piece is tracked instead.
 *
 * <p>Invariant counters (one column each; the README lists them):
 * INV-3 {@code inv3_p6} (V-P6 on PUT, a pending shape cell in the gate box), {@code inv3_s5} (V-S5 on a scaffold
 * piece); INV-4 {@code inv4_p6} (V-P6 caused only by pending attached cells), {@code inv4_overtaken} (attached cells
 * that had a solid block placed in their sky box before they were placed: "stranded torches"), {@code inv4_a1}
 * (V-A1: ATTACH not the step right after its support's PUT; MOVEs count as steps, so this is the spec's strict
 * reading); INV-5 {@code inv5_l3} (V-L3 seal events: a pending cell whose gate box is complete gets sealed; V-L3's
 * excuse "a legal stance connected to the feet" is replaced by "a legal stance whose own flood gets out of R", because
 * MCB's feet are often no model stance and a walk-graph search per PUT does not finish on 100k-cell builds),
 * {@code inv5_cells} (distinct cells ever sealed);
 * INV-6 {@code inv6_p7} (V-P7 as the spec has it: after a PUT, the flood from the top of the placed cell does not get
 * out of R), {@code inv6_s6} (V-S6, the same from the top of a scaffold piece), {@code inv6_feet} (the flood from
 * the bot's real feet after a PUT; the flat flood never climbs, so a bot standing in a pit one block deep counts); INV-8 {@code inv8_move_temp} (MOVE steps with scaffold standing),
 * {@code inv8_pieces_moved} (scaffold pieces that stood across a MOVE), {@code inv8_pieces_multi} (pieces that
 * stood across 2 or more PUTs), {@code inv8_s2} (scaffold in a schematic cell); INV-9 {@code inv9_left} (scaffold
 * standing at the end); INV-2 {@code inv2_schem}, {@code inv2_attach}, {@code inv2_terrain}, {@code inv2_other}
 * (durable blocks broken). {@code strays}: durable blocks put into cells that are no schematic cell.
 *
 * <p>Movement and reach checks that MCB's richer moves fail by design (climbing, pillaring, long reach, drops) are
 * counted apart, never mixed with the above: {@code mv_m1} (feet cell not a model stance), {@code mv_m2} (feet cell
 * not connected to the previous one in the model's walk graph), {@code mv_m2_budget} (the search gave up: unknown),
 * {@code mv_outside} (feet outside the working box: not checked), {@code mv_p2} (PUT not from a legal stance),
 * {@code mv_s3} (scaffold piece not at the feet), {@code mv_u2} (scaffold removal outside the model's reach).
 */
public final class ExecReport {
    /** Visited stances before a connectivity check of one MOVE gives up (counted as mv_m2_budget). */
    static final int MOVE_BUDGET = 4096;

    public final Map<String, Long> c = new LinkedHashMap<>();

    static final String[] COLS = {
        "puts", "attaches", "scaf_up", "scaf_down", "breaks", "moves",
        "inv3_p6", "inv3_s5", "inv4_p6", "inv4_overtaken", "inv4_a1", "inv5_l3", "inv5_cells", "inv6_p7", "inv6_s6", "inv6_feet",
        "inv8_move_temp", "inv8_pieces_moved", "inv8_pieces_multi", "inv8_s2", "inv9_left",
        "inv2_schem", "inv2_attach", "inv2_terrain", "inv2_other", "strays",
        "mv_m1", "mv_m2", "mv_m2_budget", "mv_outside", "mv_p2", "mv_s3", "mv_u2", "unplaced"};

    private ExecReport() { for (String k : COLS) c.put(k, 0L); }
    private void inc(String k) { c.merge(k, 1L, Long::sum); }

    /** A scaffold piece standing now. */
    private static final class Piece {
        final long moves0, puts0;
        Piece(long moves0, long puts0) { this.moves0 = moves0; this.puts0 = puts0; }
    }
    private long nMoves, nPuts;
    private void gone(Piece p) {
        if (nMoves > p.moves0) inc("inv8_pieces_moved");
        if (nPuts - p.puts0 >= 2) inc("inv8_pieces_multi");
    }

    public static ExecReport run(B2p t) {
        ExecReport r = new ExecReport();
        r.replay(t);
        return r;
    }

    private void replay(B2p t) {
        Model m = new Model(t);
        World w = m.w;
        int fx = t.start[0], fy = t.start[1], fz = t.start[2];
        HashMap<Long, Piece> temp = new HashMap<>();
        HashSet<Long> overtaken = new HashSet<>(), everSealed = new HashSet<>();
        HashSet<Long> terrainAt = new HashSet<>();
        for (int i = 0; i < w.g.length; i++) if (w.g[i] == World.TERRAIN) terrainAt.add(B2p.key(w.x0 + i % w.nx, w.y0 + i / (w.nx * w.nz), w.z0 + (i / w.nx) % w.nz));
        Long lastPut = null;
        for (B2p.Step s : t.steps) {
            long k = s.cell();
            List<String> meta = t.meta.get(s.index);
            boolean pre = meta != null && meta.stream().anyMatch(x -> x.contains("kind=preplaced"));
            if (pre) { if (s.kind == B2p.Kind.PUT && !w.solid(s.x, s.y, s.z)) m.placeShape(k, World.SHAPE); continue; }
            switch (s.kind) {
                case MOVE -> {
                    inc("moves");
                    if (!temp.isEmpty()) inc("inv8_move_temp");
                    nMoves++;
                    if (!w.in(s.x, s.y, s.z)) inc("mv_outside");
                    else if (!w.stance(s.x, s.y, s.z)) inc("mv_m1");
                    else if (w.in(fx, fy, fz) && w.stance(fx, fy, fz) && !w.edge(fx, fy, fz, s.x, s.y, s.z)) {
                        int d = w.distance(fx, fy, fz, s.x, s.y, s.z, MOVE_BUDGET);
                        if (d == -1) inc("mv_m2"); else if (d == -2) inc("mv_m2_budget");
                    }
                    fx = s.x; fy = s.y; fz = s.z;
                }
                case PUT -> {
                    inc("puts");
                    if (!Validator.isLegalStance(s.x, s.y, s.z, fx, fy, fz)) inc("mv_p2");
                    boolean shapePend = false, attachPend = false;
                    for (long g : World.gateBox(s.x, s.y, s.z)) {
                        if (m.pendingShape(g)) shapePend = true;
                        if (m.pendingAttach(g)) { attachPend = true; overtaken.add(g); }
                    }
                    if (shapePend) inc("inv3_p6"); else if (attachPend) inc("inv4_p6");
                    if (!w.solid(s.x, s.y, s.z)) m.placeShape(k, m.shape.containsKey(k) ? World.SHAPE : World.STRAY);
                    nPuts++;
                    if (!w.open(s.x, s.y + 1, s.z)) inc("inv6_p7");
                    if (!w.open(fx, fy, fz)) inc("inv6_feet");
                    List<Long> sealedNow = m.sealSweep(fx, fy, fz, Model.Excuse.OPEN_STANCE);
                    c.merge("inv5_l3", (long) sealedNow.size(), Long::sum);
                    everSealed.addAll(sealedNow);
                }
                case ATTACH -> {
                    inc("attaches");
                    if (lastPut == null || lastPut != B2p.key(s.sx, s.sy, s.sz)) inc("inv4_a1");
                    if (m.attach.containsKey(k)) m.placeAttach(k);
                }
                case LIFT_UP -> {
                    inc("scaf_up");
                    if (k != B2p.key(fx, fy, fz)) inc("mv_s3");
                    if (m.schematic.contains(k) || m.shape.containsKey(k)) inc("inv8_s2");
                    boolean pend = false;
                    for (long g : World.gateBox(s.x, s.y, s.z)) {
                        if (m.pending(g)) pend = true;
                        if (m.pendingAttach(g)) overtaken.add(g);
                    }
                    if (pend) inc("inv3_s5");
                    if (w.in(s.x, s.y, s.z) && !w.solid(s.x, s.y, s.z)) { w.set(s.x, s.y, s.z, World.LIFT); temp.put(k, new Piece(nMoves, nPuts)); }
                    if (!w.open(s.x, s.y + 1, s.z)) inc("inv6_s6");
                }
                case LIFT_DOWN -> {
                    inc("scaf_down");
                    if (!removalReach(w, s.x, s.y, s.z, fx, fy, fz)) inc("mv_u2");
                    Piece p = temp.remove(k);
                    if (p != null) { w.set(s.x, s.y, s.z, World.AIR); gone(p); }
                }
                case BREAK -> {
                    inc("breaks");
                    Piece p = temp.remove(k);
                    if (p != null) { w.set(s.x, s.y, s.z, World.AIR); gone(p); }
                    else if (m.placedAttach.contains(k)) { inc("inv2_attach"); m.unplaceAttach(k); }
                    else if (w.solid(s.x, s.y, s.z)) {
                        if (m.placedShape.contains(k)) { inc("inv2_schem"); m.unplaceShape(k); }
                        else if (terrainAt.contains(k)) inc("inv2_terrain");
                        else inc("inv2_other");
                        w.set(s.x, s.y, s.z, World.AIR);
                        m.dirty(s.y);
                    }
                }
                case PLACE -> {
                    inc("strays");
                    if (w.in(s.x, s.y, s.z) && !w.solid(s.x, s.y, s.z)) { w.set(s.x, s.y, s.z, World.STRAY); m.dirty(s.y); }
                }
                case RETURN -> { fx = s.x; fy = s.y; fz = s.z; }   // not in execution traces
            }
            lastPut = s.kind == B2p.Kind.PUT ? Long.valueOf(k) : s.kind == B2p.Kind.ATTACH ? lastPut : null;
        }
        for (Piece p : temp.values()) { inc("inv9_left"); gone(p); }
        c.put("inv4_overtaken", (long) overtaken.size());
        c.put("inv5_cells", (long) everSealed.size());
        long un = 0;
        for (long k : m.shape.keySet()) if (m.pendingShape(k)) un++;
        for (long k : m.attach.keySet()) if (m.pendingAttach(k)) un++;
        c.put("unplaced", un);
    }

    /** The model's removal reach (V-U2) from feet f. */
    static boolean removalReach(World w, int cx, int cy, int cz, int fx, int fy, int fz) {
        for (int d = 0; d < 4; d++) {
            int ax = fx + World.DX[d], az = fz + World.DZ[d];
            if (cx != ax || cz != az) continue;
            boolean sight = !w.solid(ax, fy, az) && !w.solid(ax, fy + 1, az);
            if (cy == fy - 1 && sight) return true;
            if (cy == fy - 2 && sight && !w.solid(ax, fy - 1, az)) return true;
        }
        if (cx == fx && cz == fz && cy == fy - 2)
            for (int d = 0; d < 4; d++) {
                int ax = fx + World.DX[d], az = fz + World.DZ[d];
                if (!w.solid(ax, fy + 1, az) && !w.solid(ax, fy, az) && !w.solid(ax, fy - 1, az) && !w.solid(ax, fy - 2, az)) return true;
            }
        return false;
    }

    /**
     * CLI ("Today"): one TSV row per execution trace, then TOTAL (sums) and BUILDS (builds with a count above 0).
     * <pre>  java -cp CLASSES mcb.b2p.ExecReport EXEC.b2p[.gz] ...</pre>
     */
    public static void main(String[] args) throws Exception {
        if (args.length == 0) { System.err.println("usage: mcb.b2p.ExecReport EXEC.b2p[.gz] ..."); System.exit(2); }
        StringBuilder h = new StringBuilder("build\tshape_cells\tms");
        for (String k : COLS) h.append('\t').append(k);
        System.out.println(h);
        long[] tot = new long[COLS.length], any = new long[COLS.length];
        long cellsTot = 0;
        List<String> bad = new ArrayList<>();
        for (String f : args) {
            long t0 = System.nanoTime();
            B2p t;
            ExecReport r;
            try { t = B2p.read(Path.of(f)); r = run(t); }
            catch (Exception e) { bad.add(f + ": " + e); continue; }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            String name = Path.of(f).getFileName().toString().replaceAll("\\.b2p(\\.gz)?$", "");
            StringBuilder b = new StringBuilder(name).append('\t').append(t.cells.size()).append('\t').append(ms);
            for (int i = 0; i < COLS.length; i++) {
                long v = r.c.get(COLS[i]);
                b.append('\t').append(v);
                tot[i] += v; if (v > 0) any[i]++;
            }
            cellsTot += t.cells.size();
            System.out.println(b);
            System.out.flush();
        }
        StringBuilder a = new StringBuilder("TOTAL\t").append(cellsTot).append("\t-"), b = new StringBuilder("BUILDS\t-\t-");
        for (int i = 0; i < COLS.length; i++) { a.append('\t').append(tot[i]); b.append('\t').append(any[i]); }
        System.out.println(a);
        System.out.println(b);
        for (String s : bad) System.err.println("b2p: skipped " + s);
    }
}
