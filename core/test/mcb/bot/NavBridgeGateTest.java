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

    /** A row of fences along the edge of the chasm, their tops half a block below the way across: sneaking holds nobody back there, and
     *  the bot refuses to lean out (Moves.leanImpl). It bridges a row farther off, or one block higher. */
    @Test void noBridgeLeanedOutOverAFence() {
        Grid g = NavPillarBridgeTest.site(8);
        for (int z = g.z0; z <= 4; z++) g.set(5, 3, z, SimplePalette.GATE_SHUT);
        Nav nav = NavPillarBridgeTest.makeNav(g, false);
        nav.maxFall16 = 56;   // (where falls hurt, a narrow top over a drop is no place to stand: not a step down for the planner)
        assertTrue(NavPillarBridgeTest.search(nav, true), "a way across");
        int bridges = 0;
        for (int k = 1; k < nav.length; k++) if (nav.move[k] == Nav.BRIDGE) {
            bridges++;
            assertTrue(g.get(nav.path[k * 3], nav.path[k * 3 + 1] - 2, nav.path[k * 3 + 2]) != SimplePalette.GATE_SHUT, "a bridge over a fence at step " + k);
        }
        assertTrue(bridges > 0);
    }
}
