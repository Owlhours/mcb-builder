package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import mcb.game.Hit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Body.breakBlock with a forced (ANYFACE) hit and the face out of sight: in the player's own world and on any
 *  other server it runs to its end ; a screen opening ends it. */
class ForcedBreakTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    /** Ticks of held attack the block takes, and the tick limit given to breakBlock. */
    static final int HARDNESS = 20, LIMIT = 200;

    /** The stone at (1,1,0) breaks after HARDNESS ticks of attack on the forced hit; the crosshair stays on the block
     *  below it. From held tick `screenAt` on a screen is open, which takes the click away. */
    static class World extends OwnToolsTest.Inv {
        boolean own = true;
        int screenAt = Integer.MAX_VALUE;
        int heldTicks, progress;
        boolean held, broken, unread;
        Hit forced;
        public boolean ownServer() { return own; }   // (no @Override: the test must also compile without the method)
        @Override public void forceHit(Hit h) { forced = h; }
        @Override public void holdAttack(boolean h) { held = h; }
        @Override public boolean screenOpen() { return heldTicks >= screenAt; }
        @Override public Hit lastHit() { return new Hit(1.5, 1, 0.5, Hit.UP, 1, 0, 0, false); }
        @Override public void tick() {
            if (!held) return;
            heldTicks++;
            if (!screenOpen() && !broken && forced != null && forced.x == 1 && forced.y == 1 && forced.z == 0
                    && ++progress == HARDNESS) broken = unread = true;
        }
        @Override public int changeCount() { return unread ? 1 : 0; }
        @Override public int[] changes() { return new int[] {1, 1, 0, SimplePalette.I_AIR}; }
        @Override public void clearChanges() { unread = false; }
    }

    static boolean breakIt(World c) {
        Body b = OwnToolsTest.body(c);
        b.g.set(1, 1, 0, SimplePalette.STONE);
        boolean done = b.breakBlock(1, 1, 0, 1.5, 1.001, 0.5, LIMIT);
        assertEquals(1, b.anyfaceBreaks, "the break was not a forced one (MCB_ANYFACE off?)");
        assertFalse(c.held, "attack still held");
        return done;
    }

    @Test void inTheOwnWorldABreakOutOfSightRunsToItsEnd() {
        World c = new World();
        assertTrue(breakIt(c), "own world: the break was given up");
        assertEquals(HARDNESS, c.heldTicks);
    }

    @Test void onAnotherServerABreakOutOfSightRunsToItsEndToo() {
        World c = new World();
        c.own = false;
        assertTrue(breakIt(c), "other server: the break was given up");
        assertEquals(HARDNESS, c.heldTicks);
    }

    @Test void aScreenEndsAForcedBreak() {
        World c = new World();
        c.screenAt = 6;
        boolean done = breakIt(c);
        assertEquals(6, c.heldTicks, "screen open from tick 6: ticks of attack");
        assertFalse(done);
    }

    /** A forced hit counts for one tick. After a screen the attack is let go for a tick first, and that tick uses it up: the first strike then went at the crosshair, which was on the piece of
     *  scaffolding the bot stood in (be61dbf0: 32 blocks down). */
    @Test void afterAScreenTheFirstStrikeIsForcedToo() {
        org.junit.jupiter.api.Assumptions.assumeTrue(Body.ATTACK_REL);
        int[] stray = {0};
        World c = new World() {
            @Override public void tick() { if (held && forced == null) stray[0]++; super.tick(); forced = null; }
        };
        Body b = OwnToolsTest.body(c);
        b.g.set(1, 1, 0, SimplePalette.STONE);
        b.screenSeen = true;
        assertTrue(b.breakBlock(1, 1, 0, 1.5, 1.001, 0.5, LIMIT));
        assertEquals(1, b.attackReleases);
        assertEquals(0, stray[0], "strikes at whatever the crosshair was on");
    }
}
