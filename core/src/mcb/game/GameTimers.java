package mcb.game;

/** The client's rules that last a stretch of game time ({@link GameClock}), kept apart from the client so they can be
 *  tested. They take the clock itself, never a "now", so no wall time gets in. */
public final class GameTimers {
    private GameTimers() { }

    /** What a player dropped at its death: items vanish after 6000 ticks (5 minutes of game time). */
    public static final class Drops {
        static final long WALK_MS = 280_000, CLIMB_MS = 270_000;
        private final GameClock clock;
        private final long died;

        /** Dropped now. */
        public Drops(GameClock clock) { this.clock = clock; died = clock.ms(); }

        /** Time to walk there and pick them up. */
        public boolean worthWalking() { return clock.ms() - died < WALK_MS; }

        /** Time to climb to what lies out of walking reach. */
        public boolean worthClimbing() { return clock.ms() - died < CLIMB_MS; }

        /** The ticks to spend picking up. */
        public long ticksLeft() { return Math.max(200, (WALK_MS - (clock.ms() - died)) / 50); }
    }

    /** When the server set the player back, over the last minute (Safety pauses the build after more than 5). */
    public static final class Setbacks {
        static final long WINDOW_MS = 60_000;
        private final GameClock clock;
        private final java.util.ArrayDeque<Long> times = new java.util.ArrayDeque<>();

        public Setbacks(GameClock clock) { this.clock = clock; }

        public void add() { times.add(clock.ms()); }

        public void clear() { times.clear(); }

        /** How many in the last minute. */
        public long recent() {
            long now = clock.ms();
            while (!times.isEmpty() && now - times.peekFirst() > WINDOW_MS) times.pollFirst();
            return times.size();
        }
    }

    /** The builder's break pacing (Driver): a break takes its full time, and the next begins no sooner than GAP_MS after. */
    public static final class BreakPace {
        /** Grim counts starts within 275 ms of a finish; vanilla's own delay between held breaks is 5 ticks = 250 ms. */
        static final long GAP_MS = 320;
        private final GameClock clock;
        private long ended, started, need;

        public BreakPace(GameClock clock) { this.clock = clock; }

        /** A break began that takes {@code needMs}. */
        public void started(long needMs) { started = clock.ms(); need = needMs; }

        /** A block broke (finished or instantly). */
        public void ended() { ended = clock.ms(); }

        public boolean mayFinish() { return clock.ms() - started >= need + 30; }

        public boolean mayStart() { return clock.ms() - ended >= GAP_MS; }
    }
}
