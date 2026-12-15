package mcb.b2p;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The tamper suite of SPEC §9.6: one mutation of a valid plan each; the validator must reject every mutant with the
 * pinned first failing check id, and accept the controls. Where §9.6 allows two ids the test accepts either.
 */
class TamperTest {
    static void rejects(B2p t, String... ids) {
        Validator.Result r = Validator.check(t, Validator.Mode.FAIL_FAST, false);
        Validator.Failure f = r.first();
        assertNotNull(f, "mutant accepted");
        assertTrue(List.of(ids).contains(f.check), () -> "first failure " + f + ", expected " + List.of(ids));
        assertEquals(1, r.failures.size());
    }
    static void accepts(B2p t) {
        Validator.Result r = Validator.check(t, Validator.Mode.FAIL_FAST, false);
        assertTrue(r.ok(), () -> "control rejected: " + r.first());
    }

    /** The steps of t with edits: insert, delete, replace at indices. */
    static List<B2p.Step> steps(B2p t) { return new ArrayList<>(t.steps); }
    static B2p with(B2p t, List<B2p.Step> s) { return t.withSteps(s); }
    static B2p.Step one(String s) { return Plans.steps(s).get(0); }

    @Test void t01_liftDownNeverLifted() {
        B2p t = Plans.overhang(); var s = steps(t);
        s.add(3, one("LIFT_DOWN(5,0,5)"));                 // terrain under the post, never lifted
        rejects(with(t, s), "V-U1");
    }
    @Test void t02_columnBottomFirst() {
        B2p t = Plans.diag(); var s = steps(t);
        var a = s.get(4); s.set(4, s.get(5)); s.set(5, a);
        rejects(with(t, s), "V-U2");
    }
    @Test void t03_liftDownAfterLaterMove() {
        B2p t = Plans.overhangMove(); var s = steps(t);
        var d = s.remove(5); s.add(d);                     // LIFT_DOWN after the MOVE
        rejects(with(t, s), "V-G2");
    }
    @Test void t04_liftDownDeleted() {
        B2p t = Plans.overhangMove(); var s = steps(t);
        s.remove(5);
        rejects(with(t, s), "V-G2", "V-F1");
        B2p u = Plans.overhang(); var v = steps(u);
        v.remove(5);
        rejects(with(u, v), "V-G2", "V-F1");
    }
    @Test void t05_truncatedMidLift() {
        B2p t = Plans.overhang();
        rejects(with(t, steps(t).subList(0, 4)), "V-F1");   // after the LIFT_UP
        rejects(with(t, steps(t).subList(0, 5)), "V-F1");   // after the served PUT
    }
    @Test void t06_secondPutInLift() {
        B2p t = Plans.overhang(); var s = steps(t);
        s.add(5, one("PUT(7,3,5)"));
        rejects(with(t, s), "V-G2");
        s = steps(t);
        s.add(4, one("PUT(5,1,4)"));                       // before the served PUT: it is "the" served PUT, the real one is the second
        rejects(with(t, s), "V-G2", "V-P8", "V-P2");
    }
    @Test void t07_moveBetweenServedPutAndLiftDown() {
        B2p t = Plans.overhang(); var s = steps(t);
        s.add(5, one("MOVE(6,4,5)"));
        rejects(with(t, s), "V-G2");
    }
    @Test void t08_liftForStartedSlice() {
        B2p w = Plans.world(new int[] {3, 1, 5}, Plans.ARM);
        rejects(Plans.plan(w, Plans.ARM_HEAD + "RETURN(8,2,5,FLAT) LIFT_UP(8,2,5) PUT(8,3,5) LIFT_DOWN(8,2,5)"), "V-P4");
    }
    @Test void t09_servedFromColumnTop() {
        rejects(Plans.gap2(), "V-P2", "V-U2");
    }
    @Test void t10_secondLiftUpBeside() {
        B2p t = Plans.diag(); var s = steps(t);
        s.set(2, one("LIFT_UP(2,2,3)"));
        rejects(with(t, s), "V-S3");
    }
    @Test void t11_threeLiftUps() {
        B2p t = Plans.diag(); var s = steps(t);
        s.add(3, one("LIFT_UP(2,3,2)"));
        rejects(with(t, s), "V-G1");
    }
    @Test void t12_liftUpOffTheFeet() {
        B2p t = Plans.gap(); var s = steps(t);
        s.set(2, one("LIFT_UP(2,2,3)"));
        rejects(with(t, s), "V-S3");
    }
    @Test void t13_course2BeforeCourse1() {
        B2p t = Plans.wallTorch(); var s = steps(t);
        var p = s.remove(5);                               // PUT(2,2,1)
        s.add(3, p);                                       // before PUT(3,1,1), which is in its gate box
        rejects(with(t, s), "V-P6");
    }
    @Test void t14_ringBeforeStatue() {
        rejects(Plans.courtyard2(true), "V-M2", "V-R6");
        // strict mode reports the seal-in at the step that caused it (V-L3), before the unreachable MOVE
        Validator.Result r = Validator.check(Plans.courtyard2(true), Validator.Mode.FAIL_FAST, true);
        assertEquals("V-L3", r.first().check);
    }
    @Test void t15_returnAsMove() {
        B2p t = Plans.twoTowers(); var s = steps(t);
        s.set(8, one("MOVE(3,3,1)"));
        rejects(with(t, s), "V-M2");
    }
    @Test void t16_moveAsReturn() {
        B2p t = Plans.twoTowers(); var s = steps(t);
        s.set(5, one("RETURN(1,2,1,FLAT)"));
        rejects(with(t, s), "V-R3");
    }
    @Test void t17_returnUphill() {
        B2p t = Plans.comb(); var s = steps(t);
        s.set(12, one("RETURN(1,5,1,FLAT)"));
        rejects(with(t, s), "V-R4");
    }
    @Test void t18_attachOneLater() {
        B2p t = Plans.wallTorch(); var s = steps(t);
        var a = s.remove(6); s.add(7, a);
        rejects(with(t, s), "V-A1");
    }
    @Test void t19_supportAbove() {
        B2p t = Plans.overhang();
        t.attach.put(B2p.key(6, 2, 5), B2p.key(6, 3, 5));   // hangs under C
        var s = steps(t);
        s.add(5, one("ATTACH(6,2,5,6,3,5)"));
        rejects(with(t, s), "V-0.2");
    }
    @Test void t20_structuralPutDeleted() {
        B2p t = Plans.ledge(); var s = steps(t);
        s.remove(7);                                       // PUT(3,2,0) STRUCT
        rejects(with(t, s), "V-P2", "V-P6", "V-F4");
    }
    @Test void t21_structuralLiftDown() {
        B2p t = Plans.ledge(); var s = steps(t);
        s.add(9, one("LIFT_DOWN(3,3,0)"));                  // after PUT(3,3,0) STRUCT, from its top
        rejects(with(t, s), "V-U1");
    }
    @Test void t22_roleFlipped() {
        B2p t = Plans.ledge(); var s = steps(t);
        s.set(7, one("PUT(3,2,0)"));                        // SCHEM instead of STRUCT
        rejects(with(t, s), "V-P8");
        s = steps(t);
        s.set(1, one("PUT(0,1,0,STRUCT)"));
        rejects(with(t, s), "V-P8");
    }
    @Test void t23_duplicatePut() {
        B2p t = Plans.tower(); var s = steps(t);
        s.add(one("PUT(2,3,2)"));
        rejects(with(t, s), "V-P1");
    }
    @Test void t24_putFromTwoAway() {
        B2p t = Plans.tower(); var s = steps(t);
        s.set(0, one("MOVE(2,1,0)"));
        rejects(with(t, s), "V-P2");
    }

