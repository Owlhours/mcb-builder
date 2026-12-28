package mcb.bot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import mcb.build.Fill;
import mcb.build.ItemInfo;
import mcb.build.Site;
import mcb.game.Client;
import mcb.game.Stack;
import mcb.schem.Contents.Kind;

/**
 * The phase after the last block (the client mod): puts the wanted items into the build's dispensers, droppers
 * and hoppers and the minecarts on their rails, in {@link Fill}'s order. It walks to each, opens it, looks at what is in
 * it, puts in what is missing and closes it; what it does not carry it fetches from the supply containers first, as much
 * as there is room for.
 *
 * <p>What it never does: put anything into a screen that is not the block's own (so never into a supply container), take
 * anything out of the build's containers, or go on at one container for ever. Redstone may be running: what it put in may
 * be gone at the next look (a dispenser pulsed, a hopper passing on). So what counts is what it put in, not what lies there
 * afterwards, and nothing is topped up. A container is opened again only if the last time got something in, or its screen was
 * shut by the player (at most {@link #TRIES} times).
 */
public final class Filler {
    /** What it needs of the body ({@link Builder}); apart, so that it can be tested without one. */
    interface Hands {
        /** Walks to where the block at (x, y, z) of the world is in reach; false: there is no way. */
        boolean reach(int x, int y, int z);
        /** Makes the hand hold what lies in this slot (0..35) of the inventory. */
        boolean holdSlot(int slot);
        void tick();
        /** The supply containers' contents, as last read (it is kept up to date here). */
        List<Site.Stock> stock();
        /** Reads the supply containers again. */
        void survey();
        /** There is at least one supply container. Without one nothing is surveyed: the stock then only holds a stand-in cell. */
        boolean supplied();
        /** The item is the player's own and not to be used. */
        boolean mine(int item);
        /** Before anything else. */
        void start();
        /** All done: takes down what was put up on the way. */
        void finish();
    }

    static final int TRIES = 3;
    static final String NO_WAY = "the bot can't get near enough", SHUT = "does not open", OTHER = "another screen opened", GONE = "its block is not there",
        TAKEN = "something else lies in its slot", CLOSED = "its screen shut again and again", WHOLE = "an item filter gets one of each filler and what it sorts, or nothing",
        RUNNING = "a clock with something in it already: left as it is", FULL = "no free slot in your inventory to fetch it with",
        SET_OFF = "the rail is switched on, a cart with TNT would go off there", NOT_PLACED = "the cart did not go on its rail";

    private final Client c;
    private final Hands h;
    private final Fill fill;
    private final Site site;
    private final Consumer<String> say;
    /** Items that could not be had as a filler: none is waited for. */
    private final java.util.function.IntPredicate cannot;
    private final SlotMove moves;
    /** The slots the open screen must have to be the one that was asked for. */
    private int screen;
    /** Supply containers that could not be got at. */
    private final java.util.Set<Long> shut = new java.util.HashSet<>();

    Filler(Client c, Hands h, Fill fill, Site site, Consumer<String> say) { this(c, h, fill, site, say, i -> false); }
    Filler(Client c, Hands h, Fill fill, Site site, Consumer<String> say, java.util.function.IntPredicate cannot) {
        this.cannot = cannot;
        this.c = c; this.h = h; this.fill = fill; this.site = site; this.say = say;
        moves = new SlotMove(c, () -> c.containerOpen() && c.menuSize() == screen, h::tick);
    }

    /** With the builder that has just built it. {@code say}: what it is doing, for the status line. */
    public Filler(Builder b, Fill fill, Site site, Consumer<String> say) { this(b.c, new FillHands(b), fill, site, say); }
    /** @param cannot what could not be had when the fillers were chosen (the bill's own list) */
    public Filler(Builder b, Fill fill, Site site, Consumer<String> say, java.util.function.IntPredicate cannot) { this(b.c, new FillHands(b), fill, site, say, cannot); }

