package mcb.build;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;
import mcb.schem.Contents.Kind;
import mcb.schem.Filling;
import mcb.schem.Schem;

/**
 * What a build puts into its containers and onto its rails ({@link Filling}), in the build's cells and this game's items:
 * how much is needed, how scarce items are shared out, in which order it is done, and how far it got. It stays with the
 * build over a death, so that only what is still missing is put in after it.
 *
 * <p><b>The order</b> ({@link #next}), so that nothing starts half filled:
 * <ol>
 *   <li>dispensers and droppers: they do nothing until something pulses them, and what pulses them comes last;</li>
 *   <li>item filters, their single filler items first: with a filler missing the first thing that comes along takes its place;</li>
 *   <li>the other hoppers a comparator reads;</li>
 *   <li>hoppers and droppers in a ring: these are the clocks, which run from their first item on;</li>
 *   <li>minecarts: one on a powered rail leaves at once, over the detector rails that set off the rest.</li>
 * </ol>
 *
 * <p><b>Scarce items</b> ({@link #share}): every slot gets one before any gets a second one. A filter gets one for each
 * slot or nothing; its fillers are any cheap item that does the same ({@link #fillers}).
 */
public final class Fill {
    /** So many of an item for a slot. */
    public static final class Slot {
        public final int slot, want;
        /** What goes in. For a filler of an item filter that is chosen ({@link Fill#fillers}); {@link ItemInfo#NONE}: there is none that does. */
        public int item;
        /** For a filler its stack size and the file's own item (NONE: that one is no plain item); 0 for all else. */
        public final int filler, exact;
        /** Put in by the bot; what counts as in ({@link #look}); and to be put in now ({@link Fill#share}). */
        public int put, in, share;
        Slot(int slot, int item, int want, int filler) { this.slot = slot; this.item = exact = item; this.want = want; this.filler = filler; }
        public int missing() { return Math.max(0, want - in); }
        /** So many lie in it now. What the bot put in counts also when it has moved on by itself (a clock, a dispenser that was pulsed). */
        public void look(int there) { in = Math.max(put, there); }
        public void add(int n) { put += n; in += n; }
    }

    /** A thing to do at a cell of the build. */
    public abstract static class Job {
        /** The cell, in the build's own coordinates. */
        public final int x, y, z;
        /** Nothing more to do here; {@link #why}: what stood in the way, or null. */
        public boolean done;
        public String why;
        /** How often it was given up half way. */
        public int tries;
        /** The build leaves the cell out ({@link LeftOut}). */
        boolean gone;
        /** The block stands here since before this run: something may be in it. */
        public boolean old;
        Job(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
        public boolean open() { return !done && !gone; }
    }

    public static final class Box extends Job {
        public final Kind kind;
        /** Its slots with something for them, in the order they are filled. */
        public final List<Slot> slots;
        /** The hoppers and droppers it passes its items round with (its own cell too), or empty. */
        public final List<int[]> ring;
        final int rank, group;
        Box(int x, int y, int z, Kind kind, List<Slot> slots, List<int[]> ring, int group) {
            super(x, y, z);
            this.kind = kind; this.slots = slots; this.ring = ring; this.group = group;
            rank = !ring.isEmpty() || kind == Kind.HOPPER_LOOP ? 3 : kind == Kind.HOPPER_FILTER ? 1 : kind == Kind.HOPPER_READ ? 2 : 0;
        }
        /** What an item filter is for: its item that is no filler. */
        public int sorts() { for (Slot s : slots) if (s.filler == 0) return s.item; return ItemInfo.NONE; }
        /** One of its fillers is needed and there is none that does. */
        public boolean fillerMissing() { for (Slot s : slots) if (s.item == ItemInfo.NONE && s.missing() > 0) return true; return false; }
        /** How many slots the block has. */
        public int size() { return Filling.slots(kind); }
        /** The block it is ("dispenser"). */
        public String block() { return kind == Kind.DISPENSER ? "dispenser" : kind == Kind.DROPPER ? "dropper" : "hopper"; }
        public int put() { int n = 0; for (Slot s : slots) n += s.put; return n; }
        public int missing() { int n = 0; for (Slot s : slots) n += s.missing(); return n; }
        public int share() { int n = 0; for (Slot s : slots) n += s.share; return n; }
    }

    public static final class Cart extends Job {
        public final int item;
        /** It was there already. */
        public boolean was;
        /** One can be had ({@link Fill#share}). */
        public boolean share;
        Cart(int x, int y, int z, int item) { super(x, y, z); this.item = item; }
    }

