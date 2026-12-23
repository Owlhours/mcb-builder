package mcbc;

/**
 * The camera pose Tactical View holds while it is open, also while something drives the player ("watch mode"): the player
 * keeps its own crosshair pick and movement input, which the bot needs, and a small Camera mixin puts the camera here.
 * Kept apart from the view: what reads the player's keys has to know that they move the camera now. Without the view it
 * stays null. Render thread only.
 */
public final class TacticalWatch {
    private static volatile double[] pose;

    private TacticalWatch() {
    }

    /** x, y, z, yaw, pitch; null when not watching. */
    public static double[] pose() {
        return pose;
    }

    public static void set(double x, double y, double z, double yaw, double pitch) {
        pose = new double[] {x, y, z, yaw, pitch};
    }

    public static void clear() {
        pose = null;
    }
}