    /** Goes through all of it. After a death in the middle (the thread is given up then) another filler with the same {@link Fill} goes on. */
    public void run() {
        if (fill.isEmpty()) return;
        fill.lookAgain();
        fillers();
        h.start();
        try {
            // (what is wanted here may have gone into the supply containers on the way, as what the build had no more use for)
            Map<Integer, Integer> have = have();
            if (h.supplied() && fill.need().entrySet().stream().anyMatch(e -> have.getOrDefault(e.getKey(), 0) < e.getValue())) h.survey();
            fillers();
            int n = 0;
            for (Fill.Box b; (b = fill.next(c.x() - site.ox, c.y() - site.oy, c.z() - site.oz)) != null; ) {
                say.accept("filling the build's containers: " + Math.min(++n, fill.boxes.size()) + " of " + fill.boxes.size());
                box(b);
            }
            carts();
            h.finish();
        } catch (Body.OutOfTime e) { /* died: what is not done stays open */ }
    }

    // ---------------------------------------------------------------- what there is

    /** How many of the plain item are carried and may be used. */
    private int carried(int item) {
        if (h.mine(item)) return 0;
        int n = 0;
        for (int i = 0; i < 36; i++) { Stack s = c.inventorySlot(i); if (!s.isEmpty() && s.getItem() == item && c.plainInventory(i)) n += s.getCount(); }
        return n;
    }

    /** What there is for the contents: carried and stored. */
    private Map<Integer, Integer> have() {
        Map<Integer, Integer> have = new HashMap<>();
        for (int i = 0; i < 36; i++) { Stack s = c.inventorySlot(i); if (!s.isEmpty() && !h.mine(s.getItem()) && c.plainInventory(i)) have.merge(s.getItem(), s.getCount(), Integer::sum); }
        for (Site.Stock s : h.stock()) if (s.count > 0 && !shut.contains(key(s))) have.merge(s.item, s.count, Integer::sum);
        return have;
    }
    /** What the build left over may do for the item filters. */
    private void fillers() { Map<Integer, Integer> have = have(); fill.fillers(it -> have.getOrDefault(it, 0), cannot); }
    /** Shares it out among all that is still open. */
    private void share() { fill.share(have()); }

    private static long key(Site.Stock s) { return mcb.game.Pos.pack(s.chestX, s.chestY, s.chestZ); }

    /** What to bring from the supply containers: item -> how many beyond those carried, as far as the free slots go. */
    private final class Load {
        final Map<Integer, Integer> asked = new HashMap<>(), get = new LinkedHashMap<>();
        int free;
        Load() { for (int i = 0; i < 36; i++) if (c.inventorySlot(i).isEmpty()) free++; }
        void add(int item, int n) {
            if (n <= 0) return;
            int max = ItemInfo.maxStack(item), was = get.getOrDefault(item, 0), want = asked.merge(item, n, Integer::sum) - carried(item);
            if (want <= was) return;
            int slots = Math.min(free, stacks(want, max) - stacks(was, max));
            free -= slots;
            want = Math.min(want, (stacks(was, max) + slots) * max);
            if (want > was) get.put(item, want);
        }
        private int stacks(int n, int max) { return (n + max - 1) / max; }
    }

    /** Fetches what this one gets and is not carried, and while there is room more for those that come next. */
    private void fetch(Fill.Job now) {
        Load l = new Load();
        if (now instanceof Fill.Box b) for (Fill.Slot s : b.slots) l.add(s.item, s.share);
        if (now instanceof Fill.Cart k) l.add(k.item, 1);
        if (l.get.isEmpty()) return;
        l.free--;   // (one stays free: what a hopper takes in while it is filled can end up on the cursor)
        for (Fill.Box b : fill.boxes) if (b.open() && b != now) for (Fill.Slot s : b.slots) l.add(s.item, s.share);
        for (Fill.Cart k : fill.carts) if (k.open() && k.share && k != now) l.add(k.item, 1);
        Map<Long, Site.Stock> boxes = new LinkedHashMap<>();
        for (Site.Stock s : h.stock()) if (s.count > 0 && l.get.containsKey(s.item)) boxes.putIfAbsent(key(s), s);
        for (Site.Stock s : boxes.values()) {
            if (l.get.isEmpty()) break;
            if (!shut.contains(key(s))) takeFrom(s, l.get);
        }
    }

