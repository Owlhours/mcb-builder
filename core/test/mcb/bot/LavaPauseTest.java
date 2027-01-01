package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** (MCB_LAVAOUT) The client mod's pause waits until the bot is out of the lava, and for nothing else. */
class LavaPauseTest {
    private static final String HURT = "took damage (health 20.0 -> 16.0)", OUT = HURT + " (the bot got out of the lava first)";

    @Test void thePauseWaitsForTheWayOut() {
        LavaPause p = new LavaPause();
        assertNull(p.ask(LavaOut.WORKS, HURT, true, false, () -> null), "one turn to see the lava");
        assertNull(p.ask(LavaOut.LEAVES, "health low (12.0)", true, false, () -> null));
        assertNull(p.ask(LavaOut.LEAVES, null, false, false, () -> null), "out of the lava, not yet on the floor");
        assertEquals(OUT, p.ask(LavaOut.STANDS, "in lava or on fire", false, false, () -> null));
        assertEquals("damage", SafetyRule.kind(OUT));
        assertEquals(HURT, p.ask(LavaOut.STANDS, HURT, false, false, () -> null), "asked again: no second wait");
    }

    @Test void everyOtherReasonStopsAtOnce() {
        LavaPause p = new LavaPause();
        for (String r : new String[] {"died", "hungry (food 3): eat, then /mcbc resume", "in water", "falling (5.0 blocks)", "another player 9 blocks away", "hostile Zombie 3 blocks away"})
            assertEquals(r, p.ask(LavaOut.LEAVES, r, true, false, () -> null));
        assertEquals("in lava or on fire", p.ask(LavaOut.WORKS, "in lava or on fire", false, false, () -> null), "on fire, not in lava");
        assertNull(p.ask(LavaOut.LEAVES, HURT, true, false, () -> null));
        assertEquals("another player 9 blocks away", p.ask(LavaOut.LEAVES, HURT, true, false, () -> "another player 9 blocks away"), "while it leaves too");
        assertEquals(HURT, p.ask((Builder) null, HURT, true, false, false, () -> null), "no builder yet");
    }

    @Test void noWayOutOrTooLongEndsTheWait() {
        LavaPause p = new LavaPause();
        assertNull(p.ask(LavaOut.WORKS, HURT, true, false, () -> null));
        assertEquals(HURT + " (the bot found no way out of the lava)", p.ask(LavaOut.WORKS, HURT, true, false, () -> null));
        for (int bot : new int[] {LavaOut.WORKS, LavaOut.LEAVES}) {   // (it still thinks; it does not get out)
            int n = 0;
            while (p.ask(bot, HURT, true, bot == LavaOut.WORKS, () -> null) == null) n++;
            assertEquals(LavaPause.LONGEST, n);
        }
    }

    @Test void theRuleWhileItLeaves() {
        SafetyRule.Profile p = SafetyRuleTest.CLIENT.leavingLava();
        SafetyRuleTest.V v = new SafetyRuleTest.V();
        v.was = 20; v.hp = 3; v.lava = true; v.hazard = "lava at 1, 2, 3";
        assertNull(SafetyRule.check(p, v));
        v.fall = "5.0 blocks";
        assertEquals("falling (5.0 blocks)", SafetyRule.check(p, v));
        v.fall = null; v.hostile = "hostile Zombie 3 blocks away";
        assertEquals(v.hostile, SafetyRule.check(p, v));
        v.player = "another player 9 blocks away";
        assertEquals(v.player, SafetyRule.check(p, v));
        v.food = 3;
        assertEquals("hungry (food 3): eat, then /mcbc resume", SafetyRule.check(p, v));
        v.dead = true;
        assertEquals("died", SafetyRule.check(p, v));
        assertArrayEquals(new Object[] {16.0, 64.0, 4, 14f}, new Object[] {p.hostileRadius, p.playerRadius, p.hazardRadius, p.minHealth});
    }
}
