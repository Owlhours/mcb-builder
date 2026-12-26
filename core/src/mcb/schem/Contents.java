package mcb.schem;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import mcb.schem.Nbt.CompoundTag;
import mcb.schem.Nbt.ListTag;
import mcb.schem.Nbt.NumericTag;
import mcb.schem.Nbt.StringTag;
import mcb.schem.Nbt.Tag;

/**
 * What is to be done about the things a schematic holds inside and beside its blocks ("skip decorative
 * contents, fill what makes the build work, list the rest as left out"). For one block entity or one entity it gives a
 * {@link Kind}, which carries the decision and the reason, and the items it takes. {@link SchemContents} reads them from
 * the files; {@link ContentsCensus} counts them. This class only decides: nothing here fills anything.
 *
 * <p>The reasoning, in short. The test is whether the machine runs when the thing is missing and nobody brings it:
 * <ul>
 *   <li><b>Dispensers and droppers</b>: always filled. What they hold is what they do (water, bone meal, shears, arrows,
 *       a cart), and nothing else in a build gives it to them. A dropper's one item going round with a hopper is a clock.</li>
 *   <li><b>Hoppers in a ring</b> (a hopper clock, a dropper and hopper flip-flop): NEEDED wherever the item lay when the file was
 *       written, also in a hopper no comparator reads.</li>
 *   <li><b>What a comparator reads</b>: the contents are a signal, so without them the circuit gives another one. That makes
 *       item filters (a hopper with its filler items), books on lecterns, discs, a frame's turned item and a barrel kept
 *       at a fixed level NEEDED. But a chest that a hopper fills or empties is storage: the comparator shows how full it
 *       is, any amount is a right one, and it starts empty.</li>
 *   <li><b>Other chests, barrels, shulker boxes</b>: decor by the player's word. One that a hopper empties and nothing
 *       fills is a supply (fuel, bone meal) the player has to bring: that is told, not filled.</li>
 *   <li><b>Furnaces, brewing stands, hoppers nobody reads</b>: what was in them was passing through, so the machine runs without.
 *       But it is not decor either: LEFT_OUT, each a kind of its own ("list the rest as left out").</li>
 *   <li><b>Crafters</b>: the slots switched off are the recipe, so they are NEEDED like the items.</li>
 *   <li><b>Minecarts on rails</b>: the cart is NEEDED; what is in it is a passing load, unless a comparator reads the
 *       detector rail under it. Off the rails a player can't put one down. Command block and spawner carts don't exist in survival.</li>
 *   <li><b>Text on signs, banner patterns, heads, pot sherds, item frames, paintings, armour stands, boats</b>: not contents
 *       but part of the look, so not passed over in silence: LEFT_OUT.</li>
 *   <li><b>Mobs, bees, beacons' effects</b>: a farm may need them, but no item placed gives them: LEFT_OUT.</li>
 *   <li><b>Composters, cauldrons, honey, comparator settings, note block pitch</b> (since 1.13) are block states: the block's business, not in here.</li>
 * </ul>
 *
 * <p>The block's name in the file decides first; the block entity's own id only when the file has no name for the block. (A
 * file may keep the entry of a block that was replaced.) Known limit: of a block with two things only the weightier is
 * given (a pot's item before its sherds).
 */
public final class Contents {
    private Contents() { }

    public enum Decision {
        /** Makes the build work: to be filled or placed. */
        NEEDED,
        /** Not decor, but we do not do it: goes on the player's list. */
        LEFT_OUT,
        /** Skipped, and nothing said. */
        DECOR
    }

    /** What a thing is, with what is done about it and why. The names are the census's. */
    public enum Kind {
        DISPENSER(Decision.NEEDED, "what it dispenses is what it does"),
        DROPPER(Decision.NEEDED, "drops or passes on what is in it; one item going round is a clock"),
        HOPPER_FILTER(Decision.NEEDED, "read by a comparator, all five slots filled and four of them with one item: an item filter with its fillers"),
        HOPPER_READ(Decision.NEEDED, "a comparator reads it: a clock, a memory, a filter of another make, or a jam"),
        HOPPER_LOOP(Decision.NEEDED, "hoppers and droppers that pass items round in a ring: a clock or a memory, wherever the item lies"),
        CRAFTER(Decision.NEEDED, "slots switched off and items lying ready make the recipe"),
        CONTAINER_SIGNAL(Decision.NEEDED, "a comparator reads it and no hopper touches it: its fill level is a set signal"),
        JUKEBOX_READ(Decision.NEEDED, "a comparator reads which disc is in it"),
        LECTERN_READ(Decision.NEEDED, "a comparator reads the page: the book's number of pages counts"),
        BOOKSHELF_READ(Decision.NEEDED, "a comparator reads the slot last used: the books in it, and that slot used last"),
        ITEM_FRAME_READ(Decision.NEEDED, "a comparator reads how far the item is turned"),
        MINECART(Decision.NEEDED, "a cart on its rails"),
        CHEST_MINECART(Decision.NEEDED, "a cart on its rails; its load only if a comparator reads the detector rail"),
        HOPPER_MINECART(Decision.NEEDED, "a cart on its rails; its load only if a comparator reads the detector rail"),
        FURNACE_MINECART(Decision.NEEDED, "a cart on its rails, with one coal if it was burning"),
        TNT_MINECART(Decision.NEEDED, "a cart on its rails"),

