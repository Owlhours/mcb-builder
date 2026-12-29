package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.StateInfo;
import mcb.game.Hit;
import mcb.mc.BlockFacts;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** MCB_MULTIFACE and MCB_MUSHROOM against the game's own classes: what BlockFacts says of these plants, and what the oracle answers to the clicks the
 *  planner asks about (mcb.bot.PlantFacesTest builds with a model of the same rules). */
class PlantOracleTest {
    static final int D = 1, U = 2, N = 4, S = 8, W = 16, E = 32;
    static Minecraft mc;

    @BeforeAll static void start() {
        TestServer.get();
        BlockFacts.install();
        StateInfo.init();
        mc = TestClient.install(true);
    }

    static BlockState vine(int f) {
        BlockState s = Blocks.VINE.defaultBlockState();
        for (Direction d : Direction.values()) if ((f >> d.get3DDataValue() & 1) != 0) s = s.setValue(VineBlock.getPropertyForFace(d), true);
        return s;
    }
    static BlockState lichen(int f) {
        BlockState s = Blocks.GLOW_LICHEN.defaultBlockState();
        for (Direction d : Direction.values()) s = s.setValue(MultifaceBlock.getFaceProperty(d), (f >> d.get3DDataValue() & 1) != 0);
        return s;
    }

    /** The faces after a click on the plant itself at 5 70 5, looking that way; 0: nothing. */
    static int click(ClientOracle o, Item item, float yaw, float pitch, int face) {
        int s = o.predict(BlockFacts.itemId(item), new Hit(5.5, 70.5, 5.5, face, 5, 70, 5, false), yaw, pitch, false);
        if (s != 0) assertEquals("5 70 5", o.placedX + " " + o.placedY + " " + o.placedZ);
        return StateInfo.faces[s];
    }

    @Test void theFacesAreReadOffTheStates() {
        for (int f = 0; f < 64; f++) {
            assertEquals(f, StateInfo.faces[Block.getId(lichen(f))]);
            if ((f & D) == 0) assertEquals(f, StateInfo.faces[Block.getId(vine(f))]);
        }
        assertTrue(StateInfo.facesHang[Block.getId(vine(N))]);
        assertFalse(StateInfo.facesHang[Block.getId(lichen(N))]);
        assertEquals(0, StateInfo.faces[Block.getId(Blocks.OAK_FENCE.defaultBlockState())], "a fence has the same properties");
        int two = Block.getId(vine(N | W));
        StateInfo.multiFace(false);   // (on by default: BlockFacts has set it)
        assertEquals(1, StateInfo.itemCount[two]);
        StateInfo.multiFace(true);
        assertEquals(2, StateInfo.itemCount[two]);
        assertTrue(StateInfo.manyFaces(two));
        assertFalse(StateInfo.manyFaces(Block.getId(vine(N))));
        StateInfo.multiFace(false);
        assertEquals(1, StateInfo.itemCount[two]);
        assertTrue(StateInfo.mushroom(Block.getId(Blocks.RED_MUSHROOM.defaultBlockState())));
        assertFalse(StateInfo.mushroom(Block.getId(Blocks.RED_MUSHROOM_BLOCK.defaultBlockState())));
    }

    @Test void aClickAddsOneFace() {
        TestLevel lv = TestLevel.install(mc);
        ClientOracle o = new ClientOracle(new LocalClient(mc));
        lv.put(Blocks.STONE, 5, 70, 4).put(Blocks.STONE, 4, 70, 5).put(vine(N), 5, 70, 5);
        assertEquals(N | W, click(o, Items.VINE, 90, 0, Hit.UP), "looking west");
        assertEquals(N, click(o, Items.VINE, 90, 0, Hit.UP) & N);
        lv.put(vine(E), 5, 71, 5);
        assertEquals(N | E, click(o, Items.VINE, -90, 0, Hit.UP), "hangs from the vine above");
        lv.put(Blocks.STONE_SLAB, 5, 71, 5);
        assertEquals(N | U, click(o, Items.VINE, 0, -90, Hit.UP), "under a bottom slab");
        lv.put(Blocks.STONE, 5, 69, 5);
        lv.put(lichen(N), 5, 70, 5);
        assertEquals(N | D, click(o, Items.GLOW_LICHEN, 0, 90, Hit.UP));
        // the click on the neighbour's own side: that side first, whatever the look
        int s = o.predict(BlockFacts.itemId(Items.GLOW_LICHEN), new Hit(5, 70.5, 5.5, 5, 4, 70, 5, false), 0, 90, false);
        assertEquals(N | W, StateInfo.faces[s]);
        assertEquals("5 70 5", o.placedX + " " + o.placedY + " " + o.placedZ);
    }

    @Test void aMushroomByLightAndGround() {
        TestLevel lv = TestLevel.install(mc);
        ClientOracle o = new ClientOracle(new LocalClient(mc));
        Hit floor = new Hit(5.5, 70, 5.5, Hit.UP, 5, 69, 5, false);
        int item = BlockFacts.itemId(Items.RED_MUSHROOM);
        Block[] any = {Blocks.MYCELIUM, Blocks.PODZOL, Blocks.CRIMSON_NYLIUM, Blocks.WARPED_NYLIUM}, dim = {Blocks.STONE, Blocks.GRASS_BLOCK, Blocks.OAK_PLANKS}, never = {Blocks.GLASS, Blocks.STONE_SLAB};
        for (int light : new int[] {15, 13, 12, 0}) {
            lv.light(light);
            for (Block b : any) { lv.put(b, 5, 69, 5); assertTrue(o.predict(item, floor, 0, 90, false) != 0, b + " " + light); }
            for (Block b : dim) { lv.put(b, 5, 69, 5); assertEquals(light < 13, o.predict(item, floor, 0, 90, false) != 0, b + " " + light); }
            for (Block b : never) { lv.put(b, 5, 69, 5); assertEquals(0, o.predict(item, floor, 0, 90, false), b + " " + light); }
        }
    }
}