    private void takeFrom(Site.Stock first, Map<Integer, Integer> load) {
        int x = first.chestX, y = first.chestY, z = first.chestZ;
        if (!h.reach(x, y, z) || !open(x, y, z)) { shut.add(key(first)); return; }
        screen = c.menuSize();
        int own = moves.own();
        for (int slot = 0; slot < own && c.containerOpen(); slot++) {
            Stack s = c.menuSlot(slot);
            Integer k = s.isEmpty() || !c.plain(slot) ? null : load.get(s.getItem());
            if (k == null) continue;
            int got = moves.take(slot, k);
            if (got >= k) load.remove(s.getItem()); else load.put(s.getItem(), k - got);
        }
        if (c.containerOpen()) {
            // what is in it now, for the next trip: only what may be taken
            List<Site.Stock> now = new ArrayList<>();
            for (int slot = 0; slot < own; slot++) {
                Stack s = c.menuSlot(slot);
                if (!s.isEmpty() && c.plain(slot)) now.add(stock(first, s.getItem(), s.getCount(), slot));
            }
            if (now.isEmpty()) now.add(stock(first, ItemInfo.AIR, 0, 0));
            long k = key(first);
            // (in place: the first entry of the list is the builder's anchor)
            int at = 0;
            while (key(h.stock().get(at)) != k) at++;
            h.stock().removeIf(s -> key(s) == k);
            h.stock().addAll(Math.min(at, h.stock().size()), now);
        }
        close();
    }
    private static Site.Stock stock(Site.Stock like, int item, int n, int slot) {
        Site.Stock s = new Site.Stock(item, n, like.chestX, like.chestY, like.chestZ, slot);
        s.setAccess(like);
        return s;
    }

    // ---------------------------------------------------------------- containers

    private void box(Fill.Box b) {
        boolean filter = b.kind == Kind.HOPPER_FILTER;
        String whole = b.fillerMissing() ? Fill.NO_FILLER : filter ? WHOLE : null;   // (why it gets nothing at all)
        share();
        if (b.share() == 0 && !b.old) { end(b, whole); return; }   // (built just now, so it is empty, and there is nothing for it)
        fetch(b);
        if (filter && !b.old && !each(b)) { end(b, room() ? whole : FULL); return; }
        if (!b.ring.isEmpty() && fill.ringOf(b).stream().allMatch(o -> o.put() == 0) && runs(b)) return;
        if (!visit(b.x, b.y, b.z, b.block(), b.size(), b)) return;
        // (in a ring what lies here now may have come from another hopper of it: there only what was put in counts)
        for (Fill.Slot s : b.slots) s.look(b.ring.isEmpty() && holds(b, s) ? c.menuSlot(s.slot).getCount() : 0);
        share();
        if (filter && !each(b)) { close(); end(b, whole); return; }
        int before = b.put();
        boolean taken = false;
        for (Fill.Slot s : b.slots) {
            if (s.share == 0) continue;
            if (!c.menuSlot(s.slot).isEmpty() && !holds(b, s)) { taken = true; continue; }
            give(s);
            if (!moves.open()) break;
        }
        boolean stayed = moves.open();
        close();
        if (b.missing() == 0) { end(b, null); return; }
        if (!stayed) { if (++b.tries >= TRIES) end(b, CLOSED); return; }   // (the player shut it: once more)
        if (taken) { end(b, TAKEN); return; }
        // more of it in the supplies than one load?
        share();
        if (b.share() == 0) end(b, null);
        else if (b.put() == before) end(b, room() ? null : FULL);
    }

    /** What lies in the slot is what goes there. (In a filler's slot that is anything of its stack size but what is sorted: an earlier build may
     *  have chosen another.) */
    private boolean holds(Fill.Box b, Fill.Slot s) {
        Stack in = c.menuSlot(s.slot);
        if (in.isEmpty()) return false;
        return in.getItem() == s.item && c.plain(s.slot) || s.filler > 0 && in.getItem() != b.sorts() && in.getMaxStackSize() == s.filler;
    }

