package mcb.bot;

import static mcb.build.FillPalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mcb.build.Fill;
import mcb.build.FillPalette;
import mcb.build.FillPalette.Plan;
import mcb.build.ItemInfo;
import mcb.build.LeftOutTest;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.Target;
import mcb.game.Client;
import mcb.game.Hit;
import mcb.game.SlotClick;
import mcb.game.Stack;
import mcb.game.Vec3;
import mcb.schem.Schem;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The filling against a made-up world with chests, dispensers and hoppers whose slots work as the game's (the real menus: mcbc.FillMenusTest). */
class FillerTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); FillPalette.tables(); }
    @AfterAll static void restore() { FillPalette.restore(); LeftOutTest.restore(); }

    static final Stack NO = new Stack(SimplePalette.I_AIR, 0);

    /** The build stands at (0, 0, 0), all of its containers empty; a chest of supplies at (0, 0, 9). */
    static final class Room implements Filler.Hands {
        final Schem s;
        final Site site;
        final Fill fill;
        final Map<List<Integer>, Stack[]> boxes = new HashMap<>();
        final Stack[] inv = new Stack[36], chest = new Stack[27];
        final Set<Stack> named = Collections.newSetFromMap(new IdentityHashMap<>());
        final List<int[]> carts = new ArrayList<>();
        final List<Site.Stock> stock = new ArrayList<>();
        final Set<List<Integer>> walled = new HashSet<>(), locked = new HashSet<>();
        final List<List<Integer>> opened = new ArrayList<>();
        final ArrayDeque<int[]> clicks = new ArrayDeque<>();
        Stack cursor = NO;
        List<Integer> open;
        Hit forced;
        boolean use, shut;
        int selected, ticks, dieAt = Integer.MAX_VALUE, surveys;
        /** What the world does by itself every tick. */
        Runnable live = () -> { };

        Room(Plan p) {
            s = p.schem();
            fill = new Fill(s, new Target(s));
            Arrays.fill(inv, NO); Arrays.fill(chest, NO);
            site = new Site(new Target(s), 0, 0, 0, Map.of());
            for (Fill.Box b : fill.boxes) boxes.put(List.of(b.x, b.y, b.z), empty(b.size()));
            boxes.put(List.of(0, 0, 9), chest);
        }
        static Stack[] empty(int n) { Stack[] a = new Stack[n]; Arrays.fill(a, NO); return a; }
        Stack[] at(int x) { return boxes.get(List.of(x, 0, 0)); }
        boolean supplied = true;
        @Override public boolean supplied() { return supplied; }
        void run() { new Filler(client(), this, fill, site, t -> { }).run(); }
        void stocked() { survey(); surveys = 0; }

        @Override public boolean reach(int x, int y, int z) { return !walled.contains(List.of(x, y, z)); }
        @Override public boolean holdSlot(int slot) { selected = slot; return !inv[slot].isEmpty(); }
        @Override public List<Site.Stock> stock() { return stock; }
        @Override public boolean mine(int item) { return false; }
        @Override public void start() { }
        @Override public void finish() { }
        @Override public void survey() {
            surveys++;
            stock.clear();
            for (int i = 0; i < 27; i++) if (!chest[i].isEmpty()) stock.add(new Site.Stock(chest[i].getItem(), chest[i].getCount(), 0, 0, 9, i));
            if (stock.isEmpty()) stock.add(new Site.Stock(ItemInfo.AIR, 0, 0, 0, 9, 0));
        }
        @Override public void tick() {
            if (++ticks >= dieAt) throw new Body.OutOfTime();
            assertTrue(ticks < 20_000, "it does not end");
            if (use) {
                use = false;
                List<Integer> at = List.of(forced.x, forced.y, forced.z);
                int state = s.get(forced.x, forced.y, Math.min(forced.z, s.sz - 1));
                if (boxes.containsKey(at) && !locked.contains(at)) { open = at; opened.add(at); }
                else if (Fill.rail(Fill.block(state)) && ItemInfo.name(inv[selected].getItem()).endsWith("minecart")) {
                    carts.add(new int[] {forced.x, forced.y, forced.z, inv[selected].getItem()});
                    inv[selected] = NO;
                }
            }
            if (shut && open != null) { shut = false; close(); }
            else if (!clicks.isEmpty()) click(clicks.poll());
            live.run();
        }
        void close() {
            open = null; clicks.clear();
            for (int i = 0; i < 36 && !cursor.isEmpty(); i++) if (inv[i].isEmpty()) { inv[i] = cursor; cursor = NO; }
        }
        /** As AbstractContainerMenu.doClick does for PICKUP: left takes, puts or swaps all, right one of it. */
        void click(int[] k) {
            Stack in = slot(k[0]);
            boolean same = in.getItem() == cursor.getItem() && named.contains(in) == named.contains(cursor);
            if (cursor.isEmpty()) { set(k[0], NO); cursor = in; }
            else if (in.isEmpty() || same) {
                int n = Math.min(k[1] == 1 ? 1 : cursor.getCount(), cursor.getMaxStackSize() - (in.isEmpty() ? 0 : in.getCount()));
                if (n == cursor.getCount() && in.isEmpty()) { set(k[0], cursor); cursor = NO; }
                else { set(k[0], new Stack(cursor.getItem(), n + (in.isEmpty() ? 0 : in.getCount()))); cursor = n == cursor.getCount() ? NO : new Stack(cursor.getItem(), cursor.getCount() - n); }
            } else { set(k[0], cursor); cursor = in; }
        }
        Stack slot(int i) { int n = boxes.get(open).length; return i < n ? boxes.get(open)[i] : inv[i < n + 27 ? i - n + 9 : i - n - 27]; }
        void set(int i, Stack s) { int n = boxes.get(open).length; if (i < n) boxes.get(open)[i] = s; else inv[i < n + 27 ? i - n + 9 : i - n - 27] = s; }

        Client client() {
            return (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] {Client.class}, (p, m, a) -> switch (m.getName()) {
                case "x", "z" -> 0.5;
                case "y" -> 0.0;
                case "eye" -> new Vec3(0.5, 1.62, 0.5);
                case "blockAt" -> (int) a[2] == 9 ? SimplePalette.CHEST : s.get((int) a[0], (int) a[1], (int) a[2]);
                case "selectedSlot" -> selected;
                case "inventorySlot" -> inv[(int) a[0]];
                case "containerOpen", "screenOpen" -> open != null;
                case "menuSize" -> open == null ? 46 : boxes.get(open).length + 36;
                case "menuSlot" -> slot((int) a[0]);
                case "plain" -> !named.contains(slot((int) a[0]));
                case "plainInventory" -> !named.contains(inv[(int) a[0]]);
                case "cursor" -> cursor;
                case "queuedSlotClicks" -> clicks.size();
                case "clickSlot" -> { assertEquals(SlotClick.PICKUP, a[2]); clicks.add(new int[] {(int) a[0], (int) a[1]}); yield null; }
                case "forceHit" -> { forced = (Hit) a[0]; yield null; }
                case "clickUse" -> { use = true; yield null; }
                case "closeScreen" -> { close(); yield null; }
                case "carts" -> carts.stream().flatMapToInt(Arrays::stream).toArray();
                default -> m.isDefault() ? java.lang.reflect.InvocationHandler.invokeDefault(p, m, a) : m.getReturnType() == boolean.class ? (Object) false : null;
            });
        }
        int has(int item) { int n = 0; for (Stack s : inv) if (!s.isEmpty() && s.getItem() == item) n += s.getCount(); return n; }
        String not() { return String.valueOf(fill.gaps(ItemInfo::name, i -> null).text()); }
    }

    static List<String> in(Stack[] box) { List<String> l = new ArrayList<>(); for (int i = 0; i < box.length; i++) if (!box[i].isEmpty()) l.add(i + ":" + box[i]); return l; }

    @Test void exactlyTheWantedItemsGoIntoTheWantedSlots() {
        Room r = new Room(new Plan(3, 1, 1).put(0, 0, 0, DISPENSER, "0 5 arrow", "2 60 arrow", "8 1 water_bucket").put(2, 0, 0, DROPPER_EAST, "4 1 gold_ingot"));
        r.inv[3] = new Stack(ARROW, 64); r.inv[20] = new Stack(ARROW, 40); r.inv[8] = new Stack(WATER_BUCKET, 1); r.inv[9] = new Stack(GOLD, 9);
        r.run();
        assertEquals(List.of("0:5 arrow", "2:60 arrow", "8:1 water_bucket"), in(r.at(0)));
        assertEquals(List.of("4:1 gold_ingot"), in(r.at(2)));
        assertEquals(104 - 65, r.has(ARROW));
        assertEquals(8, r.has(GOLD));
        assertEquals("67 items put into 2 containers", r.fill.done());
        assertEquals("null", r.not());
    }

    @Test void fetchesFromTheSuppliesAndPutsNothingIntoThem() {
        Room r = new Room(new Plan(3, 1, 1).put(0, 0, 0, DISPENSER, "0 10 arrow").put(2, 0, 0, DISPENSER, "0 64 arrow"));
        r.chest[5] = new Stack(ARROW, 64); r.chest[6] = new Stack(ARROW, 64); r.inv[0] = new Stack(GOLD, 3);
        r.stocked();
        r.run();
        assertEquals(List.of("0:10 arrow"), in(r.at(0)));
        assertEquals(List.of("0:64 arrow"), in(r.at(2)));
        assertEquals(128 - 74, Arrays.stream(r.chest).filter(s -> s.getItem() == ARROW).mapToInt(Stack::getCount).sum());
        assertEquals(0, Arrays.stream(r.chest).filter(s -> s.getItem() == GOLD).count());
        assertEquals(1, r.opened.stream().filter(p -> p.equals(List.of(0, 0, 9))).count(), "one trip for both");
        assertEquals(0, r.surveys, "it knew where they were");
    }

    /** With little room it goes as often as it must; with none it says so and puts nothing away. */
    @Test void aFullInventory() {
        Room r = new Room(new Plan(1, 1, 1).put(0, 0, 0, DISPENSER, "0 1 water_bucket", "1 1 water_bucket", "2 1 water_bucket", "3 1 water_bucket", "4 1 water_bucket"));
        for (int i = 0; i < 5; i++) r.chest[i] = new Stack(WATER_BUCKET, 1);
        Arrays.fill(r.inv, new Stack(GOLD, 64));
        r.inv[7] = NO;
        r.stocked();
        r.run();
        assertEquals(5, in(r.at(0)).size(), r.not());

        r = new Room(new Plan(1, 1, 1).put(0, 0, 0, DISPENSER, "0 1 water_bucket"));
        r.chest[0] = new Stack(WATER_BUCKET, 1);
        Arrays.fill(r.inv, new Stack(GOLD, 64));
        r.stocked();
        r.run();
        assertEquals(List.of(), in(r.at(0)));
        assertEquals(36 * 64, r.has(GOLD));
        assertTrue(r.not().contains(Filler.FULL), r.not());
    }

    @Test void whatCantBeReachedOrDoesNotOpenIsNamedAndTheRestIsDone() {
        Room r = new Room(new Plan(5, 1, 1).put(0, 0, 0, DISPENSER, "0 1 arrow").put(2, 0, 0, DISPENSER, "0 2 arrow").put(4, 0, 0, DISPENSER, "0 3 arrow"));
        r.inv[0] = new Stack(ARROW, 64);
        r.walled.add(List.of(0, 0, 0)); r.locked.add(List.of(2, 0, 0));
        r.run();
        assertEquals(List.of("0:3 arrow"), in(r.at(4)));
        assertTrue(r.not().contains("1 arrow (" + Filler.NO_WAY + ")") && r.not().contains("2 arrow (" + Filler.SHUT + ")"), r.not());
        assertEquals(61, r.has(ARROW));
    }

    /** Another screen than the block's own (a supply chest's, here a chest where the dispenser was) gets nothing. */
    @Test void nothingGoesIntoAnotherScreen() {
        Room r = new Room(new Plan(1, 1, 1).put(0, 0, 0, DISPENSER, "0 1 arrow"));
        r.inv[0] = new Stack(ARROW, 64);
        r.boxes.put(List.of(0, 0, 0), Room.empty(27));
        r.run();
        assertEquals(List.of(), in(r.at(0)));
        assertTrue(r.not().contains(Filler.OTHER), r.not());
    }

    /** A dispenser that is pulsed all the time shoots what goes in: it is filled once. */
    @Test void whatIsTakenAwayWhileFillingIsNotPutInAgain() {
        Room r = new Room(new Plan(1, 1, 1).put(0, 0, 0, DISPENSER, "0 20 arrow", "1 20 arrow"));
        r.inv[0] = new Stack(ARROW, 64);
        r.live = () -> { Stack[] b = r.at(0); for (int i = 0; i < 9; i++) if (!b[i].isEmpty()) { b[i] = b[i].getCount() == 1 ? NO : new Stack(b[i].getItem(), b[i].getCount() - 1); break; } };
        r.run();
        assertTrue(r.has(ARROW) >= 24, r.has(ARROW) + " left of 64");
        assertEquals(1, r.opened.size());
    }

    /** ... also when it takes several trips. */
    @Test void whatIsTakenAwayBetweenTwoTripsIsNotPutInAgain() {
        Room r = new Room(new Plan(1, 1, 1).put(0, 0, 0, DISPENSER, "0 1 water_bucket", "1 1 water_bucket", "2 1 water_bucket"));
        for (int i = 0; i < 20; i++) r.chest[i] = new Stack(WATER_BUCKET, 1);
        Arrays.fill(r.inv, new Stack(GOLD, 64));
        r.inv[7] = NO;
        r.stocked();
        r.live = () -> { if (!List.of(0, 0, 0).equals(r.open)) Arrays.fill(r.at(0), NO); };
        r.run();
        assertEquals(17, in(r.chest).size());
        assertEquals(3, r.fill.boxes.get(0).put());
    }

    /** What is in there already counts, what does not belong there is left alone; an earlier filling may be half done. */
    @Test void onlyWhatIsMissingGoesIn() {
        Room r = new Room(new Plan(1, 1, 1).put(0, 0, 0, DISPENSER, "0 20 arrow", "1 20 arrow", "2 5 arrow"));
        r.inv[0] = new Stack(ARROW, 64);
        r.at(0)[0] = new Stack(ARROW, 15); r.at(0)[1] = new Stack(GOLD, 1); r.at(0)[2] = new Stack(ARROW, 9);
        r.fill.boxes.get(0).old = true;
        r.run();
        assertEquals(List.of("0:20 arrow", "1:1 gold_ingot", "2:9 arrow"), in(r.at(0)));
        assertTrue(r.not().contains("20 arrow (" + Filler.TAKEN + ")"), r.not());
    }

    /** The player's own named or enchanted item of the kind stays with the player. */
    @Test void onlyPlainItemsAreUsed() {
        Room r = new Room(new Plan(1, 1, 1).put(0, 0, 0, DISPENSER, "0 2 arrow"));
        r.named.add(r.inv[0] = new Stack(ARROW, 7));
        r.inv[1] = new Stack(ARROW, 1);
        r.run();
        assertEquals(List.of("0:1 arrow"), in(r.at(0)));
        assertEquals(7, r.has(ARROW));
    }

    @Test void thePlayerShutsTheScreen() {
        Room r = new Room(new Plan(1, 1, 1).put(0, 0, 0, DISPENSER, "0 20 arrow", "1 20 arrow"));
        r.inv[0] = new Stack(ARROW, 64);
        r.live = () -> { if (r.ticks == 12) r.shut = true; };
        r.run();
        assertEquals(List.of("0:20 arrow", "1:20 arrow"), in(r.at(0)));
        assertEquals(24, r.has(ARROW));
    }

    /** After a death another filler goes on with the same Fill: what is in stays in, and nothing goes in twice. */
    @Test void afterADeathItGoesOnWhereItWas() {
        Room r = new Room(new Plan(5, 1, 1).put(0, 0, 0, DISPENSER, "0 20 arrow").put(2, 0, 0, DISPENSER, "0 20 arrow").put(4, 0, 0, RAIL).cart(4, 0, 0, "minecart"));
        r.inv[0] = new Stack(ARROW, 64); r.inv[1] = new Stack(MINECART, 1);
        r.dieAt = 40;
        r.run();
        r.dieAt = Integer.MAX_VALUE;
        r.close();
        assertTrue(r.has(ARROW) < 44 && r.has(ARROW) > 24, "died at the second one: " + r.has(ARROW));
        assertEquals(64 - r.has(ARROW), r.fill.boxes.stream().mapToInt(Fill.Box::put).sum(), "it knows what is in");
        for (Fill.Box b : r.fill.boxes) b.old = true;
        r.run();
        assertEquals(List.of("0:20 arrow"), in(r.at(0)));
        assertEquals(List.of("0:20 arrow"), in(r.at(2)));
        assertEquals(1, r.carts.size());
        assertEquals("null", r.not());
    }

    /** Two hoppers that point at each other pass on what the first one got while the second one is filled: each gets its own all the same. */
    @Test void aClockThatStartsWhileItIsFilledGetsAllOfItAndNoMore() {
        Room r = new Room(new Plan(3, 1, 1).put(0, 0, 0, HOPPER_EAST, "0 3 arrow", "1 2 arrow").put(1, 0, 0, HOPPER_WEST, "0 4 arrow").comparator(2, 0, 0, "west"));
        r.inv[0] = new Stack(ARROW, 64);
        r.live = () -> { if (r.ticks % 8 == 0) pass(r.at(0), r.at(1)); };   // (the second one is locked, as in most such clocks)
        r.run();
        assertEquals(9, total(r.at(0)) + total(r.at(1)));
        assertEquals(55, r.has(ARROW));
    }
    static void pass(Stack[] a, Stack[] b) {
        for (int i = 0; i < 5; i++) if (!a[i].isEmpty()) {
            Stack s = a[i];
            for (int k = 0; k < 5; k++) if (b[k].isEmpty() || b[k].getItem() == s.getItem() && b[k].getCount() < 64) {
                b[k] = new Stack(s.getItem(), (b[k].isEmpty() ? 0 : b[k].getCount()) + 1);
                a[i] = s.getCount() == 1 ? NO : new Stack(s.getItem(), s.getCount() - 1);
                return;
            }
        }
    }
    static int total(Stack[] b) { return Arrays.stream(b).filter(s -> !s.isEmpty()).mapToInt(Stack::getCount).sum(); }

    /** The same build a second time: the clock's items lie in the other hopper by now, and a second load would double its time. */
    @Test void aClockThatRunsAlreadyIsLeftAsItIs() {
        Room r = new Room(new Plan(3, 1, 1).put(0, 0, 0, HOPPER_EAST, "0 3 arrow").put(1, 0, 0, HOPPER_WEST, "0 1 arrow").comparator(2, 0, 0, "west"));
        r.inv[0] = new Stack(ARROW, 64);
        r.at(1)[0] = new Stack(ARROW, 4);
        for (Fill.Box b : r.fill.boxes) b.old = true;
        r.run();
        assertEquals(64, r.has(ARROW));
        assertTrue(r.not().contains(Filler.RUNNING), r.not());
    }

    @Test void aFilterGetsACheapFillerOrStaysEmpty() {
        Room r = new Room(FillPalette.filter(new Plan(3, 1, 1), 0, "stick!"));
        r.inv[0] = new Stack(GOLD, 64); r.inv[1] = new Stack(BUTTON, 64);
        r.run();
        assertEquals(List.of("0:41 gold_ingot", "1:1 oak_button", "2:1 oak_button", "3:1 oak_button", "4:1 oak_button"), in(r.at(0)));

        r = new Room(FillPalette.filter(new Plan(3, 1, 1), 0, "stick!"));
        r.inv[0] = new Stack(GOLD, 64); r.inv[1] = new Stack(BUTTON, 3);
        r.run();
        assertEquals(List.of(), in(r.at(0)));
        assertTrue(r.not().contains(Filler.WHOLE), r.not());

        // an earlier build chose another filler: it stays, only the gold is made up
        r = new Room(FillPalette.filter(new Plan(3, 1, 1), 0, "stick!"));
        r.inv[0] = new Stack(GOLD, 64);
        r.at(0)[0] = new Stack(GOLD, 20);
        for (int i = 1; i < 5; i++) r.at(0)[i] = new Stack(SPRUCE_BUTTON, 1);
        r.fill.boxes.get(0).old = true;
        r.run();
        assertEquals(List.of("0:41 gold_ingot", "1:1 spruce_button", "2:1 spruce_button", "3:1 spruce_button", "4:1 spruce_button"), in(r.at(0)));
        assertEquals("null", r.not());
    }

    /** Two filters, seven of the substitute that was gathered: one is filled (it went back to the oak button, of which there is none). */
    @Test void oneFillerTooFewLeavesOneFilterEmptyNotAll() {
        Room r = new Room(FillPalette.filter(FillPalette.filter(new Plan(8, 1, 1), 0, "stick!"), 4, "stick!"));
        r.inv[0] = new Stack(GOLD, 64); r.inv[1] = new Stack(GOLD, 64); r.inv[2] = new Stack(SPRUCE_BUTTON, 7);
        r.run();
        assertEquals(1, (in(r.at(0)).size() == 5 ? 1 : 0) + (in(r.at(4)).size() == 5 ? 1 : 0), in(r.at(0)) + " " + in(r.at(4)));
    }

    @Test void cartsGoOnLastAndNoneTwice() {
        Plan p = new Plan(6, 1, 1).put(0, 0, 0, RAIL).put(1, 0, 0, RAIL).put(2, 0, 0, RAIL).put(3, 0, 0, LIVE_RAIL).put(5, 0, 0, DISPENSER, "0 1 arrow")
            .cart(0, 0, 0, "minecart").cart(1, 0, 0, "minecart").cart(2, 0, 0, "minecart").cart(3, 0, 0, "tnt_minecart");
        Room r = new Room(p);
        r.carts.add(new int[] {4, 0, 0, MINECART});   // (one is there and has rolled off its rail)
        r.chest[0] = new Stack(MINECART, 1); r.chest[1] = new Stack(TNT_CART, 1); r.chest[2] = new Stack(ARROW, 1); r.inv[0] = new Stack(MINECART, 1);
        r.stocked();
        r.live = () -> { if (r.carts.size() > 1) assertFalse(r.at(5)[0].isEmpty(), "carts before the dispenser"); };
        r.run();
        assertEquals(3, r.carts.size(), r.not());
        assertTrue(r.not().contains("1 tnt_minecart (" + Filler.SET_OFF + ")"), r.not());
        assertFalse(r.not().contains("1 minecart"), r.not());
        assertTrue(r.fill.done().endsWith("2 minecarts put on their rails; 1 minecart had its already"), r.fill.done());
    }

    /** The player's own named cart lies first, and in the hand: the plain one goes on the rail. */
    @Test void aNamedCartIsNotPutDown() {
        Room r = new Room(new Plan(1, 1, 1).put(0, 0, 0, RAIL).cart(0, 0, 0, "minecart"));
        Stack own = r.inv[0] = new Stack(MINECART, 1);
        r.named.add(own);
        r.inv[20] = new Stack(MINECART, 1);
        r.run();
        assertEquals(1, r.carts.size(), r.not());
        assertTrue(r.inv[0] == own, "the named one is still there");
        assertTrue(r.inv[20].isEmpty());
    }

    /** The cart put down before the death counts for its own rail, not for the other one. */
    @Test void theSecondCartAfterADeath() {
        Room r = new Room(new Plan(3, 1, 1).put(0, 0, 0, RAIL).put(2, 0, 0, RAIL).cart(0, 0, 0, "minecart").cart(2, 0, 0, "minecart"));
        r.inv[0] = r.inv[1] = new Stack(MINECART, 1);
        r.live = () -> { if (r.carts.size() == 1 && r.fill.carts.get(0).done) throw new Body.OutOfTime(); };
        r.run();
        assertEquals(1, r.carts.size());
        r.live = () -> { };
        r.run();
        assertEquals(2, r.carts.size());
        assertEquals("0 items put into 0 containers, 2 minecarts put on their rails", r.fill.done());
    }

    /** What the build put back into the supplies on its way is found again. */
    @Test void readsTheSuppliesAgainWhenItIsShort() {
        Room r = new Room(new Plan(1, 1, 1).put(0, 0, 0, DISPENSER, "0 10 arrow"));
        r.stocked();
        r.chest[5] = new Stack(ARROW, 64);
        r.run();
        assertEquals(1, r.surveys);
        assertEquals(List.of("0:10 arrow"), in(r.at(0)));
    }

    /** Without a supply container the stock holds only the stand-in for the start cell: it is not to be clicked. */
    @Test void noSupplyContainerNoSurvey() {
        Room r = new Room(new Plan(1, 1, 1).put(0, 0, 0, DISPENSER, "0 5 arrow"));
        r.supplied = false;
        r.stock.add(new Site.Stock(mcb.build.ItemInfo.AIR, 0, 0, 0, 9, 0));
        r.inv[0] = new Stack(ARROW, 2);
        r.run();
        assertEquals(0, r.surveys);
    }

    @Test void namedCarriedItemsDoNotStopTheFetch() {
        Room r = new Room(new Plan(1, 1, 1).put(0, 0, 0, DISPENSER, "0 5 arrow"));
        r.named.add(r.inv[0] = new Stack(ARROW, 7));
        r.chest[0] = new Stack(ARROW, 64);
        r.stocked(); r.run();
        assertEquals("[0:5 arrow]", in(r.at(0)).toString(), r.not());
    }

    @Test void namedFillersLeaveNoHalfFilter() {
        Room r = new Room(FillPalette.filter(new Plan(3, 1, 1), 0, "stick!"));
        r.inv[0] = new Stack(GOLD, 64);
        r.named.add(r.inv[1] = new Stack(BUTTON, 4));
        r.run();
        int n = in(r.at(0)).size();
        assertTrue(n == 0 || n == 5, "whole or nothing: " + in(r.at(0)) + " / " + r.not());
    }

    /** Given up for lack of items, then a death: the run after it tries again. */
    @Test void shortBeforeADeathIsTriedAgain() {
        Room r = new Room(new Plan(3, 1, 1).put(0, 0, 0, DISPENSER, "0 20 arrow").put(2, 0, 0, DISPENSER, "0 20 arrow"));
        r.inv[0] = new Stack(ARROW, 20);
        r.run();
        r.inv[1] = new Stack(ARROW, 64);
        for (Fill.Box b : r.fill.boxes) b.old = true;
        r.run();
        assertEquals("[0:20 arrow] [0:20 arrow]", in(r.at(0)) + " " + in(r.at(2)), r.not());
    }

    /** A clock of 2 x {@code half} hoppers built earlier, its items at the moment in one of them. */
    private Room clock(int half) {
        int south = spare("hopper[enabled=true,facing=south]"), north = spare("hopper[enabled=true,facing=north]");
        Plan p = new Plan(half, 1, 2);
        for (int x = 0; x < half; x++) {
            if (x == 0) p.put(0, 0, 0, HOPPER_EAST, "0 3 arrow"); else p.put(x, 0, 0, x == half - 1 ? south : HOPPER_EAST);
            p.put(x, 0, 1, x == 0 ? north : HOPPER_WEST);
        }
        Room r = new Room(p);
        r.inv[0] = new Stack(ARROW, 64);
        int at = half - 4;
        r.boxes.put(java.util.List.of(at, 0, 0), Room.empty(5));
        r.at(at)[0] = new Stack(ARROW, 3);
        for (Fill.Box b : r.fill.boxes) b.old = true;
        return r;
    }
    /** A state id nothing else uses, named as given. */
    private static int spare(String name) {
        for (int i = 1; ; i++) {
            if (name.equals(mcb.build.StateInfo.name(i))) return i;
            if (mcb.build.StateInfo.name(i) == null || java.util.List.of(DISPENSER, DROPPER_EAST, HOPPER_EAST, HOPPER_WEST, HOPPER_DOWN, RAIL, LIVE_RAIL, SimplePalette.CHEST, 0).contains(i)
                    || mcb.build.StateInfo.name(i).startsWith("hopper[enabled=true,facing=south")) continue;
            mcb.build.StateInfo.name[i] = name;
            return i;
        }
    }

    @Test void aRunningClockOf18IsNotLoadedAgain() {
        Room r = clock(9);
        r.run();
        assertEquals(64, r.has(ARROW), r.not());
    }

    @Test void aClockWithAHopperThatDoesNotOpenIsNotLoaded() {
        Room r = clock(4);   // (its items are in hopper 0 0 0)
        List<Integer> holder = java.util.List.of(0, 0, 1);
        r.boxes.put(holder, r.at(0).clone());
        Arrays.fill(r.at(0), NO);
        r.locked.add(holder);
        r.run();
        assertEquals(64, r.has(ARROW), r.not());
    }
}
