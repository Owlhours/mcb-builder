package mcb.game;

import java.util.function.LongSupplier;

/**
 * The clock of the bot's own rules, in ms: the wall clock, except in step mode (a sped-up singleplayer client whose
 * ticks go in step with its server's at any /tick rate), where it is the client's ticks x 50 ms. A rule then lasts the
 * same number of ticks there as in wall time at 20 ticks a second.
 *
 * <p>Outside step mode the server's tick rate does not matter: break pacing is measured in wall time by anticheats, and
 * a client that hangs and then runs a burst of catch-up ticks must not gain time by them.</p>
 *
 * <p>Never goes back, also when it changes from one to the other (a world is joined or left). {@link #tick} is for the
 * game thread; {@link #ms} may be read from any thread. Not an epoch time: only differences mean something.</p>
 */
public final class GameClock {
    private final LongSupplier wall;
    private boolean byTicks;
    /** By ticks: the time now. Else: what is added to the wall clock. */
    private long ms, offset;

    /** {@code wall}: ms that never go back. */
    public GameClock(LongSupplier wall) { this.wall = wall; }

    /** A clock on the system's: far from 0 from the start, so a "last time" field still at 0 is long ago. */
    public static GameClock system() {
        long base = System.currentTimeMillis(), n0 = System.nanoTime();
        return new GameClock(() -> base + (System.nanoTime() - n0) / 1_000_000);
    }

    public synchronized long ms() { return byTicks ? ms : wall.getAsLong() + offset; }

    /** Every client tick: whether client and server run in step now, and whether the game is paused (then, in step, no
     *  time passes). */
    public synchronized void tick(boolean step, boolean paused) {
        if (step != byTicks) {
            if (step) ms = ms(); else offset = ms - wall.getAsLong();
            byTicks = step;
        } else if (step && !paused) ms += 50;
    }
}
