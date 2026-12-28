package mcb.bot;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.Target;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Client sites: outside the box a block that only changed its state is not the bot's own temporary block; one it put there by mistake is. */
class StrayOutsideTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }

    static Builder builder() {
        Target t = LeftOutTest.wall(new int[] {STONE});
        return LeftOutBuilderTest.builder(LeftOut.of(t, new char[1], it -> false, LeftOutTest.SURVIVAL), new char[1], new long[1]);
    }

    static boolean stray(Builder b, int x, int y, int z, int... states) {
        for (int s : states) b.onBlockChange(x, y, z, s);
        b.reconcile();
        return b.scaffold.contains(b.g.idx(x, y, z));
    }

    @Test void whatStoodThereIsLeftAlone() {
        Builder b = builder();
        b.g.cur[b.g.idx(6, 0, 0)] = (char) GATE_SHUT;
        assertFalse(stray(b, 6, 0, 0, GATE_OPEN, GATE_SHUT), "a gate opened and shut");
        b.g.cur[b.g.idx(6, 1, 0)] = (char) LADDER_NORTH;
        assertFalse(stray(b, 6, 1, 0, LADDER_SOUTH), "leaves, say, with another distance");
    }

    @Test void whatTheWorldPutsThereIsLeftAlone() {
        assertFalse(stray(builder(), 6, 0, 0, LANTERN), "not a block of the build, nor a loose one");
    }

    @Test void misplacedBlocksAreTakenDown() {
        Builder b = builder();
        assertTrue(stray(b, 6, 0, 0, STONE), "a block of the build");
        assertTrue(stray(b, 6, 0, 1, MOSS), "a loose block");
        assertTrue(stray(b, 6, 0, 2, WATER_FLOW, STONE), "in running water");
        assertTrue(stray(b, 6, 0, 3, SLAB_BOTTOM, 0, STONE), "where a block went before");
    }

    @Test void inTheBoxAsBefore() {
        Builder b = builder();
        b.g.cur[b.g.idx(3, 0, 0)] = (char) DIRT;
        assertTrue(stray(b, 3, 0, 0, GRASS));
    }
}