    public final List<Box> boxes = new ArrayList<>();
    public final List<Cart> carts = new ArrayList<>();
    /** The items in the file's hoppers, dispensers and droppers, and in its other containers ({@link SorterFiller}). */
    private final Set<Integer> passing = new HashSet<>(), stored = new HashSet<>();
    /** What the file holds and the build does not get, known before it starts. */
    public final GapList left = new GapList();

    /** @param s the schematic as it is built (its {@link Schem#filling} is not null)
     *  @param t its target */
    public Fill(Schem s, Target t) {
        Map<String, Integer> ids = new HashMap<>();
        for (String i : s.filling.passing) passing.add(ids.computeIfAbsent(i, Fill::item));
        for (String i : s.filling.stored) stored.add(ids.computeIfAbsent(i, Fill::item));
        for (Filling.Left l : s.filling.left) left.add(l.why(), l.what(), l.count());
        for (Filling.Box b : s.filling.boxes) {
            int x = b.x() - s.offX, y = b.y() - s.offY, z = b.z() - s.offZ;
            List<Slot> slots = new ArrayList<>();
            for (Filling.Want w : b.wants()) {
                int it = w.item() == null ? ItemInfo.NONE : ids.computeIfAbsent(w.item(), Fill::item);
                if (w.filler() > 0) slots.add(new Slot(w.slot(), it, w.count(), w.filler()));
                else if (it == ItemInfo.NONE) left.add("not an item of this game", w.item(), w.count()); else slots.add(new Slot(w.slot(), it, Math.min(w.count(), ItemInfo.maxStack(it)), 0));
            }
            if (b.kind() == Kind.HOPPER_FILTER) slots.sort(Comparator.comparingInt(w -> w.want));   // (stable: the fillers, then what is sorted)
            Box o = new Box(x, y, z, b.kind(), slots, List.of(), 0);
            if (slots.isEmpty()) continue;
            if (!o.block().equals(block(t, x, y, z))) { left.add("its block is not in the build", "contents of a " + o.block(), 1); continue; }
            List<int[]> ring = ring(t, x, y, z);
            int group = ring.stream().mapToInt(c -> t.index(c[0], c[1], c[2])).min().orElse(0);
            boxes.add(new Box(x, y, z, b.kind(), slots, ring, group));
        }
        for (Filling.Cart c : s.filling.carts) {
            int x = c.x() - s.offX, y = c.y() - s.offY, z = c.z() - s.offZ, it = ids.computeIfAbsent(c.item(), Fill::item);
            if (it == ItemInfo.NONE) left.add("not an item of this game", c.item(), 1);
            else if (!rail(block(t, x, y, z))) left.add("its rail is not in the build", ItemInfo.name(it).replace('_', ' '), 1);
            else carts.add(new Cart(x, y, z, it));
        }
    }

    private static int item(String id) { return id.startsWith("minecraft:") ? ItemInfo.byName(id.substring(10)) : ItemInfo.NONE; }

    public static boolean rail(String block) { return block != null && (block.equals("rail") || block.endsWith("_rail")); }

    /** A state's block without its namespace, and one of its properties (null: it has none of that name). */
    public static String block(int state) {
        String n = StateInfo.name(state);
        int b = n.indexOf('[');
        if (b >= 0) n = n.substring(0, b);
        return n.substring(n.indexOf(':') + 1);
    }
    public static String property(int state, String key) {
        String n = StateInfo.name(state);
        int b = n.indexOf('[');
        if (b >= 0) for (String kv : n.substring(b + 1, n.length() - 1).split(",")) if (kv.startsWith(key + "=")) return kv.substring(key.length() + 1);
        return null;
    }
    private static String block(Target t, int x, int y, int z) { return block(t.get(x, y, z)); }

    // ---------------------------------------------------------------- rings

    /** The most hoppers that are followed to find a ring (as in Contents). */
    private static final int RING = 64;

    /** The hoppers and droppers of the ring a cell is in: those its items come to and come back from. */
    static List<int[]> ring(Target t, int x, int y, int z) {
        List<int[]> out = new ArrayList<>();
        int me = t.index(x, y, z);
        for (int[] c : from(t, x, y, z)) if (from(t, c[0], c[1], c[2]).stream().anyMatch(d -> t.index(d[0], d[1], d[2]) == me)) out.add(c);
        return out;
    }

