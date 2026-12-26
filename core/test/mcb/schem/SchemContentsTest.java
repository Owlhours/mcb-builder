package mcb.schem;

import static mcb.schem.NbtWriter.b;
import static mcb.schem.NbtWriter.c;
import static mcb.schem.NbtWriter.i;
import static mcb.schem.NbtWriter.list;
import static mcb.schem.NbtWriter.s;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import mcb.schem.Contents.Kind;
import mcb.schem.Nbt.CompoundTag;
import mcb.schem.SchemContents.BlockEntry;
import mcb.schem.SchemContents.EntityEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The block entities and entities of the four formats. One small machine is written in each: a dispenser with a water
 * bucket, a hopper that a comparator reads, a cart on a rail and a villager off it, in a box with an empty layer around
 * it, so that the cropping shows. Then the files that are damaged.
 */
class SchemContentsTest {
    @TempDir static Path dir;

    /** 5 x 3 x 4 cells, all air but: stone (1,1,1), dispenser (2,1,1), hopper (3,1,1), comparator (3,1,2) facing it, rail (1,1,2). */
    static final List<String> PALETTE = List.of("minecraft:air", "minecraft:stone", "minecraft:dispenser[facing=up,triggered=false]", "minecraft:hopper[enabled=true,facing=down]",
        "minecraft:comparator[facing=north,mode=compare,powered=false]", "minecraft:rail[shape=north_south,waterlogged=false]");
    static int[] cells() {
        int[] a = new int[60];
        a[at(1, 1, 1)] = 1; a[at(2, 1, 1)] = 2; a[at(3, 1, 1)] = 3; a[at(3, 1, 2)] = 4; a[at(1, 1, 2)] = 5;
        return a;
    }
    static int at(int x, int y, int z) { return (y * 4 + z) * 5 + x; }

    static final CompoundTag NEW = c("Items", list(c("Slot", b(4), "id", "minecraft:water_bucket", "count", 1))), OLD = c("Items", list(c("Slot", b(4), "id", "minecraft:water_bucket", "Count", b(1), "Damage", s(0))));

    /** The entry's own data and the given more. */
    static CompoundTag with(CompoundTag t, Object... more) {
        CompoundTag r = c(more);
        for (var e : t.entrySet()) r.put(e.getKey(), e.getValue());
        return r;
    }

    static Nbt.ListTag states() {
        Nbt.ListTag l = new Nbt.ListTag();
        for (String p : PALETTE) {
            CompoundTag props = new CompoundTag();
            int k = p.indexOf('[');
            if (k > 0) for (String kv : p.substring(k + 1, p.length() - 1).split(",")) props.put(kv.split("=")[0], new Nbt.StringTag(kv.split("=")[1]));
            l.add(c("Name", k < 0 ? p : p.substring(0, k), "Properties", props));
        }
        return l;
    }
    static CompoundTag spongePalette() {
        CompoundTag t = new CompoundTag();
        for (int k = 0; k < PALETTE.size(); k++) t.put(PALETTE.get(k), i(k));
        return t;
    }

