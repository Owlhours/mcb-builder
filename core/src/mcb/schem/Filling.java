package mcb.schem;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mcb.schem.Contents.Kind;
import mcb.schem.Nbt.CompoundTag;
import mcb.schem.Nbt.StringTag;
import mcb.schem.Nbt.Tag;

/**
 * What of a file's contents a build puts in, and what it does not ("build the common ones; list the rest as
 * left out"). {@link Contents} says what each thing is; this class says which of the kinds that are needed the bot can do
 * by now: the items of dispensers, droppers and hoppers that matter, and minecarts on their rails, empty. All else that is
 * not decor is in {@link #left}, with its reason, for the player's list.
 *
 * <p>It goes along with the {@link Schem} read from the same file ({@link Schem#filling}). Positions are the file's, as in
 * {@link SchemContents}: cell (x, y, z) here is cell (x - offX, y - offY, z - offZ) of that Schem, cropped or with its
 * height put back.
 */
public final class Filling {
    /** The game's own knowledge of items (the adapter's: its data fixers turn an item of any version into today's). */
    public interface Items {
        /** The stack as this game has it, or null when it has no such item. */
        FileStack today(CompoundTag stack, int dataVersion);
        /** How many of the item a slot takes. */
        int most(String id);
    }

    /**
     * {@code count} of a plain item in a slot.
     * @param filler 0, or for a filler of an item filter its stack size: any cheap item of that size does , and {@code item} is
     *     only the file's own choice, null when that has a name or data of its own
     */
    public record Want(int slot, String item, int count, int filler) {
        public Want(int slot, String item, int count) { this(slot, item, count, 0); }
    }
    /** A dispenser, dropper or hopper and what goes into its slots, in their order. */
    public record Box(int x, int y, int z, Kind kind, List<Want> wants) { }
    /** A minecart (its item) and the cell of the rail it stands on. */
    public record Cart(int x, int y, int z, String item) { }
    /** Something the build does not get: what, how many, and why (in words that fit in brackets). */
    public record Left(String what, int count, String why) { }

    public final List<Box> boxes;
    public final List<Cart> carts;
    public final List<Left> left;
    /** The items that lie in the file's hoppers, dispensers and droppers, filled or not, and those in its other containers and carts: what may
     *  pass through an item filter, so not what to fill one with. */
    public final Set<String> passing, stored;

    private Filling(List<Box> boxes, List<Cart> carts, List<Left> left, Set<String> passing, Set<String> stored) {
        this.boxes = List.copyOf(boxes); this.carts = List.copyOf(carts); this.left = List.copyOf(left); this.passing = Set.copyOf(passing); this.stored = Set.copyOf(stored);
    }

    /** For a file whose contents can't be read (its blocks can): nothing is put in, and the player is told. */
    public static Filling unread(String why) { return new Filling(List.of(), List.of(), List.of(new Left("file's list of contents", 1, "can't be read: " + why)), Set.of(), Set.of()); }

    static final String SPECIAL = "in a dispenser, dropper or hopper, with a name or data of its own: a plain one is not put in its place",
        UNKNOWN = "in a dispenser, dropper or hopper: this version of the game has no such item",
        NO_SLOT = "in a dispenser, dropper or hopper: more than fits",
        LOAD = "a minecart's load: the carts go on their rails empty for now",
        FILTER = "what it sorts, or a filler, can't be put in, and with a hole in it a filter sorts wrong",
        LATER = "not done by the bot yet";

    /** How many slots a kind of block has; 0 for a kind that is not filled. */
    public static int slots(Kind k) {
        return switch (k) {
            case DISPENSER, DROPPER -> 9;
            case HOPPER_FILTER, HOPPER_READ, HOPPER_LOOP -> 5;
            default -> 0;
        };
    }

