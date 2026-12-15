package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** With MCB_CHEAT unset, every measurement cheat flag stays off. */
class CheatDefaultsOffTest {
    @Test void noCheatNamesLoaded() {
        assertTrue(Cheat.ON.isEmpty(), "MCB_CHEAT must be unset for the default-off test");
        assertFalse(Cheat.ANY);
    }

    @Test void scaffoldingTicksNeverFree() {
        assertFalse(Cheat.FREE_UP);
        assertFalse(Cheat.FREE_DOWN);
        String[] activities = {"pillar", "bridge", "tower", "undo", "unscaffold", "cleanup", "walk", "dig"};
        for (String activity : activities) {
            assertFalse(Cheat.freeActivity(activity), () -> "activity should not be free: " + activity);
        }
    }

    @Test void airPlacementCheatsOff() {
        assertFalse(Cheat.AIR_SCAF);
        assertFalse(Cheat.AIR_TARGET);
        assertFalse(Cheat.AIR);
    }

    @Test void sightAndReachOff() {
        assertFalse(Cheat.SIGHT);
        assertFalse(Cheat.REACH);
    }

    @Test void runnerCheatsOff() {
        assertFalse(Cheat.FREE_TRAVEL);
        assertFalse(Cheat.FREE_RESTOCK);
        assertFalse(Cheat.ALL_KINDS);
    }
}
