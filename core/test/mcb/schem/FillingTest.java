package mcb.schem;

import static mcb.schem.ContentsTest.item;
import static mcb.schem.ContentsTest.items;
import static mcb.schem.ContentsTest.oldItem;
import static mcb.schem.NbtWriter.c;
import static mcb.schem.NbtWriter.i;
import static mcb.schem.NbtWriter.list;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import mcb.schem.Contents.Kind;
import mcb.schem.Filling.Want;
import mcb.schem.Nbt.CompoundTag;
import org.junit.jupiter.api.Test;

/** What the build puts in of a file's contents, and what goes on the player's list. */
class FillingTest {
    /** Stands in for the game: knows its items by name; buckets and shears do not stack, "old_thing" is called "new_thing" since. */
    static final Filling.Items GAME = new Filling.Items() {
        @Override public FileStack today(CompoundTag stack, int version) {
            FileStack s = FileStack.of(stack);
            if (s.id().startsWith("legacy:") || !s.id().startsWith("minecraft:")) return null;
            return s.id().equals("minecraft:old_thing") ? new FileStack(-1, "minecraft:new_thing", s.count(), false, 0) : s;
        }
        @Override public int most(String id) { return id.endsWith("bucket") || id.endsWith("shears") ? 1 : 64; }
    };

    /** A structure file: blocks as "x y z state", with what is in them. */
    static final class File {
        final Nbt.ListTag palette = new Nbt.ListTag(), blocks = new Nbt.ListTag(), entities = new Nbt.ListTag();
        int n;
        File put(int x, int y, int z, String state, CompoundTag nbt) {
            int k = state.indexOf('[');
            CompoundTag p = c("Name", "minecraft:" + (k < 0 ? state : state.substring(0, k))), props = new CompoundTag();
            if (k >= 0) for (String kv : state.substring(k + 1, state.length() - 1).split(",")) props.put(kv.split("=")[0], new Nbt.StringTag(kv.split("=")[1]));
            if (k >= 0) p.put("Properties", props);
            palette.add(p);
            CompoundTag b = c("pos", list(x, y, z), "state", n++);
            if (nbt != null) b.put("nbt", nbt);
            blocks.add(b);
            return this;
        }
        File entity(double x, double y, double z, CompoundTag nbt) { entities.add(c("pos", list(x, y, z), "nbt", nbt)); return this; }
        CompoundTag root() { return c("size", list(9, 5, 9), "palette", palette, "blocks", blocks, "entities", entities, "DataVersion", 3465); }
        Filling filling() throws Exception { return Filling.of(SchemContents.of(root()), GAME); }
    }

    static List<String> left(Filling f) {
        List<String> l = new ArrayList<>();
        for (Filling.Left e : f.left) l.add(e.count() + " " + e.what());
        l.sort(null);
        return l;
    }

    @Test void dispensersDroppersAndHoppersThatMatterAreFilledTheRestIsListed() throws Exception {
        CompoundTag filter = items(item(0, "minecraft:gold_ingot", 41), item(1, "minecraft:stick", 1), item(2, "minecraft:stick", 1), item(3, "minecraft:stick", 1), item(4, "minecraft:stick", 1));
        Filling f = new File()
            .put(0, 0, 0, "dispenser[facing=up]", items(item(3, "minecraft:water_bucket", 1), item(0, "minecraft:arrow", 64)))
            .put(2, 0, 0, "dropper[facing=up]", items(item(0, "minecraft:cobblestone", 1)))
            .put(4, 0, 0, "hopper[facing=down]", filter).put(5, 0, 0, "comparator[facing=west]", null)
            .put(0, 0, 4, "hopper[facing=down]", items(item(0, "minecraft:dirt", 9)))        // (nobody reads it)
            .put(2, 0, 4, "chest[facing=north]", items(item(0, "minecraft:wheat", 64)))      // (decor: not a word)
            .put(4, 0, 4, "furnace[facing=north]", items(item(0, "minecraft:iron_ore", 3)))
            .put(6, 0, 4, "crafter[orientation=up_north]", items(item(0, "minecraft:iron_ingot", 1)))
            .put(8, 0, 4, "oak_sign", c("Text1", "hello"))
            .filling();
        assertEquals(List.of(Kind.DISPENSER, Kind.DROPPER, Kind.HOPPER_FILTER), f.boxes.stream().map(Filling.Box::kind).toList());
        assertEquals(List.of(new Want(0, "minecraft:arrow", 64), new Want(3, "minecraft:water_bucket", 1)), f.boxes.get(0).wants());
        assertEquals(5, f.boxes.get(2).wants().size());
        assertEquals(List.of("1 furnace's contents", "1 hopper's passing items", "1 recipe in a crafter", "1 sign text"), left(f));
        assertTrue(f.left.stream().filter(l -> l.what().startsWith("recipe")).allMatch(l -> l.why().equals(Filling.LATER)), "needed, only not done yet: " + f.left);
    }

