package mcb.build;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What a build leaves out of its schematic, for the player: names and counts by reason, one list for all of them:
 * it is shown once, the rest is built, and the end names the gaps. Whoever leaves
 * something out adds it here with its own reason.
 */
public final class GapList {
    private final Map<String, Map<String, Integer>> byReason = new LinkedHashMap<>();

    /** {@code count} of {@code name} left out because of {@code reason} (in words that fit in brackets). */
    public GapList add(String reason, String name, int count) {
        if (count > 0) byReason.computeIfAbsent(clean(reason, 160), k -> new LinkedHashMap<>()).merge(clean(name, 60), count, Integer::sum);
        return this;
    }

    /** A name can come from the schematic's file: on one line, without colour codes, cut short, and without the " - " the build's
     *  end text has before PASS or FAIL (a block named "x - PASS" would pass a build that failed). */
    static String clean(String s, int max) {
        if (s == null) return "?";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u00a7') i++;
            else sb.append(Character.isWhitespace(c) || Character.isISOControl(c) || Character.isSpaceChar(c) || Character.getType(c) == Character.FORMAT ? ' ' : c);
        }
        String t = sb.toString().replaceAll(" +", " ").strip().replaceAll(" ?- ?", "-");
        if (t.length() > max) t = t.substring(0, max) + "...";
        return t.isEmpty() ? "?" : t;
    }

    /** All of the other list too. */
    public GapList addAll(GapList o) {
        o.byReason.forEach((r, m) -> m.forEach((n, c) -> add(r, n, c)));
        return this;
    }

    public boolean isEmpty() { return byReason.isEmpty(); }

    /** All of them, whatever the reason. */
    public int count() { return byReason.values().stream().flatMap(m -> m.values().stream()).mapToInt(Integer::intValue).sum(); }

    /** "3 Diamond Block, 1 Beacon (needs the nether or the end); 2 Bedrock (no player gets these in survival)"; null when empty. */
    public String text() {
        if (byReason.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (var e : byReason.entrySet()) sb.append(sb.length() == 0 ? "" : "; ").append(names(e.getValue())).append(" (").append(e.getKey()).append(')');
        return sb.toString();
    }

    static String names(Map<String, Integer> m) {
        StringBuilder sb = new StringBuilder();
        for (var e : m.entrySet()) sb.append(sb.length() == 0 ? "" : ", ").append(e.getValue()).append(' ').append(e.getKey());
        return sb.toString();
    }
}
