package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.schem.Schem;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** (MCB_CLOSESEAL) The fine placement of the block that closes a chamber, where the first spot with a click lies inside it. */
class CloseSealTest {
    /** The chamber: air at x 2..3, y 2..3, z 2..3, bedrock round it, its doorway at (4, 2..3, 2); the cell is the doorway's lower half. */
    static final int X = 4, Y = 2, Z = 2;

    @BeforeAll static void tables() {
        SimplePalette.install();
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);
    }

    /** The player sets out 10 blocks east of the cell. */
    static Builder site(WaterCellTest.World c) {
        for (int y = 1; y <= 4; y++) for (int z = 1; z <= 4; z++) for (int x = 1; x <= 4; x++) {
            boolean inside = x >= 2 && x <= 3 && y >= 2 && y <= 3 && z >= 2 && z <= 3, door = x == X && z == Z && (y == 2 || y == 3);
            if (!inside && !door) c.set.put(WaterCellTest.World.key(x, y, z), SimplePalette.BEDROCK);
        }
        c.put(0, SimplePalette.I_STONE, 64);
        int n = 6, sy = 5;
        char[] ids = new char[n * sy * n];
        ids[((Y - 1) * n + Z) * n + X] = (char) SimplePalette.STONE;
        Grid g = new Grid(0, 1, 0, n, sy, n, ids, 12, 12, 12, 6, SimplePalette.STONE);
        for (int y = g.y0; y < g.y0 + g.ny; y++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) g.set(x, y, z, c.blockAt(x, y, z));
        Site site = new Site(new Target(new Schem(n, sy, n, ids)), 0, 1, 0, Map.of(SimplePalette.I_STONE, 64));
        Site.Stock start = new Site.Stock(SimplePalette.I_AIR, 0, 14, 2, 2, 0);
        start.ax = 14; start.ay = 2; start.az = 2; start.px = 14.5; start.py = 2; start.pz = 2.5;
        site.stock.add(start);
        return new Builder(c, g, site, new WaterCellTest.Rulebook(c), Rules.client(48));
    }

    @Test void theSpotInsideIsSetAside() {
        WaterCellTest.World c = new WaterCellTest.World(6, (char) SimplePalette.STONE, 14.5, 2, 2.5);
        Builder b = site(c);
        b.closeSeal = true;
        assertEquals(false, b.placeClose(X, Y, Z, SimplePalette.STONE, b.spec(SimplePalette.STONE)));
        assertEquals(0, c.blockAt(X, Y, Z));
        assertTrue(b.sealRefused);
        assertTrue(b.badStand.contains(b.g.idx(2, Y, 2)) || b.badStand.contains(b.g.idx(3, Y, 2)) || b.badStand.contains(b.g.idx(2, Y, 3)) || b.badStand.contains(b.g.idx(3, Y, 3)));
    }

    @Test void withoutTheSwitchItIsShutInAsBefore() {
        WaterCellTest.World c = new WaterCellTest.World(6, (char) SimplePalette.STONE, 14.5, 2, 2.5);
        Builder b = site(c);
        b.closeSeal = false;
        assertTrue(b.placeClose(X, Y, Z, SimplePalette.STONE, b.spec(SimplePalette.STONE)));
        assertTrue(c.x() < X, "inside: " + c.x());
    }
}
