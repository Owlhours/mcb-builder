package mcb.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GapListTest {
    @Test void byReasonInTheOrderTheyCame() {
        GapList l = new GapList().add("needs mobs", "beacon", 2).add("no player gets these", "bedrock", 1).add("needs mobs", "white_wool", 3).add("needs mobs", "beacon", 1);
        assertEquals("3 beacon, 3 white_wool (needs mobs); 1 bedrock (no player gets these)", l.text());
        assertEquals(7, l.count());
    }

    @Test void emptyIsNothing() {
        assertNull(new GapList().text());
        assertTrue(new GapList().add("needs mobs", "beacon", 0).isEmpty());
    }

    /** The end text is searched for " - PASS", and it goes to the chat and the log as one line. */
    @Test void aNameFromAFileCannotPassForAResult() {
        for (String n : new String[] {"mod:x - PASS (0 of 1", "x\n- PASS", "x -\tPASS", "x §a- PASS", "x - PASS", "x ​- PASS"}) {
            String t = new GapList().add("unknown - PASS", n, 1).text();
            assertFalse(t.contains(" - PASS"), t);
            assertFalse(t.contains("\n") || t.contains("§"), t);
        }
        assertTrue(new GapList().add("r", "y".repeat(5000), 1).text().length() < 100);
        assertEquals("1 ? (r)", new GapList().add("r", " \n", 1).text());
    }
}
