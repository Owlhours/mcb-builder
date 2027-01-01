package mcb.bot;

import java.util.function.Supplier;

/**
 * (MCB_LAVAOUT, the client mod) When lava touches the player, the pause waits until the bot is out of it ({@link LavaOut}): paused at once, as without the switch, the keys are let go and
 * the player burns where it stands unless somebody is there. With MCB_TOWATER the same goes for a player on fire, until it is put out ({@link ToWater}). Every other reason to stop still
 * stops the bot in the same tick. Asked every tick by the game's thread, before the bot's turn.
 */
public final class LavaPause {
    /** The pause comes after this many ticks at the latest. */
    static final int LONGEST = LavaOut.LONGEST + 40;

    private String held;
    private boolean inLava;
    private int ticks, worked;

    /** One for a job, or null without the switch: the client mod then pauses at once. */
    public static LavaPause ifOn() { return LavaOut.ON ? new LavaPause() : null; }

    /** The bot is getting out of lava, and the pause waits for it. */
    public boolean waits() { return held != null; }

    /** The job pauses, for whatever reason. */
    public void reset() { held = null; }

    /** The job was paused already, for {@code why}, and lava came to where the player stands: the bot gets its turns again, until it is out. (One turn more than at
     *  work: it may still stand at the end of its last way out.) */
    public void goOn(String why) {
        int told = Math.max(why.indexOf(" (the bot "), why.indexOf(" (still on fire"));
        held = told < 0 ? why : why.substring(0, told);
        inLava = true;
        ticks = 0; worked = -1;
    }

    /** (MCB_TOWATER) The player burns, and the bot does something about that. */
    public static boolean putsOut() { return ToWater.ON; }

    /**
     * @param why      what stops the bot now by the rule in force, or null
     * @param touching the game says the player is in lava
     * @param burning  it says that the player is on fire (asked for with {@link #putsOut} only, else false)
     * @param late     the bot still thinks about its last turn: it can't move yet
     * @param rest     asked only while the pause waits: what stops the bot now, lava and the harm it does left out ({@link SafetyRule.Profile#leavingLava})
     * @return why to pause now, or null: the bot gets its turn
     */
    public String ask(Builder b, String why, boolean touching, boolean burning, boolean late, Supplier<String> rest) {
        return b == null || b.lavaOut == null ? why : ask(b.lavaOut.state, why, touching, burning, late, rest);
    }

    String ask(int bot, String why, boolean touching, boolean late, Supplier<String> rest) { return ask(bot, why, touching, false, late, rest); }

    String ask(int bot, String why, boolean touching, boolean burning, boolean late, Supplier<String> rest) {
        if (held == null) {
            if (why == null || bot == LavaOut.STANDS || !touching && !burning && bot != LavaOut.LEAVES || !byLava(why)) return why;
            held = why;
            inLava = touching;
            ticks = worked = 0;
        }
        // (at work: it gets one turn to see the lava; without a way out it does not leave, and that is the end of the wait)
        boolean over = bot == LavaOut.STANDS && worked >= 0 || bot != LavaOut.LEAVES && !late && worked++ > 0 || ++ticks > LONGEST;
        inLava |= touching;
        String now = over ? held + (touching ? " (the bot found no way out of the lava)" : (inLava ? " (the bot got out of the lava first" : burning ? " (" : " (the bot put the fire out first")
            + (burning ? (inLava ? "; " : "") + "still on fire: no water near by and no bucket of it" : "") + ")") : rest.get();
        if (now != null) held = null;
        return now;
    }

    private static boolean byLava(String why) {
        return switch (SafetyRule.kind(why)) { case "damage", "health", "lava_fire", "lava", "fire" -> true; default -> false; };
    }
}
