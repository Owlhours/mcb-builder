package mcb.build;

import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;

/**
 * Which item goes into the filler slots of the build's item filters ("cheap items that give the same comparator
 * signal, not the exact ones").
 *
 * <p>A comparator adds up, over the hopper's five slots, how full each is as a part of the item's own stack size, so one of
 * an item counts 1/64, 1/16 or 1 (26.2: AbstractContainerMenu.getRedstoneSignalFromContainer). A filler of the same stack
 * size as the one it replaces gives the same signal at every count of the sorted item.
 *
 * <p>And a filler must never come along with what the build handles: a filter lets in more of what lies in its slots, fills up with
 * it and jams. So it is none of the items that lie in the build's hoppers, dispensers and droppers, and if possible none
 * that lie in its other containers. One kind does for all filters: none of them lets it through.
 */
public final class SorterFiller {
    private SorterFiller() { }

    /**
     * Cheap to make by hand, of every stack size there is, and nothing a farm or a storage is likely to hold; the first ones first. The bot's
     * temporary blocks (dirt, cobblestone ...) are not among them: it needs those itself.
     */
    static final String[] CHEAP = {
        "oak_button", "spruce_button", "birch_button", "acacia_button", "dark_oak_button", "jungle_button", "cherry_button", "mangrove_button",
        "stone_button", "oak_pressure_plate", "stone_pressure_plate", "cobblestone_slab", "cobblestone_wall", "stick",   // 64
        "oak_sign", "spruce_sign", "birch_sign", "acacia_sign", "dark_oak_sign", "jungle_sign", "cherry_sign", "mangrove_sign", "snowball",   // 16
        "wooden_shovel", "wooden_hoe", "wooden_sword"};   // 1

    /**
     * @param stack the stack size of the filler that is replaced
     * @param n how many are needed
     * @param never what may not be used: an item in the build's hoppers, dispensers or droppers, or one that can't be had
     * @param rather what is better not used: an item in its other containers (it may pass through one day)
     * @param spare how many of an item the player has left over
     * @return the item, or {@link ItemInfo#NONE}: first one that is not {@code rather} out, then one there are enough of, then the cheapest
     *     (of kinds that are all too few: the one there is most of, it fills the most filters)
     */
    public static int choose(int stack, int n, IntPredicate never, IntPredicate rather, IntUnaryOperator spare) {
        int best = ItemInfo.NONE, bestRank = 4, most = 0;
        for (String name : CHEAP) {
            int it = ItemInfo.byName(name);
            if (it == ItemInfo.NONE || ItemInfo.maxStack(it) != stack || never.test(it)) continue;
            int there = spare.applyAsInt(it), rank = (rather.test(it) ? 2 : 0) + (there >= n ? 0 : 1);
            if (rank < bestRank || rank == bestRank && there < n && there > most) { best = it; bestRank = rank; most = Math.max(0, there); }
        }
        return best;
    }
}
