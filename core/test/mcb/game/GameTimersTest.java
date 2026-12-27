package mcb.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import mcb.game.GameClockTest.Sim;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Each rule lasts as long in game time in step mode at /tick rate 100 as at 20 (where the wall clock and the game agree). */
class GameTimersTest {
    @ParameterizedTest @ValueSource(floats = {20, 100})
    void dropsArePickedUpWhileTheyLieThere(float rate) {
        Sim s = Sim.at(rate);
        var drops = new GameTimers.Drops(s.clock);
        assertEquals(5_600, drops.ticksLeft());
        s.run(100_000);   // 2000 of their 6000 ticks
        assertEquals(3_600, drops.ticksLeft());
        s.run(169_000);
        assertTrue(drops.worthClimbing());
        s.run(2_000);
        assertFalse(drops.worthClimbing());
        assertTrue(drops.worthWalking());
        assertEquals(200, drops.ticksLeft());
        s.run(10_000);
        assertFalse(drops.worthWalking());
    }

    @ParameterizedTest @ValueSource(floats = {20, 100})
    void dropsDoNotAgeWhileNobodyIsNear(float rate) {
        Sim s = Sim.at(rate);
        var drops = new GameTimers.Drops(s.clock);
        s.run(10_000);
        drops.away(true);
        s.run(480_000);   // a night shut in, 400 blocks off
        assertTrue(drops.worthWalking());
        assertEquals(5_400, drops.ticksLeft());
        drops.away(true);
        s.run(60_000);
        drops.away(false);   // back near them: from here they grow older again
        assertEquals(5_400, drops.ticksLeft());
        s.run(269_000);
        assertTrue(drops.worthWalking());
        s.run(2_000);
        assertFalse(drops.worthWalking());
    }

    @ParameterizedTest @ValueSource(floats = {20, 100})
    void setbacksCountOverAMinuteOfTheGame(float rate) {
        Sim s = Sim.at(rate);
        var setbacks = new GameTimers.Setbacks(s.clock);
        for (int i = 0; i < 12; i++) { setbacks.add(); s.run(15_000); }   // one every 15 s: never more than 4 or 5 a minute
        assertEquals(4, setbacks.recent());
        s.run(46_000);
        assertEquals(0, setbacks.recent());
        for (int i = 0; i < 6; i++) { setbacks.add(); s.run(5_000); }
        assertEquals(6, setbacks.recent());
        setbacks.clear();
        assertEquals(0, setbacks.recent());
    }

    @ParameterizedTest @ValueSource(floats = {20, 100})
    void breaksArePacedInTheGamesTicks(float rate) {
        Sim s = Sim.at(rate);
        var pace = new GameTimers.BreakPace(s.clock);
        assertTrue(pace.mayStart());   // (nothing broken yet)
        pace.started(500);             // a break of 10 ticks
        s.run(500);
        assertFalse(pace.mayFinish());
        s.run(50);
        assertTrue(pace.mayFinish());
        pace.ended();
        s.run(300);
        assertFalse(pace.mayStart());
        s.run(50);
        assertTrue(pace.mayStart());
    }

    /** Outside step mode the pace is wall time, as anticheats measure it: a burst of catch-up ticks (a lag spike,
     *  Timer) does not finish or begin a break sooner. */
    @Test void catchUpTicksDoNotSpeedUpBreaks() {
        Sim s = Sim.at(20);
        var pace = new GameTimers.BreakPace(s.clock);
        pace.started(500);
        s.ticks(20, 5);
        assertFalse(pace.mayFinish());
        s.wall += 450;
        assertTrue(pace.mayFinish());
        pace.ended();
        s.ticks(10, 5);
        assertFalse(pace.mayStart());
    }

    /** Driver's break loop on a client that draws 60 frames a second, hangs now and then and runs at most 10 ticks a frame:
     *  the wall time of every start and finish, by BreakPace or (null) by the wall clock itself, as before the game clock. */
    static List<Long> breaks(int serverRate, long hangMs, int need, boolean byPace) {
        Sim s = Sim.at(20);
        GameTimers.BreakPace pace = byPace ? new GameTimers.BreakPace(s.clock) : null;
        double tickMs = Math.max(50, 1000.0 / serverRate), due = 0;   // (vanilla: never faster than 20 a second)
        Random r = new Random(7);
        List<Long> at = new ArrayList<>();
        long started = 0, ended = 0;
        boolean breaking = false;
        int done = 0;
        for (int f = 0; f < 20_000; f++) {
            long dt = 16 + (r.nextInt(100) == 0 ? hangMs : 0);
            s.wall += dt;
            due += dt / tickMs;
            int n = (int) due;
            due -= n;
            for (int k = 0; k < Math.min(10, n); k++) {
                s.ticks(1, 0);
                if (breaking) {
                    if (done + 1 < need) { done++; continue; }
                    if (byPace ? !pace.mayFinish() : s.wall - started < need * 50 + 30) continue;
                    breaking = false; ended = s.wall;
                    if (byPace) pace.ended();
                } else {
                    if (byPace ? !pace.mayStart() : s.wall - ended < 320) continue;
                    breaking = true; done = 0; started = s.wall;
                    if (byPace) pace.started(need * 50);
                }
                at.add(s.wall);
            }
        }
        return at;
    }

    /** A real server at any announced rate: the same breaks at the same moments as on the wall clock. */
    @ParameterizedTest @ValueSource(ints = {10, 19, 20, 25, 100})
    void outsideStepModeBreaksArePacedByTheWallClockAtAnyServerRate(int rate) {
        for (long hang : new long[] {0, 300, 1_000, 3_000}) for (int need : new int[] {1, 10}) {
            List<Long> at = breaks(rate, hang, need, true);
            assertTrue(at.size() > 200);
            assertEquals(breaks(rate, hang, need, false), at);
        }
    }

    /** In step mode: 7 ticks from a finish to the next start, need + 1 from a start to its finish, whatever the wall
     *  clock does (as at 20 ticks a second on a machine that keeps up). */
    @ParameterizedTest @ValueSource(longs = {0, 10, 25, 400})
    void inStepModeBreaksArePacedByTicks(long wallPerTick) {
        Sim s = Sim.at(100);
        var pace = new GameTimers.BreakPace(s.clock);
        for (int i = 0; i < 20; i++) {
            pace.started(500);
            int n = 0;
            while (!pace.mayFinish() && n < 100) { s.ticks(1, wallPerTick); n++; }
            assertEquals(11, n);
            pace.ended();
            n = 0;
            while (!pace.mayStart() && n < 100) { s.ticks(1, wallPerTick); n++; }
            assertEquals(7, n);
        }
    }
}
