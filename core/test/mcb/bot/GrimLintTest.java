package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** (Grim linter) The Grim linter's rules: profiles, FastBreak's balances, MultiActionsC, AirLiquidPlace, FarPlace and the
 *  hidden-face rule of PositionPlace / PositionBreakA. */
class GrimLintTest {
    @Test void profiles() {
        assertNull(GrimLint.profile((String) null));
        assertNull(GrimLint.profile(""));
        assertNull(GrimLint.profile("off-ish"));
        assertEquals("9b9t", GrimLint.profile("1"));
        assertEquals("9b9t", GrimLint.profile("9B9T"));
        assertEquals("grim", GrimLint.profile(" grim "));
        assertNull(GrimLint.profile());   // MCB_LINT is not set in the tests: off by default
        assertFalse(Sw.DEFAULTS.containsKey("MCB_LINT"));
        for (String c : new String[] {GrimLint.FAST_BREAK, GrimLint.MULTI_ACTIONS_C, GrimLint.AIR_LIQUID_PLACE, GrimLint.FAR_PLACE}) {
            assertTrue(GrimLint.runs("9b9t", c)); assertTrue(GrimLint.runs("grim", c)); assertFalse(GrimLint.runs(null, c));
        }
        // ANYFACE is allowed on 9b9t: the face checks only in the grim profile
        for (String c : new String[] {GrimLint.POSITION_PLACE, GrimLint.POSITION_BREAK_A}) {
            assertFalse(GrimLint.runs("9b9t", c)); assertTrue(GrimLint.runs("grim", c));
        }
    }

    @Test void counts() {
        GrimLint.Counts n = new GrimLint.Counts();
        assertEquals("", n.toString());
        n.flag(GrimLint.FAST_BREAK); n.flag(GrimLint.FAR_PLACE); n.flag(GrimLint.FAST_BREAK);
        assertEquals("FarPlace=1,FastBreak=2", n.toString());
        assertEquals(3, n.total());
        assertEquals(2, n.get(GrimLint.FAST_BREAK));
    }

    /** The bot's own break rhythm: START, damage d each tick, FINISH after ceil(1/d) ticks, then BotClient's 5-tick
     *  destroy delay before the next START. Never flags. */
    @Test void fastBreakLegitRhythm() {
        GrimLint.FastBreak f = new GrimLint.FastBreak();
        long t = 1000;
        for (int i = 0; i < 200; i++) {
            double d = i % 3 == 0 ? 0.1 : i % 3 == 1 ? 0.034 : 0.5;
            assertFalse(f.start(t, d), "start " + i);
            int k = (int) Math.ceil(1 / d);
            for (int j = 0; j < k; j++) { t += 50; f.progress(d); }
            assertFalse(f.finish(t), "finish " + i);
            t += 6 * 50;
        }
    }

    @Test void fastBreakFlagsFinishingEarly() {
        GrimLint.FastBreak f = new GrimLint.FastBreak();
        long t = 10_000;
        // predicted 20 ticks = 1000 ms; done after 100 ms: 900 ms of advantage each
        f.start(t, 0.05); t += 100;
        assertFalse(f.finish(t));   // balance 900
        t += 500;
        f.start(t, 0.05); t += 100;
        assertTrue(f.finish(t));    // 1800 > 1000
    }

    @Test void fastBreakBestDamageCounts() {
        GrimLint.FastBreak f = new GrimLint.FastBreak();
        long t = 10_000;
        // a faster tool taken up mid-break: the best damage per tick sets the prediction (2 ticks)
        f.start(t, 0.05); f.progress(0.5); t += 100;
        assertFalse(f.finish(t));
        for (int i = 0; i < 5; i++) { t += 400; f.start(t, 0.05); f.progress(0.5); t += 100; assertFalse(f.finish(t)); }
    }

    @Test void fastBreakFlagsStartsTooSoonAfterAFinish() {
        GrimLint.FastBreak f = new GrimLint.FastBreak();
        long t = 10_000;
        f.start(t, 1); t += 50; f.finish(t);
        boolean flagged = false;
        int starts = 0;
        // starts 100 ms after each finish: +200 each on the delay balance -> over 1000 at the 6th
        while (!flagged && starts < 20) { t += 100; starts++; flagged = f.start(t, 1); t += 50; f.finish(t); }
        assertTrue(flagged);
        assertEquals(6, starts);
    }

    @Test void fastBreakFinishWithoutStartIsIgnored() {
        assertFalse(new GrimLint.FastBreak().finish(5000));
    }

