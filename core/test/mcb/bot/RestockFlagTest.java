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

/** A trip to the containers inside the filling of containers leaves the filling's mark on: else every screen opened after it is shut. */
class RestockFlagTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }

    @Test void aNestedRestockPutsTheMarkBack() {
        Target t = LeftOutTest.wall(new int[] {SimplePalette.STONE});
        char[] now = {(char) SimplePalette.STONE};
        Builder b = LeftOutBuilderTest.builder(LeftOut.of(t, now, it -> false, LeftOutTest.SURVIVAL), now, new long[1]);
        b.restock(0);
        assertEquals(false, b.restocking, "after a restock of its own");
        b.restocking = true;   // (FillHands.start)
        b.restock(0);
        assertTrue(b.restocking, "after a restock inside the filling");
    }
}
