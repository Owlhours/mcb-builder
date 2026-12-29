package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import mcb.build.ItemInfo;
import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The kit's pickaxe is worn out: another pickaxe the bot carries takes its place, in every build. */
class WornKitToolTest {
    static final int IRON = SimplePalette.I_LANTERN, STONE = SimplePalette.I_LADDER;
    private static String iron, stone;
    private static byte tool;
    @BeforeAll static void tables() {
        SimplePalette.install();
        iron = ItemInfo.name[IRON]; stone = ItemInfo.name[STONE]; tool = StateInfo.tool[SimplePalette.STONE];
        ItemInfo.name[IRON] = "iron_pickaxe"; ItemInfo.name[STONE] = "stone_pickaxe"; StateInfo.tool[SimplePalette.STONE] = 1;
    }
    @AfterAll static void untables() { ItemInfo.name[IRON] = iron; ItemInfo.name[STONE] = stone; StateInfo.tool[SimplePalette.STONE] = tool; }

    /** The kit names the iron pickaxe, which is gone; dirt in hand. */
    static Body worn(OwnToolsTest.Inv c) {
        c.put(0, SimplePalette.I_DIRT, 5);
        Body b = OwnToolsTest.body(c);
        b.tools = new int[] {IRON, -1, -1, -1, -1};
        return b;
    }

    @Test void aPlainBuildTakesTheSpare() {
        for (boolean gathered : new boolean[] {false, true}) {
            OwnToolsTest.Inv c = new OwnToolsTest.Inv();
            c.put(4, STONE, 1);
            Body b = worn(c);
            b.spareTools = gathered;
            b.holdTool(SimplePalette.STONE);
            assertEquals(STONE, c.slots[c.selected].getItem(), "gathered " + gathered);
            assertEquals(STONE, b.tools[0]);
        }
    }

    @Test void withoutASpareThePlainBuildKeepsWhatItHolds() {
        OwnToolsTest.Inv c = new OwnToolsTest.Inv();
        Body b = worn(c);
        b.holdTool(SimplePalette.STONE);
        assertEquals(0, c.selected);
        assertEquals(IRON, b.tools[0]);
    }
}
