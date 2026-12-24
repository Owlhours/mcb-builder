package mcbc;

import java.util.regex.Pattern;

/**
 * What the mod keeps out of its log lines and recordings. The /mcbc seed reply itself names no seed; this covers lines
 * that echo one (a command typed, the game's /seed answer in the chat).
 */
public final class Redact {
    private Redact() { }

    /** A number right after the word "seed": "mcbc seed -12", "Seed: [-12]". */
    private static final Pattern SEED = Pattern.compile("(?i)\\bseed:? +\\[?-?\\d+]?");

    /** {@code s} without the world seed. */
    public static String seed(String s) {
        return s == null ? null : SEED.matcher(s).replaceAll("seed <hidden>");
    }

    /** {@code s} with each of these player names, as a whole word, written as {@code <player>}. */
    public static String names(String s, Iterable<String> names) {
        if (s == null) return null;
        for (String n : names)
            if (!n.isEmpty()) s = s.replaceAll("(?<![A-Za-z0-9_])" + Pattern.quote(n) + "(?![A-Za-z0-9_])", "<player>");
        return s;
    }
}
