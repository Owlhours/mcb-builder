package mcb.schem;

import static mcb.schem.NbtWriter.b;
import static mcb.schem.NbtWriter.c;
import static mcb.schem.NbtWriter.list;
import static mcb.schem.NbtWriter.s;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mcb.schem.Contents.Decision;
import mcb.schem.Contents.Kind;
import mcb.schem.Contents.Verdict;
import mcb.schem.Nbt.CompoundTag;
import org.junit.jupiter.api.Test;

/** The rule: what a block entity or an entity is and what is done about it, and the item stacks of all versions. */
class ContentsTest {
    /** A few blocks around the thing asked about; air elsewhere. */
    static final class World implements Contents.Around {
        final Map<List<Integer>, String> cells = new HashMap<>();
        World with(int x, int y, int z, String state) { cells.put(List.of(x, y, z), "minecraft:" + state); return this; }
        @Override public String at(int x, int y, int z) { return cells.getOrDefault(List.of(x, y, z), "minecraft:air"); }
    }
    static World world() { return new World(); }
    /** A comparator to the east that faces west, at the thing. */
    static World read() { return world().with(1, 0, 0, "comparator[facing=west,mode=compare,powered=false]"); }

    static CompoundTag item(int slot, String id, int count) { return c("Slot", b(slot), "id", id, "count", count); }
    static CompoundTag oldItem(int slot, String id, int count, int damage) { return c("Slot", b(slot), "id", id, "Count", b(count), "Damage", s(damage)); }
    static CompoundTag items(CompoundTag... l) { return c("Items", list((Object[]) l)); }
    static final CompoundTag WATER = items(item(0, "minecraft:water_bucket", 1));

    static Verdict block(String state, CompoundTag nbt, Contents.Around near) { return Contents.block("minecraft:" + state, "", nbt, near); }
    static Kind kind(String state, CompoundTag nbt, Contents.Around near) { return block(state, nbt, near).kind(); }
    static Kind kind(String state, CompoundTag nbt) { return kind(state, nbt, world()); }

    // ---------------------------------------------------------------- blocks

    @Test
    void dispensersAndDroppersAreFilled() {
        Verdict v = block("dispenser[facing=up,triggered=false]", items(item(0, "minecraft:water_bucket", 1), item(3, "arrow", 64), item(4, "minecraft:arrow", 10)), world());
        assertEquals(Kind.DISPENSER, v.kind());
        assertEquals(Decision.NEEDED, v.decision());
        assertEquals(Map.of("minecraft:water_bucket", 1, "minecraft:arrow", 74), v.items());
        assertEquals(List.of(0, 3, 4), v.stacks().stream().map(FileStack::slot).toList());
        assertEquals(Kind.DROPPER, kind("dropper[facing=up]", WATER));
        assertEquals(Kind.EMPTY, kind("dispenser[facing=up]", items()));
        assertEquals(Kind.EMPTY, kind("dropper[facing=up]", c()));
    }

    @Test
    void hoppers() {
        CompoundTag filter = items(item(0, "iron_ingot", 41), item(1, "stick", 1), item(2, "stick", 1), item(3, "stick", 1), item(4, "stick", 1));
        assertEquals(Kind.HOPPER_FILTER, kind("hopper[facing=down]", filter, read()));
        assertEquals(Map.of("minecraft:iron_ingot", 41, "minecraft:stick", 4), block("hopper[facing=down]", filter, read()).items());
        assertEquals(Kind.HOPPER_READ, kind("hopper[facing=down]", WATER, read()));
        assertEquals(Kind.HOPPER_PASSING, kind("hopper[facing=down]", filter));
        assertEquals(Kind.EMPTY, kind("hopper[facing=down]", items(), read()));
    }

    /** The world as seen from (x, y, z). */
    static Contents.Around from(World w, int x, int y, int z) { return (dx, dy, dz) -> w.at(x + dx, y + dy, z + dz); }
    static Kind at(World w, int x, int y, int z, CompoundTag nbt) { return Contents.block(w.at(x, y, z), "", nbt, from(w, x, y, z)).kind(); }

    /** The item of a hopper clock may have lain in the hopper that no comparator reads (found by the independent check). */
    @Test
    void hoppersInALoop() {
        World clock = world().with(0, 0, 0, "hopper[enabled=true,facing=east]").with(1, 0, 0, "hopper[enabled=true,facing=west]").with(1, 0, 1, "comparator[facing=north]");
        assertEquals(Kind.HOPPER_LOOP, at(clock, 0, 0, 0, WATER));
        assertEquals(Kind.HOPPER_READ, at(clock, 1, 0, 0, WATER));
        assertEquals(Kind.EMPTY, at(clock, 0, 0, 0, items()));
        assertEquals(Decision.NEEDED, Kind.HOPPER_LOOP.decision);
        World flipFlop = world().with(0, 0, 0, "dropper[facing=east,triggered=false]").with(1, 0, 0, "hopper[enabled=true,facing=west]").with(0, 0, 1, "comparator[facing=north]");
        assertEquals(Kind.HOPPER_LOOP, at(flipFlop, 1, 0, 0, WATER));
        World upright = world().with(0, 0, 0, "dropper[facing=up]").with(0, 1, 0, "hopper[facing=down]");
        assertEquals(Kind.HOPPER_LOOP, at(upright, 0, 1, 0, WATER));
        World ring = world().with(0, 0, 0, "hopper[facing=east]").with(1, 0, 0, "hopper[facing=south]").with(1, 0, 1, "hopper[facing=west]").with(0, 0, 1, "hopper[facing=north]").with(-1, 0, 0, "comparator[facing=east]");
        for (int[] p : new int[][] {{1, 0}, {1, 1}, {0, 1}}) assertEquals(Kind.HOPPER_LOOP, at(ring, p[0], 0, p[1], WATER));
        // a line that ends, one that runs into a ring it is not part of, and one that never ends
        assertEquals(Kind.HOPPER_PASSING, at(world().with(0, 0, 0, "hopper[facing=east]").with(1, 0, 0, "hopper[facing=down]").with(1, -1, 0, "chest"), 0, 0, 0, WATER));
        assertEquals(Kind.HOPPER_PASSING, at(ring.with(-1, 0, 0, "hopper[facing=east]"), -1, 0, 0, WATER));
        assertEquals(Kind.HOPPER_PASSING, kind("hopper", WATER, (x, y, z) -> "minecraft:hopper[facing=east]"));
    }