    @Test void whatIsNoPlainItemOfThisGameIsNamedNotGuessed() throws Exception {
        CompoundTag named = item(1, "minecraft:stick", 4);
        named.put("components", c("minecraft:custom_name", "x"));
        Filling f = new File()
            .put(0, 0, 0, "dispenser[facing=up]", items(item(0, "minecraft:old_thing", 2), named, item(2, "somemod:gear", 3), item(3, "minecraft:water_bucket", 16), item(9, "minecraft:dirt", 5)))
            .put(2, 0, 0, "dropper[facing=up]", c("Items", list(c("Slot", NbtWriter.b(0), "id", i(4095), "Count", NbtWriter.b(7), "Damage", NbtWriter.s(2)))))
            .filling();
        assertEquals(1, f.boxes.size(), "nothing for the dropper");
        assertEquals(List.of(new Want(0, "minecraft:new_thing", 2), new Want(3, "minecraft:water_bucket", 1)), f.boxes.get(0).wants());
        assertEquals(List.of("15 water bucket", "3 somemod:gear", "4 stick", "5 dirt", "7 legacy:4095:2"), left(f));
        assertEquals(Filling.SPECIAL, f.left.stream().filter(l -> l.what().equals("stick")).findFirst().orElseThrow().why());
        assertEquals(Filling.UNKNOWN, f.left.stream().filter(l -> l.what().startsWith("legacy")).findFirst().orElseThrow().why());
    }

    /** The stack there is more of is then the padding, not the item it sorts. */
    @Test void aFilterPaddedWithAStackOfFillerStillSortsTheOneThatDiffers() {
        List<FileStack> l = new ArrayList<>(List.of(new FileStack(0, "minecraft:emerald_block", 1, false, 0), new FileStack(1, "minecraft:stick", 18, false, 0)));
        for (int i = 2; i < 5; i++) l.add(new FileStack(i, "minecraft:stick", 1, false, 0));
        assertEquals(java.util.Set.of(1, 2, 3, 4), Filling.fillers(l));
    }

    /** Another one of the item is not what it sorts, and without it the filter would take in whatever comes first. */
    @Test void aFilterForARenamedItemIsLeftWhole() throws Exception {
        CompoundTag named = item(0, "minecraft:gold_ingot", 41);
        named.put("components", c("minecraft:custom_name", "x"));
        Filling f = new File().put(4, 0, 0, "hopper[facing=down]", items(named, item(1, "minecraft:stick", 1), item(2, "minecraft:stick", 1), item(3, "minecraft:stick", 1), item(4, "minecraft:stick", 1)))
            .put(5, 0, 0, "comparator[facing=west]", null).filling();
        assertTrue(f.boxes.isEmpty());
        assertEquals(List.of("1 item filter"), left(f));
    }

    @Test void itemsWithoutASlotTakeFreeOnesAndTheLastForASlotCounts() throws Exception {
        CompoundTag loose = c("id", "minecraft:dirt", "count", 3);
        Filling f = new File().put(0, 0, 0, "dropper[facing=up]", items(item(0, "minecraft:sand", 1), item(0, "minecraft:gravel", 2), loose)).filling();
        assertEquals(List.of(new Want(0, "minecraft:gravel", 2), new Want(1, "minecraft:dirt", 3)), f.boxes.get(0).wants());
    }

