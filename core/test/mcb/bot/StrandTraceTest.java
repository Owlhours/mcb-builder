package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.SimplePalette;
import mcb.build.Target;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** (MCB_REPLAY) The events of a stranded bot carry world cells, as Trace asks: the sink takes the origin off itself. */
class StrandTraceTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }

    @Test void strandEventsAreInWorldCoordinates() {
        Target t = LeftOutTest.wall(new int[] {SimplePalette.STONE});
        char[] now = {(char) SimplePalette.STONE};
        Builder b = LeftOutBuilderTest.builder(LeftOut.of(t, now, it -> false, LeftOutTest.SURVIVAL), now, new long[1]);   // (box at 3,0,0; the bot at 0,0,0)
        List<String> seen = new ArrayList<>();
        Trace.Sink was = Trace.sink;
        Trace.sink = (Trace.Sink) Proxy.newProxyInstance(Trace.Sink.class.getClassLoader(), new Class<?>[] {Trace.Sink.class}, (p, m, a) -> {
            if (m.getName().equals("event") && ((String) a[1]).startsWith("strand_hold")) seen.add(a[1] + " " + a[2] + "," + a[3] + "," + a[4]);
            return null;
        });
        try {
            b.maxTicks = 100_000;
            b.stranded = true;
            b.strandHold(0);
        } finally { Trace.sink = was; }
        assertEquals(List.of("strand_hold 0,0,0", "strand_hold_end 0,0,0"), seen);
    }
}