    static byte[] litematic() {
        // the same box from the other corner: Position is the highest corner, the sizes are negative
        CompoundTag r = Samples.region("r", 14, 62, -7, -5, -3, -4, states(), cells());
        CompoundTag g = r.getCompoundOrEmpty("r");
        g.put("TileEntities", list(with(NEW, "id", "minecraft:dispenser", "x", 2, "y", 1, "z", 1), with(NEW, "id", "minecraft:hopper", "x", 3, "y", 1, "z", 1)));
        // entities are measured from Position: x 11.5, y 61, z -7.5 (cell (1,1,2)) is (-2.5, -1, -0.5) from it
        g.put("Entities", list(c("id", "minecraft:minecart", "Pos", list(-2.5, -0.9375, -0.5)), c("id", "minecraft:villager", "Pos", list(0.5, -1.0, 0.5))));
        return Samples.litematic(4903, r);
    }
    static byte[] sponge(int version) {
        CompoundTag root = c("Version", version, "DataVersion", version == 1 ? 1519 : version == 2 ? 3465 : 4903, "Width", s(5), "Height", s(3), "Length", s(4), "Offset", new int[] {100, 64, -200});
        byte[] data = Samples.varints(cells());
        if (version == 3) {
            root.put("Blocks", c("Palette", spongePalette(), "Data", data, "BlockEntities",
                list(c("Pos", new int[] {2, 1, 1}, "Id", "minecraft:dispenser", "Data", NEW), c("Pos", new int[] {3, 1, 1}, "Id", "minecraft:hopper", "Data", NEW))));
            root.put("Entities", list(c("Pos", list(1.5, 1.0625, 2.5), "Id", "minecraft:minecart", "Data", c()), c("Pos", list(4.5, 1.0, 3.5), "Id", "minecraft:villager", "Data", c())));
            return NbtWriter.gzip(c("Schematic", root));
        }
        root.put("Palette", spongePalette());
        root.put("BlockData", new Nbt.ByteArrayTag(data));
        root.put(version == 1 ? "TileEntities" : "BlockEntities", list(with(OLD, "Pos", new int[] {2, 1, 1}, "Id", "minecraft:dispenser"), with(OLD, "Pos", new int[] {3, 1, 1}, "Id", "minecraft:hopper")));
        // (WorldEdit writes the place in the world in version 2)
        root.put("Entities", list(c("Pos", list(101.5, 65.0625, -197.5), "Id", "minecraft:minecart"), c("Pos", list(104.5, 65.0, -196.5), "Id", "minecraft:villager")));
        return NbtWriter.gzip(root);
    }
    static byte[] structure() {
        Nbt.ListTag blocks = new Nbt.ListTag();
        int[] a = cells();
        for (int y = 2; y >= 0; y--) for (int z = 0; z < 4; z++) for (int x = 0; x < 5; x++) {   // (from the top, so not in order)
            CompoundTag e = c("pos", list(x, y, z), "state", a[at(x, y, z)]);
            if (a[at(x, y, z)] == 2) e.put("nbt", with(NEW, "id", "minecraft:dispenser"));
            if (a[at(x, y, z)] == 3) e.put("nbt", with(NEW, "id", "minecraft:hopper"));
            blocks.add(e);
        }
        return NbtWriter.gzip(c("DataVersion", 4903, "size", list(5, 3, 4), "palette", states(), "blocks", blocks, "entities", list(
            c("pos", list(1.5, 1.0625, 2.5), "blockPos", list(1, 1, 2), "nbt", c("id", "minecraft:minecart")), c("pos", list(4.5, 1.0, 3.5), "blockPos", list(4, 1, 3), "nbt", c("id", "minecraft:villager")))));
    }
    static byte[] legacy() {
        byte[] ids = new byte[60], data = new byte[60];
        int[] a = cells(), id = {0, 1, 23, 154, 149, 66}, d = {0, 0, 1, 0, 2, 0};   // (the comparator's 2 is north)
        for (int k = 0; k < 60; k++) { ids[k] = (byte) id[a[k]]; data[k] = (byte) d[a[k]]; }
        return NbtWriter.gzip(c("Width", s(5), "Height", s(3), "Length", s(4), "Materials", "Alpha", "Blocks", ids, "Data", data,
            "TileEntities", list(with(OLD, "id", "Trap", "x", 2, "y", 1, "z", 1), with(OLD, "id", "Hopper", "x", 3, "y", 1, "z", 1)),
            "Entities", list(c("id", "MinecartRideable", "Pos", list(1.5, 1.0625, 2.5)), c("id", "Villager", "Pos", list(4.5, 1.0, 3.5)))));
    }

    static Path file(String name, byte[] bytes) throws IOException { return Files.write(dir.resolve(name), bytes); }
    static SchemContents of(byte[] gzip) throws IOException { return SchemContents.of(Nbt.readCompressed(new ByteArrayInputStream(gzip))); }

    static Map<String, Integer> kinds(SchemContents sc) {
        Map<String, Integer> m = new TreeMap<>();
        for (BlockEntry e : sc.blocks) m.merge(sc.verdict(e).kind().label(), 1, Integer::sum);
        for (EntityEntry e : sc.entities) m.merge(sc.verdict(e).kind().label(), 1, Integer::sum);
        return m;
    }

