package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** MCB_PICKPAYS: how far the bot goes for a dropped temporary block. */
class PickPaysTest {
    @BeforeAll static void tables() { FinishTest.tables(); }
    @AfterEach void off() { PickPays.ON = false; }

    @Test void plentyIsNear() {
        assertEquals(3, PickPays.stepsFor(100_000, 2_000));
        assertEquals(7, PickPays.stepsFor(4_000, 2_000));
        assertEquals(54, PickPays.stepsFor(138, 128));
    }
    @Test void scarceIsAnyDistance() {
        assertEquals(PickPays.ANY, PickPays.stepsFor(100, 128));
        assertEquals(PickPays.ANY, PickPays.stepsFor(128, 128));
    }
    @Test void whatTheRestTakes() {
        assertEquals(128 + 100, PickPays.needFor(0, 0, 400, 0, false));
        assertEquals(128 + 210, PickPays.needFor(2_000, 9_600, 1_000, 50, false));
        assertEquals(128 + 50, PickPays.needFor(2_000, 9_600, 1_000, 50, true));
    }
    @Test void byWhatIsCarried() {
        Builder b = FinishTest.site();
        FailTest.carries(64, 64);
        assertArrayEquals(new int[] {PickPays.ANY, PickPays.ANY}, b.pickSteps(), "switch off");
        PickPays.ON = true;
        b.mainDone = true;
        assertArrayEquals(new int[] {PickPays.ANY, PickPays.ANY}, b.pickSteps(), "a stack of each");
        FailTest.carries(64, 64 * 64);
        assertArrayEquals(new int[] {PickPays.ANY, 3}, b.pickSteps(), "scaffolding in plenty, loose blocks scarce");
    }
}