        SUPPLY(Decision.LEFT_OUT, "a hopper empties it and nothing fills it: the player's to stock"),
        HOPPER_PASSING(Decision.LEFT_OUT, "items in a hopper nobody reads: they were passing through"),
        FURNACE(Decision.LEFT_OUT, "ore, fuel or product in a furnace, blast furnace or smoker"),
        BREWING_STAND(Decision.LEFT_OUT, "bottles, ingredient or fuel in a brewing stand"),
        SIGN_TEXT(Decision.LEFT_OUT, "part of the look; the sign stands without text"),
        BANNER_PATTERN(Decision.LEFT_OUT, "part of the look; needs the very banner from a loom"),
        HEAD(Decision.LEFT_OUT, "whose head it is; no player can make one"),
        POT_SHERDS(Decision.LEFT_OUT, "part of the look; needs the very pot"),
        OLD_LOOK(Decision.LEFT_OUT, "colour of a bed or banner, or kind of a head, which files before 1.13 keep beside the block"),
        OLD_NOTE(Decision.LEFT_OUT, "a note block's pitch, which files before 1.13 keep beside the block"),
        BEES(Decision.LEFT_OUT, "mobs"),
        BEACON(Decision.LEFT_OUT, "its effect is chosen by hand"),
        SPAWNER(Decision.LEFT_OUT, "no player gets one in survival"),
        COMMAND(Decision.LEFT_OUT, "command, structure and jigsaw blocks: operators only"),
        OTHER_ITEMS(Decision.LEFT_OUT, "items in a block this rule does not know"),
        MINECART_OFF_RAILS(Decision.LEFT_OUT, "a player can put a cart down on rails only"),
        MINECART_UNPLACED(Decision.LEFT_OUT, "the file puts the cart outside the build"),
        COMMAND_MINECART(Decision.LEFT_OUT, "command block and spawner carts: not in survival"),
        BOAT(Decision.LEFT_OUT, "not placed yet; some farms hold mobs in one"),
        ITEM_FRAME(Decision.LEFT_OUT, "part of the look or a label"),
        PAINTING(Decision.LEFT_OUT, "part of the look; the game picks the picture"),
        ARMOR_STAND(Decision.LEFT_OUT, "part of the look"),
        END_CRYSTAL(Decision.LEFT_OUT, "not placed yet"),
        LEASH(Decision.LEFT_OUT, "holds a mob"),
        DISPLAY(Decision.LEFT_OUT, "display entities: commands only"),
        VILLAGER(Decision.LEFT_OUT, "mobs are not brought"),
        MOB(Decision.LEFT_OUT, "mobs are not brought"),
        OTHER_ENTITY(Decision.LEFT_OUT, "an entity this rule does not know"),

        CHEST(Decision.DECOR, "the player's word: contents of chests are decor"),
        STORAGE_READ(Decision.DECOR, "a comparator shows how full it is, but hoppers fill or empty it: starts empty"),
        CAMPFIRE(Decision.DECOR, "was being cooked"),
        JUKEBOX(Decision.DECOR, "a disc for the ear"),
        LECTERN_BOOK(Decision.DECOR, "a book to read"),
        BOOKSHELF(Decision.DECOR, "books to look at"),
        SHELF(Decision.DECOR, "items to look at"),
        POT_ITEM(Decision.DECOR, "an item in a pot"),
        FLOWER_POT(Decision.DECOR, "the plant of an old file's pot"),
        SUSPICIOUS(Decision.DECOR, "what brushing would give"),
        LOOT(Decision.DECOR, "a loot chest nobody has opened: the game rolls what is in it"),
        LOOSE(Decision.DECOR, "lying items, experience, arrows, falling blocks: a moment, not a build"),
        TECHNICAL(Decision.DECOR, "markers and clouds nobody sees; players"),
        EMPTY(Decision.DECOR, "a container with nothing in it"),
        NO_CONTENT(Decision.DECOR, "a block entity with nothing to fill"),
        NO_BLOCK(Decision.DECOR, "the entry of a block that is not there");

        public final Decision decision;
        public final String why;
        Kind(Decision decision, String why) { this.decision = decision; this.why = why; }
        /** The name in tables: lower case. */
        public String label() { return name().toLowerCase(Locale.ROOT); }
    }

    /** The block at an offset from the thing asked about, as {@link PaletteResolver} writes it; null outside the build or unknown. */
    public interface Around {
        String at(int dx, int dy, int dz);
        /** Whether a hopper minecart stands in the cell. */
        default boolean hopperCart(int dx, int dy, int dz) { return false; }
    }

