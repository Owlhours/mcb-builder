package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mcb.build.ItemInfo;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.schem.Schem;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A cell already begun whose next item is used up and in no container: the owner is asked for it, as for the first click's. */
class BegunCellTest {
    @BeforeAll static void tables() {
        SimplePalette.install();
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);
    }

    /** What doCell asks for with `target` wanted at (3, 0, 0) and `now` there; the player stands beside it with loose blocks only. */
    static List<Integer> asked(int target, int now) {
        char[] tgt = {(char) target};
        Site site = new Site(new Target(new Schem(1, 1, 1, tgt)), 3, 0, 0, Map.of(SimplePalette.I_MOSS, 64));
        Site.Stock here = new Site.Stock(SimplePalette.I_AIR, 0, 0, 0, 0, 0);
        here.px = here.pz = 0.5;
        site.stock.add(here);
        Grid g = new Grid(3, 0, 0, 1, 1, 1, tgt, -4, -6, 16, 13, 8, SimplePalette.GRASS, true);
        g.cur[g.idx(3, 0, 0)] = (char) now;
        Builder b = new Builder(LeftOutBuilderTest.standing(new long[1]), g, site, new LeftOutBuilderTest.AnyClick(), Rules.client(48));
        List<Integer> asked = new ArrayList<>();
        b.shortage = item -> { asked.add(item); return false; };
        b.doCell(g.idx(3, 0, 0));
        return asked;
    }

    @Test void thePlantOfAnEmptyPot() {
        int pot = SimplePalette.TORCH, potted = SimplePalette.LANTERN;   // (stand for a flower pot and a potted plant, which the palette lacks)
        int was = StateInfo.contentItem[potted], item = StateInfo.item[potted];
        StateInfo.item[potted] = StateInfo.item[pot];
        StateInfo.contentItem[potted] = SimplePalette.I_GLASS;
        StateInfo.defaults.put("flower_pot", pot);
        try { assertEquals(List.of(SimplePalette.I_GLASS), asked(potted, pot)); }
        finally { StateInfo.contentItem[potted] = was; StateInfo.item[potted] = item; StateInfo.defaults.remove("flower_pot"); }
    }

    @Test void theOtherHalfOfADoubleSlab() {
        assertEquals(List.of(SimplePalette.I_SLAB), asked(SimplePalette.SLAB_DOUBLE, SimplePalette.SLAB_BOTTOM));
    }
}