    @Test
    void theSameMachineInEveryFormat() throws IOException {
        Map<String, byte[]> files = new TreeMap<>(Map.of("m.litematic", litematic(), "m1.schem", sponge(1), "m2.schem", sponge(2), "m3.schem", sponge(3), "m.nbt", structure(), "m.schematic", legacy()));
        for (var f : files.entrySet()) {
            String n = f.getKey();
            Path p = file(n, f.getValue());
            SchemContents sc = SchemContents.read(p);
            assertEquals(Map.of("dispenser", 1, "hopper_read", 1, "minecart", 1, "villager", 1), kinds(sc), n);
            assertEquals(0, sc.outside, n);
            assertEquals(2, sc.containers(), n);   // the dispenser and the hopper
            assertFalse(sc.cut);
            assertTrue(sc.entities.stream().allMatch(e -> e.placed() && !e.riding()), n);
            assertEquals(List.of(new FileStack(4, "minecraft:water_bucket", 1, false)), sc.verdict(sc.blocks.get(0)).stacks(), n);

            // beside the Schem of the same file: the cells are the same ones, and the Schem is what it always was
            PaletteResolver r = new PaletteResolver();
            Schem box = new SchemIO(r).read(p);
            assertEquals("3x1x2", box.sx + "x" + box.sy + "x" + box.sz, n);
            assertEquals(sc.format, box.format);
            for (int y = 0; y < box.sy; y++) for (int z = 0; z < box.sz; z++) for (int x = 0; x < box.sx; x++) {
                String here = sc.state(x + box.offX, y + box.offY, z + box.offZ);
                if (!n.equals("m.schematic")) assertEquals(r.state(box.get(x, y, z)), here, n);   // (a .schematic has numbers)
            }
            BlockEntry d = sc.blocks.get(0);
            assertEquals("1,0,0", (d.x() - box.offX) + "," + (d.y() - box.offY) + "," + (d.z() - box.offZ), n);
            EntityEntry cart = sc.entities.get(0);
            assertEquals("0,0,1", (int) Math.floor(cart.x() - box.offX) + "," + (int) Math.floor(cart.y() - box.offY) + "," + (int) Math.floor(cart.z() - box.offZ), n);
        }
    }

    @Test
    void statesOutsideTheBoxAndInIt() throws IOException {
        SchemContents sc = of(sponge(3));
        assertEquals("minecraft:stone", sc.state(1, 1, 1));
        assertEquals("minecraft:air", sc.state(0, 0, 0));
        assertEquals(null, sc.state(-1, 0, 0));
        assertEquals(null, sc.state(5, 0, 0));
        assertEquals("minecraft:hopper[facing=up]", of(oneBlock(154, 1)).state(0, 0, 0));
        assertEquals("minecraft:comparator[facing=east]", of(oneBlock(150, 3)).state(0, 0, 0));
        assertEquals("minecraft:shulker_box[facing=up]", of(oneBlock(230, 1)).state(0, 0, 0));
        assertEquals("legacy:35:14", of(oneBlock(35, 14)).state(0, 0, 0));
        for (int id = 0; id < 256; id++) for (int data = 0; data < 16; data++) assertTrue(of(oneBlock(id, data)).state(0, 0, 0).matches("legacy:\\d+:\\d+|minecraft:[a-z_]+(\\[facing=[a-z]+])?"));
    }
    static byte[] oneBlock(int id, int data) {
        return NbtWriter.gzip(c("Width", s(1), "Height", s(1), "Length", s(1), "Blocks", new byte[] {(byte) id}, "Data", new byte[] {(byte) data}));
    }

    /** Every cell of the samples, looked up one by one, is the one SchemIO lays out. */
    @Test
    void theSamplesReadAlike() throws Exception {
        int same = 0;
        for (Samples.Sample sample : Samples.all()) {
            Path p = file(sample.name(), sample.bytes());
            PaletteResolver r = new PaletteResolver();
            Schem box;
            try { box = new SchemIO(r).read(p); }
            catch (IOException | ArrayIndexOutOfBoundsException e) {
                try { SchemContents.read(p); } catch (IOException fine) { }   // (either way, but nothing else)
                continue;
            }
            SchemContents sc = SchemContents.read(p);
            boolean numbers = box.format.equals("legacy");
            for (int y = 0; y < box.sy; y++) for (int z = 0; z < box.sz; z++) for (int x = 0; x < box.sx; x++) {
                String want = r.state(box.get(x, y, z)), got = sc.state(x + box.offX, y + box.offY, z + box.offZ);
                if (numbers ? want.equals("minecraft:air") : got != null) { assertEquals(want, got, sample.name()); same++; }
                else if (!numbers) assertEquals("minecraft:air", want, sample.name());   // (no name: SchemIO makes it air and counts it)
            }
        }
        assertTrue(same > 200, "compared " + same);
    }