    public static Filling of(SchemContents c, Items items) {
        List<Box> boxes = new ArrayList<>();
        List<Cart> carts = new ArrayList<>();
        List<Left> left = new ArrayList<>();
        Map<Kind, Integer> kinds = new EnumMap<>(Kind.class);
        // (a file that does not say its version: as SchemIO takes it; a .schematic has items of any version before 1.13)
        int version = c.dataVersion > 0 ? c.dataVersion : switch (c.format) { case "legacy" -> 99; case "litematic" -> 1343; case "structure" -> 500; default -> 1519; };
        Set<String> passing = new HashSet<>(), stored = new HashSet<>();
        for (SchemContents.BlockEntry b : c.blocks) {
            Contents.Verdict v = c.verdict(b);
            names(b.nbt(), version, items, slots(v.kind()) > 0 || v.kind() == Kind.HOPPER_PASSING ? passing : stored);
            if (v.decision() == Contents.Decision.DECOR) continue;
            if (slots(v.kind()) == 0) { kinds.merge(v.kind(), 1, Integer::sum); continue; }
            List<Left> not = new ArrayList<>();
            Set<Integer> fillers = v.kind() == Kind.HOPPER_FILTER ? fillers(v.stacks()) : Set.of();
            List<Want> wants = wants(b.nbt(), slots(v.kind()), version, items, fillers, not);
            if (v.kind() == Kind.HOPPER_FILTER && !not.isEmpty()) { left.add(new Left("item filter", 1, FILTER)); continue; }
            left.addAll(not);
            if (!wants.isEmpty()) boxes.add(new Box(b.x(), b.y(), b.z(), v.kind(), List.copyOf(wants)));
        }
        for (SchemContents.EntityEntry e : c.entities) {
            Contents.Verdict v = c.verdict(e);
            names(e.nbt(), version, items, stored);
            if (v.decision() == Contents.Decision.DECOR) continue;
            if (!isCart(v.kind())) { kinds.merge(v.kind(), 1, Integer::sum); continue; }
            int x = (int) Math.floor(e.x()), y = (int) Math.floor(e.y()), z = (int) Math.floor(e.z());
            carts.add(new Cart(x, y + Contents.railAt(c.around(x, y, z)), z, v.stacks().get(0).id()));
            for (FileStack s : v.stacks().subList(1, v.stacks().size())) left.add(new Left(words(s.id()), s.count(), LOAD));
        }
        kinds.forEach((k, n) -> left.add(new Left(words(k), n, k.decision == Contents.Decision.NEEDED ? LATER : k.why)));
        if (c.outside > 0) left.add(new Left("containers or signs", c.outside, "the file gives them no place in the build"));
        if (c.cut) left.add(new Left("file's list of contents", 1, "too long, only its first part is read"));
        return new Filling(boxes, carts, merged(left), passing, stored);
    }

    private static boolean isCart(Kind k) {
        return switch (k) { case MINECART, CHEST_MINECART, HOPPER_MINECART, FURNACE_MINECART, TNT_MINECART -> true; default -> false; };
    }

    private static void names(CompoundTag nbt, int version, Items items, Set<String> to) {
        for (Tag t : nbt.getListOrEmpty("Items").items()) {
            FileStack s = t instanceof CompoundTag raw && FileStack.of(raw) != null ? items.today(raw, version) : null;
            if (s != null) to.add(s.id());
        }
    }

    /**
     * The slots of an item filter that only hold its place: all but those with the item it is for. That is the one that differs from the other four
     * when those are all alike, whatever the counts (a stack of filler can pad the signal); else the one there is more than one of. None when it
     * can't be told: then every item is taken as it is.
     */
    static Set<Integer> fillers(List<FileStack> stacks) {
        FileStack its = null;
        for (int i = 0; i < stacks.size() && its == null; i++) {
            List<FileStack> rest = new ArrayList<>(stacks);
            FileStack s = rest.remove(i);
            if (rest.stream().allMatch(o -> same(o, rest.get(0)) && !same(o, s))) its = s;
        }
        if (its == null) its = stacks.stream().filter(s -> s.count() > 1).findFirst().orElse(null);
        Set<Integer> out = new HashSet<>();
        if (its != null) for (FileStack s : stacks) if (!same(s, its) && s.slot() >= 0) out.add(s.slot());
        return out;
    }
    private static boolean same(FileStack a, FileStack b) { return a.id().equals(b.id()) && a.special() == b.special(); }

