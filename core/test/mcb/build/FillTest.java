package mcb.build;

import static mcb.build.FillPalette.*;
import static mcb.build.SimplePalette.STONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import mcb.build.FillPalette.Plan;
import mcb.schem.Schem;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The bill, the order and the sharing out of what goes into a build's containers. */
class FillTest {
    @BeforeAll static void tables() { FillPalette.tables(); }
    @AfterAll static void restore() { FillPalette.restore(); }

    static final IntUnaryOperator NONE = i -> 0;
    static List<Integer> shares(Fill.Box b) { return b.slots.stream().map(s -> s.share).toList(); }
    static int filler(Fill f) { return f.boxes.get(0).slots.get(0).item; }

    @Test void theBillIsWhatIsStillMissingAndNothingForLeftOutCells() {
        Plan p = new Plan(4, 1, 1).put(0, 0, 0, DISPENSER, "0 64 arrow", "3 1 water_bucket").put(1, 0, 0, DISPENSER, "0 5 arrow").put(2, 0, 0, RAIL).cart(2, 0, 0, "minecart");
        Schem s = p.schem();
        Target t = new Target(s);
        Fill f = new Fill(s, t);
        assertEquals(Map.of(ARROW, 69, WATER_BUCKET, 1, MINECART, 1), f.need());
        f.boxes.get(0).slots.get(0).add(60);
        assertEquals(9, f.need().get(ARROW));
        java.util.BitSet gone = new java.util.BitSet();
        gone.set(1); gone.set(2);
        f.on(t.without(gone));
        assertEquals(Map.of(ARROW, 4, WATER_BUCKET, 1), f.need(), "the second dispenser and the rail are left out");
        f.on(t);
        assertEquals(9, f.need().get(ARROW));
    }

    /** The box moves under the file's cells when the readers crop it. */
    @Test void cellsAreTheCroppedBuilds() {
        Schem s = new Plan(5, 3, 1).put(3, 2, 0, DISPENSER, "0 5 arrow").schem();
        for (Schem c : List.of(s.cropped(), s.cropped().keepingHeight())) {
            Fill f = new Fill(c, new Target(c));
            assertEquals(1, f.boxes.size());
            assertEquals(DISPENSER, c.get(f.boxes.get(0).x, f.boxes.get(0).y, f.boxes.get(0).z));
        }
    }

    @Test void everySlotGetsOneBeforeAnyGetsASecond() {
        Fill f = new Plan(3, 1, 1).put(0, 0, 0, DISPENSER, "0 9 arrow", "1 9 arrow").put(2, 0, 0, DISPENSER, "4 9 arrow").fill();
        assertEquals(Map.of(ARROW, 22), f.share(Map.of(ARROW, 5)));
        assertEquals(List.of(3, 1), shares(f.boxes.get(0)));
        assertEquals(List.of(1), shares(f.boxes.get(1)));
        assertEquals(Map.of(), f.share(Map.of(ARROW, 27)));
    }

    /** A filter with an empty slot takes in the first thing that comes along; with less of the sorted item it only fills up later. */
    @Test void aFilterGetsEachOfItsSlotsOrNothing() {
        Fill f = FillPalette.filter(new Plan(5, 1, 1), 0, "stick").put(3, 0, 0, DISPENSER, "0 2 gold_ingot").fill();
        f.fillers(i -> i == STICK ? 4 : 0, i -> false);
        assertEquals(Map.of(GOLD, 41), f.share(Map.of(STICK, 4, GOLD, 2)), "one each");
        assertEquals(List.of(1, 1, 1, 1, 1), shares(f.boxes.get(0)));
        assertEquals(List.of(1), shares(f.boxes.get(1)));
        f.share(Map.of(STICK, 3, GOLD, 43));
        assertEquals(0, f.boxes.get(0).share(), "three fillers for four slots");
        assertEquals(List.of(2), shares(f.boxes.get(1)));
        assertEquals(Map.of(STICK, 1), f.share(Map.of(STICK, 3, GOLD, 43)), "only the filler is short, the gold is there");
    }