    @Test void c1_identity() {
        for (B2p t : List.of(Plans.tower(), Plans.overhang(), Plans.courtyard(), Plans.twoTowers(), Plans.wallTorch(), Plans.ledge(),
            Plans.cornerPiece(), Plans.gap(), Plans.diag(), Plans.comb(), Plans.arm(), Plans.courtyard2(false))) accepts(t);
    }
    @Test void c2_swapTwoPutsOfOneSlice() {
        accepts(Plans.row2(false));
        accepts(Plans.row2(true));
    }
    @Test void c3_moveAndBack() {
        B2p t = Plans.courtyard(); var s = steps(t);
        s.add(3, one("MOVE(1,2,1)"));                      // after PUT(2,1,1): feet (2,2,1)
        s.add(4, one("MOVE(2,2,1)"));
        accepts(with(t, s));
    }

    @Test void countAllKeepsGoing() {
        B2p t = Plans.courtyard2(true);
        Validator.Result r = Validator.check(t, Validator.Mode.COUNT_ALL, false);
        assertEquals(t.steps.size(), r.stepsReplayed);
        assertTrue(r.counts.get("V-M2") >= 1);
        assertTrue(r.warnCounts.getOrDefault("V-L3", 0) >= 1);
        assertTrue(r.summary().startsWith("PLANCHECK SUMMARY steps=" + t.steps.size() + " fails="));
        assertTrue(r.first().toString().startsWith("PLANCHECK FAIL step="));
        // a planning input (no steps) passes intake and fails only V-F2, once per cell
        B2p in = Plans.world(new int[] {0, 1, 0}, "2,1,2", "2,2,2");
        Validator.Result e = Validator.check(in, Validator.Mode.COUNT_ALL, false);
        assertEquals(java.util.Map.of("V-F2", 2), e.counts);
    }
}
