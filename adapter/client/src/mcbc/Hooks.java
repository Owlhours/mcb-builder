package mcbc;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;

/**
 * Where code that comes with the builder, but is no part of it, plugs in: it adds itself here from a client entrypoint of
 * its own. All lists are empty by default, and the builder then does nothing different. Each is asked in the order added.
 */
public final class Hooks {
    private Hooks() { }

    /** Every client tick, on the game thread, before the job's turn of the same tick ({@link Driver#preTick}). */
    public static final List<Consumer<Minecraft>> TICK = new CopyOnWriteArrayList<>();

    /** Every line of the event log ({@link McbcMod#event}), after it was written. Any thread, the bot's too. */
    public static final List<Consumer<String>> EVENTS = new CopyOnWriteArrayList<>();

    /** The settings file was read or read again ({@link Config#load}), before it is written back. */
    public static final List<Runnable> CONFIG_LOADED = new CopyOnWriteArrayList<>();

    /** What can hold the player besides a build: asked before the build is, by the pause key and by /mcbc pause, resume, stop. */
    public static final List<Holder> HOLDERS = new CopyOnWriteArrayList<>();

    /** Asked by /mcbc resume when nothing is paused: something that waits to go on does so now; true if there was one. */
    public static final List<Predicate<Minecraft>> WAITING = new CopyOnWriteArrayList<>();

    /** The player moved the mouse in the game (no screen open), whether the view then turns or Tactical View takes it. */
    public static final List<Runnable> MOUSE = new CopyOnWriteArrayList<>();

    /** Why something else that moves the player keeps a {@link Holder} from starting (told to the player), or null. A holder
     *  asks it before it starts; a build does not. */
    public static final List<Supplier<String>> OTHERS = new CopyOnWriteArrayList<>();

    /** Another body that has the controls while no build runs (or while one is paused), or null: its clicks are carried out,
     *  and it hears of changed blocks, as the build's. */
    public static final List<Supplier<LocalClient>> HANDS = new CopyOnWriteArrayList<>();

    /** Whether something else holds the attack button down this tick. */
    public static final List<BooleanSupplier> ATTACKING = new CopyOnWriteArrayList<>();

    /** Whether something else is breaking a block itself, so that the button not being held must not stop the break. */
    public static final List<BooleanSupplier> HOLDS_BREAK = new CopyOnWriteArrayList<>();

    /** Whether something besides a build is moving the player just now ({@link WaterHold} then leaves the player alone). */
    public static final List<BooleanSupplier> MOVING = new CopyOnWriteArrayList<>();

    /** Which entities the bot counts as hostile: by default every enemy, but an enderman only while it is angry (struck, a calm one gets angry). */
    public static volatile Predicate<net.minecraft.world.entity.Entity> foe = e -> e instanceof net.minecraft.world.entity.monster.Enemy
        && !(e instanceof net.minecraft.world.entity.monster.EnderMan m && !m.isCreepy());

    /** Something that holds the player as a build does. Game thread only. */
    public interface Holder {
        /** What it is doing, when no build may start now ("... is running" for the player), else null. */
        String busy();

        /** Pauses it (or, while a build of its is paused, leaves that pause to the player); false if there was nothing to pause. */
        boolean pause(Minecraft mc, String why);

        /** Lets it go on; false if it was not paused. */
        boolean resume(Minecraft mc);

        /** Ends it; false if there was nothing to end. */
        boolean stop(Minecraft mc, String why);
    }

    static void tick(Minecraft mc) { for (Consumer<Minecraft> h : TICK) h.accept(mc); }

    static void event(String m) { for (Consumer<String> h : EVENTS) h.accept(m); }

    static LocalClient hands() {
        for (Supplier<LocalClient> h : HANDS) { LocalClient c = h.get(); if (c != null) return c; }
        return Rest.hands();
    }

    static boolean attacking() { return any(ATTACKING); }

    static boolean holdsBreak() { return any(HOLDS_BREAK); }

    static boolean moving() { return any(MOVING); }

    private static boolean any(List<BooleanSupplier> l) {
        for (BooleanSupplier s : l) if (s.getAsBoolean()) return true;
        return false;
    }

    public static void mouseMoved() { for (Runnable h : MOUSE) h.run(); }

    static void configLoaded() { for (Runnable h : CONFIG_LOADED) h.run(); }

    /** What keeps a build from starting ({@link Holder#busy}), or null. */
    public static String busy() {
        for (Holder h : HOLDERS) { String b = h.busy(); if (b != null) return b; }
        return null;
    }

    /** Why a holder may not start now ({@link #OTHERS}), or null. */
    public static String other() {
        for (Supplier<String> o : OTHERS) { String w = o.get(); if (w != null) return w; }
        return null;
    }

    /** True if one of them was running and is paused now. */
    static boolean pause(Minecraft mc, String why) {
        for (Holder h : HOLDERS) if (h.pause(mc, why)) return true;
        return false;
    }

    /** True if one of them was paused and goes on now. */
    static boolean resume(Minecraft mc) {
        for (Holder h : HOLDERS) if (h.resume(mc)) return true;
        return false;
    }

    /** True if something that was waiting goes on now ({@link #WAITING}). */
    static boolean goOn(Minecraft mc) {
        for (Predicate<Minecraft> w : WAITING) if (w.test(mc)) return true;
        return false;
    }

    /** Ends them all; true if there was one. */
    static boolean stop(Minecraft mc, String why) {
        boolean any = false;
        for (Holder h : HOLDERS) any |= h.stop(mc, why);
        return any;
    }
}
