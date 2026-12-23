package mcbc;

import java.util.function.Predicate;
import mcb.game.GameClock;
import net.minecraft.client.Minecraft;

/** The game clock ({@link GameClock}) of this client: what the bot's own rules measure time with. Real people's
 *  reaction times, waits for the network, CPU budgets, logs and reports stay on the wall clock. */
public final class GameTime {
    private GameTime() { }

    public static final GameClock CLOCK = GameClock.system();

    /** Whether the bot's rules go by the game's ticks now, not by the wall clock. Never, unless something that keeps the
     *  client's ticks in step with its own server's sets it. */
    public static volatile Predicate<Minecraft> byTicks = mc -> false;

    /** Any thread: now, in ms: the wall clock, or by ticks the game's. */
    public static long ms() { return CLOCK.ms(); }

    /** Every client tick, before anything that reads the clock (Driver.preTick). */
    static void tick(Minecraft mc) { CLOCK.tick(byTicks.test(mc), mc.isPaused()); }
}