    /** Nothing more to do at this one. {@code why}: what stood in the way, null for only a lack of items. */
    private static void end(Fill.Box b, String why) { b.why = b.missing() == 0 ? null : why; b.done = true; }

    /** Each slot of a filter that is empty can get one from what is carried. */
    private boolean each(Fill.Box b) {
        if (b.fillerMissing()) return false;
        Map<Integer, Integer> ones = new HashMap<>();
        for (Fill.Slot s : b.slots) if (s.missing() == s.want) ones.merge(s.item, 1, Integer::sum);
        return ones.entrySet().stream().allMatch(e -> carried(e.getKey()) >= e.getValue());
    }

    private boolean room() { for (int i = 0; i < 36; i++) if (c.inventorySlot(i).isEmpty()) return true; return false; }

    /** Puts a slot's share in, stack by stack. */
    private void give(Fill.Slot s) {
        int left = Math.min(s.share, s.missing());
        for (int round = 0; round < 36 && left > 0; round++) {
            int from = -1;
            for (int slot = moves.own(); slot < c.menuSize() && from < 0; slot++) {
                Stack in = c.menuSlot(slot);
                if (!in.isEmpty() && in.getItem() == s.item && c.plain(slot)) from = slot;
            }
            if (from < 0) return;
            int n;
            try { moves.move(from, s.slot, left); } finally { s.add(n = moves.moved()); }   // (also when the player dies in the middle)
            if (n <= 0) return;
            left -= n;
            if (!moves.open()) return;
        }
    }

    /**
     * Whether a ring of hoppers holds something already, before the bot has put anything in: an earlier build filled it, and
     * its items may lie in any of its hoppers by now, so another load would make another clock of it. Each is looked into (unless
     * all were built just now).
     */
    private boolean runs(Fill.Box b) {
        if (b.ring.stream().noneMatch(r -> old(r))) return false;
        String unseen = null;
        for (int[] r : b.ring) {
            String block = Fill.block(c.blockAt(site.ox + r[0], site.oy + r[1], site.oz + r[2]));
            int size = block.equals("dropper") ? 9 : 5;
            // (one that can't be looked into may be the one that holds the clock's items: then the clock is not loaded)
            if (!visit(r[0], r[1], r[2], block, size, null)) { unseen = notSeen; continue; }
            int n = 0;
            for (int slot = 0; slot < size; slot++) n += c.menuSlot(slot).isEmpty() ? 0 : c.menuSlot(slot).getCount();
            close();
            if (n == 0) continue;
            for (Fill.Box o : fill.ringOf(b)) end(o, RUNNING);
            return true;
        }
        if (unseen != null) { for (Fill.Box o : fill.ringOf(b)) end(o, unseen); return true; }
        for (Fill.Box o : fill.ringOf(b)) for (Fill.Slot s : o.slots) s.look(0);   // (whatever an earlier build put in is gone)
        return false;
    }
    /** (the ring's hoppers without anything of their own to get are not in the fill: taken as old when any that is has been) */
    private boolean old(int[] cell) {
        for (Fill.Box o : fill.boxes) if (o.x == cell[0] && o.y == cell[1] && o.z == cell[2]) return o.old;
        return false;
    }

    /** Why the last {@link #visit} that failed did. */
    private String notSeen;

    /** Gets to the block in a cell of the build and opens it; if that fails, says why on the job (null: it does not matter). */
    private boolean visit(int cx, int cy, int cz, String block, int size, Fill.Job j) {
        int x = site.ox + cx, y = site.oy + cy, z = site.oz + cz;
        String why = !Fill.block(c.blockAt(x, y, z)).equals(block) ? GONE : !h.reach(x, y, z) ? NO_WAY : !open(x, y, z) ? SHUT : null;
        if (why == null) {
            if (c.menuSize() == size + 36) { screen = size + 36; return true; }
            close();
            why = OTHER;
        }
        notSeen = why;
        if (j != null) { j.why = why; j.done = true; }
        return false;
    }

