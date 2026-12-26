package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** survival=true in the client mod: per launch, and a mismatched game mode is refused. */
class SurvivalLaunchTest {
    @Test void withoutItAnyModeBuildsAsBefore() {
        for (String m : new String[] {"survival", "creative", "adventure", "spectator", null}) assertNull(SurvivalLaunch.refusal(false, m));
    }

    @Test void aSurvivalLaunchBuildsInSurvivalAndCreative() {
        assertNull(SurvivalLaunch.refusal(true, "survival"));
        assertNull(SurvivalLaunch.refusal(true, "creative"));
        for (String m : new String[] {"adventure", "spectator"}) {
            String r = SurvivalLaunch.refusal(true, m);
            assertNotNull(r, m);
            assertTrue(r.contains(m + " mode"), r);
        }
        assertTrue(SurvivalLaunch.refusal(true, null).contains("unknown"));
    }

    @Test void reloadCannotSwitchTheLaunch() {
        assertNull(SurvivalLaunch.reloadNote(true, true));
        assertNull(SurvivalLaunch.reloadNote(false, false));
        assertTrue(SurvivalLaunch.reloadNote(false, true).contains("started again"));
        assertTrue(SurvivalLaunch.reloadNote(true, false).contains("survival=true"));
    }
}
