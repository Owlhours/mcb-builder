package mcb.build;

import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;

/**
 * What a client build leaves out of its target: the cells whose block no player gets in survival
 * ({@link Judge#noSurvivalItem}: bedrock, a spawner, a command block ...) when the player has none of it, and what can't
 * stay without those cells (a torch on the spawner, sand on the bedrock). The judge counts none of them. One such cell
 * would otherwise stop the build ("not started: short of 1 Bedrock").
 *
 * <p>The cells are taken out of the target the build works from, so nothing asks for them: not the bill, not the
 * builder. A block that only needs a face to be placed against gets a temporary one there, as over any
 * other air. The result is still judged against the whole target. The depot and the headless runs never use this.
 *
 * <p>And what can't be had here, once the player has said to build without it: so many of an item, whatever
 * the reason ({@code gaps}). The highest cells go, so what stands under them stands; and again what can't stay without them.
 */
public final class LeftOut {
    /** What the build works from: the target less the left-out cells (the target itself when there are none). */
    public final Target target;
    /** How many cells are left out. */
    public final int cells;
    /** Item -> cells left out: the blocks no player gets, and what can't stay without them (whole blocks: a door counts once). */
    public final Map<Integer, Integer> items = new LinkedHashMap<>(), leaning = new LinkedHashMap<>();
    /** Item -> how many of it are left out as asked ({@code gaps}): one more than asked when a cell takes two (a double slab). */
    public final Map<Integer, Integer> gaps = new LinkedHashMap<>();

    private final char[] gridIds;

    private LeftOut(Target t, BitSet gone, BitSet keep, char[] now) {
        cells = gone.cardinality();
        target = cells == 0 ? t : t.without(gone);
        gridIds = keep.isEmpty() ? target.ids : target.ids.clone();
        for (int i = keep.nextSetBit(0); i >= 0; i = keep.nextSetBit(i + 1)) gridIds[i] = StateInfo.dewater[now[i]];
    }

    /**
     * @param now what stands in the box ({@link Site#snapshot}): a cell that already holds its block stays in the target
     * @param had whether the player has any of an item, carried or in the supplies: all cells of such a kind stay
     * @param survival the game's survival rule, as for {@link Judge#judge}
     */
    public static LeftOut of(Target t, char[] now, IntPredicate had, Survival survival) { return of(t, now, had, Map.of(), survival); }

    /** {@code lack}: item -> how many of what is still to be placed are to be left out. */
    public static LeftOut of(Target t, char[] now, IntPredicate had, Map<Integer, Integer> lack, Survival survival) {
        BitSet kinds = new BitSet(), lacking = new BitSet();
        Map<Integer, Boolean> asked = new HashMap<>();
        for (int i = 0; i < t.ids.length; i++) {
            int a = t.ids[i];
            if (a != 0 && Judge.noSurvivalItem(a) && !stands(a, now[i]) && !asked.computeIfAbsent(StateInfo.item[a], had::test)) kinds.set(i);
        }
        Map<Integer, Integer> left = new HashMap<>(lack), got = new LinkedHashMap<>();
        for (int i = t.ids.length - 1; i >= 0 && !left.isEmpty(); i--) {
            int a = t.ids[i], n = StateInfo.itemCount[a];
            if (a == 0 || kinds.get(i) || stands(a, now[i])) continue;
            // (its own item, or what it holds: the flower of a flower pot)
            int it = n > 0 && left.containsKey(StateInfo.item[a]) ? StateInfo.item[a] : StateInfo.contentItem[a];
            if (it == ItemInfo.NONE || !left.containsKey(it)) continue;
            if (it != StateInfo.item[a]) n = 1;
            lacking.set(i);
            got.merge(it, n, Integer::sum);
            if (left.merge(it, -n, Integer::sum) <= 0) left.remove(it);
        }
        BitSet gone = (BitSet) kinds.clone();
        gone.or(lacking);
        if (!gone.isEmpty()) {
            // what the judge says can't stand, but could if the cells above were there
            String[] without = Judge.cannotStand(lacking.isEmpty() ? t : t.without(lacking), survival, null), with = Judge.cannotStand(t, survival, kinds);
            for (int i = 0; i < t.ids.length; i++) if (without[i] != null && with[i] == null && !stands(t.ids[i], now[i])) gone.set(i);
        }
        LeftOut o = new LeftOut(t, gone, holding(t, now, gone, survival), now);
        for (int i = gone.nextSetBit(0); i >= 0; i = gone.nextSetBit(i + 1))
            if (!StateInfo.secondary[t.ids[i]] && !lacking.get(i)) (kinds.get(i) ? o.items : o.leaning).merge(StateInfo.item[t.ids[i]], 1, Integer::sum);
        o.gaps.putAll(got);
        return o;
    }

    /** The cells for the builder's grid: the target's, and in a left-out cell the block that stands there now if a wanted
     *  block that stands hangs on it (a lantern on the stone someone put where the bedrock goes). The judge takes any block
     *  there; clearing it would drop the lantern. ({@link #target} has the cell empty: nothing is needed for it, and its
     *  kind is still free as a temporary block.) */
    public char[] gridIds() { return gridIds; }

