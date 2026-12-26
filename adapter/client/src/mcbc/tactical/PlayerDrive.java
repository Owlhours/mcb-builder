package mcbc.tactical;

import mcbc.Baritones;
import mcbc.Hooks;
import mcbc.McbcPort;

/**
 * One thing drives the local player at a time: a schematic build, an area job, or a Baritone move order (a right-click
 * move or the radial menu's "Move here"). The long jobs are never interrupted by a new start: a build or move order is
 * refused while an area job runs, and an area job or move order is refused while a build exists (running or paused).
 * A move order, being short and cheap to repeat, is the one thing a new build or area job cancels, and it says so.
 * Area jobs queue behind each other in {@link AreaJobRunner}; a paused area job does not drive the player.
 */
public final class PlayerDrive {
    private PlayerDrive() { }

    /** Why a schematic build cannot start now, or null. */
    static String buildBlocker() {
        String held = Hooks.busy();
        if (held != null) return held + ": stop it first (/mcbc stop)";
        AreaJobRunner jobs = AreaJobRunner.INSTANCE;
        if (jobs.active()) return jobs.currentName() + " is running: pause or cancel it first (Jobs panel)";
        return null;
    }

    /** Why an area job cannot start (or resume) now, or null. */
    static String areaJobBlocker() {
        String held = Hooks.busy();
        if (held != null) return held + ": stop it first (/mcbc stop)";
        if (McbcPort.hasJob()) return "a schematic build " + (McbcPort.botDriving() ? "is running" : "is paused")
            + ": stop it first (Schematic panel)";
        return null;
    }

    /** Why a move order for the local player cannot start now, or null. */
    static String moveBlocker() {
        String build = areaJobBlocker();
        if (build != null) return build;
        return buildBlocker();
    }

    /** A Baritone move order (or anything else Baritone does outside an area job and a build) is in progress. */
    static boolean moving() {
        return !AreaJobRunner.INSTANCE.active() && !McbcPort.botDriving() && baritoneBusy();
    }

    private static boolean baritoneBusy() {
        if (!Baritones.present()) return false;
        try {
            return BaritoneMoves.busy();
        }
        catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /** Baritone is walking somewhere (for the HUD). */
    static boolean pathing() {
        if (!Baritones.present()) return false;
        try {
            return BaritoneMoves.pathing();
        }
        catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /**
     * Cancels a move order in progress so a build or area job can take the player; true when one was cancelled. Call it
     * just before that build or job starts driving (it cancels whatever Baritone is doing).
     */
    public static boolean cancelMove() {
        if (McbcPort.botDriving() || !baritoneBusy()) return false;
        try {
            BaritoneMoves.cancelEverything();
            return true;
        }
        catch (RuntimeException | LinkageError e) {
            return false;
        }
    }
}