    /** What goes into a block with {@code size} slots; what can't goes to {@code left}. */
    private static List<Want> wants(CompoundTag nbt, int size, int version, Items items, Set<Integer> fillers, List<Left> left) {
        Map<Integer, Want> at = new java.util.TreeMap<>();
        List<Want> loose = new ArrayList<>();   // (the file gives no slot)
        int n = 0;
        for (Tag t : nbt.getListOrEmpty("Items").items()) {
            if (!(t instanceof CompoundTag raw) || n++ >= FileStack.MAX_STACKS) continue;
            FileStack was = FileStack.of(raw);
            if (was == null) {   // (an empty slot, or a name that is none)
                if (raw.get("id") instanceof StringTag s && !s.value().isBlank() && !s.value().endsWith("air") && raw.getIntOr("count", raw.getIntOr("Count", 1)) > 0)
                    left.add(new Left("item with an unreadable name", 1, UNKNOWN));
                continue;
            }
            FileStack s = items.today(raw, version);
            if (s == null) { left.add(new Left(words(was.id()), was.count(), UNKNOWN)); continue; }
            if (fillers.contains(was.slot()) && was.slot() < size) { at.put(was.slot(), new Want(was.slot(), s.special() || was.special() ? null : s.id(), was.count(), items.most(s.id()))); continue; }
            if (s.special() || was.special()) { left.add(new Left(words(s.id()), was.count(), SPECIAL)); continue; }
            int fits = Math.min(was.count(), items.most(s.id()));
            if (was.slot() >= size) { left.add(new Left(words(s.id()), was.count(), NO_SLOT)); continue; }
            if (fits < was.count()) left.add(new Left(words(s.id()), was.count() - fits, NO_SLOT));
            Want w = new Want(was.slot(), s.id(), fits);
            if (was.slot() < 0) loose.add(w); else at.put(was.slot(), w);   // (two for one slot: the game keeps the last)
        }
        for (Want w : loose) {
            int slot = 0;
            while (at.containsKey(slot)) slot++;
            if (slot < size) at.put(slot, new Want(slot, w.item, w.count)); else left.add(new Left(words(w.item), w.count, NO_SLOT));
        }
        return new ArrayList<>(at.values());
    }

    /** One entry for each thing and reason. */
    private static List<Left> merged(List<Left> l) {
        Map<List<String>, Left> m = new java.util.LinkedHashMap<>();
        for (Left e : l) m.merge(List.of(e.what, e.why), e, (a, b) -> new Left(a.what, a.count + b.count, a.why));
        return List.copyOf(m.values());
    }

    /** "minecraft:water_bucket" as a person writes it. (The game's own names are the client's; this list is made without the game.) */
    static String words(String id) { return id.substring(id.startsWith("minecraft:") ? 10 : 0).replace('_', ' '); }

    /** What is missing in the build when a thing of this kind is left out ("chest" alone would read as if the block were). */
    static String words(Kind k) {
        return switch (k) {
            case CRAFTER -> "recipe in a crafter";
            case CONTAINER_SIGNAL -> "container kept at a level a comparator reads";
            case JUKEBOX_READ -> "disc a comparator reads";
            case LECTERN_READ -> "book a comparator reads";
            case BOOKSHELF_READ -> "bookshelf a comparator reads";
            case ITEM_FRAME_READ -> "item frame a comparator reads";
            case SUPPLY -> "stock in a chest a hopper empties";
            case HOPPER_PASSING -> "hopper's passing items";
            case FURNACE -> "furnace's contents";
            case BREWING_STAND -> "brewing stand's contents";
            case SIGN_TEXT -> "sign text";
            case BANNER_PATTERN -> "banner pattern";
            case HEAD -> "head's owner";
            case POT_SHERDS -> "pot's sherds";
            case OLD_LOOK -> "colour of a bed or banner, or kind of head";
            case OLD_NOTE -> "note block's pitch";
            case BEES -> "hive's bees";
            case BEACON -> "beacon's effect";
            case SPAWNER -> "spawner's mob";
            case COMMAND -> "command block's data";
            case OTHER_ITEMS -> "other block's items";
            case MINECART_OFF_RAILS -> "minecart off the rails";
            case MINECART_UNPLACED -> "minecart outside the build";
            default -> k.label().replace('_', ' ');
        };
    }
}