    @Test
    void aComparatorReadsWhatItFaces() {
        String[] sides = {"north", "south", "west", "east"};
        int[][] d = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};
        for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) {
            World w = world().with(-d[i][0], 0, -d[i][1], "comparator[facing=" + sides[j] + ",powered=false]");
            assertEquals(i == j ? Kind.HOPPER_READ : Kind.HOPPER_PASSING, kind("hopper", WATER, w), sides[i] + " " + sides[j]);
            World behind = world().with(-d[i][0], 0, -d[i][1], "stone").with(-2 * d[i][0], 0, -2 * d[i][1], "comparator[facing=" + sides[j] + "]");
            assertEquals(i == j ? Kind.HOPPER_READ : Kind.HOPPER_PASSING, kind("hopper", WATER, behind), "through stone " + sides[i] + " " + sides[j]);
        }
        for (String open : List.of("air", "glass", "oak_slab[type=bottom]", "barrel[facing=up]", "redstone_wire", "ice"))
            assertEquals(Kind.HOPPER_PASSING, kind("hopper", WATER, world().with(1, 0, 0, open).with(2, 0, 0, "comparator[facing=west]")), open);
        assertEquals(Kind.HOPPER_READ, kind("hopper", WATER, world().with(1, 0, 0, "packed_ice").with(2, 0, 0, "comparator[facing=west]")));
        // the two names a comparator had before 1.13
        assertEquals(Kind.HOPPER_READ, kind("hopper", WATER, world().with(1, 0, 0, "unpowered_comparator[facing=west]")));
        // nothing is known of the cells around
        assertEquals(Kind.HOPPER_PASSING, kind("hopper", WATER, (x, y, z) -> null));
    }

    @Test
    void chestsAreDecorUnlessSomethingUsesThem() {
        String chest = "chest[facing=north,type=single]";
        assertEquals(Kind.CHEST, kind(chest, WATER));
        assertEquals(Decision.DECOR, block(chest, WATER, world()).decision());
        for (String b : List.of("trapped_chest", "barrel", "red_shulker_box", "shulker_box", "copper_chest", "waxed_oxidized_copper_chest")) {
            assertEquals(Kind.CHEST, kind(b, WATER), b);
            assertEquals(Kind.CONTAINER_SIGNAL, kind(b, WATER, read()), b);
            assertEquals(Kind.EMPTY, kind(b, items(), read()), b);
        }
        // hoppers: below it empties it, one that points into it fills it
        World supply = world().with(0, -1, 0, "hopper[facing=down]");
        assertEquals(Kind.SUPPLY, kind(chest, WATER, supply));
        assertEquals(Decision.LEFT_OUT, block(chest, WATER, supply).decision());
        assertEquals(Kind.CHEST, kind(chest, WATER, supply.with(0, 1, 0, "hopper[facing=down]")));
        assertEquals(Kind.CHEST, kind(chest, WATER, world().with(1, 0, 0, "hopper[facing=west]")));
        // read, and used by a hopper: storage with a level gauge
        assertEquals(Kind.STORAGE_READ, kind(chest, WATER, read().with(0, 1, 0, "hopper[facing=down]")));
        assertEquals(Kind.STORAGE_READ, kind(chest, WATER, read().with(-1, 0, 0, "hopper[facing=east]")));
        assertEquals(Kind.STORAGE_READ, kind(chest, WATER, read().with(0, -1, 0, "dropper[facing=up]")));
        assertEquals(Kind.SUPPLY, kind(chest, WATER, read().with(0, -1, 0, "hopper[facing=down]")));
        assertEquals(Kind.CONTAINER_SIGNAL, kind(chest, WATER, read().with(-1, 0, 0, "hopper[facing=west]")));   // it points away
    }

    @Test
    void bothHalvesOfADoubleChestAreOne() {
        // facing north, the left half's other half is to the east; the comparator stands beyond it
        World w = world().with(1, 0, 0, "chest[facing=north,type=right]").with(2, 0, 0, "comparator[facing=west]");
        assertEquals(Kind.CONTAINER_SIGNAL, kind("chest[facing=north,type=left]", WATER, w));
        assertEquals(Kind.CHEST, kind("chest[facing=north,type=single]", WATER, w));
        assertEquals(Kind.CHEST, kind("chest[facing=north,type=right]", WATER, w));
        assertEquals(Kind.CHEST, kind("chest[facing=odd,type=left]", WATER, w));
        // before 1.13 there is no type
        World old = world().with(1, 0, 0, "chest[facing=north]").with(1, -1, 0, "hopper[facing=down]");
        assertEquals(Kind.SUPPLY, kind("chest[facing=north]", WATER, old));
        assertEquals(Kind.CHEST, kind("trapped_chest[facing=north]", WATER, old));
    }

    @Test
    void furnacesAndTheLike() {
        for (String b : List.of("furnace[lit=true]", "lit_furnace", "blast_furnace", "smoker")) assertEquals(Kind.FURNACE, kind(b, WATER), b);
        assertEquals(Kind.FURNACE, kind("furnace", WATER, world().with(0, -1, 0, "hopper[facing=down]")));   // (takes the product, no supply)
        assertEquals(Kind.CONTAINER_SIGNAL, kind("furnace", WATER, read()));
        assertEquals(Kind.FURNACE, kind("furnace", WATER, read().with(0, 1, 0, "hopper[facing=down]")));   // (no chest: not passed over in silence)
        // neither filled nor decor, so named on the player's list
        for (Kind k : List.of(Kind.FURNACE, Kind.BREWING_STAND, Kind.HOPPER_PASSING)) assertEquals(Decision.LEFT_OUT, k.decision, k.name());
        for (Kind k : List.of(Kind.CHEST, Kind.STORAGE_READ)) assertEquals(Decision.DECOR, k.decision, k.name());
        assertEquals(Kind.BREWING_STAND, kind("brewing_stand", WATER));
        assertEquals(Kind.CAMPFIRE, kind("campfire", WATER));
        assertEquals(Kind.EMPTY, kind("soul_campfire", c()));
    }

    @Test
    void craftersNeedTheirSwitchedOffSlotsToo() {
        assertEquals(Kind.CRAFTER, kind("crafter", c("disabled_slots", new int[] {1, 2})));
        assertEquals(Kind.CRAFTER, kind("crafter", WATER));
        assertEquals(Kind.EMPTY, kind("crafter", c("disabled_slots", new int[0])));
    }

    @Test
    void discsBooksAndPots() {
        CompoundTag disc = c("RecordItem", c("id", "minecraft:record_13", "Count", b(1)));
        assertEquals(Kind.JUKEBOX, kind("jukebox[has_record=true]", disc));
        assertEquals(Kind.JUKEBOX_READ, kind("jukebox", disc, read()));
        assertEquals(Map.of("minecraft:music_disc_13", 1), block("jukebox", disc, read()).items());
        assertEquals(Map.of("minecraft:music_disc_cat", 1), block("jukebox", c("Record", 2257), read()).items());
        assertEquals(Kind.EMPTY, kind("jukebox", c("Record", 0), read()));

        CompoundTag book = c("Book", c("id", "minecraft:written_book", "count", 1, "components", c("minecraft:written_book_content", c())), "Page", 2);
        assertEquals(Kind.LECTERN_BOOK, kind("lectern", book));
        assertEquals(Kind.LECTERN_READ, kind("lectern", book, read()));
        assertTrue(block("lectern", book, read()).special());
        assertEquals(Kind.EMPTY, kind("lectern", c()));

        assertEquals(Kind.BOOKSHELF, kind("chiseled_bookshelf", WATER));
        assertEquals(Kind.BOOKSHELF_READ, kind("chiseled_bookshelf", WATER, read()));
        assertEquals(Kind.EMPTY, kind("chiseled_bookshelf", c(), read()));
        assertEquals(Kind.SHELF, kind("oak_shelf", WATER));
        assertEquals(Kind.CONTAINER_SIGNAL, kind("oak_shelf[facing=west]", WATER, read()));
        assertEquals(Kind.EMPTY, kind("oak_shelf", c()));

        CompoundTag pot = c("item", c("id", "minecraft:dirt", "count", 3), "sherds", list("minecraft:brick", "minecraft:arms_up_pottery_sherd"));
        assertEquals(Kind.CONTAINER_SIGNAL, kind("decorated_pot", pot, read()));
        assertEquals(Kind.POT_SHERDS, kind("decorated_pot", pot));
        assertEquals(Kind.POT_ITEM, kind("decorated_pot", c("item", c("id", "minecraft:dirt"), "sherds", list("minecraft:brick"))));
        assertEquals(Kind.EMPTY, kind("decorated_pot", c()));
        assertEquals(Kind.FLOWER_POT, kind("flower_pot", c("Item", "minecraft:red_flower", "Data", 1)));
        assertEquals(Kind.FLOWER_POT, kind("flower_pot", c("Item", 38)));
        assertEquals(Kind.NO_CONTENT, kind("flower_pot", c("Item", "")));
    }

    @Test
    void signs() {
        for (CompoundTag said : List.of(
                c("Text1", "", "Text2", "Hello"),                                    // before 1.8
                c("Text1", "\"Hello\"", "Text2", "null"),
                c("Text3", "{\"text\":\"Hello\"}"),
                c("Text3", "{\"extra\":[\"Hello\"],\"text\":\"\"}"),
                c("Text3", "{\"extra\":[{\"bold\":true,\"text\":\"Hello\"}],\"text\":\"\"}"),
                c("Text4", "[\"\",{\"text\":\"Hello\"}]"),
                c("Text4", "[\"Hello\"]"),
                c("Text1", "[Shop]"),                                                // plain text in brackets
                c("Text1", "{\"text\":\"\\\"\"}"),                                    // an escaped quote
                c("front_text", c("messages", list("\"\"", "\"\"", "\"Hello\"", "\"\""))),   // 1.20
                c("back_text", c("messages", list("", "Hello", "", ""))),                    // 1.21.5
                c("back_text", c("messages", list("", c("text", "Hello", "bold", b(1)), "", ""))),
                c("back_text", c("messages", list("", c("text", "", "extra", list("Hello")), "", "")))))
            assertEquals(Kind.SIGN_TEXT, kind("oak_wall_sign[facing=north]", said), said.toString());
        for (CompoundTag blank : List.of(c(), c("Text1", "", "Text2", "\"\"", "Text3", "null", "Text4", "{\"text\":\"\"}"), c("Text1", "[\"\"]"), c("Text1", "{\"text\":\" \"}"), c("Text1", "{\"text\":\"\",\"color\":\"red\"}"), c("Text1", 5),
                c("front_text", c("messages", list("\"\"", "\"\"", "\"\"", "\"\""))), c("front_text", c("messages", list("", c("text", ""), "", "")), "back_text", 7)))
            assertEquals(Kind.NO_CONTENT, kind("oak_hanging_sign", blank), blank.toString());
        assertEquals(Decision.LEFT_OUT, block("oak_sign", c("Text1", "x"), world()).decision());
    }

    @Test
    void looksAndMobsAndOperators() {
        assertEquals(Kind.BANNER_PATTERN, kind("white_banner", c("patterns", list(c("pattern", "minecraft:creeper", "color", "red")))));
        assertEquals(Kind.BANNER_PATTERN, kind("standing_banner", c("Base", 1, "Patterns", list(c("Pattern", "cre", "Color", 1)))));
        assertEquals(Kind.OLD_LOOK, kind("wall_banner", c("Base", 1)));
        assertEquals(Kind.NO_CONTENT, kind("red_wall_banner", c()));
        assertEquals(Kind.HEAD, kind("player_head", c("profile", c("name", "x"))));
        assertEquals(Kind.HEAD, kind("skull", c("SkullType", b(3), "Owner", c("Name", "x"))));
        assertEquals(Kind.OLD_LOOK, kind("skull", c("SkullType", b(1))));
        assertEquals(Kind.NO_CONTENT, kind("skeleton_skull", c()));
        assertEquals(Kind.OLD_LOOK, kind("bed", c("color", 3)));
        // what the block alone gives is no loss: a white banner, a red bed, a skeleton's skull
        assertEquals(Kind.NO_CONTENT, kind("standing_banner", c("Base", 15)));
        assertEquals(Kind.NO_CONTENT, kind("bed", c("color", 14)));
        assertEquals(Kind.NO_CONTENT, kind("skull", c("SkullType", b(0), "Owner", c(), "ExtraType", "")));
        assertEquals(Kind.LOOT, kind("chest", c("LootTable", "minecraft:chests/simple_dungeon")));
        assertEquals(Kind.LOOT, kind("dispenser", c("LootTable", "minecraft:chests/jungle_temple_dispenser")));
        assertEquals(Kind.BEACON, kind("beacon", c("secondary_effect", "minecraft:regeneration")));
        assertEquals(Kind.OLD_NOTE, kind("noteblock", c("note", b(5), "powered", b(0))));
        assertEquals(Kind.NO_CONTENT, kind("note_block", c("note", b(0))));
        assertEquals(Kind.BEES, kind("bee_nest", c("bees", list(c("ticks_in_hive", 3)))));
        assertEquals(Kind.BEES, kind("beehive", c("Bees", list(c("TicksInHive", 3)))));
        assertEquals(Kind.EMPTY, kind("beehive", c("bees", list())));
        assertEquals(Kind.BEACON, kind("beacon", c("Primary", 1)));
        assertEquals(Kind.BEACON, kind("beacon", c("primary_effect", "minecraft:haste")));
        assertEquals(Kind.NO_CONTENT, kind("beacon", c("Primary", -1)));
        assertEquals(Kind.SPAWNER, kind("mob_spawner", c()));
        assertEquals(Kind.SPAWNER, kind("vault", c()));
        assertEquals(Kind.COMMAND, kind("repeating_command_block", c("Command", "say hi")));
        assertEquals(Kind.SUSPICIOUS, kind("suspicious_sand", c()));
        assertEquals(Kind.NO_CONTENT, kind("ender_chest", c()));
        assertEquals(Kind.NO_CONTENT, kind("comparator[facing=west]", c("OutputSignal", 3)));
        assertEquals(Kind.OTHER_ITEMS, kind("stone", WATER));
    }

    @Test
    void theBlocksNameComesFirstTheIdSecond() {
        assertEquals(Kind.DISPENSER, Contents.block("minecraft:dispenser", "minecraft:chest", WATER, world()).kind());
        assertEquals(Kind.NO_BLOCK, Contents.block("minecraft:air", "minecraft:dispenser", WATER, world()).kind());
        String[][] ids = {{"Trap", "DISPENSER"}, {"minecraft:dispenser", "DISPENSER"}, {"dispenser", "DISPENSER"}, {"Dropper", "DROPPER"}, {"Hopper", "HOPPER_PASSING"}, {"Chest", "CHEST"},
            {"Furnace", "FURNACE"}, {"Cauldron", "BREWING_STAND"}, {"MobSpawner", "SPAWNER"}, {"Control", "COMMAND"}, {"minecraft:shulker_box", "CHEST"}, {"minecraft:barrel", "CHEST"}, {"Comparator", "OTHER_ITEMS"},
            {"", "OTHER_ITEMS"}, {"some thing\n", "OTHER_ITEMS"}, {"mymod:crate", "OTHER_ITEMS"}};
        for (String[] i : ids) for (String state : new String[] {null, "legacy:900:3", "mymod:crate[facing=up]"})
            assertEquals(Kind.valueOf(i[1]), Contents.block(state, i[0], WATER, world()).kind(), state + " " + i[0]);
        assertEquals(Kind.JUKEBOX, Contents.block(null, "RecordPlayer", c("Record", 2256), world()).kind());
        assertEquals(Kind.OLD_NOTE, Contents.block(null, "Music", c("note", b(3)), world()).kind());
        assertEquals(Kind.SIGN_TEXT, Contents.block(null, "Sign", c("Text1", "x"), world()).kind());
    }

    @Test
    void whetherAnIdIsItsBlocks() {
        for (String[] f : new String[][] {{"red_shulker_box", "minecraft:shulker_box"}, {"oak_wall_hanging_sign", "minecraft:hanging_sign"}, {"player_wall_head", "minecraft:skull"}, {"skeleton_skull", "Skull"}, {"dispenser", "Trap"}, {"bee_nest", "minecraft:beehive"},
                {"repeating_command_block", "Control"}, {"soul_campfire", "minecraft:campfire"}, {"trapped_chest", "Chest"}, {"red_wall_banner", "minecraft:banner"}, {"suspicious_sand", "minecraft:brushable_block"}, {"red_bed", "minecraft:bed"},
                {"daylight_detector", "DLDetector"}, {"powered_comparator", "Comparator"}, {"mob_spawner", "MobSpawner"}, {"oak_shelf", "minecraft:shelf"}, {"noteblock", "Music"}})
            assertEquals(1, Contents.fits("minecraft:" + f[0], f[1]), f[0] + " " + f[1]);
        assertEquals(0, Contents.fits("minecraft:stone", "minecraft:chest"));
        assertEquals(0, Contents.fits("minecraft:air", "Trap"));
        assertEquals(0, Contents.fits("minecraft:hopper", "minecraft:dropper"));
        for (String[] f : new String[][] {{null, "minecraft:chest"}, {"legacy:200:0", "Chest"}, {"minecraft:chest", ""}, {"mymod:box", "minecraft:chest"}, {"minecraft:chest", "mymod:box"}}) assertEquals(-1, Contents.fits(f[0], f[1]));
    }

    // ---------------------------------------------------------------- entities

    @Test
    void minecartsOnTheirRails() {
        World rail = world().with(0, 0, 0, "powered_rail[powered=true,shape=north_south]"), under = world().with(0, -1, 0, "golden_rail[shape=ascending_east]");
        String[][] carts = {{"minecraft:minecart", "MinecartRideable", "MINECART"}, {"minecraft:chest_minecart", "MinecartChest", "CHEST_MINECART"}, {"minecraft:hopper_minecart", "MinecartHopper", "HOPPER_MINECART"},
            {"minecraft:furnace_minecart", "MinecartFurnace", "FURNACE_MINECART"}, {"minecraft:tnt_minecart", "MinecartTNT", "TNT_MINECART"}};
        for (String[] k : carts) for (int i = 0; i < 2; i++) for (World w : List.of(rail, under)) {
            Verdict v = Contents.entity(k[i], WATER, w);
            assertEquals(Kind.valueOf(k[2]), v.kind(), k[i]);
            assertEquals(Decision.NEEDED, v.decision());
            assertEquals(Map.of(k[0], 1), v.items(), "the cart, not its load");
        }
        assertEquals(Kind.MINECART_OFF_RAILS, Contents.entity("minecraft:minecart", c(), world().with(0, 0, 0, "stone")).kind());
        assertEquals(Kind.MINECART_OFF_RAILS, Contents.entity("minecraft:minecart", c(), (x, y, z) -> null).kind());
        assertEquals(Kind.MINECART_UNPLACED, Contents.entity("minecraft:minecart", c(), null).kind());
        for (String no : List.of("MinecartSpawner", "minecraft:commandblock_minecart", "minecraft:command_block_minecart", "MinecartCommandBlock"))
            assertEquals(Kind.COMMAND_MINECART, Contents.entity(no, c(), rail).kind(), no);
        assertEquals(Map.of("minecraft:furnace_minecart", 1, "minecraft:coal", 1), Contents.entity("minecraft:furnace_minecart", c("Fuel", s(300)), rail).items());
        assertEquals(Kind.CHEST_MINECART, Contents.entity("Minecart", c("Type", 1), rail).kind());
        assertEquals(Kind.FURNACE_MINECART, Contents.entity("Minecart", c("Type", 2), rail).kind());
        assertEquals(Kind.MINECART, Contents.entity("Minecart", c("Type", 0), rail).kind());
    }

    @Test
    void aCartsLoadCountsWhenAComparatorReadsItsRail() {
        World w = read().with(0, 0, 0, "detector_rail[powered=true]");
        assertEquals(Map.of("minecraft:chest_minecart", 1, "minecraft:water_bucket", 1), Contents.entity("minecraft:chest_minecart", WATER, w).items());
        World slope = world().with(0, -1, 0, "detector_rail").with(1, -1, 0, "comparator[facing=west]");
        assertEquals(Map.of("minecraft:hopper_minecart", 1, "minecraft:water_bucket", 1), Contents.entity("minecraft:hopper_minecart", WATER, slope).items());
        assertEquals(Map.of("minecraft:chest_minecart", 1), Contents.entity("minecraft:chest_minecart", WATER, read().with(0, 0, 0, "rail")).items());
    }

    @Test
    void framesAndTheRest() {
        CompoundTag framed = c("Item", c("id", "minecraft:arrow", "count", 1), "ItemRotation", b(3));
        World behind = world().with(1, 0, 0, "stone").with(2, 0, 0, "comparator[facing=west]");
        assertEquals(Kind.ITEM_FRAME_READ, Contents.entity("minecraft:item_frame", framed, behind).kind());
        assertEquals(Map.of("minecraft:item_frame", 1, "minecraft:arrow", 1), Contents.entity("ItemFrame", framed, behind).items());
        assertEquals(Kind.ITEM_FRAME, Contents.entity("minecraft:glow_item_frame", framed, world()).kind());
        assertEquals(Kind.ITEM_FRAME, Contents.entity("minecraft:item_frame", c(), behind).kind());   // empty: no signal
        assertEquals(Kind.ITEM_FRAME, Contents.entity("minecraft:item_frame", framed, null).kind());
        assertEquals(Kind.ITEM_FRAME, Contents.entity("minecraft:item_frame", framed, read()).kind());   // a comparator reads it through a block only

        assertEquals(Map.of("minecraft:oak_boat", 1), Contents.entity("Boat", c(), world()).items());
        assertEquals(Map.of("minecraft:birch_boat", 1), Contents.entity("minecraft:boat", c("Type", "birch"), world()).items());
        assertEquals(Map.of("minecraft:cherry_chest_boat", 1), Contents.entity("minecraft:chest_boat", c("Type", "cherry"), world()).items());
        assertEquals(Map.of("minecraft:bamboo_raft", 1), Contents.entity("minecraft:boat", c("Type", "bamboo"), world()).items());
        assertEquals(Map.of("minecraft:bamboo_chest_raft", 1), Contents.entity("minecraft:bamboo_chest_raft", c(), world()).items());

        Object[][] kinds = {{"minecraft:painting", Kind.PAINTING}, {"ArmorStand", Kind.ARMOR_STAND}, {"EnderCrystal", Kind.END_CRYSTAL}, {"minecraft:end_crystal", Kind.END_CRYSTAL}, {"LeashKnot", Kind.LEASH},
            {"minecraft:text_display", Kind.DISPLAY}, {"Villager", Kind.VILLAGER}, {"minecraft:wandering_trader", Kind.VILLAGER}, {"EntityHorse", Kind.MOB}, {"CaveSpider", Kind.MOB}, {"minecraft:copper_golem", Kind.MOB},
            {"Item", Kind.LOOSE}, {"XPOrb", Kind.LOOSE}, {"FallingSand", Kind.LOOSE}, {"PrimedTnt", Kind.LOOSE}, {"minecraft:arrow", Kind.LOOSE}, {"minecraft:marker", Kind.TECHNICAL}, {"minecraft:player", Kind.TECHNICAL},
            {"", Kind.OTHER_ENTITY}, {"mymod:robot", Kind.OTHER_ENTITY}, {"a b\tc", Kind.OTHER_ENTITY}};
        for (Object[] k : kinds) assertEquals(k[1], Contents.entity((String) k[0], c(), world()).kind(), (String) k[0]);
        assertEquals("minecraft:cave_spider", Contents.entityName("CaveSpider"));
    }

    /** What the independent check found against the game's own code. */
    @Test
    void smallFaultsTheCheckFound() {
        String barrel = "barrel[facing=up]";
        // a crafter puts its product into the container in front
        assertEquals(Kind.STORAGE_READ, kind(barrel, WATER, read().with(0, 1, 0, "crafter[crafting=false,orientation=down_south,triggered=false]")));
        assertEquals(Kind.STORAGE_READ, kind(barrel, WATER, read().with(0, -1, 0, "crafter[orientation=up_south]")));
        assertEquals(Kind.CONTAINER_SIGNAL, kind(barrel, WATER, read().with(0, 1, 0, "crafter[orientation=north_up]")));
        // a shelf answers the comparator at its back only
        assertEquals(Kind.SHELF, kind("oak_shelf[facing=north]", WATER, read()));
        // a bookshelf gives the slot last used, books or not
        assertEquals(Kind.BOOKSHELF_READ, kind("chiseled_bookshelf", c("last_interacted_slot", 4), read()));
        // a chest under a full block can't be opened and gives nothing, a barrel does
        World shut = read().with(0, 1, 0, "stone");
        assertEquals(Kind.CHEST, kind("chest[facing=north,type=single]", WATER, shut));
        assertEquals(Kind.CONTAINER_SIGNAL, kind(barrel, WATER, shut));
        assertEquals(Kind.CONTAINER_SIGNAL, kind("chest[facing=north,type=single]", WATER, read().with(0, 1, 0, "glass")));
        // five full slots are a jam, no filter
        assertEquals(Kind.HOPPER_READ, kind("hopper", items(item(0, "dirt", 64), item(1, "dirt", 64), item(2, "dirt", 64), item(3, "dirt", 64), item(4, "dirt", 64)), read()));
    }

    /** What a comparator reads through: the blocks of the game that conduct and do not answer themselves. */
    @Test
    void fullBlocks() {
        for (String full : List.of("smooth_stone_slab[type=double,waterlogged=false]", "red_wool", "packed_ice", "jack_o_lantern", "slime_block", "redstone_lamp[lit=true]", "note_block", "stonebrick[variant=stonebrick]",
                "double_stone_slab", "grass[snowy=false]", "snow", "noteblock", "tuff_bricks"))
            assertEquals(Kind.CONTAINER_SIGNAL, kind("barrel", WATER, world().with(1, 0, 0, full).with(2, 0, 0, "comparator[facing=west]")), full);
        for (String no : List.of("smooth_stone_slab[type=top]", "piston_head[facing=up]", "tripwire_hook", "honey_block", "copper_grate", "beacon", "farmland", "dirt_path", "red_bed", "enchanting_table", "daylight_detector", "anvil",
                "snow[layers=1]", "respawn_anchor", "end_portal_frame", "command_block", "red_shulker_box", "glowstone", "oak_leaves", "grass", "short_grass", "tnt", "observer", "wall_torch"))
            assertEquals(Kind.CHEST, kind("barrel", WATER, world().with(1, 0, 0, no).with(2, 0, 0, "comparator[facing=west]")), no);
        assertFalse(FullBlocks.conducts("mymod:stone"));
        assertFalse(FullBlocks.conducts(null));
        assertTrue(FullBlocks.conducts("legacy:35:14") && FullBlocks.conducts("legacy:43:0"));
        assertFalse(FullBlocks.conducts("legacy:44:0") || FullBlocks.conducts("legacy:75:0") || FullBlocks.conducts("legacy:4000:0"));
    }

    /** A frame is read by the comparator behind the wall it hangs on, not by one across the cell. */
    @Test
    void framesLookTheWayTheComparatorFaces() {
        World w = world().with(1, 0, 0, "stone").with(2, 0, 0, "comparator[facing=west]").with(-1, 0, 0, "stone");
        Object[][] ways = {{1, true, true}, {3, true, false}, {0, true, false}, {4, false, true}, {5, false, false}, {1, false, false}, {9, false, true}};   // Facing, before 1.13, read (4 and the old 1: west)
        for (Object[] k : ways) {
            CompoundTag item = c("id", "minecraft:arrow", "Count", b(1));
            if ((boolean) k[1]) item.put("Damage", s(0));
            assertEquals((boolean) k[2] ? Kind.ITEM_FRAME_READ : Kind.ITEM_FRAME, Contents.entity("minecraft:item_frame", c("Item", item, "Facing", b((int) k[0])), w).kind(), k[0] + " " + k[1]);
        }
    }

    // ---------------------------------------------------------------- item stacks

    @Test
    void stacksOfEveryVersion() {
        assertEquals(new FileStack(3, "minecraft:stone", 5, false), FileStack.of(item(3, "minecraft:stone", 5)));
        assertEquals(new FileStack(3, "minecraft:stone", 5, false), FileStack.of(c("Slot", b(3), "id", "stone", "Count", b(5))));
        assertEquals(new FileStack(-1, "minecraft:stone", 1, false), FileStack.of(c("id", "minecraft:stone")));
        assertEquals("minecraft:bone_meal", FileStack.of(oldItem(0, "minecraft:dye", 1, 15)).id());
        assertEquals("minecraft:lapis_lazuli", FileStack.of(c("id", s(351), "Count", b(1), "Damage", s(4))).id());
        assertEquals("minecraft:water_bucket", FileStack.of(c("id", s(326), "Count", b(1), "Damage", s(0))).id());
        assertEquals("minecraft:powered_rail", FileStack.of(c("id", s(27), "Count", b(1))).id());
        assertEquals("legacy:171:14", FileStack.of(c("id", s(171), "Count", b(1), "Damage", s(14))).id());
        assertEquals("minecraft:splash_potion", FileStack.of(oldItem(0, "minecraft:potion", 1, 16421)).id());
        assertEquals("minecraft:potion", FileStack.of(oldItem(0, "minecraft:potion", 1, 8197)).id());
        assertEquals("minecraft:cave_spider_spawn_egg", FileStack.of(c("id", "minecraft:spawn_egg", "Count", b(1), "tag", c("EntityTag", c("id", "CaveSpider")))).id());
        assertEquals("minecraft:spawn_egg", FileStack.of(oldItem(0, "minecraft:spawn_egg", 1, 50)).id());
        assertEquals("minecraft:oak_boat", FileStack.of(oldItem(0, "minecraft:boat", 1, 0)).id());
        assertEquals("minecraft:music_disc_pigstep", FileStack.of(item(0, "minecraft:music_disc_pigstep", 1)).id());
        assertEquals(200, FileStack.of(c("Slot", b(200), "id", "stone", "Count", b(1))).slot());   // a slot is an unsigned byte
    }

    /** The damage of an old stack is its kind, or is kept. */
    @Test
    void oldStacksKeepTheirVariant() {
        assertEquals("minecraft:charcoal", FileStack.of(oldItem(0, "minecraft:coal", 1, 1)).id());
        assertEquals("minecraft:red_wool", FileStack.of(oldItem(0, "minecraft:wool", 1, 14)).id());
        assertEquals("minecraft:white_wool", FileStack.of(oldItem(0, "minecraft:wool", 1, 0)).id());
        assertEquals("minecraft:black_stained_glass_pane", FileStack.of(oldItem(0, "minecraft:stained_glass_pane", 1, 15)).id());
        assertEquals("minecraft:orange_banner", FileStack.of(oldItem(0, "minecraft:banner", 1, 14)).id());
        assertEquals("minecraft:smooth_stone_slab", FileStack.of(oldItem(0, "minecraft:stone_slab", 1, 99)).id());   // (a damage no item had)
        assertEquals("minecraft:spruce_planks", FileStack.of(c("id", s(5), "Count", b(1), "Damage", s(1))).id());
        // the same words name something else since
        assertEquals("minecraft:carved_pumpkin", FileStack.of(oldItem(0, "minecraft:pumpkin", 1, 0)).id());
        assertEquals("minecraft:pumpkin", FileStack.of(c("id", "minecraft:pumpkin", "Count", b(1))).id());
        assertEquals("minecraft:nether_brick", FileStack.of(c("id", "minecraft:nether_brick", "count", 1)).id());
        assertEquals("mymod:wool", FileStack.of(oldItem(0, "mymod:wool", 1, 3)).id());
        assertEquals(new FileStack(0, "minecraft:shears", 1, false, 40), FileStack.of(oldItem(0, "minecraft:shears", 1, 40)));   // wear
        assertEquals(16421, FileStack.of(oldItem(0, "minecraft:potion", 1, 16421)).damage());
        assertTrue(FileStack.of(oldItem(0, "minecraft:potion", 1, 16421)).special());
        assertFalse(FileStack.of(oldItem(0, "minecraft:potion", 1, 0)).special());
        assertTrue(FileStack.of(oldItem(0, "minecraft:spawn_egg", 1, 50)).special());
    }

    @Test
    void whatIsSpecialAboutAStack() {
        assertFalse(FileStack.of(c("id", "bow", "Count", b(1), "tag", c("Damage", 5, "RepairCost", 1))).special());
        assertFalse(FileStack.of(c("id", "bow", "count", 1, "components", c("minecraft:damage", 5))).special());
        assertTrue(FileStack.of(c("id", "stick", "Count", b(1), "tag", c("display", c("Name", "filler")))).special());
        assertTrue(FileStack.of(c("id", "potion", "count", 1, "components", c("minecraft:potion_contents", c()))).special());
    }

    @Test
    void stacksThatAreNone() {
        for (CompoundTag t : List.of(c(), c("id", "minecraft:air", "Count", b(1)), c("id", "stone", "Count", b(0)), c("id", "stone", "Count", b(-3)), c("id", list(1)), c("id", ""), c("id", "no name", "Count", b(1)),
                c("id", "x".repeat(5000)), c("id", s(0), "Count", b(1)), c("id", -4)))
            assertNull(FileStack.of(t), t.toString());
        assertEquals(FileStack.MAX_COUNT, FileStack.of(item(0, "stone", Integer.MAX_VALUE)).count());
        assertEquals(1, FileStack.of(c("id", "stone", "count", "many")).count());
        assertEquals(List.of(), FileStack.list(c("Items", 5)));
        assertEquals(1, FileStack.list(c("Items", list("x", 3, item(0, "stone", 1)))).size());
        Nbt.ListTag many = new Nbt.ListTag();
        for (int i = 0; i < 10_000; i++) many.add(item(0, "stone", 1));
        assertEquals(FileStack.MAX_STACKS, FileStack.list(c("Items", many)).size());
    }

    @Test
    void everyKindSaysWhy() {
        for (Kind k : Kind.values()) { assertNotNull(k.decision); assertFalse(k.why.isBlank() || k.why.contains("\t"), k.name()); }
    }

    @Test
    void dataOfTheWrongTypeIsNoTrouble() {
        CompoundTag odd = new CompoundTag();
        for (String k : List.of("Items", "Book", "RecordItem", "Record", "item", "sherds", "bees", "Bees", "Patterns", "patterns", "profile", "front_text", "Text1", "disabled_slots", "Item", "note", "Primary", "Type", "Fuel"))
            odd.put(k, k.length() % 2 == 0 ? list(5, "x", c()) : c("id", 5, "text", list()));
        for (String b : List.of("dispenser", "dropper", "hopper", "crafter", "chest", "furnace", "brewing_stand", "decorated_pot", "jukebox", "lectern", "chiseled_bookshelf", "campfire", "beehive", "beacon", "note_block",
                "bed", "flower_pot", "oak_sign", "white_banner", "player_head", "oak_shelf", "stone", "chest[facing", "chest[]", "chest[type=left,facing=]"))
            assertNotNull(kind(b, odd, read()), b);
        for (String e : List.of("minecart", "chest_minecart", "furnace_minecart", "item_frame", "boat", "chest_boat")) assertNotNull(Contents.entity(e, odd, read().with(0, 0, 0, "detector_rail")).kind(), e);
    }
}
