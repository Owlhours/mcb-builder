package mcb.schem;

import static mcb.schem.NbtWriter.b;
import static mcb.schem.NbtWriter.c;
import static mcb.schem.NbtWriter.list;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.List;
import mcb.schem.Contents.Decision;
import mcb.schem.Contents.Kind;
import mcb.schem.Nbt.CompoundTag;
import org.junit.jupiter.api.Test;

/** Independent check of the rule against the bytecode of client-26.2.jar. Each test states what the game does; one that fails is a wrong verdict. */
class CheckRuleTest {
    static final CompoundTag ONE = ContentsTest.items(ContentsTest.item(0, "minecraft:cobblestone", 1));
    /** The world as seen from (x, y, z). */
    static Contents.Around from(ContentsTest.World w, int x, int y, int z) { return (dx, dy, dz) -> w.at(x + dx, y + dy, z + dz); }
    static ContentsTest.World world() { return ContentsTest.world(); }

    // ---- control: what must hold (these pass)
    @Test
    void controlSorterAndClockWithTwoComparators() {
        var w = world().with(0, 0, 0, "hopper[enabled=true,facing=east]").with(1, 0, 0, "hopper[enabled=true,facing=west]").with(0, 0, 1, "comparator[facing=north]").with(1, 0, 1, "comparator[facing=north]");
        assertEquals(Decision.NEEDED, Contents.block(w.at(0, 0, 0), "minecraft:hopper", ONE, from(w, 0, 0, 0)).decision());
        assertEquals(Decision.NEEDED, Contents.block(w.at(1, 0, 0), "minecraft:hopper", ONE, from(w, 1, 0, 0)).decision());
    }

    // ---- NEEDED things judged DECOR: the machine is built dead and the player is told nothing

    /** The usual small hopper clock: two hoppers into each other, ONE comparator. The file was saved while the item lay in the other hopper. */
    @Test
    void hopperClockWithOneComparator() {
        var w = world().with(0, 0, 0, "hopper[enabled=true,facing=east]").with(1, 0, 0, "hopper[enabled=true,facing=west]").with(1, 0, 1, "comparator[facing=north]");
        assertEquals(Decision.NEEDED, Contents.block(w.at(0, 0, 0), "minecraft:hopper", ONE, from(w, 0, 0, 0)).decision());
    }

    /** Dropper T flip-flop / randomizer: dropper into hopper, hopper back into dropper, the comparator reads the dropper; the item lies in the hopper. */
    @Test
    void dropperHopperLoop() {
        var w = world().with(0, 0, 0, "dropper[facing=east,triggered=false]").with(1, 0, 0, "hopper[enabled=true,facing=west]").with(0, 0, 1, "comparator[facing=north]");
        assertEquals(Decision.NEEDED, Contents.block(w.at(1, 0, 0), "minecraft:hopper", ONE, from(w, 1, 0, 0)).decision());
    }

    /** A ring of four hoppers, one comparator. */
    @Test
    void ringOfFourHoppers() {
        var w = world().with(0, 0, 0, "hopper[facing=east]").with(1, 0, 0, "hopper[facing=south]").with(1, 0, 1, "hopper[facing=west]").with(0, 0, 1, "hopper[facing=north]").with(-1, 0, 0, "comparator[facing=east]");
        for (int[] p : new int[][] {{0, 0}, {1, 0}, {1, 1}, {0, 1}})
            assertEquals(Decision.NEEDED, Contents.block(w.at(p[0], 0, p[1]), "minecraft:hopper", ONE, from(w, p[0], 0, p[1])).decision(), p[0] + "," + p[1]);
    }

    /** ComparatorBlock.getInputSignal reads through a redstone conductor; a double slab is one (isRedstoneConductor true for type=double, all 68 slabs). */
    @Test
    void readThroughADoubleSlab() {
        var w = world().with(1, 0, 0, "smooth_stone_slab[type=double,waterlogged=false]").with(2, 0, 0, "comparator[facing=west]");
        assertEquals(Decision.NEEDED, Contents.block("minecraft:barrel[facing=up]", "minecraft:barrel", ONE, w).decision());
    }

    /** ChiseledBookShelfBlock.getAnalogOutputSignal is last_interacted_slot + 1, with or without books. */
    @Test
    void emptyBookshelfStillGivesASignal() {
        assertNotEquals(Kind.EMPTY, Contents.block("minecraft:chiseled_bookshelf[facing=north]", "minecraft:chiseled_bookshelf", c("last_interacted_slot", 4), ContentsTest.read()).kind());
    }

