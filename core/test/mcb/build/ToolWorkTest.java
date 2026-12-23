package mcb.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** (MCB_TOOLWORK) The block rule for what a hoe / shovel can work, and the bill of materials' tool count, on the
 *  made-up states of {@link SimplePalette} (its tables have no farmland, so workTool is set by hand here). */
class ToolWorkTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    @Test void workBaseByBlock() {
        assertTrue(StateInfo.workBase(SimplePalette.DIRT, 4));    // dirt tills to farmland
        assertTrue(StateInfo.workBase(SimplePalette.GRASS, 4));
        assertTrue(StateInfo.workBase(SimplePalette.DIRT, 3));    // dirt flattens to a path
        assertTrue(StateInfo.workBase(SimplePalette.GRASS, 3));
        assertFalse(StateInfo.workBase(SimplePalette.STONE, 4));
        assertFalse(StateInfo.workBase(SimplePalette.PLANKS, 3));
        assertFalse(StateInfo.workBase(SimplePalette.DIRT, 0));   // no tool kind
        assertFalse(StateInfo.workBase(SimplePalette.AIR, 4));
    }

    @Test void noToolsWithoutWorkedCellsOrToolItems() {
        int[] per = new int[StateInfo.N];
        per[SimplePalette.DIRT] = 50;
        Map<Integer, Integer> need = new HashMap<>();
        Site.addWorkTools(need, per);
        assertTrue(need.isEmpty());                                  // nothing to work: no tools
        byte was = StateInfo.workTool[SimplePalette.GRASS];
        try {
            StateInfo.workTool[SimplePalette.GRASS] = 4;
            per[SimplePalette.GRASS] = 450;
            Site.addWorkTools(need, per);
            assertEquals(0, need.size());                            // this palette has no iron hoe item: nothing added
        } finally { StateInfo.workTool[SimplePalette.GRASS] = was; }
    }
}