    /**
     * @param stacks for NEEDED what it takes, by slot (slot -1: the thing itself, or the only item it holds). For the
     *     others what is in it, for counting.
     */
    public record Verdict(Kind kind, List<FileStack> stacks) {
        public Decision decision() { return kind.decision; }
        /** Item name -> count, in the order of the slots. */
        public Map<String, Integer> items() {
            Map<String, Integer> m = new LinkedHashMap<>();
            for (FileStack s : stacks) m.merge(s.id(), s.count(), Integer::sum);
            return m;
        }
        /** Some item has data a plain one lacks (a filter's renamed filler, a potion): see {@link FileStack#special}. */
        public boolean special() { return stacks.stream().anyMatch(FileStack::special); }
    }

    // ---------------------------------------------------------------- blocks

    /** @param state the block in the block entity's cell ({@link SchemContents#state}), or null if the file does not say
     *  @param id the block entity's own id, of any version
     *  @param nbt its data, of any version */
    public static Verdict block(String state, String id, CompoundTag nbt, Around near) {
        String b = state == null ? null : blockName(state);
        if (b == null || !b.startsWith("minecraft:")) b = blockOfId(id);
        b = b.startsWith("minecraft:") ? b.substring(10) : b;
        List<FileStack> items = FileStack.list(nbt);
        if (items.isEmpty() && filled(nbt.get("LootTable"))) return of(Kind.LOOT);
        if (b.endsWith("shulker_box") || b.endsWith("copper_chest")) return container(Kind.CHEST, items, state, near);
        if (b.endsWith("_shelf")) return items.isEmpty() ? of(Kind.EMPTY) : new Verdict(read(near, state == null ? null : property(state, "facing")) ? Kind.CONTAINER_SIGNAL : Kind.SHELF, items);   // (it answers at its back only)
        if (b.endsWith("sign")) return of(hasText(nbt) ? Kind.SIGN_TEXT : Kind.NO_CONTENT);
        // (before 1.13 a banner's or bed's colour and a head's kind are in here only; white, red and the skeleton are what the block alone gives)
        if (b.endsWith("banner")) return of(!nbt.getListOrEmpty("Patterns").isEmpty() || !nbt.getListOrEmpty("patterns").isEmpty() ? Kind.BANNER_PATTERN
            : nbt.getIntOr("Base", 15) != 15 ? Kind.OLD_LOOK : Kind.NO_CONTENT);
        if (b.endsWith("_head") || b.endsWith("skull")) return of(owner(nbt.get("profile")) || owner(nbt.get("SkullOwner")) || owner(nbt.get("Owner")) || filled(nbt.get("ExtraType")) ? Kind.HEAD
            : nbt.getIntOr("SkullType", 0) != 0 ? Kind.OLD_LOOK : Kind.NO_CONTENT);
        switch (b) {
            case "air", "cave_air", "void_air": return of(Kind.NO_BLOCK);
            case "dispenser": return items.isEmpty() ? of(Kind.EMPTY) : new Verdict(Kind.DISPENSER, items);
            case "dropper": return items.isEmpty() ? of(Kind.EMPTY) : new Verdict(Kind.DROPPER, items);
            case "hopper":
                if (items.isEmpty()) return of(Kind.EMPTY);
                if (!read(near)) return new Verdict(inLoop(near) ? Kind.HOPPER_LOOP : Kind.HOPPER_PASSING, items);
                return new Verdict(items.size() == 5 && items.stream().filter(i -> i.count() == 1).count() >= 4 ? Kind.HOPPER_FILTER : Kind.HOPPER_READ, items);
            case "crafter": {
                int[] off = nbt.getIntArray("disabled_slots");
                return items.isEmpty() && (off == null || off.length == 0) ? of(Kind.EMPTY) : new Verdict(Kind.CRAFTER, items);
            }
            case "chest", "trapped_chest", "barrel": return container(Kind.CHEST, items, state, near);
            case "furnace", "blast_furnace", "smoker": return container(Kind.FURNACE, items, state, near);
            case "brewing_stand": return container(Kind.BREWING_STAND, items, state, near);
            case "decorated_pot": {
                FileStack in = FileStack.single(nbt, "item");
                if (in != null) {
                    Verdict v = container(Kind.POT_ITEM, List.of(in), state, near);
                    if (v.decision() == Decision.NEEDED) return v;
                }
                for (Tag s : nbt.getListOrEmpty("sherds").items()) if (filled(s) && !((StringTag) s).value().endsWith("brick")) return of(Kind.POT_SHERDS);
                return in == null ? of(Kind.EMPTY) : new Verdict(Kind.POT_ITEM, List.of(in));
            }
            case "jukebox": {
                FileStack disc = FileStack.single(nbt, "RecordItem");
                if (disc == null && nbt.get("Record") instanceof NumericTag n) {   // (before 1.8: only the number)
                    FileStack.Named name = FileStack.numbered(n.intValue(), 0, new CompoundTag());
                    if (name != null) disc = new FileStack(-1, name.id(), 1, false);
                }
                return disc == null ? of(Kind.EMPTY) : new Verdict(read(near) ? Kind.JUKEBOX_READ : Kind.JUKEBOX, List.of(disc));
            }
            case "lectern": {
                FileStack book = FileStack.single(nbt, "Book");
                return book == null ? of(Kind.EMPTY) : new Verdict(read(near) ? Kind.LECTERN_READ : Kind.LECTERN_BOOK, List.of(book));
            }
            case "chiseled_bookshelf":   // (it gives the slot last used, also when the book is out again)
                if (read(near) && (!items.isEmpty() || nbt.getIntOr("last_interacted_slot", -1) >= 0)) return new Verdict(Kind.BOOKSHELF_READ, items);
                return items.isEmpty() ? of(Kind.EMPTY) : new Verdict(Kind.BOOKSHELF, items);
            case "campfire", "soul_campfire": return items.isEmpty() ? of(Kind.EMPTY) : new Verdict(Kind.CAMPFIRE, items);
            case "beehive", "bee_nest": return of(nbt.getListOrEmpty("bees").isEmpty() && nbt.getListOrEmpty("Bees").isEmpty() ? Kind.EMPTY : Kind.BEES);
            case "beacon": return of(nbt.getIntOr("Primary", 0) > 0 || nbt.getIntOr("Secondary", 0) > 0 || filled(nbt.get("primary_effect")) || filled(nbt.get("secondary_effect")) ? Kind.BEACON : Kind.NO_CONTENT);
            case "note_block": return of(nbt.getIntOr("note", 0) != 0 ? Kind.OLD_NOTE : Kind.NO_CONTENT);
            case "bed": return of(nbt.getIntOr("color", 14) != 14 ? Kind.OLD_LOOK : Kind.NO_CONTENT);
            case "flower_pot": {
                boolean plant = nbt.get("Item") instanceof NumericTag n ? n.intValue() != 0 : !nbt.getStringOr("Item", "").isEmpty() && !nbt.getStringOr("Item", "").equals("minecraft:air");
                return of(plant ? Kind.FLOWER_POT : Kind.NO_CONTENT);
            }
            case "suspicious_sand", "suspicious_gravel": return of(Kind.SUSPICIOUS);
            case "spawner", "trial_spawner", "vault": return of(Kind.SPAWNER);
            case "command_block", "chain_command_block", "repeating_command_block", "structure_block", "jigsaw", "test_block", "test_instance_block": return of(Kind.COMMAND);
            default: return items.isEmpty() ? of(Kind.NO_CONTENT) : new Verdict(Kind.OTHER_ITEMS, items);
        }
    }

