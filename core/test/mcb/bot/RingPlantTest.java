package mcb.bot;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.game.Client;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Loose ground plants in the ring one round the box are cleared before a gathered build: a fern beside a cell takes the click
 * meant for it. Nothing else out there is touched. (The palette has no plant: states of it are renamed, and
 * made walked through and replaceable as the real ones are, to stand for a grass, a vine, glow lichen and a snow layer.)
 */
class RingPlantTest {
    static final int PLANT = LADDER_NORTH, VINE = LADDER_SOUTH, LICHEN = HATCH_OPEN, SNOW = TORCH;
    static final int[] STANDINS = {PLANT, VINE, LICHEN, SNOW};
    static final String[] NAMES = {"short_grass", "vine", "glow_lichen", "snow"};
    static final String[] wasName = new String[4];
    static final boolean[] wasThrough = new boolean[4], wasReplaceable = new boolean[4];

    @BeforeAll static void tables() {
        LeftOutTest.tables();
        for (int i = 0; i < 4; i++) {
            int s = STANDINS[i];
            wasName[i] = StateInfo.blockName[s]; wasThrough[i] = StateInfo.walkThrough[s]; wasReplaceable[i] = StateInfo.replaceable[s];
            StateInfo.blockName[s] = NAMES[i]; StateInfo.walkThrough[s] = true; StateInfo.replaceable[s] = true;
        }
    }
    @AfterAll static void restore() {
        for (int i = 0; i < 4; i++) { int s = STANDINS[i]; StateInfo.blockName[s] = wasName[i]; StateInfo.walkThrough[s] = wasThrough[i]; StateInfo.replaceable[s] = wasReplaceable[i]; }
        LeftOutTest.restore();
    }

    /** A box of one cell at (3, 0, 0), to be stone and empty now. */
    static Builder builder() {
        Target t = LeftOutTest.wall(new int[] {STONE});
        char[] now = {0};
        // LeftOutBuilderTest's builder, but the world holds what the grid holds: nothing this player does changes it
        Builder like = LeftOutBuilderTest.builder(LeftOut.of(t, now, it -> false, LeftOutTest.SURVIVAL), now, new long[1]);
        Grid g = like.g;
        Client still = LeftOutBuilderTest.standing(new long[1]);
        Client player = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] {Client.class}, (p, m, a) -> {
            if (m.getName().equals("forceHit")) return null;
            if (m.getName().equals("blockAt") && (int) a[1] >= 0) return g.in((int) a[0], (int) a[1], (int) a[2]) ? (int) g.cur[g.idx((int) a[0], (int) a[1], (int) a[2])] : 0;
            return m.invoke(still, a);
        });
        Builder b = new Builder(player, g, like.site, new LeftOutBuilderTest.AnyClick(), Rules.client(48));
        b.g.cur[b.g.idx(2, 0, 0)] = (char) PLANT;    // a plant beside the box
        b.g.cur[b.g.idx(4, 0, 1)] = (char) PLANT;    // and one at its corner
        b.g.cur[b.g.idx(1, 0, 0)] = (char) PLANT;    // two away
        b.g.cur[b.g.idx(4, 0, 0)] = (char) VINE;    // takes a click too, but may be somebody's decoration
        b.g.cur[b.g.idx(2, 0, 1)] = (char) LICHEN;
        b.g.cur[b.g.idx(2, 0, -1)] = (char) SNOW;
        b.g.cur[b.g.idx(3, 0, 1)] = (char) STONE;
        b.g.cur[b.g.idx(3, 0, -1)] = (char) WATER;
        return b;
    }

    /** The cells a clear tried to break (this player never gets a block down, so each is reported as left). */
    static List<String> tried(List<int[]> left) {
        List<String> out = new ArrayList<>();
        for (int[] c : left) out.add(c[0] + " " + c[1] + " " + c[2]);
        out.sort(null);
        return out;
    }

    @Test void onlyTheLoosePlantsOfTheRingAreCleared() {
        Builder b = builder();
        boolean[] may = new boolean[1];
        List<int[]> left = b.clearRingPlants(i -> { may[0] |= b.mayBreak(2, 0, 0); return true; });
        assertEquals(List.of("2 0 0", "4 0 1"), tried(left));
        assertTrue(may[0], "the plant may be broken while the ring is cleared");
    }

    @Test void outsideThatItMayNotBeBroken() {
        Builder b = builder();
        assertFalse(b.mayBreak(2, 0, 0));
        b.clearRingPlants(i -> false);
        assertFalse(b.mayBreak(2, 0, 0));
    }

    @Test void aPlainClearStaysInTheBox() {
        assertEquals(List.of(), tried(builder().clearBox(i -> true)));
    }

    @Test void theCallersRuleStillHolds() {
        assertEquals(List.of(), tried(builder().clearRingPlants(i -> false)));
    }

    /** At the end: only the plant right beside a cell that is still missing, and none once nothing is. */
    @Test void atTheEndOnlyBesideABadCell() {
        Builder b = builder();
        assertEquals(List.of(), tried(b.clearRingAtBadCells()), "nobody allowed it");
        b.ringPlantsAtRepair(i -> true);
        assertEquals(List.of("2 0 0"), tried(b.clearRingAtBadCells()));
        b.g.cur[b.g.idx(3, 0, 0)] = (char) STONE;
        assertEquals(List.of(), tried(b.clearRingAtBadCells()));
        assertFalse(b.mayBreak(2, 0, 0));
    }
}
