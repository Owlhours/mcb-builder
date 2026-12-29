package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Down through the floor as a last resort, but where water comes after only when there is no other way (MCB_DIGDRY). */
class NavDigDryTest {
    Grid g;

    /** A closed shaft at (3, 3): the bot at y 5 on a floor of glass at y 4, air at y 3 and 2, the way out at y 2 east shut by glass at the head. */
    @BeforeEach void shaft() {
        SimplePalette.install();
        g = new Grid(0, 1, 0, 8, 9, 7, new char[8 * 9 * 7], 1, 1, 1, 1, SimplePalette.STONE);
        for (int y = 1; y <= 8; y++) for (int x = 2; x <= 4; x++) for (int z = 2; z <= 4; z++) g.set(x, y, z, SimplePalette.STONE);
        for (int y = 2; y <= 6; y++) g.set(3, y, 3, SimplePalette.AIR);
        g.set(3, 4, 3, SimplePalette.GLASS);
        g.set(4, 2, 3, SimplePalette.AIR); g.set(4, 3, 3, SimplePalette.GLASS);
        g.set(5, 1, 3, SimplePalette.STONE);
    }

    private Nav nav;
    private boolean way() {
        Nav n = nav = new Nav(g, new IntOpenHashSet());
        n.towersOn = false; n.gapOn = false;
        n.mine = (x, y, z) -> g.get(x, y, z) == SimplePalette.GLASS ? 10 : -1;
        return n.search(3, 5, 3, 4, 2, 3, 100000, null);
    }
    /** A second way: glass in the wall beside the bot, behind it a floor and a dry shaft down to the same goal. */
    private void secondWay() {
        g.set(4, 5, 3, SimplePalette.GLASS); g.set(4, 6, 3, SimplePalette.GLASS);
        for (int y = 2; y <= 6; y++) g.set(5, y, 3, SimplePalette.AIR);
    }
    /** Is the floor under the start broken on the way found? */
    private boolean throughTheFloor() {
        for (int k = 0; k < nav.length; k++) if (nav.path[k * 3] == 3 && nav.path[k * 3 + 1] < 5 && nav.path[k * 3 + 2] == 3) return true;
        return false;
    }

    @Test void dryItGoes() { assertTrue(way()); }
    @Test void wetItGoesWhenThereIsNoOtherWay() {
        g.set(3, 5, 3, SimplePalette.WATER); assertTrue(way()); assertTrue(throughTheFloor());
    }
    @Test void anotherWayIsBetterWithWaterInTheOwnCell() {
        secondWay(); g.set(3, 5, 3, SimplePalette.WATER); assertTrue(way()); assertFalse(throughTheFloor());
    }
    @Test void anotherWayIsBetterWithWaterBesideTheFloor() {
        secondWay(); g.set(3, 4, 2, SimplePalette.WATER); assertTrue(way()); assertFalse(throughTheFloor());
    }
    @Test void withASideOpenBelowTheFloorIsNearerAlsoInWater() {
        secondWay(); g.set(4, 3, 3, SimplePalette.AIR); g.set(3, 5, 3, SimplePalette.WATER_FLOW); assertTrue(way()); assertTrue(throughTheFloor());
    }
    @Test void underASourceAnotherWayIsBetterAlsoWithASideOpenBelow() {
        secondWay(); g.set(4, 3, 3, SimplePalette.AIR); g.set(3, 5, 3, SimplePalette.WATER); assertTrue(way()); assertFalse(throughTheFloor());
    }
    @Test void dryTheFloorIsNearer() { secondWay(); assertTrue(way()); assertTrue(throughTheFloor()); }
}
