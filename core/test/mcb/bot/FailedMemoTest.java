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

/** The memo of failed cells lets a cell be tried again when what it waited for, a piece of the bot's own or the way to the chests, is settled. */
class FailedMemoTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }

    static Builder builder() {
        Target t = LeftOutTest.wall(new int[] {STONE}, new int[] {STONE}, new int[] {STONE});
        return LeftOutBuilderTest.builder(LeftOut.of(t, new char[3], it -> false, LeftOutTest.SURVIVAL), new char[3], new long[1]);
    }

    @Test void whenThePieceIsGone() {
        Builder b = builder();
        int cell = b.g.idx(3, 2, 0), piece = b.g.idx(3, 0, 0);
        b.g.cur[piece] = (char) MOSS; b.scaffold.add(piece);
        b.deferWhy = "scaffold below";
        b.noteOwn(cell, Builder.DEFER);
        assertFalse(b.ownGone(cell), "it stands yet");
        b.g.cur[piece] = 0; b.scaffold.remove(piece);
        assertTrue(b.ownGone(cell));
    }

    @Test void whenNoLongerStranded() {
        Builder b = builder();
        int cell = b.g.idx(3, 0, 0);
        b.stranded = true;
        b.deferWhy = "stranded";
        b.noteOwn(cell, Builder.DEFER);
        assertFalse(b.ownGone(cell));
        b.stranded = false;
        assertTrue(b.ownGone(cell));
    }

    @Test void notForOtherReasons() {
        Builder b = builder();
        int cell = b.g.idx(3, 0, 0);
        b.stranded = true;
        b.deferWhy = "could not get to the spot";
        b.noteOwn(cell, Builder.DEFER);
        b.stranded = false;
        assertFalse(b.ownGone(cell));
    }
}
