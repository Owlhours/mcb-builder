package mcb.b2p;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * What a replay derives from a trace header and keeps up to date while it replays: the world, the shape and
 * attached cells and which of them are placed, the slices (recomputed from the header, SPEC §4.1, for V-P4), the
 * count of pending cells in each shape cell's gate box, and the advisory pending-work seal check (V-L3).
 * Shared by {@link Validator} and {@link ExecReport}.
 */
final class Model {
    final B2p t;
    final World w;
    /** shape cells (SCHEM and STRUCT) */
    final Map<Long, B2p.Role> shape;
    /** attached cell -> support */
    final Map<Long, Long> attach;
    /** support -> its attached cells */
    final Map<Long, List<Long>> attachedOn = new HashMap<>();
    /** every schematic cell of any class (SCHEM, attached, excluded), for V-S2 */
    final HashSet<Long> schematic = new HashSet<>();
    final HashMap<Long, Integer> sliceOf = new HashMap<>();
    int[] slicePlaced;
    final HashSet<Long> placedShape = new HashSet<>(), placedAttach = new HashSet<>();
    /** per shape cell: pending shape/attached cells in its gate box */
    final HashMap<Long, Integer> gateLeft = new HashMap<>();
    /** shape cells by level */
    final TreeMap<Integer, List<Long>> shapeByLevel = new TreeMap<>();