    private static final Set<String> CONTAINERS = Set.of("chest", "trapped_chest", "barrel", "dispenser", "dropper", "hopper", "crafter", "furnace", "blast_furnace", "smoker", "brewing_stand");
    /** Whether the block is a container, which has a block entity in every world: a file that holds some and no entry for any has lost them. */
    static boolean isContainer(String state) {
        if (state == null) return false;
        String n = blockName(state);
        return n.startsWith("minecraft:") && (CONTAINERS.contains(n.substring(10)) || n.endsWith("shulker_box") || n.endsWith("copper_chest"));
    }

    private static Verdict of(Kind k) { return new Verdict(k, List.of()); }
    private static boolean filled(Tag t) { return t instanceof StringTag s && !s.value().isBlank(); }
    /** A head's owner: a compound, or a name. */
    private static boolean owner(Tag t) { return t instanceof CompoundTag c ? !c.isEmpty() : filled(t); }

    /** A container whose items are decor (as {@code plain}) unless a comparator or a hopper makes something else of them. */
    private static Verdict container(Kind plain, List<FileStack> items, String state, Around near) {
        if (items.isEmpty()) return of(Kind.EMPTY);
        int[] half = otherHalf(state, near);   // (a double chest is one container: what touches either half touches both)
        boolean read = read(near), fed = fed(near), emptied = emptied(near), shut = FullBlocks.conducts(near.at(0, 1, 0));
        if (half != null) {
            Around there = new Around() {
                @Override public String at(int x, int y, int z) { return near.at(x + half[0], y, z + half[1]); }
                @Override public boolean hopperCart(int x, int y, int z) { return near.hopperCart(x + half[0], y, z + half[1]); }
            };
            read |= read(there); fed |= fed(there); emptied |= emptied(there); shut |= FullBlocks.conducts(there.at(0, 1, 0));
        }
        if (shut && state != null && blockName(state).endsWith("chest")) read = false;   // (a chest that can't be opened gives no signal)
        Kind k = plain;
        if (read && !fed && !emptied) k = Kind.CONTAINER_SIGNAL;
        else if (emptied && !fed && plain == Kind.CHEST) k = Kind.SUPPLY;   // (a hopper under a furnace takes the product)
        else if (read && plain == Kind.CHEST) k = Kind.STORAGE_READ;
        return new Verdict(k, items);
    }