    @Test
    void overlappingRegionsKeepTheStandingBlocksEntry() throws IOException {
        Nbt.ListTag pal = list(c("Name", "minecraft:air"), c("Name", "minecraft:dispenser"), c("Name", "minecraft:chest"));
        CompoundTag regions = new CompoundTag();
        String[] names = {"zeta", "alpha", "Mid", "b2"};
        for (int k = 0; k < names.length; k++) {
            CompoundTag r = Samples.region(names[k], 0, 0, 0, 2, 1, 1, pal, k == 1 ? 1 : 2, 0).getCompoundOrEmpty(names[k]);
            r.put("TileEntities", list(with(NEW, "id", "minecraft:x" + k, "x", 0, "y", 0, "z", 0), with(NEW, "id", "minecraft:chest", "x", 1, "y", 0, "z", 0)));
            regions.put(names[k], r);
        }
        String top = null;
        for (String n : regions.keySet()) top = n;   // the last in key order stands
        SchemContents sc = of(Samples.litematic(4903, regions));
        assertEquals(2, sc.blocks.size());
        BlockEntry e = sc.blocks.stream().filter(x -> x.x() == 0).findFirst().orElseThrow();
        assertEquals("minecraft:x" + List.of(names).indexOf(top), e.id());
        assertEquals(top.equals("alpha") ? "minecraft:dispenser" : "minecraft:chest", e.state());
        assertEquals(Kind.NO_BLOCK, sc.verdict(sc.blocks.stream().filter(x -> x.x() == 1).findFirst().orElseThrow()).kind());
    }

    @Test
    void litematicasFirstVersionAndPositionsFromTheLowestCorner() throws IOException {
        for (boolean corner : new boolean[] {false, true}) {
            CompoundTag r = Samples.region("r", 10, 5, 3, -5, 3, -4, states(), cells());
            CompoundTag g = r.getCompoundOrEmpty("r");
            g.put("TileEntities", list(c("x", 2, "y", 1, "z", 1, "TileNBT", with(OLD, "id", "minecraft:dispenser"))));
            g.put("Entities", list(corner ? c("id", "minecraft:minecart", "Pos", list(1.5, 1.0, 2.5)) : c("dx", -2.5, "dy", 1.0, "dz", -0.5, "EntityData", c("id", "minecraft:minecart"))));
            SchemContents sc = of(Samples.litematic(1343, r));
            assertEquals(Map.of("dispenser", 1, "minecart", 1), kinds(sc));
            assertEquals(List.of("Position", "lowest corner"), sc.positions.origins());
            assertEquals(corner ? 1 : 0, sc.positions.chosen());
            assertTrue(sc.negativeSize);
        }
    }

    /** One origin for a whole file, and what each possible one would give is kept. */
    @Test
    void theOriginIsTheFilesNotTheEntitys() throws IOException {
        // world coordinates, the corner at (1, 0, 1): a cart on the rail, and a cow whose number would also do as one from the corner
        CompoundTag[] es = {c("id", "MinecartRideable", "Pos", list(2.5, 1.06, 3.5)), c("id", "Cow", "Pos", list(1.5, 1.0, 1.5)),
            c("id", "ItemFrame", "Pos", list(3.5, 1.5, 2.03), "TileX", 3, "TileY", 1, "TileZ", 2), c("id", "Painting", "Pos", list(3.5, 1.5, 2.03), "TileX", 300, "TileY", 1, "TileZ", 2), c("id", "ItemFrame", "Pos", list(3.5, 1.5, 2.03))};
        SchemContents sc = of(NbtWriter.gzip(with(Nbt.readCompressed(new ByteArrayInputStream(legacy())), "WEOriginX", 1, "WEOriginY", 0, "WEOriginZ", 1)));
        assertEquals(1, sc.positions.chosen(), "this file's cart is on its rail from the corner, whatever WEOrigin says");
        CompoundTag root = Nbt.readCompressed(new ByteArrayInputStream(legacy())).put("Entities", list((Object[]) es)).put("WEOriginX", i(1)).put("WEOriginY", i(0)).put("WEOriginZ", i(1));
        sc = of(NbtWriter.gzip(root));
        SchemContents.Positions p = sc.positions;
        assertEquals(List.of("world, by WEOrigin", "box corner"), p.origins());
        assertEquals("0 5 [5, 5] 1 [1, 0] 1 1", p.chosen() + " " + p.entities() + " " + java.util.Arrays.toString(p.inside()) + " " + p.carts() + " " + java.util.Arrays.toString(p.onRails()) + " " + p.framesInWorld() + " " + p.framesApart());
        assertEquals("0.5 1.0 0.5", sc.entities.get(1).x() + " " + sc.entities.get(1).y() + " " + sc.entities.get(1).z());
        assertTrue(sc.worldEdit);
    }

