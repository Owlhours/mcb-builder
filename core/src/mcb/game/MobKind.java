package mcb.game;

/** (survival3, MCB_FIGHT) Kinds of hostile mobs the bot tells apart (Client.hostiles' kind column). */
public final class MobKind {
    private MobKind() { }
    public static final int OTHER = 0, ZOMBIE = 1, HUSK = 2, DROWNED = 3, SKELETON = 4, STRAY = 5, SPIDER = 6, CAVE_SPIDER = 7,
        CREEPER = 8, WITCH = 9, PILLAGER = 10, SLIME = 11, ENDERMAN = 12, PHANTOM = 13, SILVERFISH = 14, BOGGED = 15, VINDICATOR = 16,
        ZOMBIE_VILLAGER = 17, PARCHED = 18, ENDERMITE = 19, MAGMA_CUBE = 20, BREEZE = 21;
    static final String[] NAMES = {"other", "zombie", "husk", "drowned", "skeleton", "stray", "spider", "cave_spider", "creeper", "witch",
        "pillager", "slime", "enderman", "phantom", "silverfish", "bogged", "vindicator", "zombie_villager", "parched", "endermite", "magma_cube", "breeze"};
    public static int of(String path) { for (int i = 1; i < NAMES.length; i++) if (NAMES[i].equals(path)) return i; return OTHER; }
    public static String name(int k) { return k >= 0 && k < NAMES.length ? NAMES[k] : "other"; }
    /** Shoots from range (bow / crossbow). */
    public static boolean ranged(int k) { return k == SKELETON || k == STRAY || k == PILLAGER || k == BOGGED || k == PARCHED || k == WITCH || k == BREEZE; }
    /** Attacks by touching / melee. */
    public static boolean melee(int k) { return !ranged(k) && k != CREEPER && k != PHANTOM && k != ENDERMAN; }
}
