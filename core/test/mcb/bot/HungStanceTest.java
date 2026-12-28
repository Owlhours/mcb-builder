package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.Map;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.game.Vec3;
import mcb.schem.Schem;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A stand on a loose block hung in the air (Stances, step 4), for a block out over a drop with no ground under it. */
class HungStanceTest {
    static final int X = 11, Y = 9, Z = 4;

    @BeforeAll static void tables() {
        SimplePalette.install();
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);
    }

    /** A player with loose blocks on the west end of a platform, whom no key moves. */
    static final class Still extends OwnToolsTest.Inv {
        Grid g;
        @Override public double x() { return 1.5; }
        @Override public double y() { return 9; }
        @Override public double z() { return 4.5; }
        @Override public Vec3 eye() { return new Vec3(1.5, 10.62, 4.5); }
        @Override public int blockAt(int x, int y, int z) { return g.get(x, y, z); }
    }

    /** Nothing in the world but the platform (x 0..4, its top at y = 9) and the block at (X, Y, Z). */
    static Builder site() {
        int sx = 14, sy = 12, sz = 9;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, new char[sx * sy * sz], 4, 4, 4, 4, SimplePalette.STONE);
        java.util.Arrays.fill(g.cur, (char) 0);
        for (int z = 2; z <= 6; z++) for (int x = 0; x <= 4; x++) g.set(x, 8, z, SimplePalette.STONE);
        g.set(X, Y, Z, SimplePalette.STONE);
        Still c = new Still();
        c.g = g;
        for (int k = 0; k < 4; k++) c.put(k, SimplePalette.I_MOSS, 64);
        return new Builder(c, g, new Site(new Target(new Schem(sx, sy, sz, new char[sx * sy * sz])), 0, 1, 0, Map.of()), new HomeStandTest.NoOracle());
    }

    @Test void theWalkMaySearchAsFarAsThePlanDid() {
        Builder b = site();
        b.badStand.add(b.g.idx(X, Y + 1, Z));   // (not on the block itself)
        b.hungWalk = true;
        BuildState.Stance st = b.planStance(X, Y, Z, null, true);
        assertNotNull(st);
        assertEquals(0, st.column);
        assertEquals(6000, st.effort, st.x + "," + st.y + "," + st.z);
        b.hungWalk = false;
        assertEquals(0, b.planStance(X, Y, Z, null, true).effort);
    }

    /** MCB_HUNGNEAR: the spot taken is one beside the block, not one two columns off. */
    @Test void theNearestSpotIsTried() {
        assertEquals(1, distance(true));
        assertEquals(8, distance(false), "as before without the switch: (2,2) off");
    }
    static int distance(boolean near) {
        Builder b = site();
        b.hungNear = near;
        b.badStand.add(b.g.idx(X, Y + 1, Z));
        BuildState.Stance st = b.planStance(X, Y, Z, null, true);
        return (st.x - X) * (st.x - X) + (st.z - Z) * (st.z - Z);
    }
}