    private static final String[] SIDES = {"north", "east", "south", "west"};   // (clockwise)
    private static final int[] DX = {0, 1, 0, -1}, DZ = {-1, 0, 1, 0};

    /** Where the other half of a double chest is (dx, dz), or null. */
    private static int[] otherHalf(String state, Around near) {
        if (state == null) return null;
        String name = blockName(state);
        if (!name.endsWith("chest")) return null;
        String type = property(state, "type");
        if (type != null) {
            int f = java.util.Arrays.asList(SIDES).indexOf(property(state, "facing"));   // (List.of's throws for null: a chest without its facing)
            if (f < 0 || type.equals("single")) return null;
            int s = type.equals("left") ? (f + 1) % 4 : (f + 3) % 4;
            return new int[] {DX[s], DZ[s]};
        }
        for (int s = 0; s < 4; s++) if (name.equals(nameAt(near, DX[s], 0, DZ[s]))) return new int[] {DX[s], DZ[s]};   // (before 1.13 two chests side by side are one)
        return null;
    }

    /** Whether a comparator reads the cell: one beside it that faces it (a comparator's {@code facing} is its input
     *  side), or one behind a full block. */
    private static boolean read(Around near) { return read(near, null); }
    /** @param only the one way a comparator must face to get an answer, or null for all four */
    private static boolean read(Around near, String only) {
        for (int s = 0; s < 4; s++) {
            if (only != null && !only.equals(SIDES[s])) continue;
            if (comparator(near, -DX[s], -DZ[s], SIDES[s])) return true;
            if (FullBlocks.readThrough(near.at(-DX[s], 0, -DZ[s])) && comparator(near, -2 * DX[s], -2 * DZ[s], SIDES[s])) return true;
        }
        return false;
    }
    private static boolean comparator(Around near, int dx, int dz, String facing) {
        String s = near.at(dx, 0, dz);
        return s != null && blockName(s).equals("minecraft:comparator") && facing.equals(property(s, "facing"));
    }
    /** A hopper, dropper or crafter beside, above or below the cell points into it. */
    private static boolean fed(Around near) {
        if (pointsIn(near.at(0, 1, 0), "down") || pointsIn(near.at(0, -1, 0), "up")) return true;
        for (int s = 0; s < 4; s++) if (pointsIn(near.at(-DX[s], 0, -DZ[s]), SIDES[s])) return true;
        return false;
    }
    private static boolean pointsIn(String s, String way) {
        if (s == null) return false;
        if (blockName(s).equals("minecraft:crafter")) {   // (orientation: its front, then its top)
            String o = property(s, "orientation");
            return o != null && o.startsWith(way + "_");
        }
        return (blockName(s).equals("minecraft:hopper") || dropper(s)) && way.equals(property(s, "facing"));
    }
    private static boolean dropper(String s) { return s != null && blockName(s).equals("minecraft:dropper"); }

    /** The longest ring of hoppers that is followed. (A clock has two to four; long ones are timers.) */
    private static final int LOOP = 64;
    /** Whether what leaves the hopper in this cell comes back to it, through hoppers and droppers that each point into the next. */
    private static boolean inLoop(Around near) {
        int x = 0, y = 0, z = 0;
        for (int n = 0; n < LOOP; n++) {
            String s = near.at(x, y, z);
            if (s == null || !blockName(s).equals("minecraft:hopper") && !dropper(s)) return false;
            switch (property(s, "facing")) {
                case "down" -> y--;
                case "up" -> y++;
                case "north" -> z--;
                case "south" -> z++;
                case "west" -> x--;
                case "east" -> x++;
                case null, default -> { return false; }
            }
            if (x == 0 && y == 0 && z == 0) return true;
        }
        return false;
    }

    /** A hopper or a hopper minecart under the cell takes from it (they take from above only). */
    private static boolean emptied(Around near) { return "minecraft:hopper".equals(nameAt(near, 0, -1, 0)) || near.hopperCart(0, -1, 0); }

    private static String nameAt(Around near, int dx, int dy, int dz) {
        String s = near.at(dx, dy, dz);
        return s == null ? null : blockName(s);
    }

    // ---------------------------------------------------------------- entities

    private static final Set<String> RAILS = Set.of("minecraft:rail", "minecraft:powered_rail", "minecraft:detector_rail", "minecraft:activator_rail");
    private static final Set<String> LOOSE = Set.of("item", "experience_orb", "arrow", "spectral_arrow", "trident", "falling_block", "tnt", "snowball", "egg", "ender_pearl", "eye_of_ender",
        "potion", "splash_potion", "lingering_potion", "experience_bottle", "firework_rocket", "fireball", "small_fireball", "dragon_fireball", "wither_skull", "shulker_bullet", "llama_spit",
        "wind_charge", "breeze_wind_charge", "fishing_bobber", "evoker_fangs", "lightning_bolt");
    private static final Set<String> TECHNICAL = Set.of("marker", "interaction", "area_effect_cloud", "ominous_item_spawner", "player", "mannequin");

