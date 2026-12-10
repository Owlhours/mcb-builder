package mcb.build;

/**
 * Per item lookup tables, indexed by the game's item id. Filled by the Minecraft adapter together with
 * {@link StateInfo} ({@code mcb.mc.BlockFacts.fill()}).
 */
public final class ItemInfo {
    private ItemInfo() { }

    /** "No item" where a table needs an entry that is not an item at all (unlike {@link #AIR}, which is one). */
    public static final int NONE = -1;
    /** The empty hand (the game's air item), and the scaffolding item; set by the filler. */
    public static int AIR, SCAFFOLDING;
    /** (huge round 2) the plain shulker box item (-1 until the adapter sets it). */
    public static int SHULKER_BOX = -1;
    /** (idea-fluids) the buckets; -1 until filled */
    public static int WATER_BUCKET = -1, LAVA_BUCKET = -1, BUCKET = -1;

    public static int N;
    /** The item's registry name without the namespace ({@code oak_planks}). */
    public static String[] name;
    /** How many make a full stack. */
    public static int[] maxStack;

    public static void allocate(int n) {
        name = new String[n];
        maxStack = new int[n];
        N = n;
    }

    /** The item's name (for logs); "none" for {@link #NONE}. */
    public static String name(int item) { return item < 0 ? "none" : name[item]; }

    /** (logistics) the item id for a registry name without the namespace, or {@link #NONE}. */
    public static int byName(String n) {
        if (name == null) return NONE;
        for (int k = 0; k < N; k++) if (n.equals(name[k])) return k;
        return NONE;
    }

    /** A full stack of this item. */
    public static int maxStack(int item) { return maxStack[item]; }
}
