package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** (MCB_STALLPAUSE) */
class StallTest {
    @AfterEach void off() { Stall.TICKS = 0; }
    private static Stall minutes(double m) { Stall.TICKS = (int) (m * 1200); return Stall.ifOn(); }

    private static String after(Stall s, int ticks, long placed, long broken, long bag) {
        String why = null;
        for (int i = 0; i < ticks && why == null; i++) why = s.ask(placed, broken, bag, false, 12, 64, -30, false);
        return why;
    }

    @Test void offWithoutTheSwitch() { assertNull(Stall.ifOn()); }

    @Test void fiveMinutesOfNothing() {
        Stall s = minutes(5);
        assertNull(after(s, 6000, 7, 2, 90));
        assertEquals("stuck at 12 64 -30: nothing placed, broken or fetched for 5 minutes", after(s, 1, 7, 2, 90));
        assertNull(after(s, 5999, 7, 2, 90), "gone on with: the count starts again");
        assertNotNull(after(s, 1, 7, 2, 90));
    }

    @Test void anythingDoneStartsItAgain() {
        Stall s = minutes(1);
        assertNull(after(s, 1200, 7, 2, 90));
        assertNull(after(s, 1200, 8, 2, 90));
        assertNull(after(s, 1200, 8, 3, 90));
        assertNull(after(s, 1200, 8, 3, 91));
        s.reset();
        assertNull(after(s, 1199, 8, 3, 91));
        assertEquals("stuck at 12 64 -30: nothing placed, broken or fetched for 1 minute", after(s, 1, 8, 3, 91));
    }

    @Test void saysWhatIsInTheWay() {
        Stall s = minutes(0.5);
        for (int i = 0; i < 600; i++) assertNull(s.ask(1, 1, 1, true, 1, 2, 3, true));
        assertEquals("stuck at 1 2 3, in water, with no way to the chests: nothing placed, broken or fetched for 30 seconds", s.ask(1, 1, 1, true, 1, 2, 3, true));
    }

    @Test void movingStacksAboutIsNothingFetched() {
        assertEquals(Stall.item(5, 64) + Stall.item(9, 3), Stall.item(9, 3) + Stall.item(5, 40) + Stall.item(5, 24));
    }
}
