package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A build from the inventory alone has a stand-in for its containers, the start cell: a survey does not click there. */
class SurveyStandInTest {
    private static final Map<String, Integer> DEFAULTS = new java.util.HashMap<>();
    @BeforeAll static void tables() {
        SimplePalette.install();
        DEFAULTS.putAll(StateInfo.defaults);
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);   // (the palette has two of them)
    }
    @AfterAll static void untables() { StateInfo.defaults.keySet().retainAll(DEFAULTS.keySet()); }

    static int clicks(boolean chest) {
        int[] clicks = {0};
        WaterCellTest.World c = new WaterCellTest.World(1, (char) SimplePalette.STONE, 0.5, 2, 5.5) {
            @Override public void clickUse() { clicks[0]++; }
        };
        if (chest) c.set.put(WaterCellTest.World.key(0, 2, 4), SimplePalette.CHEST);
        Target t = new Target(new mcb.schem.Schem(1, 1, 1, new char[] {(char) SimplePalette.STONE}));
        Grid g = new Grid(0, 2, 0, 1, 1, 1, t.ids, 12, 12, 12, 12, SimplePalette.STONE);
        for (int y = g.y0; y < g.y0 + g.ny; y++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) g.set(x, y, z, c.blockAt(x, y, z));
        Site site = new Site(t, 0, 2, 0, Map.of());
        Site.Stock s = new Site.Stock(SimplePalette.I_AIR, 0, 0, 2, chest ? 4 : 5, 0);
        s.ax = 0; s.ay = 2; s.az = 5; s.px = 0.5; s.py = 2; s.pz = chest ? 4.5 : 5.5;
        site.looseStates = java.util.Arrays.stream(site.looseStates).distinct().toArray();
        site.stock.add(s);
        Builder b = new Builder(c, g, site, new WaterCellTest.Rulebook(c), Rules.client(48));
        b.survey();
        assertEquals(1, b.stock.size());
        return clicks[0];
    }

    @Test void onlyAContainerIsClicked() {
        assertEquals(0, clicks(false));
        assertEquals(1, clicks(true));
    }
}
