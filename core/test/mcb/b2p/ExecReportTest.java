package mcb.b2p;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** The today report's counters on a small hand-made execution trace. */
class ExecReportTest {
    @Test void countsEachInvariantApart() {
        // a post (2,1,2)-(2,2,2), a ground cell (3,1,2), a torch on top of the post (2,3,2)
        B2p w = Plans.world(new int[] {0, 1, 2}, "2,1,2", "2,2,2", "3,1,2", "2,3,2>2,2,2");
        B2p t = Plans.plan(w,
            "MOVE(1,1,2) "
            + "PUT(2,2,2) "                // course 2 before course 1 under it: inv3_p6 (and from a non-legal stance: mv_p2)
            + "LIFT_UP(1,1,2) "            // scaffold at the feet
            + "MOVE(1,2,2) "               // moves with scaffold standing: inv8_move_temp, piece moved
            + "PUT(2,1,2) "
            + "PUT(3,1,2) "                // the piece stood across 2 PUTs: inv8_pieces_multi
            + "LIFT_DOWN(1,1,2) "          // out of the model's reach from (1,2,2) (it is the cell under the feet): mv_u2
            + "BREAK(3,1,2) PUT(3,1,2) "   // a durable break: inv2_schem
            + "PLACE(0,1,0) "              // a stray
            + "MOVE(2,3,2) "
            + "ATTACH(2,3,2,2,2,2) "       // not right after its support's PUT: inv4_a1
            + "LIFT_UP(4,1,0)");           // not at the feet (mv_s3), left standing (inv9_left)
        ExecReport r = ExecReport.run(t);
        assertEquals(4, r.c.get("puts"));
        assertEquals(1, r.c.get("inv3_p6"));
        assertEquals(3, r.c.get("mv_p2"));     // PUTs from where the bot stands, not from the top of the last cell
        assertEquals(2, r.c.get("scaf_up"));
        assertEquals(1, r.c.get("inv8_move_temp"));
        assertEquals(1, r.c.get("inv8_pieces_moved"));
        assertEquals(1, r.c.get("inv8_pieces_multi"));
        assertEquals(1, r.c.get("mv_u2"));
        assertEquals(1, r.c.get("inv2_schem"));
        assertEquals(0, r.c.get("inv2_terrain"));
        assertEquals(1, r.c.get("strays"));
        assertEquals(1, r.c.get("inv4_a1"));
        assertEquals(0, r.c.get("inv4_overtaken"));
        assertEquals(1, r.c.get("mv_s3"));
        assertEquals(1, r.c.get("inv9_left"));
        assertEquals(0, r.c.get("unplaced"));
        assertEquals(0, r.c.get("inv6_p7"));
        assertEquals(0, r.c.get("inv6_feet"));
    }

    @Test void sealedPlayerAndPendingWork() {
        // the 2-course courtyard with the statue last: the ring seals the statue (inv5_l3) before it is placed
        B2p t = Plans.courtyard2(true);
        ExecReport r = ExecReport.run(t);
        assertEquals(1, r.c.get("inv5_l3"));
        assertEquals(1, r.c.get("inv5_cells"));
        assertEquals(0, r.c.get("inv3_p6"));
        // a MOVE onto a tower top: no route in the model (counted apart, by design)
        B2p tw = Plans.world(new int[] {0, 1, 2}, "2,1,2", "2,2,2", "2,3,2");
        ExecReport m = ExecReport.run(Plans.plan(tw, "MOVE(1,1,2) PUT(2,1,2) PUT(2,2,2) PUT(2,3,2) MOVE(2,4,2)"));
        assertEquals(1, m.c.get("mv_m2"));
        assertEquals(0, m.c.get("mv_m1"));
        // a torch overtaken: the cell above its support is placed before the torch
        B2p w = Plans.world(new int[] {0, 1, 0}, "1,1,1", "2,1,1", "1,2,1", "2,2,1", "1,1,2>1,1,1");
        ExecReport o = ExecReport.run(Plans.plan(w, "MOVE(1,1,1) PUT(1,1,1) PUT(2,1,1) PUT(1,2,1) PUT(2,2,1) ATTACH(1,1,2,1,1,1)"));
        assertEquals(1, o.c.get("inv4_overtaken"));
        assertEquals(1, o.c.get("inv4_p6"));
        assertEquals(1, o.c.get("inv4_a1"));
    }
}
