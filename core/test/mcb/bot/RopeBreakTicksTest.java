package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import mcb.game.Hit;
import mcb.build.Site;
import mcb.build.Target;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A piece of the bot's own way made of cobblestone, no pickaxe: 200 ticks by hand, and it is given them. */
class RopeBreakTicksTest {
    private static float destroy;
    private static boolean needs;
    private static final String[] LOOSE = Site.LOOSE.clone();
    @BeforeAll static void tables() {
        SimplePalette.install();
        java.util.Arrays.fill(Site.LOOSE, "dirt");
        destroy = StateInfo.destroyTime[SimplePalette.STONE]; needs = StateInfo.needsTool[SimplePalette.STONE];
        StateInfo.destroyTime[SimplePalette.STONE] = 2; StateInfo.needsTool[SimplePalette.STONE] = true;
    }
    @AfterAll static void untables() {
        StateInfo.destroyTime[SimplePalette.STONE] = destroy; StateInfo.needsTool[SimplePalette.STONE] = needs;
        System.arraycopy(LOOSE, 0, Site.LOOSE, 0, LOOSE.length);
    }

    /** The block at (1,1,0) breaks after 200 ticks of attack without a pause. */
    static final class World extends OwnToolsTest.Inv {
        int progress;
        boolean held, unread;
        public boolean ownServer() { return true; }
        @Override public void forceHit(Hit h) { }
        @Override public void holdAttack(boolean h) { held = h; if (!h) progress = 0; }
        @Override public Hit lastHit() { return new Hit(1.5, 2, 0.5, Hit.UP, 1, 1, 0, false); }
        @Override public void tick() { if (held && ++progress == 200) unread = true; }
        @Override public int changeCount() { return unread ? 1 : 0; }
        @Override public int[] changes() { return new int[] {1, 1, 0, SimplePalette.I_AIR}; }
        @Override public void clearChanges() { unread = false; }
    }

    @Test void aPillarPieceOfCobblestoneIsBrokenByHand() {
        char[] tgt = {(char) SimplePalette.STONE, 0, 0};
        Grid g = new Grid(0, 1, 0, 3, 1, 1, tgt, 0, 0, 0, 3, 1, 2, SimplePalette.STONE, true);
        Builder b = new Builder(new World(), g, new Site(new Target(new mcb.schem.Schem(3, 1, 1, tgt)), 0, 1, 0, java.util.Map.of()), null);
        g.set(1, 1, 0, SimplePalette.STONE);
        assertTrue(b.breakUnderfoot(0, 1, 0, 1, 1, 0));   // (the bot stands beside it: only the time matters here)
    }
}
