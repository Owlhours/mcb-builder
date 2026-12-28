package mcb.build;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** (80.2) Several bots with chests of their own: the work tools of the one depot, dealt out by who owns the cells (buckets are not: one bot
 *  pours, MCB_MULTIPOUR). The torch and lantern items stand in for the water bucket and the iron hoe. */
class SharedWorkTest {
    private static String hoeWas;
    private static int bucketWas;
    @BeforeAll static void tables() {
        LeftOutTest.tables();
        bucketWas = ItemInfo.WATER_BUCKET; ItemInfo.WATER_BUCKET = I_TORCH;
        hoeWas = ItemInfo.name[I_LANTERN]; ItemInfo.name[I_LANTERN] = "iron_hoe";
        StateInfo.workTool[GRASS] = 4;
    }
    @AfterAll static void restore() {
        ItemInfo.WATER_BUCKET = bucketWas; ItemInfo.name[I_LANTERN] = hoeWas; StateInfo.workTool[GRASS] = 0;
        LeftOutTest.restore();
    }

    @Test void toolsGoToTheOwnersAndNoBuckets() {
        Target t = LeftOutTest.wall(new int[] {WATER, WATER, WATER, PLANKS, GRASS, WATER});
        int[] owner = {0, 0, 0, 1, 1, 2};
        Site site = new Site(t, 0, 0, 0);
        assertEquals(4, site.requirements().get(I_TORCH));
        assertEquals(2, site.requirements().get(I_LANTERN));
        assertEquals(List.of(Map.of(), Map.of(I_LANTERN, 6), Map.of()), site.sharedWork(owner, 3, 4, 0.05));   // (2 + 4 hoes)
    }
}