    /** A right click on the block, and its screen with its contents is there. */
    private boolean open(int x, int y, int z) {
        for (int again = 0; again < 2; again++) {
            click(x, y, z);
            for (int w = 0; w < 40 && !c.containerOpen() && c.waitingForServer(w); w++) h.tick();
            if (!c.containerOpen()) continue;
            for (int w = 0; w < 5; w++) h.tick();
            if (c.containerOpen()) return true;
        }
        close();
        return false;
    }

    /** On the block itself, as the supply containers are clicked (MCB_CHESTDIRECT): the server asks only whether it is in reach. */
    private void click(int x, int y, int z) {
        c.releaseKeys();
        mcb.game.Vec3 e = c.eye();
        c.forceHit(Supplies.directHit(x, y, z, e.x, e.y, e.z));
        c.clickUse();
        h.tick();
    }

    private void close() {
        for (int w = 0; w < 20 && (c.containerOpen() || c.screenOpen()); w++) { c.closeScreen(); h.tick(); }
    }

    // ---------------------------------------------------------------- minecarts

    private void carts() {
        if (fill.carts.isEmpty()) return;
        // Carts that are there already (this build was run before, or the bot died): one that rolled off counts for its rail all the same,
        // or a second run would put a second one down. Those the bot put down itself are among them.
        int[] there = c.carts(site.ox - 1, site.oy - 1, site.oz - 1, site.ox + site.target.sx, site.oy + site.target.sy, site.oz + site.target.sz);
        Map<Integer, Integer> spare = new HashMap<>();
        for (int k = 0; k + 3 < there.length; k += 4) spare.merge(there[k + 3], 1, Integer::sum);
        for (Fill.Cart k : fill.carts) if (k.done && k.why == null && !k.was) spare.merge(k.item, -1, Integer::sum);
        for (Fill.Cart k : fill.carts) {
            if (!k.open()) continue;
            k.was = spare.getOrDefault(k.item, 0) > 0;
            if (k.was) { k.done = true; spare.merge(k.item, -1, Integer::sum); }
        }
        int n = 0;
        for (Fill.Cart k; (k = fill.nextCart(c.x() - site.ox, c.y() - site.oy, c.z() - site.oz)) != null; ) {
            say.accept("putting minecarts on their rails: " + Math.min(++n, fill.carts.size()) + " of " + fill.carts.size());
            k.tries++;
            k.why = cart(k);
            k.done = k.why == null || k.tries >= 2 || !k.why.equals(NOT_PLACED);
        }
    }

    /** Where a plain one of the item is carried: the hand, else the first slot; -1: nowhere. */
    private int plainSlot(int item) {
        for (int i = -1; i < 36; i++) {
            int at = i < 0 ? c.selectedSlot() : i;
            Stack s = c.inventorySlot(at);
            if (!s.isEmpty() && s.getItem() == item && c.plainInventory(at)) return at;
        }
        return -1;
    }

    /** Puts one down; null, or why not. */
    private String cart(Fill.Cart k) {
        share();
        if (!k.share) return Fill.LACK;
        fetch(k);
        if (carried(k.item) == 0) return room() ? Fill.LACK : FULL;
        int x = site.ox + k.x, y = site.oy + k.y, z = site.oz + k.z;
        if (!h.reach(x, y, z)) return NO_WAY;
        int rail = c.blockAt(x, y, z);
        if (!Fill.rail(Fill.block(rail))) return GONE;
        if (ItemInfo.name(k.item).equals("tnt_minecart") && Fill.block(rail).equals("activator_rail") && "true".equals(Fill.property(rail, "powered"))) return SET_OFF;
        int slot = plainSlot(k.item);
        if (slot < 0 || !h.holdSlot(slot)) return NOT_PLACED;   // (by the slot: one with a name of the player's own is the same item)
        h.tick();   // (the hand holds it from now on)
        int before = c.count(k.item);
        click(x, y, z);
        for (int w = 0; w < 40 && c.count(k.item) >= before && c.waitingForServer(w); w++) h.tick();
        for (int w = 0; w < 5; w++) h.tick();   // (a server that refuses gives it back)
        return c.count(k.item) < before ? null : NOT_PLACED;
    }
}
