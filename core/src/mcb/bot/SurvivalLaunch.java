package mcb.bot;

/**
 * A client launch declared as survival ({@code survival=true} in the client mod's config, read
 * once at start-up): the planner takes the survival switch set's defaults ({@link Sw#survivalWorld}) for the whole
 * launch, so a job in another game mode would run with the wrong set. Pure rules, for the client mod and the tests.
 */
public final class SurvivalLaunch {
    private SurvivalLaunch() { }

    /** Why a job may not start in this game mode ({@code mode}: survival, creative, adventure, spectator; null =
     *  unknown), or null. Only a survival launch refuses (adventure, spectator): a launch without it builds in any mode, as before. */
    public static String refusal(boolean survivalLaunch, String mode) {
        if (!survivalLaunch) return null;
        if ("survival".equals(mode) || "creative".equals(mode)) return null;   // (on by default; what a client takes of the set, fighting and eating, has nothing to do in creative)
        return "this game runs with survival=true (config/mcb-client.properties, the default) but the player is in "
            + (mode == null ? "an unknown" : mode) + " mode: switch to survival, or set survival=false and restart the game";
    }

    /** After the config was read again: a note when its survival line no longer matches the launch's, else null. */
    public static String reloadNote(boolean survivalLaunch, boolean survivalInFile) {
        if (survivalLaunch == survivalInFile) return null;
        return "survival=" + survivalInFile + " takes effect when the game is started again (this launch runs with survival=" + survivalLaunch + ")";
    }
}
