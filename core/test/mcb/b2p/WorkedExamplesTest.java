package mcb.b2p;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The worked examples of SPEC §11 as hand-made plans: each validates (fail-fast and count-all, no V-L3 warning)
 *  and has the metrics and signature the spec states. */
class WorkedExamplesTest {
    static Validator.Result valid(B2p t) {
        Validator.Result r = Validator.check(t, Validator.Mode.FAIL_FAST, true);
        assertTrue(r.ok(), () -> "not valid: " + r.first());
        Validator.Result all = Validator.check(t, Validator.Mode.COUNT_ALL, true);
        assertEquals(0, all.failCount());
        assertEquals(t.steps.size(), all.stepsReplayed);
        assertEquals(r.metrics.toString(), all.metrics.toString());
        assertEquals(r.metrics.toString(), Metrics.of(t).toString());
        return r;
    }

    @Test void tower() {
        Metrics m = valid(Plans.tower()).metrics;
        assertEquals(4, m.steps); assertEquals(1, m.moves); assertEquals(0, m.lifts); assertEquals(0, m.returns);
        assertEquals(3, m.jumpPlaces); assertEquals(4, m.peakY); assertEquals(4, m.finalY);
        assertEquals("ABC", Plans.signature(Plans.tower(), s -> (char) ('A' + s.y - 1)));
    }

    @Test void overhang() {
        Metrics m = valid(Plans.overhang()).metrics;
        assertEquals(1, m.lifts); assertEquals(1, m.liftsSide1); assertEquals(1, m.liftUp); assertEquals(1, m.liftDown);
        assertEquals(0, m.returns); assertEquals(1, m.edgePlaces);
        assertEquals("AB.C", Plans.signature(Plans.overhang(), s -> (char) ('A' + s.y - 1)));
    }

    @Test void courtyard() {
        B2p t = Plans.courtyard();
        Metrics m = valid(t).metrics;
        assertEquals(0, m.lifts); assertEquals(0, m.returns);
        assertEquals("F".repeat(25) + "I" + "W".repeat(16), Plans.signature(t, s -> s.y == 1 ? 'F' : s.x == 3 && s.z == 3 ? 'I' : 'W'));
        valid(Plans.courtyard2(false));
    }

    @Test void twoTowers() {
        B2p t = Plans.twoTowers();
        Metrics m = valid(t).metrics;
        assertEquals(10, m.steps); assertEquals(2, m.moves); assertEquals(1, m.returns); assertEquals(1, m.returnsDrop);
        assertEquals(0, m.dropSum); assertEquals(0, m.dropMax); assertEquals(0, m.lifts); assertEquals(4, m.peakY);
        assertEquals("QQQTTT-T", Plans.signature(t, s -> s.y == 1 ? 'Q' : 'T'));
    }

    @Test void wallTorch() {
        B2p t = Plans.wallTorch();
        Metrics m = valid(t).metrics;
        assertEquals(1, m.attach); assertEquals(9, m.putSchem);
        assertEquals("WWWWWtWWWW", Plans.signature(t, s -> s.kind == B2p.Kind.ATTACH ? 't' : 'W'));
    }

    @Test void ledgeAndCorner() {
        Metrics m = valid(Plans.ledge()).metrics;
        assertEquals(2, m.putStruct); assertEquals(0, m.lifts); assertEquals(0, m.returns); assertEquals(2, m.moves);
        assertEquals(1, valid(Plans.cornerPiece()).metrics.putStruct);
    }

    @Test void fixtures() {
        assertEquals(1, valid(Plans.gap()).metrics.liftsUnder);
        Metrics d = valid(Plans.diag()).metrics;
        assertEquals(1, d.liftsSide2); assertEquals(2, d.liftUp); assertEquals(2, d.liftDown);
        Metrics c = valid(Plans.comb()).metrics;
        assertEquals(1, c.returnsFlat); assertEquals(3, c.dropMax);
        valid(Plans.arm());
        valid(Plans.row2(false));
        valid(Plans.overhangMove());
    }
}