    /** WorldEdit's version 3 file that has world positions after all: its Origin and Offset together are the corner. */
    @Test
    void spongeOrigins() throws IOException {
        CompoundTag root = Nbt.readCompressed(new ByteArrayInputStream(sponge(3))).getCompoundOrEmpty("Schematic");
        assertEquals(List.of("box corner", "world, by Offset"), of(NbtWriter.gzip(root)).positions.origins());
        root.put("Offset", NbtWriter.tag(new int[] {-3, 0, 2})).put("Metadata", c("WorldEdit", c("Origin", new int[] {500, 70, 500})));
        root.put("Entities", list(c("Pos", list(498.5, 71.0625, 504.5), "Id", "minecraft:minecart")));
        SchemContents sc = of(NbtWriter.gzip(root));
        assertEquals("world, by Origin and Offset", sc.positions.origins().get(sc.positions.chosen()));
        assertEquals(1, kinds(sc).get("minecart"));
        assertEquals("3 true", sc.spongeVersion + " " + sc.worldEdit);
        root.put("Offset", NbtWriter.tag(new int[3])).put("Metadata", c());
        assertEquals(List.of("box corner"), of(NbtWriter.gzip(root)).positions.origins());   // (they say the same)
    }

    @Test
    void numbersBetweenChestAndComparator() throws IOException {
        for (int id : new int[] {1, 35, 43, 98, 75, 93, 44, 33, 95, 152, 118, 218, 20, 200}) {
            SchemContents sc = of(NbtWriter.gzip(c("Width", s(3), "Height", s(1), "Length", s(1), "Blocks", new byte[] {54, (byte) id, (byte) 149}, "Data", new byte[] {2, 0, 1},
                "TileEntities", list(with(OLD, "id", "Chest", "x", 0, "y", 0, "z", 0)))));
            assertEquals(id == 1 || id == 35 || id == 43 || id == 98 ? Kind.CONTAINER_SIGNAL : Kind.CHEST, sc.verdict(sc.blocks.get(0)).kind(), "" + id);
        }
    }

    /** A hopper minecart empties the chest above its rail, so it is the player's to stock. */
    @Test
    void hopperCartUnderAChest() throws IOException {
        for (String cart : List.of("minecraft:hopper_minecart", "MinecartHopper", "minecraft:minecart")) {
            SchemContents sc = of(NbtWriter.gzip(c("DataVersion", 4903, "size", list(1, 2, 1), "palette", list(c("Name", "minecraft:rail"), c("Name", "minecraft:chest", "Properties", c("facing", "north", "type", "single"))),
                "blocks", list(c("pos", list(0, 0, 0), "state", 0), c("pos", list(0, 1, 0), "state", 1, "nbt", with(NEW, "id", "minecraft:chest"))),
                "entities", list(c("pos", list(0.5, 0.0625, 0.5), "nbt", c("id", cart))))));
            assertEquals(cart.equals("minecraft:minecart") ? Kind.CHEST : Kind.SUPPLY, sc.verdict(sc.blocks.get(0)).kind(), cart);
        }
    }

