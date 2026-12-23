package mcb.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The game clock: the wall clock, in step mode the client's ticks x 50 ms, and never back. */
class GameClockTest {
    /** A client and a wall clock without Minecraft. */
    static final class Sim {
        long wall = 1_000_000_000L;
        float rate = 20;
        boolean step, paused;
        final GameClock clock = new GameClock(() -> wall);

        /** n client ticks, each taking {@code wallMs}. */
        Sim ticks(int n, long wallMs) {
            for (int i = 0; i < n; i++) { wall += wallMs; clock.tick(step, paused); }
            return this;
        }

        /** So much game time at this rate. */
        Sim run(long gameMs) { return ticks((int) (gameMs / 50), Math.round(1000 / rate)); }

        /** 20: the normal client. Else the sped-up one, in step mode. */
        static Sim at(float rate) { Sim s = new Sim(); s.rate = rate; s.step = rate != 20; return s.ticks(1, 50); }
    }

    @Test void outsideStepModeItIsTheWallClock() {
        Sim s = Sim.at(20);
        long t0 = s.clock.ms(), w0 = s.wall;
        s.run(10_000);
        assertEquals(10_000, s.clock.ms() - t0);
        s.wall += 30_000;   // the client hangs for 30 s, then runs 10 catch-up ticks at once
        s.ticks(10, 0);
        s.wall += 5;
        assertEquals(s.wall - w0, s.clock.ms() - t0);
        for (long perTick : new long[] {10, 40, 53, 100, 1000}) {   // whatever rate the client ticks at
            s.ticks(80, perTick);
            assertEquals(s.wall - w0, s.clock.ms() - t0);
        }
    }

    @Test void inStepModeEveryTickIs50Ms() {
        Sim s = Sim.at(100);
        long t0 = s.clock.ms();
        s.run(60_000);
        assertEquals(60_000, s.clock.ms() - t0);
        s.ticks(1_200, 25);   // the machine only manages 40 ticks a second
        assertEquals(120_000, s.clock.ms() - t0);
        s.wall += 90_000;     // a hang: no tick, no time
        assertEquals(120_000, s.clock.ms() - t0);
        s.ticks(10, 0);
        assertEquals(120_500, s.clock.ms() - t0);
    }

    @Test void neverBackWhenStepModeComesAndGoes() {
        Sim s = Sim.at(100);
        long t = s.run(5_000).clock.ms();
        s.wall += 3_000;
        s.step = false;       // out of the world: the wall clock from here
        s.ticks(1, 50);
        assertEquals(t, s.clock.ms());
        s.wall += 7_000;
        assertEquals(t + 7_000, s.clock.ms());
        s.step = true;        // into another world
        s.ticks(1, 10);
        assertEquals(t + 7_010, s.clock.ms());
        s.wall += 500;
        assertEquals(t + 7_010, s.clock.ms());
        s.ticks(20, 10);
        assertEquals(t + 8_010, s.clock.ms());
    }

    @Test void aPausedGameStandsStillInStepMode() {
        Sim s = Sim.at(100);
        long t = s.clock.ms();
        s.paused = true;
        s.ticks(500, 10);
        assertEquals(t, s.clock.ms());
        s.paused = false;
        s.ticks(1, 10);
        assertEquals(t + 50, s.clock.ms());
        Sim n = Sim.at(20);   // (not outside it: the wall clock, as before)
        t = n.clock.ms();
        n.paused = true;
        n.ticks(20, 50);
        assertEquals(t + 1_000, n.clock.ms());
    }

    /** The bot thread reads it while the game thread ticks it: both hold its lock. */
    @Test void readAndTickedUnderItsLock() {
        GameClock[] c = new GameClock[1];
        int[] n = new int[1];
        c[0] = new GameClock(() -> { assertTrue(Thread.holdsLock(c[0])); return ++n[0]; });
        c[0].ms();
        assertEquals(1, n[0]);
        c[0].tick(true, false);
        c[0].tick(false, false);
        assertEquals(3, n[0]);
    }
}
