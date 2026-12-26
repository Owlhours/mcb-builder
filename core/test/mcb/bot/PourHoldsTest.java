package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import org.junit.jupiter.api.Test;

/** The pour's flood check: which cells poured water or lava could run into. */
class PourHoldsTest {
    /** An open fence gate has no collision box and can't be waterlogged, yet the game lets no fluid into it (checked in the game,
     *  water and lava). Every other state is judged as before: nothing gets looser. */
    @Test void anOpenFenceGateHoldsFluidAndNothingElseChanges() {
        SimplePalette.install();
        if (StateInfo.N == 0) StateInfo.init();
        StateInfo.water[SimplePalette.WATER] = true;   // (the palette marks it a fluid only)
        int gate = SimplePalette.TORCH;   // (the palette has no gate: its torch stands in, no collision box as an open gate)
        String name = StateInfo.name[gate], block = StateInfo.blockName[gate];
        try {
            Pour.tables();
            assertTrue(Pour.enterable(gate), "a torch is washed away");
            StateInfo.name[gate] = "oak_fence_gate[facing=north,in_wall=false,open=true,powered=false]"; StateInfo.blockName[gate] = "oak_fence_gate";
            Pour.forget();
            Pour.tables();
            assertFalse(Pour.enterable(gate), "nothing runs through an open gate");
            for (int w = 0; w < StateInfo.N; w++) {
                if (w == gate) continue;
                String n = StateInfo.name(w);
                boolean before = w == 0 || StateInfo.air[w] || StateInfo.fluid[w]
                    || (StateInfo.noCollision[w] && !(n != null && n.contains("waterlogged=")) && !StateInfo.climbable[w]);
                assertEquals(before, Pour.enterable(w), "state " + w + " " + n);
            }
        } finally {
            StateInfo.name[gate] = name; StateInfo.blockName[gate] = block;
            Pour.forget();
        }
    }
}