    /** @param type the entity's id, of any version
     *  @param nbt its data, of any version
     *  @param near the blocks around the cell it is in; null when the file does not place it in the build */
    public static Verdict entity(String type, CompoundTag nbt, Around near) {
        String t = entityName(type);
        if (!t.startsWith("minecraft:")) return of(Kind.OTHER_ENTITY);
        t = t.substring(10);
        if (t.equals("minecart") && nbt.get("Type") instanceof NumericTag n)   // (before 1.6 one id for all)
            t = switch (n.intValue()) { case 1 -> "chest_minecart"; case 2 -> "furnace_minecart"; default -> t; };
        if (t.endsWith("minecart")) return minecart(t, nbt, near);
        if (t.endsWith("_boat") || t.endsWith("_raft") || t.equals("boat") || t.equals("chest_boat")) {
            if (t.equals("boat") || t.equals("chest_boat")) {   // (before 1.21.2 the wood is in Type; before 1.9 they are all oak)
                String wood = FileStack.name(nbt.getStringOr("Type", "oak"));
                String w = wood == null ? "oak" : wood.substring(wood.indexOf(':') + 1);
                t = w.equals("bamboo") ? t.equals("boat") ? "bamboo_raft" : "bamboo_chest_raft" : w + "_" + t;
            }
            return new Verdict(Kind.BOAT, List.of(itself(t)));
        }
        if (LOOSE.contains(t)) return of(Kind.LOOSE);
        if (TECHNICAL.contains(t)) return of(Kind.TECHNICAL);
        switch (t) {
            case "item_frame", "glow_item_frame": {
                List<FileStack> l = new ArrayList<>(List.of(itself(t)));
                FileStack in = FileStack.single(nbt, "Item");
                if (in != null) l.add(in);
                return new Verdict(in != null && near != null && frameRead(near, frameWay(nbt)) ? Kind.ITEM_FRAME_READ : Kind.ITEM_FRAME, l);
            }
            case "painting": return new Verdict(Kind.PAINTING, List.of(itself(t)));
            case "armor_stand": return new Verdict(Kind.ARMOR_STAND, List.of(itself(t)));
            case "end_crystal": return new Verdict(Kind.END_CRYSTAL, List.of(itself(t)));
            case "leash_knot": return of(Kind.LEASH);
            case "item_display", "block_display", "text_display": return of(Kind.DISPLAY);
            case "villager", "wandering_trader", "zombie_villager": return of(Kind.VILLAGER);
            case "": return of(Kind.OTHER_ENTITY);
            default: return of(Kind.MOB);
        }
    }

    private static FileStack itself(String item) { return new FileStack(-1, "minecraft:" + item, 1, false); }

    private static Verdict minecart(String t, CompoundTag nbt, Around near) {
        Kind k = switch (t) {
            case "minecart" -> Kind.MINECART;
            case "chest_minecart" -> Kind.CHEST_MINECART;
            case "hopper_minecart" -> Kind.HOPPER_MINECART;
            case "furnace_minecart" -> Kind.FURNACE_MINECART;
            case "tnt_minecart" -> Kind.TNT_MINECART;
            default -> Kind.COMMAND_MINECART;
        };
        if (k == Kind.COMMAND_MINECART) return of(k);
        List<FileStack> l = new ArrayList<>(List.of(itself(t)));
        if (near == null) return new Verdict(Kind.MINECART_UNPLACED, l);
        int y = railAt(near);
        if (y > 0) return new Verdict(Kind.MINECART_OFF_RAILS, l);
        if (k == Kind.FURNACE_MINECART && nbt.getIntOr("Fuel", 0) > 0) l.add(new FileStack(-1, "minecraft:coal", 1, false));
        if ("minecraft:detector_rail".equals(nameAt(near, 0, y, 0)) && read((dx, dy, dz) -> near.at(dx, dy + y, dz))) l.addAll(FileStack.list(nbt));
        return new Verdict(k, l);
    }
    /** Where the rail of a cart in this cell is: 0, or -1 (under it, where the track climbs), or 1 for none. */
    static int railAt(Around near) { return rail(near, 0) ? 0 : rail(near, -1) ? -1 : 1; }
    private static boolean rail(Around near, int dy) { String n = nameAt(near, 0, dy, 0); return n != null && RAILS.contains(n); }

    /** A comparator reads a frame that hangs on the far side of the full block it faces, and so looks the way it faces. */
    private static boolean frameRead(Around near, String way) {
        for (int s = 0; s < 4; s++)
            if ((way == null || way.equals(SIDES[s])) && FullBlocks.readThrough(near.at(-DX[s], 0, -DZ[s])) && comparator(near, -2 * DX[s], -2 * DZ[s], SIDES[s])) return true;
        return false;
    }
    /** The way a frame looks: north ..., "" for up and down, null if the file does not say. The number counts all six ways since 1.13 and the four
     *  sides before; an item with a Damage of its own is one from before. */
    private static String frameWay(CompoundTag nbt) {
        if (!(nbt.get("Facing") instanceof NumericTag n)) return null;
        String[] ways = nbt.getCompoundOrEmpty("Item").contains("Damage") ? new String[] {"south", "west", "north", "east"} : new String[] {"", "", "north", "south", "west", "east"};
        return n.intValue() >= 0 && n.intValue() < ways.length ? ways[n.intValue()] : null;
    }