    /** Dispensers, filters, other hoppers, clocks; and the rest of a clock before anything else once it is begun. */
    @Test void theOrderStartsNothingHalfFilled() {
        Plan p = new Plan(12, 1, 1)
            .put(0, 0, 0, HOPPER_EAST, "0 5 arrow").put(1, 0, 0, HOPPER_WEST, "0 5 arrow").comparator(2, 0, 0, "west")   // (a clock, and nearest)
            .put(3, 0, 0, HOPPER_DOWN, "0 5 arrow").comparator(4, 0, 0, "west")
            .put(11, 0, 0, DISPENSER, "0 1 arrow");
        FillPalette.filter(p, 6, "stick");
        Fill f = p.fill();
        List<Integer> order = new ArrayList<>();
        for (Fill.Box b; (b = f.next(0, 0, 0)) != null; b.done = true) order.add(b.x);
        assertEquals(List.of(11, 6, 3, 0, 1), order);
        assertEquals(List.of(1, 1, 1, 1, 41), f.boxes.stream().filter(b -> b.x == 6).findFirst().orElseThrow().slots.stream().map(s -> s.want).toList(), "a filter's fillers first");
    }

    @Test void aClockIsFinishedBeforeTheNextIsBegun() {
        Fill f = new Plan(8, 1, 1).put(0, 0, 0, HOPPER_EAST, "0 5 arrow").put(1, 0, 0, HOPPER_WEST, "0 5 arrow").put(3, 0, 0, HOPPER_EAST, "0 5 arrow").put(4, 0, 0, HOPPER_WEST, "0 5 arrow").fill();
        assertEquals(0, f.next(0, 0, 0).x);
        f.boxes.get(0).done = true;
        assertEquals(1, f.next(3.5, 0, 0).x, "the bot stands by the other one");
    }

    /** What lies in one hopper of a ring gets into the next by itself; a hopper that only points on is no ring. */
    @Test void ringsAreFoundInTheBuild() {
        Target t = new Target(new Plan(6, 2, 1).put(0, 1, 0, HOPPER_EAST).put(1, 1, 0, HOPPER_DOWN).put(1, 0, 0, HOPPER_WEST).put(3, 0, 0, DROPPER_EAST).put(4, 0, 0, HOPPER_WEST).schem());
        assertEquals(0, Fill.ring(t, 0, 1, 0).size());
        assertEquals(2, Fill.ring(t, 3, 0, 0).size(), "dropper and hopper");
    }

    @Test void whatAnEarlierBuildPutInIsNotOnTheBillAgain() {
        Plan p = new Plan(5, 1, 1).put(0, 0, 0, DISPENSER, "0 64 arrow").put(1, 0, 0, DISPENSER, "0 8 arrow").put(2, 0, 0, RAIL).cart(2, 0, 0, "minecart");
        Fill was = p.fill(), now = p.fill();
        was.boxes.get(0).slots.get(0).add(60); was.boxes.get(1).slots.get(0).add(8); was.carts.get(0).done = true;
        now.known(was, (x, y, z) -> x != 1);
        assertEquals(Map.of(ARROW, 4 + 8), now.need(), "the second one has been broken since");
        now.lookAgain();
        assertEquals(72, now.need().get(ARROW), "and when it comes to it they are looked into");
    }

    @Test void theEndSaysWhatWentInAndWhatDidNot() {
        Fill f = new Plan(7, 1, 1).put(0, 0, 0, DISPENSER, "0 64 arrow").put(1, 0, 0, DISPENSER, "0 2 arrow", "1 1 water_bucket").put(2, 0, 0, RAIL).put(3, 0, 0, RAIL).cart(2, 0, 0, "minecart").cart(3, 0, 0, "minecart").fill();
        Fill.Box a = f.boxes.get(0), b = f.boxes.get(1);
        a.slots.get(0).add(64); a.done = true;
        b.slots.get(0).look(2); b.done = true;
        f.carts.get(0).done = true;
        f.carts.get(1).why = "the bot can't get near enough"; f.carts.get(1).done = true;
        assertEquals("64 items put into 1 container, 1 minecart put on its rail", f.done());
        String not = f.gaps(ItemInfo::name, i -> null).text();
        assertTrue(not.contains("1 water_bucket (to go into the build's containers: the bot can't fill a bucket at a source yet"), not);
        assertTrue(not.contains("1 minecart (the bot can't get near enough)"), not);
        assertFalse(not.contains("arrow"), not);
        assertNull(new Plan(1, 1, 1).put(0, 0, 0, STONE).fill().done());
    }

    // ---------------------------------------------------------------- the filters' fillers

