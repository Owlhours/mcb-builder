package mcb.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** World A and world B with the same coordinates and dimension; only in A was a chest given to the bot. */
class PerWorldTest {
    final List<String> supplies = new ArrayList<>();
    final PerWorld<String> per = new PerWorld<>(supplies);

    boolean enter(String key) {
        per.tick(null, () -> { throw new AssertionError("asked with no level"); });
        return per.tick(new Object(), () -> key);
    }

    @Test void theSamePlaceInAnotherWorldIsNoSupplyContainer() {
        enter("A overworld");
        supplies.add("8 64 8");
        assertTrue(enter("B overworld"));
        assertEquals(List.of(), supplies);
        supplies.add("1 2 3");
        enter("A overworld");
        assertEquals(List.of("8 64 8"), supplies, "back in A it is there again");
        enter("B overworld");
        assertEquals(List.of("1 2 3"), supplies);
    }

    @Test void norInAnotherDimension() {
        enter("A overworld");
        supplies.add("8 64 8");
        enter("A nether");
        assertEquals(List.of(), supplies);
        enter("A overworld");
        assertEquals(List.of("8 64 8"), supplies);
    }

    /** Also without a tick in between that had no level. */
    @Test void straightFromOneLevelToTheNext() {
        enter("A overworld");
        supplies.add("8 64 8");
        assertTrue(per.tick(new Object(), () -> "B overworld"));
        assertEquals(List.of(), supplies);
    }

    /** A respawn or a new login makes another level object of the same world. */
    @Test void aRespawnOrRejoinKeepsThem() {
        enter("A overworld");
        supplies.add("8 64 8");
        assertFalse(enter("A overworld"));
        assertFalse(per.tick(new Object(), () -> "A overworld"));
        assertEquals(List.of("8 64 8"), supplies);
        supplies.remove("8 64 8");
        enter("A overworld");
        assertEquals(List.of(), supplies, "taken off is off");
    }

    /** A world that can't be told apart: its list is not taken over by the next one, nor by itself. */
    @Test void aWorldWithoutAName() {
        enter("A overworld");
        supplies.add("8 64 8");
        assertTrue(enter(null));
        assertEquals(List.of(), supplies);
        supplies.add("1 2 3");
        assertTrue(enter(null));
        assertEquals(List.of(), supplies);
        enter("A overworld");
        assertEquals(List.of("8 64 8"), supplies);
    }

    @Test void theNameIsAskedForOncePerLevel() {
        Object level = new Object();
        per.tick(level, () -> "A overworld");
        supplies.add("8 64 8");
        assertFalse(per.tick(level, () -> { throw new AssertionError("asked every tick"); }));
        assertEquals("A overworld", per.key());
        assertEquals(List.of("8 64 8"), supplies);
    }
}
