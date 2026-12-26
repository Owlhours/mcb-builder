package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A bridge block is not planned into a column with a fence gate at head height: leaning out, the click down hits the gate. */
class NavBridgeGateTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    /** z of the first bridge block over an eight wide chasm, with gates at head height (and one higher, against going over them) over the rows up to {@code gatesUpToZ}. */
    private static int firstBridgeZ(int gatesUpToZ) {
        Grid g = NavPillarBridgeTest.site(8);
        for (int x = 5; x < 13; x++) for (int z = g.z0; z <= gatesUpToZ; z++) for (int y = 6; y <= 7; y++) g.set(x, y, z, SimplePalette.GATE_OPEN);
        Nav nav = NavPillarBridgeTest.makeNav(g, false);
        assertTrue(NavPillarBridgeTest.search(nav, true), "a way across");
        for (int k = 1; k < nav.length; k++) if (nav.move[k] == Nav.BRIDGE) return nav.path[k * 3 + 2];
        return -1;
    }

    @Test void straightAcrossWithoutGates() { assertEquals(1, firstBridgeZ(-1)); }

    @Test void acrossInTheFirstRowWithoutGates() { assertEquals(5, firstBridgeZ(4)); }
}