    @Test void theFilesFillersFirstIfThePlayerHasThem() {
        Fill f = FillPalette.filter(new Plan(3, 1, 1), 0, "stick").fill();
        f.fillers(i -> i == STICK ? 4 : 64, i -> false);
        assertEquals(STICK, filler(f));
        f.fillers(i -> i == STICK ? 3 : 0, i -> false);
        assertEquals(BUTTON, filler(f), "too few of them: a cheap one for all four");
        assertEquals(Map.of(GOLD, 41, BUTTON, 4), f.need());
        assertEquals(java.util.Set.of(BUTTON), f.chosen());
        assertEquals(GOLD, f.boxes.get(0).slots.get(4).item, "what it sorts stays");
    }

    @Test void renamedFillersBecomePlainOnes() {
        Fill f = FillPalette.filter(new Plan(3, 1, 1), 0, "stick!").fill();
        f.fillers(NONE, i -> false);
        assertEquals(BUTTON, filler(f));
        assertTrue(f.left.isEmpty(), String.valueOf(f.left.text()));
    }

    /** One of an item that stacks to 16 counts four times one that stacks to 64. */
    @Test void aFillerHasTheStackSizeOfTheOneItReplaces() {
        Fill f = FillPalette.filter(new Plan(3, 1, 1), 0, "oak_sign!").fill();
        f.fillers(NONE, i -> false);
        assertEquals(ItemInfo.NONE, filler(f), "the oak sign lies in a hopper here, and nothing else stacks to 16");
        assertEquals(Map.of(), f.need(), "then nothing is asked for it");
        assertEquals(1, f.withoutFiller().count());
        assertEquals(SIGN, SorterFiller.choose(16, 1, i -> false, i -> false, NONE));
    }

    /** A filler that passes through the sorter would fill it up and jam it. */
    @Test void aFillerIsNoneOfWhatTheBuildHandles() {
        Fill f = FillPalette.filter(new Plan(6, 1, 1), 0, "stick").put(5, 0, 0, DISPENSER, "0 1 oak_button!").fill();
        f.fillers(i -> i == BUTTON ? 64 : 0, i -> false);
        assertEquals(SPRUCE_BUTTON, filler(f));
        f.fillers(NONE, i -> i == SPRUCE_BUTTON);
        assertEquals(ItemInfo.NONE, filler(f), "(the stick is the file's, but there is none, and it lies in a hopper)");
        f = FillPalette.filter(new Plan(6, 1, 1), 0, "stick").put(5, 0, 0, SimplePalette.CHEST, "0 1 oak_button").fill();
        f.fillers(i -> i == BUTTON ? 64 : 0, i -> false);
        assertEquals(SPRUCE_BUTTON, filler(f), "nor of what it stores, if another will do");
        f.fillers(NONE, i -> i == SPRUCE_BUTTON);
        assertEquals(BUTTON, filler(f));
    }

    @Test void ofTheCheapOnesThatWhichIsThere() {
        Fill f = FillPalette.filter(new Plan(3, 1, 1), 0, "stick!").fill();
        f.fillers(i -> i == SPRUCE_BUTTON ? 4 : i == BUTTON ? 3 : 0, i -> false);
        assertEquals(SPRUCE_BUTTON, filler(f));
        f.fillers(i -> i == SPRUCE_BUTTON ? 4 : 0, i -> i == SPRUCE_BUTTON);
        assertEquals(BUTTON, filler(f), "(what can't be had is not taken)");
        f.fillers(i -> i == SPRUCE_BUTTON ? 3 : i == BUTTON ? 1 : 0, i -> false);
        assertEquals(SPRUCE_BUTTON, filler(f), "too few of each: the one there is most of");
    }

    /** With one of each the odd one out is what is sorted; five different ones can't be told apart, and are taken as they are. */
    @Test void whatAFilterIsFor() {
        Plan p = new Plan(3, 1, 1).put(0, 0, 0, HOPPER_DOWN, "0 1 stick", "1 1 stick", "2 1 gold_ingot", "3 1 stick", "4 1 stick").comparator(1, 0, 0, "west");
        Fill f = p.fill();
        f.fillers(NONE, i -> false);
        assertEquals(Map.of(GOLD, 1, BUTTON, 4), f.need());
        f = new Plan(3, 1, 1).put(0, 0, 0, HOPPER_DOWN, "0 1 stick", "1 1 arrow", "2 1 gold_ingot", "3 1 oak_sign", "4 1 oak_button").comparator(1, 0, 0, "west").fill();
        f.fillers(NONE, i -> false);
        assertEquals(Map.of(STICK, 1, ARROW, 1, GOLD, 1, SIGN, 1, BUTTON, 1), f.need());
    }
}