    Model(B2p t) {
        this.t = t;
        shape = t.cells;
        attach = t.attach;
        for (var e : attach.entrySet()) attachedOn.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey());
        for (var e : shape.entrySet()) if (e.getValue() == B2p.Role.SCHEM) schematic.add(e.getKey());
        schematic.addAll(attach.keySet());
        schematic.addAll(t.excl);
        w = new World(t.box, rect());
        for (int[] p : t.plates)
            for (int x = p[1]; x <= p[3]; x++) for (int z = p[2]; z <= p[4]; z++) if (w.in(x, p[0], z)) w.set(x, p[0], z, World.TERRAIN);
        for (long k : t.terrain) if (w.in(B2p.kx(k), B2p.ky(k), B2p.kz(k))) w.set(B2p.kx(k), B2p.ky(k), B2p.kz(k), World.TERRAIN);
        slices();
        for (long c : shape.keySet()) {
            shapeByLevel.computeIfAbsent(B2p.ky(c), k -> new ArrayList<>()).add(c);
            int n = 0;
            for (long g : World.gateBox(B2p.kx(c), B2p.ky(c), B2p.kz(c))) if (shape.containsKey(g) || attach.containsKey(g)) n++;
            gateLeft.put(c, n);
        }
        for (long c : shape.keySet()) if (gateLeft.get(c) == 0) eligible(c);
    }

    /** R (§1.1): the x/z rectangle of the schematic cells of every class; of all shape cells when there are none. */
    private int[] rect() {
        HashSet<Long> s = new HashSet<>(schematic);
        if (s.isEmpty()) s.addAll(shape.keySet());
        if (s.isEmpty()) return null;
        int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
        for (long k : s) { x0 = Math.min(x0, B2p.kx(k)); x1 = Math.max(x1, B2p.kx(k)); z0 = Math.min(z0, B2p.kz(k)); z1 = Math.max(z1, B2p.kz(k)); }
        return new int[] {x0, z0, x1, z1};
    }

    /** Slices (§4.1): solid shape cells joined through cardinal neighbours on their level; ids in canonical order of
     *  each slice's canonical-first cell. */
    private void slices() {
        TreeSet<long[]> order = new TreeSet<>(Model::canon);
        for (long c : shape.keySet()) order.add(new long[] {c});
        int id = 0;
        for (long[] a : order) {
            long c = a[0];
            if (sliceOf.containsKey(c)) continue;
            sliceOf.put(c, id);
            List<Long> stack = new ArrayList<>(List.of(c));
            while (!stack.isEmpty()) {
                long k = stack.remove(stack.size() - 1);
                for (int d = 0; d < 4; d++) {
                    long n = B2p.key(B2p.kx(k) + World.DX[d], B2p.ky(k), B2p.kz(k) + World.DZ[d]);
                    if (shape.containsKey(n) && !sliceOf.containsKey(n)) { sliceOf.put(n, id); stack.add(n); }
                }
            }
            id++;
        }
        slicePlaced = new int[id];
    }

    /** Canonical order (§0.3): ascending y, then z, then x. */
    static int canon(long[] a, long[] b) { return canon(a[0], b[0]); }
    static int canon(long a, long b) {
        int c = Integer.compare(B2p.ky(a), B2p.ky(b));
        if (c == 0) c = Integer.compare(B2p.kz(a), B2p.kz(b));
        if (c == 0) c = Integer.compare(B2p.kx(a), B2p.kx(b));
        return c;
    }

    boolean pendingShape(long c) { return shape.containsKey(c) && !placedShape.contains(c); }
    boolean pendingAttach(long c) { return attach.containsKey(c) && !placedAttach.contains(c); }
    boolean pending(long c) { return pendingShape(c) || pendingAttach(c); }

    /** The pending shape and attached cells in the gate box of (x,y,z). */
    List<Long> pendingInGate(int x, int y, int z) {
        List<Long> r = new ArrayList<>(2);
        for (long g : World.gateBox(x, y, z)) if (pending(g)) r.add(g);
        return r;
    }

    // ---------------------------------------------------------------- placing and unplacing (keeps gateLeft current)
    void placeShape(long c, byte as) {
        w.set(B2p.kx(c), B2p.ky(c), B2p.kz(c), as);
        dirty(B2p.ky(c));
        if (shape.containsKey(c) && placedShape.add(c)) { slicePlaced[sliceOf.get(c)]++; gateDone(c, -1); unEligible(c); }
    }
    void unplaceShape(long c) {
        if (placedShape.remove(c)) { slicePlaced[sliceOf.get(c)]--; gateDone(c, +1); if (gateLeft.get(c) == 0) eligible(c); }
    }
    void placeAttach(long c) { if (placedAttach.add(c)) gateDone(c, -1); }
    void unplaceAttach(long c) { if (placedAttach.remove(c)) gateDone(c, +1); }

    /** c changed pending state: every shape cell with c in its gate box (= in c's sky box) adjusts its count. */
    private void gateDone(long c, int delta) {
        for (long s : World.skyBox(B2p.kx(c), B2p.ky(c), B2p.kz(c))) {
            Integer n = gateLeft.get(s);
            if (n == null) continue;
            gateLeft.put(s, n + delta);
            if (n + delta == 0 && !placedShape.contains(s)) eligible(s);
            else if (n == 0 && delta > 0) unEligible(s);
        }
    }

    // ---------------------------------------------------------------- V-L3: pending work not sealed (advisory)
    /** unplaced shape cells whose gate box is all placed, by level */
    private final TreeMap<Integer, LinkedHashSet<Long>> eligibleAt = new TreeMap<>();
    private final LinkedHashSet<Long> fresh = new LinkedHashSet<>(), excused = new LinkedHashSet<>();
    private final HashSet<Long> sealed = new HashSet<>();
    private final TreeSet<Integer> dirty = new TreeSet<>();

    private void eligible(long c) { eligibleAt.computeIfAbsent(B2p.ky(c), k -> new LinkedHashSet<>()).add(c); fresh.add(c); }
    private void unEligible(long c) {
        LinkedHashSet<Long> s = eligibleAt.get(B2p.ky(c));
        if (s != null) s.remove(c);
        fresh.remove(c); excused.remove(c); sealed.remove(c); unclosed(c);
    }
    /** eligible cells whose own flood was closed at their last check, by level */
    private final TreeMap<Integer, LinkedHashSet<Long>> closedAt = new TreeMap<>();
    private void unclosed(long c) { LinkedHashSet<Long> s = closedAt.get(B2p.ky(c)); if (s != null) s.remove(c); }
    /** A durable change at level y: the floods of levels y and y-1 may differ now, and the stances at y+1 (above a
     *  cell at y-1 or y-2) of the cells there. */
    void dirty(int y) { dirty.add(y); dirty.add(y - 1); dirty.add(y - 2); }

    /** What keeps a pending cell whose own flood is closed from counting as sealed. */
    enum Excuse {
        /** V-L3 as specified: one of its legal stances is a stance connected to the feet */
        FEET,
        /** for execution traces (the bot's feet are often no model stance): a walk from one of its legal stances
         *  meets a stance whose flood gets out of R (a player from outside could walk there) */
        WALK_OPEN
    }

    /** The V-L3 sweep after a PUT, feet (fx,fy,fz): returns the cells newly sealed (each reported once, at the step
     *  that sealed it). A cell is sealed when the flood from it on its own level does not get out of R and no excuse
     *  holds. Cells checked: those on levels changed since the last sweep, newly eligible ones, and (FEET) those last
     *  kept open only by the player's presence. */
    List<Long> sealSweep(int fx, int fy, int fz) { return sealSweep(fx, fy, fz, Excuse.FEET); }

    List<Long> sealSweep(int fx, int fy, int fz, Excuse excuse) {
        // which cells can have changed: on a changed level, the cells whose flood was closed at the last check, and
        // the cells next to a cell that left the level's reach map (all of the level when the map was redone)
        LinkedHashSet<Long> cand = new LinkedHashSet<>();
        for (int y : dirty) {
            LinkedHashSet<Long> el = eligibleAt.get(y);
            List<Long> gone = w.takeShrunk(y);
            if (el == null || el.isEmpty()) continue;
            if (gone == World.FULL) { cand.addAll(el); continue; }
            LinkedHashSet<Long> cl = closedAt.get(y);
            if (cl != null) cand.addAll(cl);
            if (gone != null) for (long c : gone) {
                int x = B2p.kx(c), z = B2p.kz(c);
                if (el.contains(c)) cand.add(c);
                for (int d = 0; d < 4; d++) { long n = B2p.key(x + World.DX[d], y, z + World.DZ[d]); if (el.contains(n)) cand.add(n); }
            }
        }
        cand.addAll(fresh);
        cand.addAll(excused);
        dirty.clear(); fresh.clear();
        List<Long> out = new ArrayList<>();
        long[] st = new long[5];
        int comp = 0;      // the feet's walk component, marked once on first need
        boolean walked = false;
        for (long x : cand) {
            if (placedShape.contains(x) || gateLeft.get(x) != 0) { excused.remove(x); sealed.remove(x); unclosed(x); continue; }
            int cx = B2p.kx(x), cy = B2p.ky(x), cz = B2p.kz(x);
            boolean[] r = w.reach(cy);
            if (w.openBy(r, cx, cy, cz)) { excused.remove(x); sealed.remove(x); unclosed(x); continue; }
            closedAt.computeIfAbsent(cy, k -> new LinkedHashSet<>()).add(x);
            int n = legalStances(cx, cy, cz, st);
            boolean ok = false;
            if (excuse == Excuse.FEET) {
                if (comp == 0) comp = w.component(fx, fy, fz);
                for (int i = 0; i < n && !ok; i++) ok = w.marked(comp, B2p.kx(st[i]), B2p.ky(st[i]), B2p.kz(st[i]));
                if (ok) { excused.add(x); sealed.remove(x); continue; }
                excused.remove(x);
            } else {
                if (!walked) { w.walkBegin(); walked = true; }
                if (w.walkToOpen(st, n)) { sealed.remove(x); continue; }
            }
            if (sealed.add(x)) out.add(x);
        }
        out.sort(Model::canon);
        return out;
    }

    /** The legal stances of X (§0.4, fixed order: own cell, then X+up+d for +z, +x, -z, -x) as keys. */
    static int legalStances(int x, int y, int z, long[] out) {
        out[0] = B2p.key(x, y, z);
        for (int d = 0; d < 4; d++) out[d + 1] = B2p.key(x + World.DX[d], y + 1, z + World.DZ[d]);
        return 5;
    }
}
