package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Body.breakBlock under a Timer: the client holds the end of a break back until it has taken its time at 20 ticks a
 *  second, and those held ticks do not use up the tick limit. */
class BreakHeldTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    /** Iron by hand: ticks of digging, the limit a path's dig gives it, and the ticks until a Timer of 1.43 lets it end. */
    static final int NEEDS = 500, LIMIT = 640, TIMER_ENDS = 715;

    /** The block at (1,1,0) takes NEEDS ticks of attack; with a timer it ends no sooner than at held tick `ends`. */
    static final class World extends OwnToolsTest.Inv {
        int ends = TIMER_ENDS, ticks;
        long holds;
        boolean held, broken, unread, never;
        public long breakHolds() { return holds; }   // (no @Override: the test must also compile without the method)
        @Override public void holdAttack(boolean h) { held = h; }
        @Override public void forceHit(mcb.game.Hit h) {}
        @Override public mcb.game.Hit lastHit() { return new mcb.game.Hit(1.0, 1.5, 0.5, mcb.game.Hit.WEST, 1, 1, 0, false); }
        @Override public void tick() {
            if (!held || broken) return;
            if (++ticks >= NEEDS) {
                if (never || ticks < ends) holds++;
                else broken = unread = true;
            }
        }
        @Override public int changeCount() { return unread ? 1 : 0; }
        @Override public int[] changes() { return new int[] {1, 1, 0, SimplePalette.I_AIR}; }
        @Override public void clearChanges() { unread = false; }
    }

    static boolean breakIt(World c) {
        Body b = OwnToolsTest.body(c);
        b.g.set(1, 1, 0, SimplePalette.STONE);
        boolean done = b.breakBlock(1, 1, 0, 1.0, 1.5, 0.5, LIMIT);
        assertFalse(c.held, "attack still held");
        return done;
    }

    @Test void aBreakATimerHoldsBackIsNotCutOff() {
        World c = new World();
        assertTrue(breakIt(c), "cut off after " + c.ticks + " ticks");
    }

    @Test void aTwelvefoldTimerToo() {
        World c = new World();
        c.ends = NEEDS * 12;
        assertTrue(breakIt(c), "cut off after " + c.ticks + " ticks");
    }

    @Test void aBlockThatNeverGivesWayStillEndsIt() {
        World c = new World();
        c.never = true;
        assertFalse(breakIt(c));
        assertTrue(c.ticks <= LIMIT * (Body.BREAK_HELD_MAX + 1), "went on for " + c.ticks + " ticks");
    }
}
