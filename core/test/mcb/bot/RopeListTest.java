package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The rope's list handling ({@link Scaffolds#ropeTaken}, {@link Scaffolds#ropeDropSince}) where a nested take-down
 *  (removeScaffold -> tunnelTo -> undoRope, int2) changes the rope under the outer loop: the IndexOutOfBounds int2
 *  fixed in undoRopeImpl, and the same shape in hungWayBack. Entries are the rope's int[8]: kind, back stance x,y,z,
 *  far end x,y,z, cell. */
class RopeListTest {
    static int[] piece(int cell) { return new int[] {Nav.PILLAR, 0, 64, 0, 0, 65 + cell, 0, cell}; }

    static ArrayList<int[]> rope(int n) {
        ArrayList<int[]> r = new ArrayList<>();
        for (int k = 0; k < n; k++) r.add(piece(k));
        return r;
    }

    @Test void takesDownTheLastPieceAsBefore() {
        ArrayList<int[]> r = rope(3);
        int[] top = r.get(r.size() - 1);
        assertTrue(Scaffolds.ropeTaken(r, top));
        assertEquals(2, r.size());
        assertEquals(1, r.get(r.size() - 1)[7]);
    }

    @Test void nestedTakeDownEmptiedTheRope() {
        // the outer loop holds the top entry; a nested take-down then emptied the rope (int2, client env)
        ArrayList<int[]> r = rope(3);
        int[] e = r.get(r.size() - 1);
        r.clear();
        // what the code did before int2: remove(size - 1) on an empty list
        assertThrows(IndexOutOfBoundsException.class, () -> new ArrayList<int[]>().remove(-1));
        assertFalse(Scaffolds.ropeTaken(r, e));   // now: nothing to remove, no exception
        assertTrue(r.isEmpty());
    }

    @Test void nestedTakeDownChangedTheRope() {
        // a nested take-down took the entry already and put new pieces on (its own way): the outer loop must not take
        // the newer last piece in place of its own
        ArrayList<int[]> r = rope(3);
        int[] e = r.get(2);
        r.remove(2);
        int[] newer = piece(9);
        r.add(newer);
        assertFalse(Scaffolds.ropeTaken(r, e));
        assertEquals(3, r.size());
        assertSame(newer, r.get(2));
        // ... and when the entry is still there but no longer last, it goes and the others keep their order
        ArrayList<int[]> q = rope(4);
        int[] mid = q.get(1);
        assertTrue(Scaffolds.ropeTaken(q, mid));
        assertEquals(List.of(0, 2, 3), q.stream().map(a -> a[7]).toList());
    }

    @Test void identityNotEqualContent() {
        // an entry with the same numbers is another piece record: only the entry itself is removed
        ArrayList<int[]> r = rope(2);
        assertFalse(Scaffolds.ropeTaken(r, piece(1)));
        assertEquals(2, r.size());
    }

    @Test void dropSinceKeepsTheOlderPieces() {
        ArrayList<int[]> r = rope(5);
        assertEquals(3, Scaffolds.ropeDropSince(r, 2));
        assertEquals(List.of(0, 1), r.stream().map(a -> a[7]).toList());
        assertEquals(0, Scaffolds.ropeDropSince(r, 2));   // nothing new
    }

    @Test void dropSinceAfterTheRopeShrank() {
        // the climb back's travel took the rope down below where it stood (a nested undoRope): nothing to drop, no
        // subList(n0, size) with n0 > size (IllegalArgumentException / IndexOutOfBounds)
        ArrayList<int[]> r = rope(5);
        r.subList(1, 5).clear();
        assertEquals(0, Scaffolds.ropeDropSince(r, 4));
        assertEquals(1, r.size());
        r.clear();
        assertEquals(0, Scaffolds.ropeDropSince(r, 3));
    }
}
