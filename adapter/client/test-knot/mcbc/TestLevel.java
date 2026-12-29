package mcbc;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.PlayerEquipment;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FuelValues;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

/**
 * A client's world made of a map of blocks (air where nothing was put), all of it loaded, under the open sky, for tests
 * that run code which only looks at the world. Made without its constructor: {@link #install}.
 */
public class TestLevel extends ClientLevel {
    private Map<BlockPos, BlockState> cells;

    private TestLevel() { super(null, null, null, null, 0, 0, null, false, 0, 0); }

    /** {@link TestClient#install} with an empty world of this kind and a player in it (feet at 0 64 0, nothing carried). */
    public static TestLevel install(Minecraft mc) {
        TestLevel lv = TestClient.blank(TestLevel.class);
        lv.cells = new HashMap<>();
        for (String f : new String[] {"connection", "registryAccess", "clientLevelData"}) TestClient.set(lv, f, TestClient.get(mc.level, f));
        TestClient.set(mc, "level", lv);
        LocalPlayer p = TestClient.blank(LocalPlayer.class);
        EntityEquipment worn = new PlayerEquipment(p);
        TestClient.set(p, "equipment", worn);
        TestClient.set(p, "inventory", new Inventory(p, worn));
        TestClient.set(p, "input", new ClientInput());
        TestClient.set(p, "level", lv);
        TestClient.set(p, "type", net.minecraft.world.entity.EntityTypes.PLAYER);   // (asked whether it burns)
        TestClient.set(mc, "player", p);
        stand(p, 0.5, 64, 0.5);
        return lv;
    }

    /** The player stands with its feet there. */
    public static void stand(LocalPlayer p, double x, double y, double z) {
        TestClient.set(p, "position", new Vec3(x, y, z));
        TestClient.set(p, "blockPosition", BlockPos.containing(x, y, z));
        TestClient.set(p, "onGround", true);
    }

    /** The player carries only this. */
    public static void carry(LocalPlayer p, Item item, int n) {
        Inventory inv = p.getInventory();
        for (int i = 0; i < 36; i++) inv.setItem(i, ItemStack.EMPTY);
        for (int i = 0; n > 0; i++, n -= 64) inv.setItem(i, new ItemStack(item, Math.min(64, n)));
    }

    public TestLevel put(Block b, int x, int y, int z) {
        cells.put(new BlockPos(x, y, z), b.defaultBlockState());
        return this;
    }

    public TestLevel put(BlockState s, int x, int y, int z) {
        cells.put(new BlockPos(x, y, z), s);
        return this;
    }

    /** The light everywhere (15: the open sky). */
    public void light(int l) { dark = 15 - l; }
    private int dark;
    @Override public int getRawBrightness(BlockPos p, int darkening) { return 15 - dark - darkening; }

    @Override public BlockState getBlockState(BlockPos p) { return cells.getOrDefault(p.immutable(), Blocks.AIR.defaultBlockState()); }
    @Override public FluidState getFluidState(BlockPos p) { return getBlockState(p).getFluidState(); }
    @Override public boolean isLoaded(BlockPos p) { return true; }
    @Override public boolean hasChunk(int x, int z) { return true; }
    @Override public boolean canSeeSky(BlockPos p) { return true; }
    @Override public int getMinY() { return -64; }
    @Override public int getHeight() { return 384; }
    @Override public FuelValues fuelValues() { return TestServer.get().fuelValues(); }
}