    // ---- DECOR or LEFT_OUT things judged NEEDED

    /** CrafterBlock.dispenseItem puts the result into the container in front (HopperBlockEntity.addItem): the barrel is filled, so this is storage. */
    @Test
    void crafterFillsTheBarrel() {
        var w = ContentsTest.read().with(0, 1, 0, "crafter[crafting=false,orientation=down_south,triggered=false]");
        assertEquals(Kind.STORAGE_READ, Contents.block("minecraft:barrel[facing=up]", "minecraft:barrel", ONE, w).kind());
    }

    /** ShelfBlock.getAnalogOutputSignal answers only the comparator at its back (direction == facing.getOpposite()), 0 to the others. */
    @Test
    void shelfIsReadFromItsBackOnly() {
        assertEquals(Kind.CONTAINER_SIGNAL, Contents.block("minecraft:oak_shelf[facing=west]", "minecraft:shelf", ONE, ContentsTest.read()).kind(), "back (control)");
        assertEquals(Kind.SHELF, Contents.block("minecraft:oak_shelf[facing=north]", "minecraft:shelf", ONE, ContentsTest.read()).kind(), "side");
    }

    /** ComparatorBlock.getItemFrame wants a frame whose direction is the comparator's facing; this one hangs on the wall across. Facing: 3D index, 5 = east. */
    @Test
    void frameOnAnotherWall() {
        var w = world().with(1, 0, 0, "stone").with(2, 0, 0, "comparator[facing=west]").with(-1, 0, 0, "stone");
        CompoundTag framed = c("Item", c("id", "minecraft:arrow", "count", 1), "ItemRotation", b(3));
        framed.put("Facing", b(4));   // west: hangs on the block to the east, looks west like the comparator
        assertEquals(Kind.ITEM_FRAME_READ, Contents.entity("minecraft:item_frame", framed, w).kind(), "control");
        framed.put("Facing", b(5));
        assertEquals(Kind.ITEM_FRAME, Contents.entity("minecraft:item_frame", framed, w).kind());
    }

    /** ChestBlock.getAnalogOutputSignal calls getContainer(..., override=false): a chest under a full block can't be opened and gives 0. */
    @Test
    void blockedChestGivesNoSignal() {
        var w = ContentsTest.read().with(0, 1, 0, "stone");
        assertNotEquals(Decision.NEEDED, Contents.block("minecraft:chest[facing=north,type=single]", "minecraft:chest", ONE, w).decision());
    }

    /** Never a redstone conductor (isRedstoneConductor false in every state), though the rule's guess by name calls them full. */
    @Test
    void blocksThatDoNotConduct() {
        StringBuilder wrong = new StringBuilder();
        for (String n : List.of("piston_head[facing=up]", "tripwire_hook", "honey_block", "copper_grate", "beacon", "farmland", "dirt_path", "red_bed", "enchanting_table", "daylight_detector", "anvil", "white_bed", "snow[layers=1]", "respawn_anchor", "end_portal_frame", "command_block"))
            if (Contents.block("minecraft:barrel[facing=up]", "minecraft:barrel", ONE, world().with(1, 0, 0, n).with(2, 0, 0, "comparator[facing=west]")).kind() != Kind.CHEST) wrong.append(n).append(' ');
        assertEquals("", wrong.toString());
    }

    // ---- names of old items: what is lost cannot be filled later

    /** ItemStackTheFlatteningFix: coal:1 is charcoal, wool:14 red_wool. FileStack gives coal and wool and keeps no damage. */
    @Test
    void oldItemsKeepTheirVariant() {
        assertEquals("minecraft:charcoal", FileStack.of(ContentsTest.oldItem(0, "minecraft:coal", 1, 1)).id());
        assertNotEquals(FileStack.of(ContentsTest.oldItem(0, "minecraft:wool", 1, 14)), FileStack.of(ContentsTest.oldItem(0, "minecraft:wool", 1, 0)));
    }

    /** Before 1.9 a potion's effect was its damage, so it is not a plain one. */
    @Test
    void oldPotionIsSpecial() {
        assertEquals(true, FileStack.of(ContentsTest.oldItem(0, "minecraft:potion", 1, 16421)).special());
    }
}
