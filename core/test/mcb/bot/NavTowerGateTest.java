package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Neither a scaffolding column nor a loose block under the feet starts in a cell with a fence gate at head height: the click down hits the gate. */
class NavTowerGateTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    /** A pit two deep (feet at 2, rim at 4), three cells long in x (4..6), and the way out of it by scaffolding only. */
    private static Nav outOfThePit(int gatesUpToX, boolean towers) {
        int sx = 11, sy = 9, sz = 9;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 2, 2, 2, 3, SimplePalette.AIR);
        for (int x = g.x0; x < g.x0 + g.nx; x++) for (int z = g.z0; z < g.z0 + g.nz; z++) {
            g.set(x, 1, z, SimplePalette.STONE);
            if (z == 4 && x >= 4 && x <= 6) { if (x <= gatesUpToX) g.set(x, 3, z, SimplePalette.GATE_OPEN); continue; }
            g.set(x, 2, z, SimplePalette.STONE);
            g.set(x, 3, z, SimplePalette.STONE);
        }
        Nav nav = new Nav(g, new IntOpenHashSet());
        nav.towersOn = towers;
        if (towers) nav.towerRule = (x, y, z) -> true;
        assertTrue(nav.search(4, 2, 4, 2, 4, 4, 200000, (x, y, z) -> !towers), "a way out of the pit");
        return nav;
    }

    private static int firstUpX(Nav nav, byte kind) {
        for (int k = 1; k < nav.length; k++) if (nav.move[k] == kind) return nav.path[k * 3];
        return -1;
    }

    @Test void towerStartsWhereItStandsWithoutGates() { assertEquals(4, firstUpX(outOfThePit(3, true), Nav.TOWER)); }

    @Test void towerStartsInTheCellWithoutAGate() { assertEquals(6, firstUpX(outOfThePit(5, true), Nav.TOWER)); }

    @Test void pillarStartsWhereItStandsWithoutGates() { assertEquals(4, firstUpX(outOfThePit(3, false), Nav.PILLAR)); }

    @Test void pillarStartsInTheCellWithoutAGate() { assertEquals(6, firstUpX(outOfThePit(5, false), Nav.PILLAR)); }
}