    /** Where a track climbs the cart is in the cell over its rail. */
    @Test void cartsGoOnTheirRailsAndTheirLoadsAreListed() throws Exception {
        Filling f = new File()
            .put(0, 0, 0, "rail[shape=north_south]", null).put(2, 0, 0, "rail[shape=ascending_north]", null)
            .put(4, 0, 0, "detector_rail[shape=north_south]", null).put(5, 0, 0, "comparator[facing=west]", null)
            .entity(0.5, 0.06, 0.5, c("id", "minecraft:minecart")).entity(2.5, 1.1, 0.5, c("id", "minecraft:hopper_minecart"))
            .entity(4.5, 0.06, 0.5, with(c("id", "minecraft:chest_minecart"), items(item(0, "minecraft:cobblestone", 5))))
            .entity(7.5, 0.06, 0.5, c("id", "minecraft:minecart")).entity(7.5, 0.06, 3.5, c("id", "minecraft:pig")).filling();
        assertEquals(List.of(new Filling.Cart(0, 0, 0, "minecraft:minecart"), new Filling.Cart(2, 0, 0, "minecraft:hopper_minecart"), new Filling.Cart(4, 0, 0, "minecraft:chest_minecart")), f.carts);
        assertEquals(List.of("1 minecart off the rails", "1 mob", "5 cobblestone"), left(f));
    }
    private static CompoundTag with(CompoundTag t, CompoundTag more) { for (var e : more.entrySet()) t.put(e.getKey(), e.getValue()); return t; }

    /** Before 1.13 the damage says what a dye is; the file's version goes to the game's fixers. */
    @Test void theVersionOfAFileWithoutOneIsWhatSchemIOTakes() throws Exception {
        int[] asked = {0};
        Filling.Items game = new Filling.Items() {
            @Override public FileStack today(CompoundTag s, int v) { asked[0] = v; return FileStack.of(s); }
            @Override public int most(String id) { return 64; }
        };
        CompoundTag root = new File().put(0, 0, 0, "dispenser[facing=up]", items(oldItem(0, "minecraft:dye", 4, 15))).root();
        root.put("DataVersion", i(0));
        assertEquals("minecraft:bone_meal", Filling.of(SchemContents.of(root), game).boxes.get(0).wants().get(0).item());
        assertEquals(500, asked[0]);
        Filling.of(SchemContentsTest.of(SchemContentsTest.legacy()), game);
        assertEquals(99, asked[0]);
    }

    /** The cells are the file's: cropping and the height put back move the box under them, and the filling goes along. */
    @Test void itGoesAlongWithTheSchematic() throws Exception {
        char[] ids = new char[3 * 4 * 3];
        Schem s = new Schem(3, 4, 3, ids);
        ids[s.index(1, 2, 1)] = 7;
        s.filling = new File().put(1, 2, 1, "dispenser[facing=up]", ContentsTest.WATER).filling();
        Schem cropped = s.cropped(), high = cropped.keepingHeight();
        for (Schem t : List.of(s, cropped, high)) {
            assertSame(s.filling, t.filling);
            Filling.Box b = t.filling.boxes.get(0);
            assertEquals(7, t.get(b.x() - t.offX, b.y() - t.offY, b.z() - t.offZ));
        }
        assertEquals(cropped.contentHash(), new Schem(1, 1, 1, new char[] {7}).contentHash());
    }

    /** What a filter's four fillers are may be chosen: a renamed one is as good as any . What it sorts stays. */
    @Test void aFiltersFillersMayBeOthers() throws Exception {
        CompoundTag named = item(2, "minecraft:stick", 1);
        named.put("components", c("minecraft:custom_name", "x"));
        Filling f = new File().put(4, 0, 0, "hopper[facing=down]", items(item(0, "minecraft:gold_ingot", 41), item(1, "minecraft:stick", 1), named, item(3, "minecraft:water_bucket", 1), item(4, "minecraft:stick", 1)))
            .put(5, 0, 0, "comparator[facing=west]", null).put(8, 0, 0, "hopper[facing=down]", items(item(0, "minecraft:dirt", 9))).put(8, 0, 4, "chest[facing=north]", items(item(0, "minecraft:wheat", 64))).filling();
        assertEquals(List.of(new Want(0, "minecraft:gold_ingot", 41), new Want(1, "minecraft:stick", 1, 64), new Want(2, null, 1, 64), new Want(3, "minecraft:water_bucket", 1, 1), new Want(4, "minecraft:stick", 1, 64)), f.boxes.get(0).wants());
        assertEquals(java.util.Set.of("minecraft:gold_ingot", "minecraft:stick", "minecraft:water_bucket", "minecraft:dirt"), f.passing);
        assertEquals(java.util.Set.of("minecraft:wheat"), f.stored);
    }

    /** A block state with a property missing used to end the reading. */
    @Test void aChestWithoutItsFacingIsRead() throws Exception {
        assertEquals(List.of(), left(new File().put(0, 0, 0, "chest[type=left]", items(item(0, "minecraft:wheat", 1))).filling()));
    }
}
