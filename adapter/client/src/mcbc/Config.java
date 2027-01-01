package mcbc;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Settings, in {@code config/mcb-client.properties} (written with the defaults on first start). Conservative defaults. */
public final class Config {
    private Config() { }

    /** Hostile mob within this many blocks of the player: stop. */
    public static double hostileRadius = 16;
    /** Another player within this many blocks: stop (0 = off). */
    public static double playerRadius = 64;
    /** Lava or fire within this many blocks: stop. */
    public static int hazardRadius = 4;
    /** Health at or below this: stop (any damage stops anyway). */
    public static float minHealth = 14;
    /** Food at or below this: stop (eat, then resume). */
    public static int minFood = 6;
    /** Stop on any damage at all. */
    public static boolean stopOnDamage = true;
    /** Pause when the owner presses a movement / attack / use / inventory key or turns the view. */
    public static boolean pauseOnOwnerInput = true;
    /** Longest the game waits for the bot to finish thinking before it lets the game go on without it (ms). */
    public static long maxThinkMs = 8000;
    /** Blocks that take longer than this to break by hand (ticks) are not cleared from the box. */
    public static int maxClearTicks = 200;
    /** Meteor modules switched off while the bot runs (and on again after). */
    public static String meteorOff = "auto-tool,auto-eat,speed-mine,SuperInstaMine,pickaxe-keeper,bow-spam,no-ghost-blocks,auto-walk,scaffold,freecam,kill-aura,auto-totem,auto-replenish,auto-armor,inventory-tweaks,nuker,auto-mine,anchor-aura,crystal-aura";
    /** Furthest safe drop, in sixteenths of a block (fall damage is floor(fall - 3)). */
    public static int maxFall16 = 56;
    /** With {@link #survival}: a build goes on when a hostile mob is near and fights it (sword, axe or by hand), and after a pause for low health
     *  or hunger it eats, rests and goes on by itself. Off: it pauses, as {@link #hostileRadius}, {@link #stopOnDamage} and {@link #minHealth} say. */
    public static boolean fightMobs = true;
    /** With {@link #fightMobs}: from dusk to morning it sits in a hole it digs beside the build, eats and heals (not in a peaceful world). Off: it builds on at night. */
    public static boolean hideAtNight = true;
    /** After a death and respawn in the build's dimension, start the build again by itself once the player is
     *  healthy and nothing hostile is near (otherwise it waits for /mcbc resume). Off: a bot that died probably died
     *  for a reason. */
    public static boolean autoResumeAfterDeath = false;
    /** In a singleplayer world with commands allowed, fill the supply containers with what the build needs. */
    public static boolean autoFill = true;
    /** Write a line per bot event to logs/mcb-client.log. */
    public static boolean verboseLog = true;
    /** This launch plays a survival world: the bot takes the survival switch set's defaults
     *  (mcb.bot.Sw.survivalWorld: FIGHT, SWIM, HARVEST, ...) and picks its kit (tools, sword) from the inventory. Read
     *  once per launch, at start-up, before any planner class loads: a change in the file takes effect at the next
     *  start of the game (/mcbc reload says so). On by default ; it does not build in adventure or spectator mode. */
    public static boolean survival = true;
    /** {@link #survival} as it was read at start-up (the value in force for this launch). */
    public static boolean survivalLaunch = false;

    static Path file;
    /** The file's lines as last read. Those this class does not know (settings of what is in {@link Hooks}) go back into the
     *  file whenever it is written. */
    static final Properties others = new Properties();
    /** The built-in defaults, for the keys the file lacks: the fields hold what was read last. */
    private static final Properties BUILT_IN = values();

    /** The pause thresholds as mcb.bot.SafetyRule takes them (a fresh copy each call). */
    public static mcb.bot.SafetyRule.Profile safetyProfile() {
        mcb.bot.SafetyRule.Profile p = new mcb.bot.SafetyRule.Profile();
        p.hostileRadius = hostileRadius; p.playerRadius = playerRadius; p.hazardRadius = hazardRadius;
        p.minHealth = minHealth; p.minFood = minFood; p.stopOnDamage = stopOnDamage;
        return p;
    }