    // ---------------------------------------------------------------- names

    private static final Map<String, String> OLD_BLOCKS = Map.ofEntries(Map.entry("minecraft:noteblock", "minecraft:note_block"), Map.entry("minecraft:mob_spawner", "minecraft:spawner"),
        Map.entry("minecraft:golden_rail", "minecraft:powered_rail"), Map.entry("minecraft:lit_furnace", "minecraft:furnace"),
        Map.entry("minecraft:powered_comparator", "minecraft:comparator"), Map.entry("minecraft:unpowered_comparator", "minecraft:comparator"));

    /** A state's block, by the name it has since 1.13 where this class looks for it. */
    static String blockName(String state) {
        int b = state.indexOf('[');
        String n = b < 0 ? state : state.substring(0, b);
        return OLD_BLOCKS.getOrDefault(n, n);
    }
    /** A property's value in a state, or null. */
    static String property(String state, String key) {
        int b = state.indexOf('[');
        if (b < 0) return null;
        for (String kv : state.substring(b + 1, state.endsWith("]") ? state.length() - 1 : state.length()).split(","))
            if (kv.length() > key.length() && kv.startsWith(key) && kv.charAt(key.length()) == '=') return kv.substring(key.length() + 1);
        return null;
    }

    /** Block entity ids before 1.11 that are not simply the block's name. */
    private static final Map<String, String> OLD_IDS = Map.ofEntries(Map.entry("trap", "dispenser"), Map.entry("recordplayer", "jukebox"), Map.entry("cauldron", "brewing_stand"),
        Map.entry("mobspawner", "spawner"), Map.entry("music", "note_block"), Map.entry("flowerpot", "flower_pot"), Map.entry("control", "command_block"),
        Map.entry("enderchest", "ender_chest"), Map.entry("structure", "structure_block"), Map.entry("noteblock", "note_block"), Map.entry("mob_spawner", "spawner"));

    /** The block an entry belongs to by its id. (Since 1.11 the id is the block's name, or its family's: sign, banner, shulker_box.) */
    private static String blockOfId(String id) {
        String n = FileStack.name(id);
        if (n == null) return "minecraft:";
        if (!n.startsWith("minecraft:")) return n;
        String s = n.substring(10);
        return "minecraft:" + OLD_IDS.getOrDefault(s, s);
    }

    /** Whether a block entity's id is one of the block it stands at: 1 yes, 0 no, -1 can't be told. Many that don't fit mean that positions are read wrong. */
    static int fits(String state, String id) {
        if (state == null || !state.startsWith("minecraft:")) return -1;
        String i = blockOfId(id).substring(blockOfId(id).indexOf(':') + 1), b = blockName(state).substring(10);
        if (i.isEmpty() || !blockOfId(id).startsWith("minecraft:")) return -1;
        i = switch (i) { case "airportal" -> "end_portal"; case "endgateway" -> "end_gateway"; case "enchanttable" -> "enchanting_table"; case "dldetector" -> "daylight_detector"; case "endercrystal" -> "end_crystal"; default -> i; };
        // (one id for a whole family: red_shulker_box is a shulker_box, repeating_command_block a command_block)
        if (b.equals(i) || b.endsWith("_" + i)) return 1;
        return switch (i) {
            case "skull" -> b.endsWith("_head");
            case "sign", "hanging_sign" -> b.endsWith("sign");
            case "beehive" -> b.equals("bee_nest");
            case "brushable_block" -> b.startsWith("suspicious_");
            case "piston" -> b.equals("moving_piston") || b.equals("piston_extension");
            case "daylight_detector" -> b.equals("daylight_detector_inverted");
            case "campfire" -> b.endsWith("campfire");
            default -> false;
        } ? 1 : 0;
    }

