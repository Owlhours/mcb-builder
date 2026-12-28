package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.game.Hit;
import mcb.schem.Schem;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A block that only the server changes on a click (a note block): Placing.adjust makes no second click before the answer to the first. */
class AdjustWaitTest {
    /** Four settings of one block, a click goes to the next. */
    static final int[] NOTES = {SimplePalette.STONE, SimplePalette.DIRT, SimplePalette.PLANKS, SimplePalette.GLASS};
    private static final char[] WAS = new char[NOTES.length];
    private static final String[] LOOSE = Site.LOOSE.clone();

    @BeforeAll static void tables() {
        SimplePalette.install();
        java.util.Arrays.fill(Site.LOOSE, "moss_block");
        for (int k = 0; k < NOTES.length; k++) { WAS[k] = StateInfo.loose[NOTES[k]]; StateInfo.loose[NOTES[k]] = (char) NOTES[0]; }
    }
    @AfterAll static void untables() {
        System.arraycopy(LOOSE, 0, Site.LOOSE, 0, LOOSE.length);
        for (int k = 0; k < NOTES.length; k++) StateInfo.loose[NOTES[k]] = WAS[k];
    }

    /** The block at (1, 1, 0); each click shows `delay` ticks later. */
    static final class Late extends OwnToolsTest.Inv {
        final int delay, more; final boolean own;
        final java.util.ArrayDeque<Integer> due = new java.util.ArrayDeque<>();
        int now, note, clicks, changed;
        Late(int delay, int more, boolean own) { this.delay = delay; this.more = more; this.own = own; }
        @Override public int answerTicks(int n) { return n + more; }
        @Override public boolean ownServer() { return own; }
        @Override public void forceHit(Hit h) { }
        @Override public void clickUse() { clicks++; due.add(now + delay); }
        @Override public void tick() { now++; while (!due.isEmpty() && due.peek() <= now) { due.poll(); note = (note + 1) % NOTES.length; changed = 1; } }
        @Override public int blockAt(int x, int y, int z) { return x == 1 && y == 1 && z == 0 ? NOTES[note] : 0; }
        @Override public int changeCount() { return changed; }
        @Override public int[] changes() { return new int[] {1, 1, 0, NOTES[note]}; }
        @Override public void clearChanges() { changed = 0; }
    }

    /** The note after the calls doCell0 makes, once every answer is in, and the ticks they took. */
    static int[] tuned(Late c, int to) {
        char[] tgt = {0, (char) NOTES[to], 0};
        Grid g = new Grid(0, 1, 0, 3, 1, 1, tgt, 0, 0, 0, 3, 1, 2, SimplePalette.STONE, true);
        g.set(1, 1, 0, NOTES[0]);
        Builder b = new Builder(c, g, new Site(new Target(new Schem(3, 1, 1, tgt)), 0, 1, 0, Map.of()), new HomeStandTest.NoOracle());
        for (int k = 0; k < 4 && !b.matches(g.get(1, 1, 0), NOTES[to]); k++) b.adjust(1, 1, 0, NOTES[to]);
        int took = c.now;
        for (int k = 0; k < 40; k++) c.tick();
        return new int[] {c.note, c.clicks, took};
    }

    @Test void answersThatComeLate() {
        int[] r = tuned(new Late(4, 6, true), 2);   // (a client run faster than the server)
        assertEquals(2, r[0]); assertEquals(2, r[1]);
        r = tuned(new Late(6, 0, false), 2);        // (another machine's server)
        assertEquals(2, r[0]); assertEquals(2, r[1]);
    }

    @Test void asBeforeWhereTheyDoNot() {
        int[] r = tuned(new Late(1, 0, true), 3);
        assertEquals(3, r[0]); assertEquals(3, r[1]); assertEquals(3, r[2]);
        r = tuned(new Late(1000, 0, true), 1);      // (a click that does nothing: two ticks each, as before)
        assertEquals(4, r[1]); assertEquals(8, r[2]);
    }
}