    @Test void multiActionsC() {
        assertFalse(GrimLint.multiActionsC(false, false, false, true, false, false));
        assertTrue(GrimLint.multiActionsC(false, false, false, true, true, false));    // sneaking (Body.catchStep's SWAP)
        assertTrue(GrimLint.multiActionsC(false, false, false, true, false, true));    // a movement key
        assertTrue(GrimLint.multiActionsC(false, true, false, true, false, false));    // sprinting
        assertFalse(GrimLint.multiActionsC(false, true, true, true, false, false));    // swim-sprinting on the ground
        assertTrue(GrimLint.multiActionsC(false, true, true, false, false, false));    // swimming in open water
        assertFalse(GrimLint.multiActionsC(true, true, false, true, true, true));      // the tick the server opened the screen
    }

    @Test void airLiquidPlace() {
        assertTrue(GrimLint.airLiquidPlace(false, true, false));
        assertFalse(GrimLint.airLiquidPlace(false, false, false));
        assertFalse(GrimLint.airLiquidPlace(true, true, false));    // creative
        assertFalse(GrimLint.airLiquidPlace(false, true, true));    // dug a block there this or last tick
    }

    @Test void farPlace() {
        // feet at (0.5, 64, 0.5): eye 65.62 standing; reach 4.5
        assertFalse(GrimLint.farPlace(0.5, 64, 0.5, 4, 64, 0, 4.5, false));   // 3.5 away
        assertTrue(GrimLint.farPlace(0.5, 64, 0.5, 6, 64, 0, 4.5, false));    // 5.5 away
        assertFalse(GrimLint.farPlace(0.5, 64, 0.5, 6, 64, 0, 4.5, true));    // scaffolding is exempt
        // the low eye (0.4) counts: the top of a block 4 below the feet is 4.4 from it, 5 below 5.4
        assertFalse(GrimLint.farPlace(0.5, 64, 0.5, 0, 59, 0, 4.5, false));
        assertTrue(GrimLint.farPlace(0.5, 64, 0.5, 0, 58, 0, 4.5, false));
        // the threshold: exactly at reach is fine
        assertFalse(GrimLint.farPlace(0.5, 64 - 1.62, 0.5, 5, 64, 0, 4.5, false));
        assertEquals(0, GrimLint.dist2ToBox(0.5, 0.5, 0.5, 0, 0, 0, 1, 1, 1));
        assertEquals(4, GrimLint.dist2ToBox(3, 0.5, 0.5, 0, 0, 0, 1, 1, 1), 1e-12);
    }

    @Test void hiddenFace() {
        // block at x 0..1, y 64..65, z 5..6; player feet at (0.5, 64, 0.5) (north of it, z smaller)
        double[] b = {0, 64, 5, 1, 65, 6};
        assertFalse(GrimLint.hiddenFace(GrimLint.NORTH, 0.5, 64, 0.5, b[0], b[1], b[2], b[3], b[4], b[5]));   // the face toward the player
        assertTrue(GrimLint.hiddenFace(GrimLint.SOUTH, 0.5, 64, 0.5, b[0], b[1], b[2], b[3], b[4], b[5]));    // the back face
        assertFalse(GrimLint.hiddenFace(GrimLint.UP, 0.5, 64, 0.5, b[0], b[1], b[2], b[3], b[4], b[5]));      // eye 65.62 above the top
        assertTrue(GrimLint.hiddenFace(GrimLint.UP, 0.5, 60, 0.5, b[0], b[1], b[2], b[3], b[4], b[5]));       // eye 61.62 below it
        assertFalse(GrimLint.hiddenFace(GrimLint.DOWN, 0.5, 60, 0.5, b[0], b[1], b[2], b[3], b[4], b[5]));
        assertTrue(GrimLint.hiddenFace(GrimLint.DOWN, 0.5, 64, 0.5, b[0], b[1], b[2], b[3], b[4], b[5]));     // crawling eye 64.4 > 64
        assertTrue(GrimLint.hiddenFace(GrimLint.EAST, 0.5, 64, 0.5, b[0], b[1], b[2], b[3], b[4], b[5]));     // x 0.5 < maxX 1
        assertTrue(GrimLint.hiddenFace(GrimLint.WEST, 0.5, 64, 0.5, b[0], b[1], b[2], b[3], b[4], b[5]));     // x 0.5 > minX 0
        assertFalse(GrimLint.hiddenFace(GrimLint.WEST, -2, 64, 5.5, b[0], b[1], b[2], b[3], b[4], b[5]));
        // an eye inside the box sees every face
        for (int f = 0; f < 6; f++) assertFalse(GrimLint.hiddenFace(f, 0.5, 64, 5.5, b[0], b[1], b[2], b[3], b[4], b[5]));
    }
}
