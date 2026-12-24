package mcb.build;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mcb.schem.Schem;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A person changed the build while the job stood still: what is needed is counted from the cells as they are,
 *  so nothing has to be saved about the cells that were finished. */
class BuildChangedTest {
    private static final List<String> ADDED = new ArrayList<>();

    @BeforeAll static void tables() {
        SimplePalette.install();
        for (String[] l : new String[][] {Site.LOOSE, Site.DEPOT_LOOSE}) for (String b : l) if (StateInfo.defaults.putIfAbsent(b, MOSS) == null) ADDED.add(b);   // (Site looks these up)
    }
    @AfterAll static void restore() { ADDED.forEach(StateInfo.defaults::remove); }

    static Map<Integer, Integer> needed(Target t, char... now) { return new Site(t, 0, 0, 0, Map.of()).stillNeeded((x, y, z) -> now[t.index(x, y, z)]); }

    @Test void whatWasTakenOutOrReplacedIsNeededAgainAndWhatWasAddedIsNot() {
        char p = (char) PLANKS, s = (char) STONE;
        Target t = new Target(new Schem(4, 1, 1, new char[] {p, p, p, p}));
        int planks = StateInfo.item[PLANKS];
        assertEquals(Map.of(planks, 2), needed(t, p, p, (char) 0, (char) 0), "half built");
        assertEquals(Map.of(planks, 3), needed(t, p, (char) 0, (char) 0, (char) 0), "one taken out");
        assertEquals(Map.of(planks, 3), needed(t, p, s, (char) 0, (char) 0), "one replaced by stone");
        assertEquals(Map.of(planks, 1), needed(t, p, p, p, (char) 0), "one placed by a person");
    }
}
