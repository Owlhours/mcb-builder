package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** {@link Body#settle} in water one deep: the body comes down and stands (54de4e52 start 4: jump was held, it never landed, and every way asked
 *  for cost 80 ticks). Floor at y = 1, water from y = 2 up. */
class WadeLandTest {
    /** Jump held floats, no key sinks to the floor; a current keeps the body from ever being still. */
    private static final class Pool extends WaterCellTest.World {
        double current;
        Pool() { super(0, (char) SimplePalette.STONE, 3.5, 2.3, 3.5); ground = false; }
        private double top() { double t = 2; while (StateInfo.water[blockAt(3, (int) t, 3)]) t++; return t - 0.4; }
        @Override public void tick() {
            y = jump ? Math.min(y + 0.1, top()) : Math.max(2, y - 0.1);
            vy = jump ? 0.1 : 0;   // (as the game: it bobs, no resting speed)
            ground = y <= 2 && !jump;
            vx = current;
        }
    }
    private Pool w;

    @BeforeEach void pool() {
        SimplePalette.install();
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);
        w = new Pool();
        for (int y = 2; y <= 6; y++) for (int z = 0; z <= 6; z++) for (int x = 0; x <= 6; x++) w.set.put(WaterCellTest.World.key(x, y, z), SimplePalette.AIR);
        water(1);
    }
    private void water(int deep) { for (int y = 2; y < 2 + deep; y++) for (int z = 0; z <= 6; z++) for (int x = 0; x <= 6; x++) w.set.put(WaterCellTest.World.key(x, y, z), SimplePalette.WATER); }

    private Builder bot() {
        int n = 7;
        Target target = new Target(new mcb.schem.Schem(n, 6, n, new char[n * 6 * n]));
        Grid g = new Grid(0, 1, 0, n, 6, n, target.ids, 4, 4, 4, 4, SimplePalette.STONE);
        for (int y = g.y0; y < g.y0 + g.ny; y++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) g.set(x, y, z, w.blockAt(x, y, z));
        return new Builder(w, g, new Site(target, 0, 1, 0, Map.of(SimplePalette.I_MOSS, 64)), null, Rules.client(48));
    }
    private long settle() {
        Builder b = bot();
        long t0 = b.ticks;
        b.settle();
        return b.ticks - t0;
    }

    @Test void waterOneDeepIsStoodIn() {
        long t = settle();
        assertTrue(w.ground, "stands");
        assertTrue(t < 15, "" + t);
    }

    /** Never still: it stands all the same, and soon. */
    @Test void inACurrentToo() {
        w.current = 0.02;
        long t = settle();
        assertTrue(w.ground, "stands");
        assertTrue(t < 25, "" + t);
    }

    /** The head would be under water: up, as before. */
    @Test void deepWaterHoldsItUp() {
        water(3);
        settle();
        assertFalse(w.ground);
        assertTrue(w.y > 4, "" + w.y);
    }

    /** A floor that hurts is not landed on. */
    @Test void notOnAHotFloor() {
        for (int z = 0; z <= 6; z++) for (int x = 0; x <= 6; x++) w.set.put(WaterCellTest.World.key(x, 1, z), SimplePalette.MOSS);
        StateInfo.hazard[SimplePalette.MOSS] = true;
        try { settle(); assertFalse(w.ground); } finally { StateInfo.hazard[SimplePalette.MOSS] = false; }
    }

    /** Afloat for good: one search brings the body to rest, the next ones take no time until a tick has passed. */
    @Test void afloatOneSearchWaitsForAll() {
        water(3);
        Builder b = bot();
        b.search(1, 4, 1, 50);
        long t = b.ticks;
        assertTrue(t > 0, "the first one waits");
        for (int k = 0; k < 20; k++) b.search(k % 7, 4, 5, 50);
        assertEquals(t, b.ticks);
        b.tick();
        b.search(1, 4, 1, 50);
        assertTrue(b.ticks > t + 1, "after a tick it waits again");
    }

    /** Water is not struck: nobody breaks it, and by its hardness the try lasted 3,620 ticks. */
    @Test void waterIsNotStruck() {
        Builder b = bot();
        float was = StateInfo.destroyTime[SimplePalette.WATER];
        StateInfo.destroyTime[SimplePalette.WATER] = 100;
        try {
            long t = b.ticks;
            assertFalse(b.breakBlock(3, 2, 3, 3.5, 2.03, 3.5, b.breakTicks(SimplePalette.WATER)));
            assertEquals(t, b.ticks);
        } finally { StateInfo.destroyTime[SimplePalette.WATER] = was; }
    }
}
