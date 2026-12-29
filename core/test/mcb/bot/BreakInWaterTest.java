package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import mcb.game.Hit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Breaking a plant in water or a waterlogged block leaves water: the break is done then. */
class BreakInWaterTest {
    /** Stands in for a waterlogged block (the made-up palette has none). */
    static final int WET = SimplePalette.MOSS;
    @BeforeAll static void tables() { SimplePalette.install(); StateInfo.dewater[WET] = (char) SimplePalette.PLANKS; }
    @AfterAll static void untables() { StateInfo.dewater[WET] = (char) WET; }

    /** Any block at (1,1,0) turns to water after 5 ticks of attack. */
    static final class World extends OwnToolsTest.Inv {
        int heldTicks;
        boolean held, unread;
        public boolean ownServer() { return true; }
        @Override public void forceHit(Hit h) { }
        @Override public void holdAttack(boolean h) { held = h; }
        @Override public Hit lastHit() { return new Hit(1.5, 2, 0.5, Hit.UP, 1, 1, 0, false); }
        @Override public void tick() { if (held && ++heldTicks == 5) unread = true; }
        @Override public int changeCount() { return unread ? 1 : 0; }
        @Override public int[] changes() { return new int[] {1, 1, 0, SimplePalette.WATER}; }
        @Override public void clearChanges() { unread = false; }
    }

    @Test void theWaterLeftBehindEndsTheBreak() {
        World c = new World();
        Body b = OwnToolsTest.body(c);
        b.g.set(1, 1, 0, WET);
        assertTrue(b.breakBlock(1, 1, 0, 1.5, 1.999, 0.5, 80));
        assertEquals(5, c.heldTicks);
        assertFalse(c.held);
    }

    @Test void whatCounts() {
        assertTrue(Body.brokenNow(SimplePalette.STONE, SimplePalette.AIR));
        assertTrue(Body.brokenNow(WET, SimplePalette.WATER));
        assertTrue(Body.brokenNow(WET, SimplePalette.WATER_FLOW));
        assertFalse(Body.brokenNow(SimplePalette.STONE, SimplePalette.WATER), "water that ran in");
        assertFalse(Body.brokenNow(SimplePalette.WATER, SimplePalette.WATER_FLOW));
        assertFalse(Body.brokenNow(WET, WET));
    }

    @Test void aTemporaryBlockGoneFromWaterIsNoTemporaryBlockAnyMore() {
        HomeStandTest.tables();
        Builder b = HomeStandTest.site();
        b.addScaffold(4, 1, 4);
        assertEquals(1, b.scaffold.size());
        b.onBlockChange(4, 1, 4, SimplePalette.WATER);
        assertEquals(0, b.scaffold.size());
    }
}