    @Test
    void ridersAreEntitiesToo() throws IOException {
        CompoundTag cart = c("id", "minecraft:minecart", "Passengers", list(c("id", "minecraft:villager", "Passengers", list(c("id", "minecraft:chicken"))), "x"));
        CompoundTag old = c("id", "Villager", "Riding", c("id", "MinecartRideable"));
        SchemContents sc = of(NbtWriter.gzip(c("size", list(1, 1, 1), "palette", list(c("Name", "minecraft:rail")), "blocks", list(c("pos", list(0, 0, 0), "state", 0)),
            "entities", list(c("pos", list(0.5, 0.0, 0.5), "nbt", cart), c("pos", list(0.5, 0.0, 0.5), "nbt", old)))));
        assertEquals(Map.of("minecart", 2, "villager", 2, "mob", 1), kinds(sc));
        assertEquals(3, sc.entities.stream().filter(EntityEntry::riding).count());
    }

    /** What writers do besides: riders next to a version 3 entity's Data, an id inside it, lists of another name, a region of size 0 with entities, "id" for "Name" in a palette. */
    @Test
    void oddLayouts() throws IOException {
        CompoundTag v3 = c("Version", 3, "Width", s(1), "Height", s(1), "Length", s(1), "Blocks", c("Palette", c("minecraft:rail", 0), "Data", new byte[] {0}, "BlockEntities", list()),
            "BlockEntities", list(c("Pos", new int[] {0, 0, 0}, "Data", c("id", "minecraft:x"))),
            "entities", list(c("Pos", list(0.5, 0.0, 0.5), "Data", c("id", "minecraft:minecart"), "Passengers", list(c("Id", "minecraft:villager", "Data", c("Passengers", list(c("id", "minecraft:cow"))))))));
        SchemContents sc = of(NbtWriter.gzip(c("Schematic", v3)));
        assertEquals(List.of("minecraft:x"), sc.blocks.stream().map(BlockEntry::id).toList());
        assertEquals(Map.of("no_content", 1, "minecart", 1, "villager", 1, "mob", 1), kinds(sc));

        CompoundTag regions = Samples.region("a", 0, 0, 0, 2, 1, 1, list(c("id", "minecraft:rail"), c("id", "minecraft:hopper", "Properties", c("facing", "down"))), 0, 1);
        regions.put("empty", c("Position", c("x", 0, "y", 0, "z", 0), "Size", c("x", 0, "y", 0, "z", 0), "Entities", list(c("id", "minecraft:minecart", "Pos", list(0.5, 0.0, 0.5)))));
        sc = of(Samples.litematic(4950, regions));
        assertEquals("minecraft:hopper[facing=down]", sc.state(1, 0, 0));
        assertEquals(Map.of("minecart", 1), kinds(sc));
    }

    @Test
    void positionsThatAreMissingOrOutside() throws IOException {
        CompoundTag root = c("Version", 2, "Width", s(1), "Height", s(1), "Length", s(1), "Palette", c("minecraft:chest", 0), "BlockData", new byte[] {0},
            "BlockEntities", list(c("Id", "a"), c("Id", "a", "Pos", new int[] {0, 0}), c("Id", "a", "Pos", "here"), c("Id", "a", "Pos", new int[] {0, 1, 0}), c("Id", "a", "Pos", new int[] {-1, 0, 0}),
                c("Id", "a", "Pos", list(0, 0, 0)), "x", c("Id", "b", "Pos", new int[] {0, 0, 0})),
            "Entities", list(c("Id", "minecraft:minecart"), c("Id", "minecraft:minecart", "Pos", list(Double.NaN, 0.0, 0.0)), c("Id", "minecraft:minecart", "Pos", list(1e300, 0.0, 0.0)), c("Id", "minecraft:cow", "Pos", list(1.5, 0.0, 0.0))));
        SchemContents sc = of(NbtWriter.gzip(root));
        assertEquals(5, sc.outside);
        assertEquals(List.of("b"), sc.blocks.stream().map(BlockEntry::id).toList());   // the last one for a cell
        assertEquals(Map.of("empty", 1, "minecart_unplaced", 3, "mob", 1), kinds(sc));
        assertEquals(List.of(false, false, false, true), sc.entities.stream().map(EntityEntry::placed).toList());   // (a block beside the box is near enough)
    }

    // ---------------------------------------------------------------- damaged files

