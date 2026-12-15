package mcb.b2p;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;

/** The B2P text form (SPEC §2.3): reading, writing, meta and comments ignored by the validator, bad lines named. */
class B2pFormatTest {
    static final String TOWER = """
        B2P 1                              # format tag and version
        box 0 0 0 4 6 4
        start 0 1 0
        plate 0 0 0 4 4
        cell 2 1 2 SCHEM
        cell 2 2 2 SCHEM
        cell 2 3 2 SCHEM
        step 0 MOVE 2 1 2
        meta 0 launch=0,1,0 reason=whatever
        step 1 PUT 2 1 2 SCHEM
        step 2 PUT 2 2 2 SCHEM
        meta 2 deferral=0
        step 3 PUT 2 3 2 SCHEM
        """;

    @Test void roundTrip() {
        B2p t = B2p.parse(TOWER);
        assertEquals(4, t.steps.size());
        assertEquals(B2p.Kind.PUT, t.steps.get(1).kind);
        assertEquals("launch=0,1,0 reason=whatever", t.meta.get(0).get(0));
        assertEquals(t.text(), B2p.parse(t.text()).text());
        assertEquals(Plans.tower().steps.toString(), t.steps.toString());
        Validator.Result r = Validator.check(t, Validator.Mode.FAIL_FAST, false);
        assertTrue(r.ok());
        assertEquals(Validator.check(Plans.tower(), Validator.Mode.FAIL_FAST, false).metrics.toString(), r.metrics.toString());
        // every step kind survives the round trip
        String all = "B2P 1\nbox 0 0 0 9 9 9\nstart 1 1 1\nterrain 1 0 1\ncell 2 2 2 STRUCT\nattach 3 3 3 3 2 3\nexcl 4 4 4\n"
            + "step 0 MOVE 1 1 1\nstep 1 PUT 2 2 2 STRUCT\nstep 2 ATTACH 3 3 3 3 2 3\nstep 3 LIFT_UP 1 1 1\nstep 4 LIFT_DOWN 1 1 1\n"
            + "step 5 RETURN 1 1 1 DROP\nstep 6 RETURN 1 1 1 FLAT\nstep 7 BREAK 2 2 2\nstep 8 PLACE 5 5 5\n";
        assertEquals(all, B2p.parse(all).text());
    }

    @Test void negativeCoordinatesPack() {
        for (int v : new int[] {-1_000_000, -64, -1, 0, 1, 319, 1_000_000}) {
            long k = B2p.key(v, -v, v / 2);
            assertEquals(v, B2p.kx(k)); assertEquals(-v, B2p.ky(k)); assertEquals(v / 2, B2p.kz(k));
        }
    }

    @Test void badLinesAreNamed() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> B2p.parse("B2P 1\nbox 0 0 0 1 1\n"));
        assertTrue(e.getMessage().startsWith("line 2:"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> B2p.parse("B2P 2\n"));
        assertThrows(IllegalArgumentException.class, () -> B2p.parse("box 0 0 0 1 1 1\n"));
        assertThrows(IllegalArgumentException.class, () -> B2p.parse("B2P 1\nstep 0 HOP 1 2 3\n"));
        assertThrows(IllegalArgumentException.class, () -> B2p.parse("B2P 1\nstep 0 RETURN 1 2 3 UP\n"));
    }

    @Test void headerConsistency() {
        // a cell given twice with two roles: V-0.2; a duplicate line or a cell outside the box: V-0.3
        assertEquals("V-0.2", Validator.check(B2p.parse(TOWER + "cell 2 3 2 STRUCT\n"), Validator.Mode.FAIL_FAST, false).first().check);
        assertEquals("V-0.3", Validator.check(B2p.parse(TOWER + "cell 2 3 2 SCHEM\n"), Validator.Mode.FAIL_FAST, false).first().check);
        assertEquals("V-0.3", Validator.check(B2p.parse(TOWER + "cell 9 1 2 SCHEM\n"), Validator.Mode.FAIL_FAST, false).first().check);
        assertEquals("V-0.1", Validator.check(B2p.parse(TOWER.replace("start 0 1 0", "start 0 2 0")), Validator.Mode.FAIL_FAST, false).first().check);
        assertEquals("V-0.4", Validator.check(B2p.parse(TOWER + "terrain 2 5 2\n"), Validator.Mode.FAIL_FAST, false).first().check);
    }

    @Test void gzipFiles(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        Path p = dir.resolve("t.b2p.gz");
        try (var w = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(p)), StandardCharsets.UTF_8)) { w.write(TOWER); }
        assertEquals(B2p.parse(TOWER).text(), B2p.read(p).text());
    }
}
