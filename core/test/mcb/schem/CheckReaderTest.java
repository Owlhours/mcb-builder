package mcb.schem;

import static mcb.schem.NbtWriter.c;
import static mcb.schem.NbtWriter.list;
import static mcb.schem.NbtWriter.s;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import mcb.schem.Contents.Kind;
import mcb.schem.Nbt.CompoundTag;
import org.junit.jupiter.api.Test;

/** Independent check of the reader: one 5x3x4 machine (SchemContentsTest), the cart on the rail in cell (1,1,2). */
class CheckReaderTest {
    static Kind cart(SchemContents sc) { return sc.verdict(sc.entities.get(0)).kind(); }

    static byte[] legacy(int ox, int oy, int oz, double x, double y, double z) {
        byte[] ids = new byte[60], data = new byte[60];
        int[] a = SchemContentsTest.cells(), id = {0, 1, 23, 154, 149, 66}, d = {0, 0, 1, 0, 2, 0};
        for (int k = 0; k < 60; k++) { ids[k] = (byte) id[a[k]]; data[k] = (byte) d[a[k]]; }
        return NbtWriter.gzip(c("Width", s(5), "Height", s(3), "Length", s(4), "Materials", "Alpha", "Blocks", ids, "Data", data, "WEOriginX", ox, "WEOriginY", oy, "WEOriginZ", oz,
            "Entities", list(c("id", "MinecartRideable", "Pos", list(x, y, z)))));
    }
    @Test
    void controlLegacyFarFromTheOrigin() throws IOException { assertEquals(Kind.MINECART, cart(SchemContentsTest.of(legacy(100, 64, -200, 101.5, 65.06, -197.5)))); }

    /** The same file copied near the world's origin: the position is in the box read either way, and the reader tries "from the corner" first although WEOrigin is there. */
    @Test
    void legacyWithWEOriginNearTheWorldsOrigin() throws IOException { assertEquals(Kind.MINECART, cart(SchemContentsTest.of(legacy(1, 0, 1, 2.5, 1.06, 3.5)))); }

    static byte[] sponge2(int[] offset, double x, double y, double z) {
        CompoundTag root = c("Version", 2, "DataVersion", 3465, "Width", s(5), "Height", s(3), "Length", s(4), "Offset", offset);
        root.put("Palette", SchemContentsTest.spongePalette());
        root.put("BlockData", new Nbt.ByteArrayTag(Samples.varints(SchemContentsTest.cells())));
        root.put("Entities", list(c("Pos", list(x, y, z), "Id", "minecraft:minecart")));
        return NbtWriter.gzip(root);
    }
    /** A writer that follows the box (positions from the corner) and has a small paste offset: the first guess also falls in the box, off the rail. */
    @Test
    void sponge2RelativeWithASmallOffset() throws IOException { assertEquals(Kind.MINECART, cart(SchemContentsTest.of(sponge2(new int[] {-2, 0, -1}, 1.5, 1.0625, 2.5)))); }

    /** Block 75 (redstone torch), 93 (repeater), 44 (slab), 33 (piston) between a chest and a comparator: none conducts, but by number each is taken for a full block. */
    @Test
    void numbersBetweenChestAndComparator() throws IOException {
        StringBuilder wrong = new StringBuilder();
        for (int id : new int[] {1, 75, 93, 44, 33, 95, 152, 118, 218}) {
            byte[] ids = {54, (byte) id, (byte) 149}, data = {2, 0, 1};
            SchemContents sc = SchemContentsTest.of(NbtWriter.gzip(c("Width", s(3), "Height", s(1), "Length", s(1), "Blocks", ids, "Data", data,
                "TileEntities", list(SchemContentsTest.with(SchemContentsTest.OLD, "id", "Chest", "x", 0, "y", 0, "z", 0)))));
            Kind want = id == 1 ? Kind.CONTAINER_SIGNAL : Kind.CHEST, got = sc.verdict(sc.blocks.get(0)).kind();
            if (want != got) wrong.append(id).append(' ');
        }
        assertEquals("", wrong.toString());
    }

    /** An entity of a region lies in that region; the first guess is taken when it lies anywhere in the file's box, here in the neighbouring region. */
    @Test
    void litematicEntityStaysInItsRegion() throws IOException {
        // "a": Position (4,2,3), size (-5,-3,-4): cells 0..4; "b": 5 more to the east, air. The writer measured from the lowest corner.
        CompoundTag regions = Samples.region("a", 4, 2, 3, -5, -3, -4, SchemContentsTest.states(), SchemContentsTest.cells());
        CompoundTag b = Samples.region("b", 5, 0, 0, 5, 9, 9, list(c("Name", "minecraft:air")), new int[5 * 9 * 9]);
        regions.put("b", b.getCompoundOrEmpty("b"));
        regions.getCompoundOrEmpty("a").put("Entities", list(c("id", "minecraft:minecart", "Pos", list(1.5, 1.0625, 2.5))));
        assertEquals(Kind.MINECART, cart(SchemContentsTest.of(Samples.litematic(4903, regions))));
    }

    /** HopperBlockEntity.suckInItems serves hopper minecarts too (MinecartHopper.suckInItems): the chest above the cart's rail is emptied, nothing fills it, so it is a supply to tell the player of. */
    @Test
    void hopperCartEmptiesTheChestAboveIt() throws IOException {
        SchemContents sc = SchemContentsTest.of(NbtWriter.gzip(c("DataVersion", 4903, "size", list(1, 2, 1), "palette", list(c("Name", "minecraft:rail"), c("Name", "minecraft:chest", "Properties", c("facing", "north", "type", "single"))),
            "blocks", list(c("pos", list(0, 0, 0), "state", 0), c("pos", list(0, 1, 0), "state", 1, "nbt", SchemContentsTest.with(SchemContentsTest.NEW, "id", "minecraft:chest"))),
            "entities", list(c("pos", list(0.5, 0.0625, 0.5), "nbt", c("id", "minecraft:hopper_minecart"))))));
        assertEquals(Kind.HOPPER_MINECART, cart(sc), "control");
        assertEquals(Kind.SUPPLY, sc.verdict(sc.blocks.get(0)).kind());
    }
}