    public static void load(Path configDir) {
        file = configDir.resolve("mcb-client.properties");
        Properties p = new Properties(BUILT_IN);
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file)) { p.load(r); } catch (IOException | IllegalArgumentException e) {   // (a file that can't be read is left as it is, and the settings too: saving would put the defaults over the player's own)
                McbcMod.LOG.warn("[mcbc] config: " + file + " can't be read, the settings stay as they are", e);
                return;
            }
        }
        hostileRadius = d(p, "hostileRadius", hostileRadius);
        playerRadius = d(p, "playerRadius", playerRadius);
        hazardRadius = (int) d(p, "hazardRadius", hazardRadius);
        minHealth = (float) d(p, "minHealth", minHealth);
        minFood = (int) d(p, "minFood", minFood);
        stopOnDamage = b(p, "stopOnDamage", stopOnDamage);
        pauseOnOwnerInput = b(p, "pauseOnOwnerInput", pauseOnOwnerInput);
        maxThinkMs = (long) d(p, "maxThinkMs", maxThinkMs);
        maxClearTicks = (int) d(p, "maxClearTicks", maxClearTicks);
        meteorOff = p.getProperty("meteorOff", meteorOff);
        maxFall16 = (int) d(p, "maxFall16", maxFall16);
        autoFill = b(p, "autoFill", autoFill);
        verboseLog = b(p, "verboseLog", verboseLog);
        fightMobs = b(p, "fightMobs", fightMobs);
        hideAtNight = b(p, "hideAtNight", hideAtNight);
        autoResumeAfterDeath = b(p, "autoResumeAfterDeath", autoResumeAfterDeath);
        others.clear();
        others.putAll(p);
        // (every start writes the whole file: an older version put survival=false, its default, into everybody's. Such a file is known by all its
        // keys and no configVersion; its line is not the player's word)
        if (!p.containsKey("configVersion") && p.containsKey("maxThinkMs") && p.containsKey("meteorOff")) p.remove("survival");
        survival = b(p, "survival", survival);
        Hooks.configLoaded();
        save();
    }

    /** On or off, in the words {@code record} takes too; another word keeps the value and says so in the log. */
    private static boolean b(Properties p, String k, boolean def) {
        String v = p.getProperty(k, "" + def).trim();
        switch (v.toLowerCase(java.util.Locale.ROOT)) {
            case "true", "on", "yes", "1": return true;
            case "false", "off", "no", "0": return false;
            default: McbcMod.LOG.warn("[mcbc] config: " + k + "=" + v + " is neither on nor off; it stays " + (def ? "on" : "off")); return def;
        }
    }

    static double d(Properties p, String k, double def) {
        try { return Double.parseDouble(p.getProperty(k, "" + def).trim()); } catch (NumberFormatException e) { return def; }
    }

    /** The settings as they are now, as the file has them. */
    private static Properties values() {
        Properties p = new Properties();
        p.putAll(others);
        p.setProperty("hostileRadius", "" + hostileRadius);
        p.setProperty("autoFill", "" + autoFill);
        p.setProperty("playerRadius", "" + playerRadius);
        p.setProperty("hazardRadius", "" + hazardRadius);
        p.setProperty("minHealth", "" + minHealth);
        p.setProperty("minFood", "" + minFood);
        p.setProperty("stopOnDamage", "" + stopOnDamage);
        p.setProperty("pauseOnOwnerInput", "" + pauseOnOwnerInput);
        p.setProperty("maxThinkMs", "" + maxThinkMs);
        p.setProperty("maxClearTicks", "" + maxClearTicks);
        p.setProperty("meteorOff", meteorOff);
        p.setProperty("maxFall16", "" + maxFall16);
        p.setProperty("verboseLog", "" + verboseLog);
        p.setProperty("fightMobs", "" + fightMobs);
        p.setProperty("hideAtNight", "" + hideAtNight);
        p.setProperty("autoResumeAfterDeath", "" + autoResumeAfterDeath);
        p.setProperty("survival", "" + survival);
        p.setProperty("configVersion", "2");
        return p;
    }

    static void save() {
        Properties p = values();
        try (Writer w = Files.newBufferedWriter(file)) { p.store(w, "MCB Builder (client). Delete a line to get its default back."); } catch (IOException e) { McbcMod.LOG.warn("[mcbc] config", e); }
    }
}
