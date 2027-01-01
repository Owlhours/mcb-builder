package mcb.game;

/**
 * The bot's game client: the only way the planner observes or affects the world. It offers what a person at a
 * keyboard and mouse has - turn the view, hold movement keys, left and right click, pick a hotbar slot, click slots in
 * an open screen - plus what that person sees: their own position and view, the block under the crosshair, their
 * inventory, the open screen, and the block changes the server reports. One {@link #tick()} is one game tick.
 *
 * <p>Two implementations ship with the mods: a server-side bot player (the singleplayer mod and the headless runs,
 * {@code mcb.env.BotClient}) and the player's own client ({@code mcbc.LocalClient} in the client mod). A different
 * body - another client framework, a protocol client - is another implementation of this interface.
 *
 * <p>Block states are global state ids and items are item ids of the running game version, as tabulated in
 * {@link mcb.build.StateInfo} and {@link mcb.build.ItemInfo}.
 */
public interface Client {
    // ---------------------------------------------------------------- observation
    double x();
    double y();
    double z();
    Vec3 velocity();
    boolean onGround();
    boolean horizontalCollision();
    float yaw();
    float pitch();
    /** The eye position. */
    Vec3 eye();
    /** How far the player can reach blocks. */
    double reach();
    boolean sneaking();
    float health();
    boolean dead();
    /** The player is on fire (false: this client does not say). */
    default boolean burning() { return false; }
    /** Water can be poured where the player is (not in the Nether, where it is gone at once). */
    default boolean waterStays() { return true; }

    /** What the client knows of the world at (x, y, z): a state id (unloaded cells read as air). */
    int blockAt(int x, int y, int z);
    /** Whether the client has the chunk holding column (x, z). */
    boolean loaded(int x, int z);
    /** Whether the block at (x, y, z) receives a redstone signal from a neighbour (a TNT block there would go off). */
    boolean neighborSignal(int x, int y, int z);

    /** Number of block changes reported since the last {@link #clearChanges()}. */
    int changeCount();
    /** The backing array of {x, y, z, stateId} quadruples; valid entries: {@link #changeCount()}. */
    int[] changes();
    void clearChanges();
    /** Chunks that arrived since the last call, packed as {@code (x & 0xffffffff) | (z << 32)} (see {@link #chunkX}). */
    long[] takeLoadedChunks();
    static int chunkX(long packed) { return (int) packed; }
    static int chunkZ(long packed) { return (int) (packed >>> 32); }

    /** Inventory slot i: 0-8 the hotbar, 9-35 the main inventory. */
    Stack inventorySlot(int i);
    /** (huge round 2: shulker boxes) what the container item in inventory slot i holds: item, count, item, count ...;
     *  null when the slot holds no container item (or the client cannot tell). */
    default int[] containerItems(int i) { return null; }
    /** (client parity, KitPicker) The enchantments of the item in inventory slot i, by name without the namespace
     *  ({@code silk_touch} -> 1); empty when it has none (or the client cannot tell). */
    default java.util.Map<String, Integer> enchantments(int i) { return java.util.Map.of(); }
    /** (debugging) anything the client wants to say about the block at x,y,z */
    default String debugBlock(int x, int y, int z) { return ""; }
    /** How many of the item (an id, see {@link mcb.build.ItemInfo}) the 36 inventory slots hold in all. An adapter may
     *  answer it from the game's own inventory instead of converting every slot. */
    default int count(int item) {
        int n = 0;
        for (int i = 0; i < 36; i++) { Stack s = inventorySlot(i); if (!s.isEmpty() && s.getItem() == item) n += s.getCount(); }
        return n;
    }
    int selectedSlot();
    /** Any screen open (the bot's own inventory or a container). */
    boolean screenOpen();
    /** False on a server that is not this game's own: a forced break then still stops after 3 ticks when the crosshair
     *  is on another block, so that no slow break is finished out of sight where an anti-cheat may watch. */
    default boolean ownServer() { return true; }
    /** A container's screen open (a chest, a barrel ...). */
    boolean containerOpen();
    /** Slots of the open screen (a double chest: 54 of its own, then the 36 of the player's inventory). */
    int menuSize();
    Stack menuSlot(int slot);
    /** What the open screen's cursor holds (picked up with a click). */
    default Stack cursor() { return new Stack(mcb.build.ItemInfo.AIR, 0); }
    /** The item in a slot of the open screen is as a fresh one of its kind: no name, no enchantment, nothing in it (wear does not count). */
    default boolean plain(int menuSlot) { return true; }
    /** The same for inventory slot i ({@link #inventorySlot}): no name and no enchantment of the player's on it. */
    default boolean plainInventory(int i) { return true; }
    /** The minecarts the client sees whose feet are in these cells (corners included), as {x, y, z, item} each: the item that puts such a cart down. */
    default int[] carts(int x0, int y0, int z0, int x1, int y1, int z1) { return new int[0]; }
    /** What kind of screen is open, for log messages. */
    String menuName();
    /** The block face under the crosshair as of the last tick (null if none within reach). */
    Hit lastHit();
    /** Whether a block is being broken (the attack button held on it). */
    boolean isBreaking();
    /** Ticks so far whose break was held back so that it does not finish sooner than at 20 ticks a second (a Timer). */
    default long breakHolds() { return 0; }