    /** The hoppers and droppers that what lies in this one can get to by itself (this one only if it comes back). */
    private static List<int[]> from(Target t, int x, int y, int z) {
        List<int[]> todo = new ArrayList<>(List.of(new int[] {x, y, z})), out = new ArrayList<>();
        BitSet seen = new BitSet();
        for (int k = 0; k < todo.size() && k < RING; k++) {
            int[] c = todo.get(k);
            int s = t.get(c[0], c[1], c[2]);
            String way = property(s, "facing");
            int[][] next = {
                way == null ? null : switch (way) {
                    case "down" -> new int[] {c[0], c[1] - 1, c[2]};
                    case "up" -> new int[] {c[0], c[1] + 1, c[2]};
                    case "north" -> new int[] {c[0], c[1], c[2] - 1};
                    case "south" -> new int[] {c[0], c[1], c[2] + 1};
                    case "west" -> new int[] {c[0] - 1, c[1], c[2]};
                    case "east" -> new int[] {c[0] + 1, c[1], c[2]};
                    default -> null;
                },
                {c[0], c[1] - 1, c[2]}};   // (a hopper below takes from it, wherever it points)
            for (int i = 0; i < 2; i++) {
                int[] n = next[i];
                if (n == null) continue;
                String b = block(t, n[0], n[1], n[2]);
                if (!b.equals("hopper") && !(i == 0 && b.equals("dropper")) || seen.get(t.index(n[0], n[1], n[2]))) continue;
                seen.set(t.index(n[0], n[1], n[2]));
                todo.add(n); out.add(n);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- the bill

    /** The build works from this target now ({@link LeftOut}): a cell left out gets nothing. */
    public void on(Target wanted) {
        for (Box b : boxes) b.gone = !b.block().equals(block(wanted, b.x, b.y, b.z));
        for (Cart c : carts) c.gone = !rail(block(wanted, c.x, c.y, c.z));
    }

    /** What is still to be put in: item -> how many. */
    public Map<Integer, Integer> need() {
        Map<Integer, Integer> m = new LinkedHashMap<>();
        for (Box b : boxes) if (b.open() && !b.fillerMissing()) for (Slot s : b.slots) if (s.missing() > 0) m.merge(s.item, s.missing(), Integer::sum);
        for (Cart c : carts) if (c.open() && !c.was) m.merge(c.item, 1, Integer::sum);
        return m;
    }

    /**
     * Chooses what goes into the filler slots of the item filters nothing has been put into yet: the file's own items where the player has enough
     * of them, else one cheap kind for all of a stack size ({@link SorterFiller}).
     * @param have how many of an item there are for the contents
     * @param cannot what can't be had
     */
    public void fillers(IntUnaryOperator have, IntPredicate cannot) {
        List<Slot> all = new ArrayList<>();
        for (Box b : boxes) if (b.open() && b.put() == 0) for (Slot s : b.slots) if (s.filler > 0) { s.item = ItemInfo.NONE; if (s.missing() > 0) all.add(s); }
        // (what the other slots take comes first)
        Map<Integer, Integer> taken = new HashMap<>(), exact = new HashMap<>(), sizes = new LinkedHashMap<>();
        for (Box b : boxes) if (b.open()) for (Slot s : b.slots) if (s.item != ItemInfo.NONE) taken.merge(s.item, s.missing(), Integer::sum);
        IntUnaryOperator spare = it -> have.applyAsInt(it) - taken.getOrDefault(it, 0);
        for (Slot s : all) if (s.exact != ItemInfo.NONE) exact.merge(s.exact, s.missing(), Integer::sum);
        for (Slot s : all) {
            if (s.exact != ItemInfo.NONE && spare.applyAsInt(s.exact) >= exact.get(s.exact)) s.item = s.exact; else sizes.merge(s.filler, s.missing(), Integer::sum);
        }
        for (var e : sizes.entrySet()) {
            int it = SorterFiller.choose(e.getKey(), e.getValue(), i -> passing.contains(i) || cannot.test(i), stored::contains, spare);
            for (Slot s : all) if (s.item == ItemInfo.NONE && s.filler == e.getKey()) s.item = it;
        }
    }

    /** The filters that nothing fits as a filler for. */
    public GapList withoutFiller() {
        int n = 0;
        for (Box b : boxes) if (b.open() && b.fillerMissing()) n++;
        return new GapList().add(NO_FILLER, "item filter", n);
    }

    /** The items in the filters' filler slots that the file does not have there. */
    public Set<Integer> chosen() {
        Set<Integer> l = new HashSet<>();
        for (Box b : boxes) for (Slot s : b.slots) if (s.filler > 0 && s.item != s.exact && s.item != ItemInfo.NONE && s.missing() > 0) l.add(s.item);
        return l;
    }

    /** Another go at what was given up (the items may be there now, or the way), and forgets what was only taken to be in the
     *  containers: they are looked into now. A ring the bot has put something into stays as it is, or its time would change. */
    public void lookAgain() {
        for (Box b : boxes) if (b.done && b.missing() > 0 && (b.ring.isEmpty() || ringOf(b).stream().allMatch(o -> o.put() == 0))) { b.done = false; b.why = null; b.tries = 0; }
        for (Cart c : carts) if (c.done && c.why != null) { c.done = false; c.why = null; c.tries = 0; }
        for (Box b : boxes) if (b.open()) for (Slot s : b.slots) s.look(0); }

    public boolean isEmpty() { return boxes.isEmpty() && carts.isEmpty(); }

    /** A cell of the build. */
    public interface Cell { boolean test(int x, int y, int z); }

    /** What an earlier build of the same schematic at the same place put in is not on the bill again, where {@code stands} says the block is still
     *  there. (It is looked at all the same when it comes to the filling.) */
    public void known(Fill before, Cell stands) {
        if (before.boxes.size() != boxes.size() || before.carts.size() != carts.size()) return;
        for (int i = 0; i < boxes.size(); i++) {
            Box b = boxes.get(i), o = before.boxes.get(i);
            if (stands.test(b.x, b.y, b.z) && b.slots.size() == o.slots.size()) for (int k = 0; k < b.slots.size(); k++) b.slots.get(k).in = o.slots.get(k).in;
        }
        for (int i = 0; i < carts.size(); i++) carts.get(i).was = before.carts.get(i).done && before.carts.get(i).why == null && stands.test(carts.get(i).x, carts.get(i).y, carts.get(i).z);
    }

    // ---------------------------------------------------------------- sharing out

    /**
     * Shares out what there is among the slots and carts still open: {@link Slot#share}, {@link Cart#share}.
     * @param have item -> how many there are for this
     * @return what is short: item -> how many
     */
    public Map<Integer, Integer> share(Map<Integer, Integer> have) {
        Map<Integer, Integer> left = new HashMap<>(have), lack = new LinkedHashMap<>();
        List<Box> order = new ArrayList<>();
        for (Box b : boxes) { for (Slot s : b.slots) s.share = 0; if (b.open()) order.add(b); }
        order.sort(Comparator.comparingInt(b -> b.rank));
        for (Cart c : carts) c.share = false;
        List<Box> whole = new ArrayList<>(order);
        for (Box b : order) {
            Map<Integer, Integer> ones = new HashMap<>();
            for (Slot s : b.slots) if (s.missing() == s.want) ones.merge(s.item, 1, Integer::sum);
            boolean all = !b.fillerMissing() && ones.entrySet().stream().allMatch(e -> left.getOrDefault(e.getKey(), 0) >= e.getValue());
            if (b.kind == Kind.HOPPER_FILTER && !all) { whole.remove(b); continue; }
            for (Slot s : b.slots) if (s.missing() == s.want && take(left, s.item, 1) == 1) s.share = 1;
        }
        for (Cart c : carts) if (c.open()) c.share = take(left, c.item, 1) == 1;
        for (Box b : whole) for (Slot s : b.slots) s.share += take(left, s.item, s.missing() - s.share);
        // (of a filter that gets nothing only what there is too little of is short, not what it can't use alone)
        for (Box b : order) if (!b.fillerMissing()) {
            Map<Integer, Integer> no = new LinkedHashMap<>();
            for (Slot s : b.slots) no.merge(s.item, s.missing() - s.share, Integer::sum);
            no.forEach((it, n) -> { int k = whole.contains(b) ? n : n - left.getOrDefault(it, 0); if (k > 0) lack.merge(it, k, Integer::sum); });
        }
        for (Cart c : carts) if (c.open() && !c.share) lack.merge(c.item, 1, Integer::sum);
        return lack;
    }

    private static int take(Map<Integer, Integer> left, int item, int n) {
        int t = Math.min(n, left.getOrDefault(item, 0));
        if (t > 0) left.merge(item, -t, Integer::sum);
        return Math.max(0, t);
    }

    // ---------------------------------------------------------------- the order

    private int lastGroup = -1;

    /** The next container: of the first kind in the order that is still open, the rest of a ring already begun, then the nearest. */
    public Box next(double x, double y, double z) {
        Box best = null;
        double bd = 0;
        for (Box b : boxes) {
            if (!b.open()) continue;
            double d = Math.abs(b.x + 0.5 - x) + 2 * Math.abs(b.y - y) + Math.abs(b.z + 0.5 - z) - (b.rank == 3 && b.group == lastGroup ? 1e9 : 0) + b.tries * 1e6;
            if (best == null || b.rank < best.rank || b.rank == best.rank && d < bd) { best = b; bd = d; }
        }
        if (best != null) lastGroup = best.group;
        return best;
    }

    public Cart nextCart(double x, double y, double z) {
        Cart best = null;
        double bd = 0;
        for (Cart c : carts) {
            if (!c.open()) continue;
            double d = Math.abs(c.x + 0.5 - x) + 2 * Math.abs(c.y - y) + Math.abs(c.z + 0.5 - z) + c.tries * 1e6;
            if (best == null || d < bd) { best = c; bd = d; }
        }
        return best;
    }

    /** The other containers of a ring that has something for it. */
    public List<Box> ringOf(Box b) {
        List<Box> l = new ArrayList<>();
        for (Box o : boxes) if (o.rank == 3 && o.group == b.group && !b.ring.isEmpty() && !o.ring.isEmpty()) l.add(o);
        return l;
    }

    // ---------------------------------------------------------------- what to tell

    /** "6 containers and 3 minecarts" of this build get something; null if none do. */
    public String size() {
        int b = 0, c = 0;
        for (Box o : boxes) if (!o.gone) b++;
        for (Cart o : carts) if (!o.gone) c++;
        return b + c == 0 ? null : (b == 0 ? "" : b + (b == 1 ? " container" : " containers")) + (b > 0 && c > 0 ? " and " : "") + (c == 0 ? "" : c + (c == 1 ? " minecart" : " minecarts"));
    }

    /** "128 items put into 6 containers, 3 minecarts put on their rails; 2 containers and 1 minecart had theirs already"; null when there was nothing to do. */
    public String done() {
        int items = 0, into = 0, had = 0, placed = 0, was = 0;
        for (Box b : boxes) if (!b.gone) {
            items += b.put();
            if (b.put() > 0) into++; else if (b.missing() == 0) had++;
        }
        for (Cart c : carts) if (!c.gone && c.done && c.why == null) { if (c.was) was++; else placed++; }
        if (size() == null) return null;
        StringBuilder sb = new StringBuilder();
        sb.append(items).append(items == 1 ? " item" : " items").append(" put into ").append(into).append(into == 1 ? " container" : " containers");
        if (!carts.isEmpty()) sb.append(", ").append(placed).append(placed == 1 ? " minecart" : " minecarts").append(" put on ").append(placed == 1 ? "its rail" : "their rails");
        if (had + was > 0) sb.append("; ").append(had > 0 ? had + (had == 1 ? " container" : " containers") : "").append(had > 0 && was > 0 ? " and " : "").append(was > 0 ? was + (was == 1 ? " minecart" : " minecarts") : "").append(had + was == 1 ? " had its already" : " had theirs already");
        return sb.toString();
    }

    /** What did not get in, with the reasons. {@code lack}: why an item could not be had (null: just not there). */
    public GapList gaps(IntFunction<String> itemName, IntFunction<String> lack) {
        GapList l = new GapList();
        for (Box b : boxes) if (!b.gone) for (Slot s : b.slots) l.add(b.why != null ? b.why : b.fillerMissing() ? NO_FILLER : b.done ? shortOf(s.item, lack) : NOT_TRIED, s.item == ItemInfo.NONE ? "filler" : itemName.apply(s.item), s.missing());
        for (Cart c : carts) if (!c.gone && !(c.done && c.why == null)) l.add(LACK.equals(c.why) ? shortOf(c.item, lack) : c.why != null ? c.why : NOT_TRIED, itemName.apply(c.item), 1);
        return l;
    }
    static final String NOT_TRIED = "not got to";

    /** What can't be had, with the reasons: {@code lack} from {@link #share}. */
    public static GapList lacking(Map<Integer, Integer> lack, IntFunction<String> itemName, IntFunction<String> why) {
        GapList l = new GapList();
        lack.forEach((it, n) -> l.add(shortOf(it, why), itemName.apply(it), n));
        return l;
    }

    /** Why there is none of an item. A bucket of something is told apart: the empty one alone is no help. */
    public static String shortOf(int item, IntFunction<String> why) {
        if (item == ItemInfo.byName("water_bucket") || item == ItemInfo.byName("lava_bucket") || item == ItemInfo.byName("powder_snow_bucket")) return BUCKET;
        String w = why == null ? null : why.apply(item);
        return w != null ? w : LACK;
    }
    /** Why a filter is left empty. */
    public static final String NO_FILLER = "for an item filter: no cheap item fits as its filler, all of them can pass through the build or can't be had";
    static final String BUCKET = "to go into the build's containers: the bot can't fill a bucket at a source yet, put full ones in your inventory or a supply container";
    /** (also {@link Cart#why}) */
    public static final String LACK = "to go into the build's containers or on its rails: none left with you or in your supply containers";
}
