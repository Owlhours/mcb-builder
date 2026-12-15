package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Checks that {@link NavQueue} hands entries out in non-decreasing priority order in every supported form. */
class NavQueueOrderTest {
    private static final boolean[] MODES = {false, true};

    private static long entry(int priority, int cell) {
        return ((long) priority << 32) | (cell & 0xffffffffL);
    }

    private static int priority(long entry) {
        return (int) (entry >>> 32);
    }

    private static long[] scrambledEntries(int count) {
        long[] entries = new long[count];
        for (int i = 0; i < count; i++) {
            int p = (i * 37 + (i % 11) * 23 + (i / 7) * 5) % 97;
            entries[i] = entry(p, i);
        }
        return entries;
    }

    private static void pushAll(NavQueue queue, long[] entries) {
        for (long entry : entries) queue.push(entry);
    }

    private static void assertPopsSorted(NavQueue queue, long[] entries) {
        long[] expected = entries.clone();
        Arrays.sort(expected);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], queue.pop(), "pop " + i);
        }
        assertEquals(0, queue.size());
    }

    @Test void popsInNonDecreasingPriorityOrderForScrambledInsertions() {
        long[] entries = scrambledEntries(1200);
        for (boolean pf : MODES) {
            NavQueue queue = new NavQueue(pf);
            pushAll(queue, entries);
            assertEquals(entries.length, queue.size());

            long[] expected = entries.clone();
            Arrays.sort(expected);
            int previousPriority = -1;
            for (int i = 0; i < expected.length; i++) {
                long actual = queue.pop();
                int actualPriority = priority(actual);
                assertTrue(actualPriority >= previousPriority, "priority went backwards at pop " + i);
                previousPriority = actualPriority;
                assertEquals(expected[i], actual, "entry " + i);
            }
            assertEquals(0, queue.size());
        }
    }

    @Test void handlesDuplicatePrioritiesAndEqualEntries() {
        long[] entries = {
            entry(5, 9), entry(5, 2), entry(1, 7), entry(5, 2), entry(3, 4),
            entry(5, 7), entry(1, 3), entry(8, 0), entry(5, 2), entry(3, 1)
        };
        for (boolean pf : MODES) {
            NavQueue queue = new NavQueue(pf);
            pushAll(queue, entries);
            assertEquals(entries.length, queue.size());
            assertPopsSorted(queue, entries);
        }
    }

    @Test void growsBeyondInitialCapacityWithoutBreakingOrder() {
        int count = 1500;
        long[] entries = new long[count];
        for (int i = 0; i < count; i++) {
            int p = (i * 53 + (i / 3) * 17 + (i % 11)) % 211;
            entries[i] = entry(p, i);
        }
        for (boolean pf : MODES) {
            NavQueue queue = new NavQueue(pf);
            for (int i = count - 1; i >= 0; i--) queue.push(entries[i]);
            assertEquals(count, queue.size());
            assertPopsSorted(queue, entries);
        }
    }

    @Test void clearEmptiesAndQueueCanBeReused() {
        long[] first = scrambledEntries(700);
        long[] second = {
            entry(50, 2), entry(3, 9), entry(50, 1), entry(3, 4), entry(7, 0)
        };
        for (boolean pf : MODES) {
            NavQueue queue = new NavQueue(pf);
            pushAll(queue, first);
            assertEquals(first.length, queue.size());
            queue.clear();
            assertEquals(0, queue.size());

            pushAll(queue, second);
            assertEquals(second.length, queue.size());
            assertPopsSorted(queue, second);

            long single = entry(7, 7);
            queue.push(single);
            assertEquals(1, queue.size());
            assertEquals(single, queue.pop());
            assertEquals(0, queue.size());
        }
    }

    @Test void drainReturnsEveryEntryAndLeavesQueueReusable() {
        long[] entries = scrambledEntries(600);
        long[] next = {
            entry(9, 1), entry(2, 5), entry(9, 0), entry(2, 3), entry(9, 1)
        };
        for (boolean pf : MODES) {
            NavQueue queue = new NavQueue(pf);
            pushAll(queue, entries);
            long[] drained = queue.drain();
            assertEquals(entries.length, drained.length);
            assertEquals(0, queue.size());

            long[] expected = entries.clone();
            long[] actual = drained.clone();
            Arrays.sort(expected);
            Arrays.sort(actual);
            assertArrayEquals(expected, actual);

            pushAll(queue, next);
            assertEquals(next.length, queue.size());
            assertPopsSorted(queue, next);
        }
    }
}
