package mcb.b2p;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;
import org.junit.jupiter.api.Test;

/** The cached reach maps behind the openness flood stay exact under any sequence of changes. */
class WorldTest {
    @Test void reachMapsStayExact() {
        Random r = new Random(7);
        for (int round = 0; round < 150; round++) {
            // R two in from the box edge, as in a working box, or one in (a cell of the ring may then be outside the box)
            int m = round % 3 == 0 ? 1 : 2;
            World w = new World(new int[] {0, 0, 0, 13, 5, 11}, new int[] {m, m, 13 - m, 11 - m});
            for (int y = 0; y <= 5; y++) w.reach(y);
            byte[] kinds = {World.AIR, World.AIR, World.TERRAIN, World.SHAPE, World.LIFT, World.STRAY};
            for (int i = 0; i < 600; i++) {
                int x = r.nextInt(14), y = r.nextInt(6), z = r.nextInt(12);
                w.set(x, y, z, kinds[r.nextInt(kinds.length)]);
                if (i % 50 == 49) for (int yy = 0; yy <= 5; yy++) {
                    assertArrayEquals(w.outsideReach(yy), w.reach(yy), "round " + round + " step " + i + " level " + yy);
                    for (int xx = 0; xx < 14; xx++) for (int zz = 0; zz < 12; zz++) assertEquals(w.openSlow(xx, yy, zz), w.open(xx, yy, zz));
                }
            }
        }
    }
}