    @Test
    void refusedWithAnIOException() {
        for (byte[] f : List.of("no gzip".getBytes(), new byte[0], NbtWriter.gzip(c("foo", 1)), NbtWriter.gzip(c("Regions", c())), NbtWriter.gzip(c("Regions", 5)),
                Samples.litematic(1, Samples.region("r", 0, 0, 0, Integer.MIN_VALUE, 1, 1, list(), 0)), Samples.litematic(1, Samples.region("r", 0, 0, 0, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, list(), 0)),
                NbtWriter.gzip(c("size", list(-1, 1, 1), "palette", list())), NbtWriter.gzip(c("Width", s(1), "Height", s(1), "Length", s(1), "Palette", c()))))
            assertThrows(IOException.class, () -> SchemContents.read(file("bad", f)));
        // a small file that unpacks to a lot
        assertThrows(IOException.class, () -> SchemContents.read(file("bomb", NbtWriter.gzip(c("Width", s(1), "Height", s(1), "Length", s(1), "Blocks", new byte[1 << 20]))), 1 << 16));
        CompoundTag many = new CompoundTag();
        for (int k = 0; k <= SchemContents.MAX_REGIONS; k++) many.put("r" + k, c("Size", c("x", 1, "y", 1, "z", 1)));
        assertThrows(IOException.class, () -> of(Samples.litematic(4903, many)));
    }

    /** Each file of the four formats with bytes changed or cut, or with a tag replaced by one of another type: it reads or ends in an IOException. */
    @Test
    void damageNeverDoesAnythingElse() throws IOException {
        Random rnd = new Random(5);
        List<byte[]> files = List.of(litematic(), sponge(1), sponge(2), sponge(3), structure(), legacy());
        int read = 0, refused = 0;
        for (byte[] f : files) {
            byte[] raw = new java.util.zip.GZIPInputStream(new ByteArrayInputStream(f)).readAllBytes();
            for (int k = 0; k < 400; k++) {
                byte[] a = k % 8 == 0 ? java.util.Arrays.copyOf(raw, rnd.nextInt(raw.length)) : raw.clone();
                for (int n = 1 + rnd.nextInt(4); n > 0 && a.length > 0; n--) a[rnd.nextInt(a.length)] = (byte) (rnd.nextBoolean() ? rnd.nextInt(256) : rnd.nextInt(13));
                try { all(of(NbtWriter.gzipRaw(a))); read++; } catch (IOException e) { refused++; }
            }
            CompoundTag root = Nbt.readCompressed(new ByteArrayInputStream(f));
            for (int k = 0; k < 400; k++) {
                double p = 0.02 + 0.1 * rnd.nextDouble();
                CompoundTag t = new CompoundTag();
                for (var e : root.entrySet()) if (rnd.nextInt(20) > 0) t.put(e.getKey(), swapped(e.getValue(), rnd, p));
                try { all(SchemContents.of(t)); read++; } catch (IOException e) { refused++; }
            }
        }
        assertTrue(read > 500 && refused > 500, read + " read, " + refused + " refused");
    }
    /** Asks for all there is, inside and around the box. */
    static void all(SchemContents sc) {
        kinds(sc);
        sc.containers();
        for (int y = -1; y < 5; y++) for (int z = -1; z < 6; z++) for (int x = -1; x < 7; x++) sc.state(x, y, z);
    }
    static Nbt.Tag swapped(Nbt.Tag t, Random rnd, double p) {
        if (rnd.nextDouble() < p) return switch (rnd.nextInt(9)) {
            case 0 -> i(rnd.nextInt()); case 1 -> i(rnd.nextInt(8) - 2); case 2 -> new Nbt.StringTag("x"); case 3 -> c("id", "x"); case 4 -> list(1, 2); case 5 -> NbtWriter.tag(new byte[3]);
            case 6 -> NbtWriter.tag(new int[] {rnd.nextInt(), 1, 1}); case 7 -> NbtWriter.tag(new long[1]); default -> NbtWriter.tag(Double.NaN);
        };
        if (t instanceof CompoundTag m) {
            CompoundTag r = new CompoundTag();
            for (var e : m.entrySet()) if (rnd.nextDouble() >= p / 4) r.put(e.getKey(), swapped(e.getValue(), rnd, p));
            return r;
        }
        if (t instanceof Nbt.ListTag l) {
            Nbt.ListTag r = new Nbt.ListTag();
            for (Nbt.Tag e : l.items()) r.add(swapped(e, rnd, p / 4));
            return r;
        }
        return t;
    }
}
