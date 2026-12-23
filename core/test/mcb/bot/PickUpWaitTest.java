package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.Target;
import mcb.game.Stack;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The builder stands on a lying item; the server's word that it is picked up comes some ticks later. */
class PickUpWaitTest {
    /** (the palette knows only one of the loose-block kinds a site looks up) */
    private static final String[] LOOSE = Site.LOOSE.clone();
    @BeforeAll static void tables() { SimplePalette.install(); java.util.Arrays.fill(Site.LOOSE, "dirt"); }
    @AfterAll static void untables() { System.arraycopy(LOOSE, 0, Site.LOOSE, 0, LOOSE.length); }

    /** The item in the inventory (and gone from the ground) from tick {@code at} on. */
    static class Late extends OwnToolsTest.Inv {
        final int at;
        int now;
        Late(int at) { this.at = at; }
        @Override public void tick() { if (++now == at) put(3, SimplePalette.I_STONE, 1); }
        @Override public int[] lyingItems(double r) { return now >= at ? new int[0] : new int[] {0, 1, 0, SimplePalette.I_STONE, 1}; }
    }
    /** ... in a client whose answers can be 31 ticks late. */
    static class Fast extends Late {
        Fast(int at) { super(at); }
        @Override public int answerTicks(int n) { return n + 31; }
    }

    static int picked(Late c) {
        char[] tgt = {(char) SimplePalette.STONE, 0, 0};
        Target t = new Target(new mcb.schem.Schem(3, 1, 1, tgt));
        Grid g = new Grid(0, 1, 0, 3, 1, 1, tgt, 0, 0, 0, 3, 1, 2, SimplePalette.STONE, true);
        return new Builder(c, g, new Site(t, 0, 1, 0, java.util.Map.of()), null).pickUpAround(0, 1, 0, 4, 400);
    }

    @Test void withinTheWait() {
        assertEquals(1, picked(new Late(10)));
        assertEquals(1, picked(new Fast(10)));
    }

    /** Two tries of 12 ticks and 10 more: an item that shows at tick 40 is given up at 1x, and waited for where answers come late. */
    @Test void afterIt() {
        assertEquals(0, picked(new Late(40)));
        assertEquals(1, picked(new Fast(40)));
    }

    @Test void answersAreNotLateByDefault() {
        for (int n : new int[] {3, 12, 16}) assertEquals(n, new Late(1).answerTicks(n));
    }
}
