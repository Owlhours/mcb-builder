package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.SimplePalette;
import mcb.build.Target;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** (MCB_FLOODSEAL) A break in the water the build pours itself leaves that water alone; any other water is still held back. */
class PouredSealTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }

    @Test void leavesThePouredCellBesideAnother() {
        int W = SimplePalette.WATER, S = SimplePalette.STONE;
        Target t = LeftOutTest.wall(new int[] {S, S, S, S}, new int[] {W, W, 0, S});
        assertTrue(t.wet != null, "the target has water");
        char[] now = {(char) S, (char) S, (char) S, (char) S, (char) SimplePalette.MOSS, (char) W, 0, (char) S};
        Builder b = LeftOutBuilderTest.builder(LeftOut.of(t, now, it -> false, LeftOutTest.SURVIVAL), now, new long[1]);
        b.beforeBreak(3, 1, 0, SimplePalette.MOSS);
        assertEquals(1, b.floodSeals + b.floodSealFails, "before the pour: water that was there is held back");
        b.pour = new Pour(b); b.pour.pours = 1;
        b.beforeBreak(3, 1, 0, SimplePalette.MOSS);
        assertEquals(1, b.floodSeals + b.floodSealFails, "the row's next cell: the poured one stays");
        b.beforeBreak(5, 1, 0, SimplePalette.MOSS);
        assertEquals(2, b.floodSeals + b.floodSealFails, "a cell that is to be dry: held back as before");
    }
}
