package mcb.b2p;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** The fuzz corpus generators (SPEC §9.1, F1-F5): pure functions of (family, seed), every case a valid planning
 *  input (passes the validator's intake; with no steps only V-F2 fails), few skips, and pinned output. */
class CorpusTest {
    static final int SEEDS = Integer.getInteger("mcb.b2pCorpusSeeds", 300);

    @Test void deterministicAndValidInputs() {
        for (String f : Corpus.FAMILIES) {
            int skipped = 0;
            for (long s = 0; s < SEEDS; s++) {
                B2p a = Corpus.generate(f, s), b = Corpus.generate(f, s);
                if (a == null) { assertEquals(null, b); skipped++; continue; }
                assertEquals(a.text(), b.text(), f + " seed " + s + " not repeatable");
                assertEquals(a.text(), B2p.parse(a.text()).text(), "text round trip");
                Validator.Result r = Validator.check(a, Validator.Mode.COUNT_ALL, false);
                assertEquals(Map.of("V-F2", a.cells.size()), r.counts, f + " seed " + s + ": " + r.first());
                assertTrue(a.cells.size() >= 1);
                for (long c : a.cells.keySet()) assertTrue(B2p.ky(c) >= 1, "a cell under the plate");
            }
            assertTrue(skipped < SEEDS / 2, f + ": " + skipped + " skipped");
        }
    }

    /** The shapes the families promise, on a few seeds. */
    @Test void familyShapes() {
        for (long s = 0; s < 50; s++) {
            B2p f1 = Corpus.generate("F1", s);
            if (f1 != null) {
                assertTrue(f1.cells.size() >= 2 && f1.cells.size() <= 15);
                for (long c : f1.cells.keySet()) assertEquals(0, B2p.kz(c));
            }
            B2p f2 = Corpus.generate("F2", s);
            assertNotNull(f2);
            int w = f2.start[0] + 1;
            assertTrue(w >= 8 && w <= 19);
            for (int x = 0; x < w - 1; x++) assertTrue(f2.cells.containsKey(B2p.key(x, 1, 0)));
            B2p f3 = Corpus.generate("F3", s);
            assertEquals(-2, f3.start[0]); assertEquals(-2, f3.start[2]);
            assertTrue(f3.cells.containsKey(B2p.key(0, 2, 0)), "ring");
            for (String f : new String[] {"F4", "F5"}) {
                B2p t = Corpus.generate(f, s);
                int cap = f.equals("F4") ? 7 : 11, lim = f.equals("F4") ? 10 : 14, max = f.equals("F4") ? 52 : 96;
                assertTrue(t.cells.size() <= max);
                for (long c : t.cells.keySet()) {
                    assertTrue(B2p.ky(c) >= 1 && B2p.ky(c) <= cap);
                    assertTrue(B2p.kx(c) >= 1 && B2p.kx(c) <= lim && B2p.kz(c) >= 1 && B2p.kz(c) <= lim);
                }
            }
        }
    }

    /** Pins the generators' output (a hash over seeds 0..99 of every family). A change here changes the shared
     *  corpus the reference is run on: update the value only on purpose, and say so to the lead. */
    @Test void pinned() {
        long h = 1125899906842597L;
        for (String f : Corpus.FAMILIES) for (long s = 0; s < 100; s++) {
            B2p t = Corpus.generate(f, s);
            String x = t == null ? f + s + "skipped" : t.text();
            for (int i = 0; i < x.length(); i++) h = 31 * h + x.charAt(i);
        }
        assertEquals(PINNED, h);
    }
    static final long PINNED = -6677591856579305467L;
}
