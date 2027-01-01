package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.game.SlotClick;
import mcb.game.Stack;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Trips to registered containers ({@link Supplies}), on a flat world the bot really walks on: ground top at y 2, a build of
 *  one stone at (0, 2, 0) and chests where a test puts them. */
class SupplyTripTest {
    private static final Map<String, Integer> DEFAULTS = new java.util.HashMap<>();
    @BeforeAll static void tables() {
        SimplePalette.install();
        DEFAULTS.putAll(StateInfo.defaults);
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);   // (the palette has two of them: moss and dirt)
    }
    @AfterAll static void untables() { StateInfo.defaults.keySet().retainAll(DEFAULTS.keySet()); }

    /** The flat world with chests: a use-click opens the one the bot stands at. */
    static final class Chests extends WaterCellTest.World {
        final Map<Long, Stack[]> at = new LinkedHashMap<>();   // by stand
        final Map<Long, Integer> visits = new java.util.HashMap<>();
        Stack[] open;
        int[] lying = new int[0];
        Chests() { super(1, (char) SimplePalette.STONE, 0.5, 2, 6.5); }
        long here() { return key((int) Math.floor(x), (int) Math.floor(y + 0.01), (int) Math.floor(z)); }
        @Override public void clickUse() { open = at.get(here()); if (open != null) visits.merge(here(), 1, Integer::sum); else super.clickUse(); }
        @Override public boolean containerOpen() { return open != null; }
        @Override public boolean screenOpen() { return open != null; }
        @Override public void closeScreen() { open = null; }
        @Override public int menuSize() { return open == null ? 0 : 63; }
        private int inv(int menu) { return menu >= 54 ? menu - 54 : menu - 27 + 9; }
        @Override public Stack menuSlot(int s) { return s < 27 ? open[s] : slots[inv(s)]; }
        @Override public void clickSlot(int slot, int button, SlotClick type) {
            if (type != SlotClick.QUICK_MOVE || open == null) { super.clickSlot(slot, button, type); return; }
            Stack[] from = slot < 27 ? open : slots, to = slot < 27 ? slots : open;
            int f = slot < 27 ? slot : inv(slot), left = from[f].getCount(), it = from[f].getItem();
            for (int pass = 0; pass < 2; pass++) for (int k = 0; k < to.length && left > 0; k++) {
                if (pass == 0 ? to[k].isEmpty() || to[k].getItem() != it : !to[k].isEmpty()) continue;
                int had = to[k].isEmpty() ? 0 : to[k].getCount(), n = Math.min(left, 64 - had);
                if (n > 0) { to[k] = new Stack(it, had + n); left -= n; }
            }
            from[f] = left == 0 ? new Stack(SimplePalette.I_AIR, 0) : new Stack(it, left);
        }
        @Override public int[] lyingItems(double r) { return lying; }
        boolean edge;   // (the item lies on the edge of a block: within reach from the cells beside it)
        private int dug;
        private boolean attack;
        @Override public void holdAttack(boolean held) { attack = held; }
        @Override public boolean isBreaking() { return attack; }
        /** ... and three ticks of digging take a loose block away, which drops nothing; a lying item is picked up by standing on it. */
        @Override public void tick() {
            var h = attack ? lastHit() : null;
            if (h == null || blockAt(h.x, h.y, h.z) != SimplePalette.MOSS) dug = 0;
            else if (++dug == 3) { setBlock(h.x, h.y, h.z, 0); dug = 0; }
            super.tick();
            if (lying.length > 0 && (here() == key(lying[0], lying[1], lying[2]) || edge && (int) Math.floor(y + 0.01) == lying[1] && Math.abs(Math.floor(x) - lying[0]) <= 1 && Math.abs(Math.floor(z) - lying[2]) <= 1)) { put(30, lying[3], lying[4]); lying = new int[0]; }
        }
    }

    final Chests c = new Chests();
    Builder b;
    final java.util.List<Site.Stock> stock = new java.util.ArrayList<>();

    /** A chest at (x, 2, z), opened from the cell south of it, holding (item, count) pairs; read already. */
    void chest(int x, int z, int... items) {
        c.set.put(WaterCellTest.World.key(x, 2, z), SimplePalette.CHEST);
        Stack[] in = new Stack[27];
        java.util.Arrays.fill(in, new Stack(SimplePalette.I_AIR, 0));
        for (int k = 0; k < items.length; k += 2) {
            in[k / 2] = new Stack(items[k], items[k + 1]);
            Site.Stock s = new Site.Stock(items[k], items[k + 1], x, 2, z, k / 2);
            s.ax = x; s.ay = 2; s.az = z + 1; s.px = x + 0.5; s.py = 2.45; s.pz = z + 0.5;
            stock.add(s);
        }
        c.at.put(WaterCellTest.World.key(x, 2, z + 1), in);
    }
    int visits(int x, int z) { return c.visits.getOrDefault(WaterCellTest.World.key(x, 2, z + 1), 0); }

    /** Bedrock all round the chest at (x, 2, z) and the cell it is opened from: no stand in reach of it left outside. */
    void shutIn(int x, int z) {
        for (int dx = -5; dx <= 5; dx++) for (int dz = -5; dz <= 5; dz++) for (int y = 1; y <= 8; y++) {
            boolean inside = dx == 0 && (dz == 0 || dz == 1) && y >= 2 && y <= 4;
            if (!inside) c.set.put(WaterCellTest.World.key(x + dx, y, z + dz), SimplePalette.BEDROCK);
        }
    }

    /** The builder as mcbc.Job makes it, once the chests are there. */
    Builder builder() { return builder(Map.of()); }   // (nothing carried: the first loose kind, moss)
    Builder builder(Map<Integer, Integer> have) {
        char[] ids = {(char) SimplePalette.STONE};
        Target t = new Target(new mcb.schem.Schem(1, 1, 1, ids));
        Grid g = new Grid(0, 2, 0, 1, 1, 1, t.ids, 12, 12, 12, 12, SimplePalette.STONE);
        for (int y = g.y0; y < g.y0 + g.ny; y++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) g.set(x, y, z, c.blockAt(x, y, z));
        Site site = new Site(t, 0, 2, 0, have);
        site.looseStates = java.util.Arrays.stream(site.looseStates).distinct().toArray();
        site.stock.addAll(stock);
        b = new Builder(c, g, site, new WaterCellTest.Rulebook(c), Rules.client(48));
        return b;
    }

    @Test void aChestItCannotGetToDoesNotKeepItFromTheOther() {
        chest(-8, 0, SimplePalette.I_STONE, 64, SimplePalette.I_MOSS, 64);
        chest(8, 0, SimplePalette.I_STONE, 64, SimplePalette.I_MOSS, 64);
        shutIn(-8, 0);
        builder().mustFetch = SimplePalette.I_STONE;
        b.restock(2);
        assertEquals(1, visits(8, 0));
        assertEquals(64, c.count(SimplePalette.I_STONE));
        assertEquals(64, c.count(SimplePalette.I_MOSS));
        assertFalse(b.stranded);
    }

    /** What the player carried for itself stays in the bag, however full it is; what the build brought along beyond that may go. */
    @Test void thePlayersOwnThingsDoNotGoIntoTheChest() {
        int dirt = SimplePalette.I_CHEST;   // (anything the build does not use)
        for (int k = 0; k < 30; k++) c.slots[k] = new Stack(dirt, 64);
        chest(8, 0, SimplePalette.I_STONE, 64, SimplePalette.I_MOSS, 64);
        builder().mustFetch = SimplePalette.I_STONE;
        b.theirs.putAll(b.ownNow(Map.of(SimplePalette.I_STONE, 1)));
        assertEquals(Map.of(dirt, 30 * 64), b.theirs);
        assertEquals(6, b.roomToWork(Map.of(SimplePalette.I_STONE, 1)));
        c.slots[30] = new Stack(dirt, 64);   // (picked up at work)
        b.restock(2);
        assertEquals(64, c.count(SimplePalette.I_STONE));
        assertEquals(30 * 64, c.count(dirt));
    }

    /** Of the dirt (a temporary block) one stack stays, for the bot's farm; the rest and the other temporary blocks may go. */
    @Test void someOfThePlayersDirtStays() {
        int dirt = SimplePalette.I_DIRT;
        for (int k = 0; k < 35; k++) c.slots[k] = new Stack(SimplePalette.I_CHEST, 64);
        c.slots[35] = new Stack(dirt, 32);
        chest(8, 0, SimplePalette.I_STONE, 64);
        builder().mustFetch = SimplePalette.I_STONE;
        assertTrue(b.isLoose(dirt));
        b.theirs.putAll(b.ownNow(Map.of()));
        assertEquals(32, b.theirs.get(dirt));
        assertEquals(0, b.roomToWork(Map.of()));
        b.restock(2);
        assertEquals(32, c.count(dirt));
        for (int k = 30; k < 35; k++) c.slots[k] = new Stack(dirt, 64);
        b.theirs.clear();
        b.theirs.putAll(b.ownNow(Map.of()));
        assertEquals(32, b.theirs.get(dirt));
        assertEquals(5, b.roomToWork(Map.of()));
        b.restock(2);
        assertEquals(64, c.count(SimplePalette.I_STONE));
        assertTrue(c.count(dirt) >= 32);
    }

    /** A bag full of them: nothing goes, nothing comes. Without the record (the harness) room is made as ever. */
    @Test void aBagFullOfThePlayersOwnThingsStaysAsItIs() {
        for (int k = 0; k < 36; k++) c.slots[k] = new Stack(SimplePalette.I_CHEST, 64);
        chest(8, 0, SimplePalette.I_STONE, 64);
        builder().mustFetch = SimplePalette.I_STONE;
        b.theirs.putAll(b.ownNow(Map.of()));
        assertEquals(0, b.roomToWork(Map.of()));
        b.restock(2);
        assertEquals(36 * 64, c.count(SimplePalette.I_CHEST));
        b.theirs.clear();
        b.restock(2);
        assertEquals(64, c.count(SimplePalette.I_STONE));
    }

    /** The block in hand is only where there is no way to: cut off, as with one chest - not "out of stock". */
    @Test void whatOnlyTheShutChestHoldsLeavesItStranded() {
        chest(-8, 0, SimplePalette.I_STONE, 64);
        chest(8, 0, SimplePalette.I_MOSS, 64);
        shutIn(-8, 0);
        builder().mustFetch = SimplePalette.I_STONE;
        b.restock(2);
        assertEquals(64, c.count(SimplePalette.I_MOSS));
        assertTrue(b.stranded);
    }

    @Test void noChestToGetToIsStranded() {
        chest(-8, 0, SimplePalette.I_STONE, 64);
        chest(8, 0, SimplePalette.I_STONE, 64);
        shutIn(-8, 0);
        shutIn(8, 0);
        builder().mustFetch = SimplePalette.I_STONE;
        b.restock(2);
        assertEquals(0, c.count(SimplePalette.I_STONE));
        assertTrue(b.stranded);
    }

    /** Many chests behind one wall: a trip tries a few and gives up; the next ones begin with those not tried yet, and what is
     *  found open is gone to first from then on. */
    @Test void aRowOfShutChestsIsNotTriedInOneTrip() {
        for (int x = -12; x <= -3; x++) for (int z = -12; z <= 12; z++) for (int y = 1; y <= 8; y++) c.set.put(WaterCellTest.World.key(x, y, z), SimplePalette.BEDROCK);
        for (int k = 0; k < 6; k++) {
            int z = -8 + 3 * k;
            chest(-9, z, SimplePalette.I_STONE, 64);
            for (int y = 2; y <= 4; y++) c.set.put(WaterCellTest.World.key(-9, y, z + 1), 0);
        }
        chest(8, 0, SimplePalette.I_STONE, 64, SimplePalette.I_STONE, 64);
        builder().mustFetch = SimplePalette.I_STONE;
        b.restock(2);
        assertTrue(b.stranded);
        assertEquals(0, visits(8, 0));
        b.tick();
        b.restock(2);
        assertFalse(b.stranded);
        assertEquals(64, c.count(SimplePalette.I_STONE));
        for (int i = 0; i < 36; i++) if (c.inventorySlot(i).getItem() == SimplePalette.I_STONE) c.put(i, SimplePalette.I_STONE, 0);
        b.restock(2);
        assertFalse(b.stranded);
        assertEquals(2, visits(8, 0));
        assertEquals(64, c.count(SimplePalette.I_STONE));
    }

    /** The kind in use is nearly gone and the rest of it shut in, a stack of another kind is carried: cut off, or every way up
     *  that needs more of it sets out on this trip again. */
    @Test void theRestOfTheKindInUseShutInLeavesItStranded() {
        chest(-8, 0, SimplePalette.I_MOSS, 64);
        chest(8, 0, SimplePalette.I_STONE, 64);
        shutIn(-8, 0);
        c.put(0, SimplePalette.I_MOSS, 3); c.put(1, SimplePalette.I_DIRT, 64);
        builder(Map.of(SimplePalette.I_MOSS, 3)).mustFetch = SimplePalette.I_STONE;
        assertEquals(SimplePalette.I_MOSS, b.scaffoldItem);
        b.restock(2);
        assertEquals(64, c.count(SimplePalette.I_STONE));
        assertTrue(b.stranded);
    }

    /** A chest found shut in uses up the waiting for a while, not the look for another stand at the next chest. */
    @Test void aFailureAtOneChestDoesNotStopTheLookRoundTheNext() {
        chest(-8, 0, SimplePalette.I_STONE, 64);
        chest(8, 0, SimplePalette.I_STONE, 64);
        shutIn(-8, 0);
        Site.Stock shut = stock.get(0), next = stock.get(1);
        next.az = 0; next.ax = 8; next.ay = 1;   // (its registered stand is no place to stand: inside the ground)
        builder();
        assertEquals(-1, b.recoverAccess(shut, false));
        long t = b.ticks;
        assertEquals(1, b.recoverAccess(next, false));
        assertTrue(b.ticks - t < Supplies.SUPPLY_WAIT, "walked there, no waits");
        assertTrue(Math.abs(b.cx() - 8) <= 4 && Math.abs(b.cz()) <= 4 && next.ay == 2, "at a stand in reach of the chest");
    }

    /** The failed one itself is left alone for a while, and a failure without waits does not count as a full one. */
    @Test void theSecondShutChestCostsNoWaits() {
        chest(-8, 0, SimplePalette.I_STONE, 64);
        chest(8, 0, SimplePalette.I_STONE, 64);
        shutIn(-8, 0);
        shutIn(8, 0);
        builder();
        assertEquals(-1, b.recoverAccess(stock.get(0), false));
        long t = b.ticks, full = b.supplyFailTick;
        assertEquals(-1, b.recoverAccess(stock.get(1), false));
        assertEquals(-1, b.recoverAccess(stock.get(0), false));
        assertTrue(b.ticks - t < Supplies.SUPPLY_WAIT, "no waits");
        assertEquals(full, b.supplyFailTick);
    }

    /** After a death the site's loose kind is a guess (here dirt); the chest holds another. What was picked up on foot stays carried. */
    @Test void theClimbToTheDropsTakesTheLooseBlocksThereAre() {
        chest(8, 0, SimplePalette.I_MOSS, 64);
        for (int y = 2; y <= 6; y++) c.set.put(WaterCellTest.World.key(-6, y, 0), SimplePalette.BEDROCK);
        c.lying = new int[] {-6, 7, 0, SimplePalette.I_GLASS, 3};
        c.put(0, SimplePalette.I_LANTERN, 5);   // (stands for food)
        builder(Map.of(SimplePalette.I_DIRT, 1));
        assertEquals(SimplePalette.I_DIRT, b.scaffoldItem);
        assertEquals(3, b.pickUpAroundClimbing(-6, 7, 0, 8, 6000));
        assertEquals(3, c.count(SimplePalette.I_GLASS));
        assertEquals(5, c.count(SimplePalette.I_LANTERN));
        assertEquals(SimplePalette.I_MOSS, b.scaffoldItem);
        assertTrue(b.keep.isEmpty());
    }

    /** An item on the edge of the wall belongs to the cell over nothing beside it: taken from the wall's top. */
    @Test void anItemOnAnEdgeIsTakenFromBesideIt() {
        for (int x = -8; x <= -6; x++) for (int y = 2; y <= 6; y++) for (int z = -1; z <= 1; z++) c.set.put(WaterCellTest.World.key(x, y, z), SimplePalette.BEDROCK);
        c.x = -7.5; c.y = 7; c.z = 0.5;
        c.edge = true;
        c.lying = new int[] {-5, 7, 0, SimplePalette.I_GLASS, 3};
        builder(Map.of(SimplePalette.I_DIRT, 1));
        assertEquals(3, b.pickUpAround(-7, 7, 0, 8, 2000));
    }

    /** The chest holds scaffolding too, the bot none of it: it goes up on the loose blocks it fetched. */
    @Test void theClimbToTheDropsNeedsNoScaffolding() {
        chest(8, 0, SimplePalette.I_MOSS, 64, SimplePalette.I_SCAFFOLDING, 64);
        for (int y = 2; y <= 6; y++) c.set.put(WaterCellTest.World.key(-6, y, 0), SimplePalette.BEDROCK);
        c.lying = new int[] {-6, 7, 0, SimplePalette.I_GLASS, 3};
        builder(Map.of(SimplePalette.I_DIRT, 1));
        assertEquals(3, b.pickUpAroundClimbing(-6, 7, 0, 8, 6000));
        assertFalse(b.towersOff);
    }

    /** The kind in use is all but gone: the rest of the load is the other kind. */
    @Test void aLoadOfTwoKinds() {
        chest(8, 0, SimplePalette.I_MOSS, 64, SimplePalette.I_DIRT, 1);
        c.lying = new int[] {0, 60, 0, SimplePalette.I_GLASS, 1};
        builder(Map.of(SimplePalette.I_DIRT, 1));
        b.pickUpAroundClimbing(0, 60, 0, 4, 200);
        assertEquals(64, c.count(SimplePalette.I_MOSS));   // (a whole stack)
        assertEquals(1, c.count(SimplePalette.I_DIRT));
    }

    /** The bot on a floor three up, 13 wide and 3 deep, a loose block lying at x: where does it stand after undoPick, a stream across the floor at {@code stream}. */
    private int undoPickAt(int x, int stream) {
        for (int k = -6; k <= 6; k++) for (int z = 5; z <= 7; z++) {
            c.set.put(WaterCellTest.World.key(k, 4, z), SimplePalette.STONE);
            if (k == stream) c.set.put(WaterCellTest.World.key(k, 5, z), SimplePalette.WATER_FLOW);
        }
        c.y = 5;
        c.lying = new int[] {x, 5, 6, SimplePalette.I_MOSS, 1};
        builder().undoPick();
        return b.cx();
    }
    @Test void aDropOnTheFloorIsFetched() {
        assertEquals(5, undoPickAt(5, -5));
        assertEquals(1, c.count(SimplePalette.I_MOSS));
    }
    @Test void aDropBesideRunningWaterIsLeft() { assertEquals(0, undoPickAt(3, 4)); }
    @Test void aDropBeyondRunningWaterIsLeft() { assertEquals(0, undoPickAt(5, 2)); }
}
