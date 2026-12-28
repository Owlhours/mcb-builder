package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** {@link Body#sinksOut}: where a body in water lets itself sink instead of being held at the surface (849d57ac). The shaft is two cells
 *  wide in full blocks: floor at y = 1, air at 2, 3 and 4, water at 5, air above; the bot floats at 5. */
class ShaftSinkTest {
    private WaterCellTest.World w;

    @BeforeEach void shaft() {
        SimplePalette.install();
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);   // (the made-up palette holds only some of them)
        w = new WaterCellTest.World(0, (char) SimplePalette.STONE, 3.5, 5, 3.5);
        fill(0, 2, 0, 8, 7, 8, SimplePalette.STONE);
        fill(3, 2, 3, 4, 7, 3, SimplePalette.AIR);
        fill(3, 5, 3, 4, 5, 3, SimplePalette.WATER);
        w.ground = false;
    }

    private void fill(int x0, int y0, int z0, int x1, int y1, int z1, int s) {
        for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) w.set.put(WaterCellTest.World.key(x, y, z), s);
    }
    private Rules rules = Rules.client(48);
    private boolean sinks() { return sinks(7); }
    private boolean sinks(int h) {
        int n = 9;
        Target target = new Target(new mcb.schem.Schem(n, h, n, new char[n * h * n]));
        Grid g = new Grid(0, 1, 0, n, h, n, target.ids, 4, 4, 4, 4, SimplePalette.STONE);
        for (int y = g.y0; y < g.y0 + g.ny; y++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) g.set(x, y, z, w.blockAt(x, y, z));
        return new Builder(w, g, new Site(target, 0, 1, 0, Map.of(SimplePalette.I_MOSS, 64)), null, rules).sinksOut();
    }

    @Test void aShaftWithNoWayOutAtTheSurface() { assertTrue(sinks()); }

    @Test void bobbingOutOfTheWaterIsTheSame() { w.y = 6.1; assertTrue(sinks()); }

    @Test void aBankOneUpIsAWayOut() { fill(5, 6, 3, 5, 7, 3, SimplePalette.AIR); assertFalse(sinks()); }

    @Test void aBankLevelWithTheWaterIsAWayOut() { fill(5, 5, 3, 5, 6, 3, SimplePalette.AIR); assertFalse(sinks()); }

    /** The drownings the surface was made for: the head would be under water at the bottom. */
    @Test void deepWaterStillHoldsItUp() { fill(3, 2, 3, 4, 5, 3, SimplePalette.WATER); assertFalse(sinks()); }

    @Test void lavaAtTheBottom() {
        fill(3, 2, 3, 3, 2, 3, SimplePalette.TORCH);
        assertTrue(sinks());
        StateInfo.lava[SimplePalette.TORCH] = true;   // (the palette has none)
        try { assertFalse(sinks()); } finally { StateInfo.lava[SimplePalette.TORCH] = false; }
    }

    /** More water at the surface than is looked at: a lake, where the bot comes up as before. */
    @Test void aLake() {
        w.x = w.z = 0.5;
        fill(-4, 2, -4, 12, 7, 12, SimplePalette.AIR);
        fill(-4, 5, -4, 12, 5, 12, SimplePalette.WATER);
        assertFalse(sinks());
    }

    /** Water over this many cells of air above a floor of stone. */
    private boolean sinksOver(int air) {
        w.set.clear();
        w.x = w.z = 3.5; w.y = 2 + air;
        fill(0, 2, 0, 8, 15, 8, SimplePalette.STONE);
        fill(3, 2, 3, 4, 15, 3, SimplePalette.AIR);
        fill(3, 2 + air, 3, 4, 2 + air, 3, SimplePalette.WATER);
        return sinks(14);
    }
    /** No deeper through air than a fall that does not hurt. */
    @Test void theFall() {
        assertTrue(sinksOver(2));
        assertTrue(sinksOver(3));
        assertFalse(sinksOver(4));
        assertFalse(sinksOver(10));
        rules = Rules.client(48); rules.fallDamage = false;
        assertTrue(sinksOver(10), "where falls do not hurt");
    }
    /** Water at the floor, head in air: the fall ends in it. */
    @Test void aFallIntoWater() {
        assertFalse(sinksOver(10));
        fill(3, 2, 3, 4, 2, 3, SimplePalette.WATER);
        assertTrue(sinks(14));
    }
    @Test void aFloorThatHurts() {
        assertTrue(sinks());
        fill(3, 1, 3, 3, 1, 3, SimplePalette.MOSS);
        assertTrue(sinks());
        StateInfo.hazard[SimplePalette.MOSS] = true;   // (as a lit campfire, a cactus)
        try { assertFalse(sinks()); } finally { StateInfo.hazard[SimplePalette.MOSS] = false; }
        StateInfo.hot[SimplePalette.MOSS] = true;   // (magma)
        try { assertFalse(sinks()); } finally { StateInfo.hot[SimplePalette.MOSS] = false; }
        fill(3, 3, 3, 3, 3, 3, SimplePalette.TORCH);
        assertTrue(sinks());
        StateInfo.hazard[SimplePalette.TORCH] = true;   // (as fire, on the way down)
        try { assertFalse(sinks()); } finally { StateInfo.hazard[SimplePalette.TORCH] = false; }
        String was = StateInfo.blockName[SimplePalette.TORCH];
        StateInfo.blockName[SimplePalette.TORCH] = "powder_snow";
        try { assertFalse(sinks()); } finally { StateInfo.blockName[SimplePalette.TORCH] = was; }
    }
}