    /** Entity ids before 1.11, and those renamed since, where this class tells them apart. */
    private static final Map<String, String> OLD_ENTITIES = Map.ofEntries(Map.entry("MinecartRideable", "minecart"), Map.entry("MinecartChest", "chest_minecart"),
        Map.entry("MinecartFurnace", "furnace_minecart"), Map.entry("MinecartTNT", "tnt_minecart"), Map.entry("MinecartHopper", "hopper_minecart"),
        Map.entry("MinecartSpawner", "spawner_minecart"), Map.entry("MinecartCommandBlock", "command_block_minecart"), Map.entry("commandblock_minecart", "command_block_minecart"),
        Map.entry("EnderCrystal", "end_crystal"), Map.entry("ender_crystal", "end_crystal"), Map.entry("XPOrb", "experience_orb"), Map.entry("xp_orb", "experience_orb"),
        Map.entry("PrimedTnt", "tnt"), Map.entry("FallingSand", "falling_block"), Map.entry("ThrownPotion", "potion"), Map.entry("ThrownExpBottle", "experience_bottle"),
        Map.entry("xp_bottle", "experience_bottle"), Map.entry("ThrownEnderpearl", "ender_pearl"), Map.entry("EyeOfEnderSignal", "eye_of_ender"), Map.entry("eye_of_ender_signal", "eye_of_ender"),
        Map.entry("FireworksRocketEntity", "firework_rocket"), Map.entry("fireworks_rocket", "firework_rocket"), Map.entry("LeashKnot", "leash_knot"), Map.entry("VillagerGolem", "iron_golem"),
        Map.entry("villager_golem", "iron_golem"), Map.entry("SnowMan", "snow_golem"), Map.entry("snowman", "snow_golem"), Map.entry("PigZombie", "zombified_piglin"),
        Map.entry("zombie_pigman", "zombified_piglin"), Map.entry("EntityHorse", "horse"), Map.entry("LavaSlime", "magma_cube"), Map.entry("Ozelot", "ocelot"), Map.entry("MushroomCow", "mooshroom"));

    /** An entity's id by its present name: {@code MinecartHopper} is {@code minecraft:hopper_minecart}. "minecraft:" for none. */
    static String entityName(String type) {
        String s = type.trim();
        if (s.startsWith("minecraft:")) s = s.substring(10);
        String known = OLD_ENTITIES.get(s);
        if (known == null && s.indexOf(':') < 0) known = s.replaceAll("(?<=[a-z])(?=[A-Z])", "_");   // (CaveSpider -> cave_spider)
        String n = FileStack.name(known == null ? s : known);
        return n == null ? "minecraft:" : n;
    }

    // ---------------------------------------------------------------- signs

    private static boolean hasText(CompoundTag nbt) {
        for (int i = 1; i <= 4; i++) if (written(nbt.get("Text" + i))) return true;
        for (String side : new String[] {"front_text", "back_text"})
            for (Tag line : nbt.getCompoundOrEmpty(side).getListOrEmpty("messages").items()) if (written(line)) return true;
        return false;
    }

    // (from here on as in the extras counter)

    /**
     * Whether a sign's line shows anything. It is a text component as NBT (since 1.21.5: a string is the text itself), or as
     * JSON in a string (before), or plain text (before 1.8). Empty lines come as "", "\"\"", "{\"text\":\"\"}" or "null".
     */
    private static boolean written(Tag t) {
        if (!(t instanceof StringTag s)) return component(t);
        String v = s.value().strip();
        return !v.equals("null") && (looksLikeJson(v) ? jsonShowsText(v) : !v.isEmpty());
    }

    /** A component as NBT: here a string is literal text. (The depth is bounded by the NBT reader's limit.) */
    private static boolean component(Tag t) {
        if (t instanceof StringTag) return filled(t);
        if (t instanceof ListTag l) {
            for (Tag part : l.items()) if (component(part)) return true;
            return false;
        }
        if (!(t instanceof CompoundTag c)) return false;
        for (String k : new String[] {"text", "translate", "keybind", "selector", "nbt"}) if (filled(c.get(k))) return true;
        return c.contains("score") || component(c.get("extra"));
    }

    /** A quoted string, or an object or array that starts like one: "[Shop]" on an old sign is plain text. */
    private static boolean looksLikeJson(String v) {
        if (v.length() < 2) return false;
        char first = v.charAt(0), last = v.charAt(v.length() - 1);
        if (first == '"') return last == '"';
        if (!(first == '{' && last == '}' || first == '[' && last == ']')) return false;
        return "\"{[]}".indexOf(v.substring(1).stripLeading().charAt(0)) >= 0;
    }

    /**
     * Whether some string of a JSON component is shown: a bare one (the whole value or an array element) or the value of a
     * text-bearing key; colours, click events and the like are not text. One pass, no recursion.
     */
    private static boolean jsonShowsText(String json) {
        String key = null;   // the key just read, while its value is next
        for (int i = 0, n = json.length(); i < n; i++) {
            char c = json.charAt(i);
            if (c == '{' || c == '[') key = null;
            if (c != '"') continue;
            int end = i + 1;
            while (end < n && json.charAt(end) != '"') end += json.charAt(end) == '\\' ? 2 : 1;
            String s = json.substring(i + 1, Math.min(end, n));
            int next = end + 1;
            while (next < n && Character.isWhitespace(json.charAt(next))) next++;
            if (next < n && json.charAt(next) == ':') key = s;
            else {
                if (!s.isBlank() && (key == null || Set.of("text", "translate", "keybind", "selector", "nbt", "name").contains(key))) return true;
                key = null;
            }
            i = end;
        }
        return false;
    }
}