    /**
     * Which items the player has any of: {@code have} (carried and in the supplies), and after a death at {@code at} (else
     * null) what still lies within r of there, as {@link mcb.game.Client#lyingItems} gives it. So its cells stay on the bill
     * and the bot, short of it, climbs to it.
     */
    public static IntPredicate had(Map<Integer, Integer> have, int[] lying, int[] at, double r) {
        java.util.Set<Integer> there = new java.util.HashSet<>();
        if (at != null) for (int k = 0; k + 4 < lying.length; k += 5) {
            double x = lying[k] - at[0], y = lying[k + 1] - at[1], z = lying[k + 2] - at[2];
            if (x * x + y * y + z * z <= r * r) there.add(lying[k + 3]);
        }
        return it -> have.containsKey(it) || there.contains(it);
    }

    /** The left-out cells whose block must stay, because a wanted block that stands can't without it. */
    private static BitSet holding(Target t, char[] now, BitSet gone, Survival survival) {
        BitSet keep = new BitSet(), free = new BitSet();
        char[] w = now.clone();   // the box once the left-out cells are cleared
        for (int i = gone.nextSetBit(0); i >= 0; i = gone.nextSetBit(i + 1))
            if (now[i] != 0 && !StateInfo.air[now[i]] && !StateInfo.fluid[now[i]]) { free.set(i); w[i] = 0; }
        if (free.isEmpty()) return keep;
        BlockView at = Judge.onGround(t, w);
        ArrayDeque<Integer> todo = new ArrayDeque<>();
        BitSet seen = new BitSet();
        for (int i = free.nextSetBit(0); i >= 0; i = free.nextSetBit(i + 1))
            for (int j : around(t, i)) if (t.ids[j] != 0 && !gone.get(j) && stands(t.ids[j], now[j]) && !seen.get(j)) { seen.set(j); todo.add(j); }
        while (!todo.isEmpty()) {
            int j = todo.remove();
            if (Judge.stays(t, now[j], j, at, survival)) continue;
            // the one block beside it that holds it; if none does alone, all of them
            int[] by = java.util.Arrays.stream(around(t, j)).filter(i -> free.get(i) && !keep.get(i)).toArray(), held = null;
            for (int i : by) {
                w[i] = now[i];
                if (Judge.stays(t, now[j], j, at, survival)) { held = new int[] {i}; break; }
                w[i] = 0;
            }
            if (held == null) {
                for (int i : by) w[i] = now[i];
                if (Judge.stays(t, now[j], j, at, survival)) held = by;
                else for (int i : by) w[i] = 0;   // (something outside the box holds it)
            }
            if (held != null) for (int i : held) { keep.set(i); todo.add(i); }   // (and what holds that)
        }
        return keep;
    }
    /** The cells of the box beside cell i. */
    private static int[] around(Target t, int i) {
        int plane = t.sx * t.sz, x = i % t.sx, z = (i / t.sx) % t.sz, y = i / plane, n = 0;
        int[] a = new int[6];
        if (y > 0) a[n++] = i - plane;
        if (y + 1 < t.sy) a[n++] = i + plane;
        if (z > 0) a[n++] = i - t.sx;
        if (z + 1 < t.sz) a[n++] = i + t.sx;
        if (x > 0) a[n++] = i - 1;
        if (x + 1 < t.sx) a[n++] = i + 1;
        return java.util.Arrays.copyOf(a, n);
    }

    /** There already, perhaps only set otherwise (as {@link Site#stillNeeded} reads it: no item needed). */
    private static boolean stands(int target, int world) {
        return world != 0 && (Judge.rightCell(target, world) || StateInfo.loose[world] == StateInfo.loose[target]);
    }

    /** "2 Bedrock, 1 Spawner (no player gets these in survival, and you have none); can't stay without them: 1 Torch";
     *  null when nothing is left out. {@code why}: the reason for each of {@link #gaps}, or null for a general one. */
    public String text(IntFunction<String> itemName, IntFunction<String> why) { return text(itemName, why, new GapList()); }

    /** {@code more}: what else is not built, whatever left it out (blocks the file names and nobody knows ...). */
    public String text(IntFunction<String> itemName, IntFunction<String> why, GapList more) {
        GapList l = new GapList().addAll(more);
        for (var e : gaps.entrySet()) { String w = why.apply(e.getKey()); l.add(w == null ? "can't be had here" : w, itemName.apply(e.getKey()), e.getValue()); }
        for (var e : items.entrySet()) l.add("no player gets these in survival, and you have none", itemName.apply(e.getKey()), e.getValue());
        if (l.isEmpty()) return null;
        return l.text() + (leaning.isEmpty() ? "" : "; can't stay without them: " + list(leaning, itemName));
    }

    public String text(IntFunction<String> itemName) { return text(itemName, i -> null); }

    private static String list(Map<Integer, Integer> m, IntFunction<String> itemName) {
        Map<String, Integer> named = new LinkedHashMap<>();
        for (var e : m.entrySet()) named.merge(itemName.apply(e.getKey()), e.getValue(), Integer::sum);
        return GapList.names(named);
    }
}
