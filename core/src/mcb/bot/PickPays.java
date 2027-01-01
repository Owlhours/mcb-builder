package mcb.bot;

/**
 * MCB_PICKPAYS: what a walk to a dropped temporary block may cost. Where broken blocks drop, the bot went after every piece it had taken down, over any distance, and put up new pieces to
 * get to one; those dropped in their turn when they came down, and it went after them too: with a hundred thousand pieces in the chests three quarters of the clean-up went into that
 * (e497ae11 in a client's world). How far it goes now depends on how scarce the kind is: with plenty a few steps, on foot and on the same floor; with less in hand than the
 * rest of the build may take, as far as before. New pieces are put up for a drop only then, and no more than lie there. The build's own blocks are not meant. (In the simulator:
 * gs-build/src/pickpays.rs.)
 */
final class PickPays {
    private PickPays() { }
    // (not final: the unit tests set it)
    static boolean ON = Sw.env("MCB_PICKPAYS") != null;

    /** Goes as far as it takes. */
    static final int ANY = Integer.MAX_VALUE;
    /** Steps for a piece of which there is more than can be used. */
    private static final long NEAR = 3;
    /** Kept in hand beyond what the build is expected to take. */
    private static final long SPARE = 128;

    /** How many steps a dropped piece is worth: have of its kind carried and in the containers, need expected to go yet. */
    static int stepsFor(long have, long need) { return have <= need ? ANY : (int) Math.min(NEAR + 4 * need / (have - need), ANY - 1); }

    /** How many of a kind may go yet: per cell to be placed as many as so far (a hundred for the first four hundred cells, before there is a rate); in the clean-up, one for each that
     *  stands. */
    static long needFor(long put, long placed, long left, long standing, boolean cleaning) {
        return SPARE + (cleaning ? standing : Math.max(0, left) * (put + 100) / (placed + 400));
    }
}