    // ---------------------------------------------------------------- input for the next tick
    void look(float yaw, float pitch);
    void keys(boolean forward, boolean back, boolean left, boolean right, boolean jump, boolean sneak, boolean sprint);
    /** The keys held for the next tick (bit 0 forward, 1 back, 2 left, 3 right, 4 jump, 5 sneak, 6 sprint); -1: this client does not say. */
    default int heldKeys() { return -1; }
    default void releaseKeys() { keys(false, false, false, false, false, false, false); }
    void sneak(boolean s);
    void jump(boolean j);
    /** Number key 1-9 (slot 0-8). */
    void selectSlot(int slot);
    /** One press of the use button (right click). */
    void clickUse();
    /** One press of the attack button (left click). */
    void clickAttack();
    void holdAttack(boolean held);
    void holdUse(boolean held);
    /** 'E': open the own inventory. While any screen is open, movement keys and world clicks are ignored. */
    void openInventory();
    /** Esc. */
    void closeScreen();
    /** A mouse click on a slot of the open screen (processed one per tick). */
    void clickSlot(int slot, int button, SlotClick type);
    int queuedSlotClicks();

    /** Runs one tick with the inputs given since the last one. */
    void tick();

    // ---------------------------------------------------------------- a real connection
    /** True while it is worth waiting another tick for the server to answer (the w-th wait). In process: never. */
    default boolean waitingForServer(int w) { return false; }
    /** How long a wait of {@code n} ticks for something the server sends (an item picked up, a screen) has to be here:
     *  n, and more where one frame runs many ticks. Only for waits that end as soon as it is seen. */
    default int answerTicks(int n) { return n; }
    /** Items lying on the ground within r blocks of the player, as {x, y, z, item, count} per item entity (x, y, z the
     *  cell it lies in). Empty where broken blocks drop nothing, or where this client cannot see them. */
    default int[] lyingItems(double r) { return new int[0]; }
    /** (cheat ladder) The next use click lands on this hit instead of what the crosshair rests on. */
    default void forceHit(Hit h) { throw new UnsupportedOperationException("forceHit"); }
    /** (cheat ladder) Interaction range in blocks. */
    default void setReach(double r) { }
    /** (survival) Food level 0..20 (20 where hunger does not exist). */
    default int food() { return 20; }
    /** (survival) The overworld's time of day, 0..23999 (6000 = noon where time does not pass). */
    default long dayTime() { return 6000; }
    /** (survival) Thundering (beds work by day then). */
    default boolean thunder() { return false; }
    /** (survival) The player is asleep in a bed. */
    default boolean sleeping() { return false; }
    /** (survival) The player is using an item (eating). */
    default boolean usingItem() { return false; }
    /** (survival) Block light (torches, lava, ...) at a cell, 0..15 (15 where it is not known). */
    default int blockLight(int x, int y, int z) { return 15; }
    /** (survival) Hostile mobs within r blocks of the player (the client sees them: entity list). */
    default int hostilesNear(double r) { return 0; }
    /** (survival) A use click that hits no block uses the held item (eating, drinking, throwing); off by default. */
    default void allowItemUse(boolean on) { }
    /** (survival3, MCB_FIGHT) Hostile mobs within r blocks of the player, 8 doubles each: entity id, kind (see MobKind),
     *  feet x, y, z, bounding-box width, height, flags (1 = swelling creeper / charging, 2 = on fire). Empty where unknown. */
    default double[] hostiles(double r) { return new double[0]; }
    /** (survival3, MCB_FIGHT) Attack the entity with this id on the next tick (the vanilla client's attack: one attack
     *  packet + swing), only if the real crosshair is on it then (the client's own pick; otherwise the click is dropped);
     *  false if not queued. */
    default boolean attackEntity(int id) { return false; }
    /** (MCB_FIGHT) The id of the entity under the real crosshair as of the last tick (the vanilla client's pick: view ray,
     *  entity interaction range, blocks in front stop it); -1 none or unknown. */
    default int crosshairEntity() { return -1; }
    /** (MCB_FIGHT) How many attacks were dropped so far because the crosshair was not on the entity. */
    default long attackMisses() { return 0; }
    /** (MCB_FIGHT) Keep {@link #crosshairEntity} up to date (on while fighting). */
    default void trackCrosshair(boolean on) { }
    /** (survival3, MCB_FIGHT) The attack strength (cooldown) 0..1 as the vanilla client shows it (1 = fully charged). */
    default float attackStrength() { return 1f; }
    /** (survival3, MCB_REPAIR) Damage taken / max damage of the item in inventory slot i (0..35, 36..39 armour, 40 off hand); {0, 0}
     *  for unbreakable or empty. */
    default int[] durability(int slot) { return new int[] {0, 0}; }
    /** (MCB_TOOLS, the player's own tools: envs without a kit) The inventory slot (0..35) of the carried item that breaks
     *  this block state best: one the block drops something with, then the fastest. With silk set, a silk-touch tool
     *  that drops the block comes first. -1: nothing carried beats the hand (or the env does not know). */
    default int toolSlot(int state, boolean silk) { return -1; }
    /** (the player's own tools) Inventory slot i holds one of the player's tools or weapons: {@code Body.hold} swaps
     *  every other hotbar slot out before it, and it is never put back into a supply container. */
    default boolean ownTool(int slot) { return false; }
    /** What the bot is doing, for a status display. */
    default void note(String what) { }
}
