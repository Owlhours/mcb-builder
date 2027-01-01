package mcb.bot;

/**
 * MCB_STALLPAUSE=minutes (the client mod): the net under everything that leaves a bot running and getting nowhere. Nothing placed, broken or fetched for that long: the job pauses and
 * says where the player is, instead of running on for hours (47cb90ea floated in a pool for 40). Asked every tick by the game's thread while the job runs; paused, nothing counts.
 */
public final class Stall {
    /** (not final: the unit tests set it) */
    static int TICKS = (int) Math.round(Sw.envDouble("MCB_STALLPAUSE", 0) * 60 * 20);
    private final int most;
    private int idle;
    private long placed = -1, broken, bag;

    private Stall(int most) { this.most = most; }

    /** One for a job, or null without the switch. */
    public static Stall ifOn() { return TICKS > 0 ? new Stall(TICKS) : null; }

    /** The job paused or goes on again: from the start. */
    public void reset() { idle = 0; }

    /**
     * @param bag what the player carries, as a number that is another one when a thing comes or goes ({@link #item})
     * @return why the job must pause, or null
     */
    public String ask(Builder b, long bag, int x, int y, int z, boolean wet) {
        // (before the build begins the chests are looked through; eating, breathing and a night in the hut are no work and may take long)
        if (b == null || b.inCare) { idle = 0; return null; }
        return ask(b.placed, b.broken, bag, b.stranded, x, y, z, wet);
    }

    String ask(long placed, long broken, long bag, boolean cutOff, int x, int y, int z, boolean wet) {
        if (placed != this.placed || broken != this.broken || bag != this.bag) {
            this.placed = placed; this.broken = broken; this.bag = bag;
            idle = 0;
            return null;
        }
        if (++idle < most) return null;
        idle = 0;
        String time = most % 1200 == 0 ? most / 1200 + (most == 1200 ? " minute" : " minutes") : most / 20 + " seconds";
        return "stuck at " + x + " " + y + " " + z + (wet ? ", in water" : "") + (cutOff ? ", with no way to the chests" : "") + ": nothing placed, broken or fetched for " + time;
    }

    /** One stack's part of the number: the same however the stacks are moved about in the bag. */
    public static long item(int id, int count) { return (id * 0x9E3779B97F4A7C15L >>> 7 | 1) * count; }
}
