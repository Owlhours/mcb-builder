package mcb.mc;

import mcb.game.Hit;
import mcb.game.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Between the game's types and the planner's ({@code mcb.game}). Lossless both ways for everything the bot uses. */
public final class Convert {
    private Convert() { }

    public static Hit hit(BlockHitResult b) {
        Vec3 l = b.getLocation();
        BlockPos p = b.getBlockPos();
        return new Hit(l.x, l.y, l.z, b.getDirection().get3DDataValue(), p.getX(), p.getY(), p.getZ(), b.isInside());
    }

    public static BlockHitResult hit(Hit h) {
        return new BlockHitResult(new Vec3(h.px, h.py, h.pz), Direction.from3DDataValue(h.face), new BlockPos(h.x, h.y, h.z), h.inside);
    }

    /** A level as the planner's read-only block view. */
    public static mcb.build.BlockView view(net.minecraft.world.level.BlockGetter level) {
        return (x, y, z) -> net.minecraft.world.level.block.Block.getId(level.getBlockState(new BlockPos(x, y, z)));
    }

    private static final Stack EMPTY = new Stack(mcb.build.ItemInfo.AIR, 0);

    public static Stack stack(ItemStack s) {
        // (an empty stack reads as the air item with a count of 0, as the game's getItem() and getCount() give it)
        return s.isEmpty() ? EMPTY : new Stack(BlockFacts.itemId(s.getItem()), s.getCount());
    }

    /** Client.count: of the 36 inventory slots, the count of the item with that id (no Stack per slot). */
    /** (client parity, KitPicker) A stack's enchantments by name without the namespace ({@code silk_touch} -> 1). */
    public static java.util.Map<String, Integer> enchantments(ItemStack s) {
        if (s.isEmpty() || !s.isEnchanted()) return java.util.Map.of();
        java.util.Map<String, Integer> m = new java.util.TreeMap<>();
        for (var e : s.getEnchantments().entrySet()) e.getKey().unwrapKey().ifPresent(k -> m.put(k.identifier().getPath(), e.getIntValue()));
        return m;
    }

    public static int count(net.minecraft.world.entity.player.Inventory inv, int item) {
        if (item == mcb.build.ItemInfo.AIR) return 0;
        net.minecraft.world.item.Item it = BlockFacts.item(item);
        int n = 0;
        for (int i = 0; i < 36; i++) { ItemStack s = inv.getItem(i); if (!s.isEmpty() && s.getItem() == it) n += s.getCount(); }
        return n;
    }

    /** Client.plain: what a stack has beyond a fresh one of its kind is its components patch; how worn it is does not count. */
    public static boolean plain(ItemStack s) {
        // (forget: 26.3's DataComponentPatch has no entrySet)
        return s.getComponentsPatch().forget(t -> t == net.minecraft.core.component.DataComponents.DAMAGE || t == net.minecraft.core.component.DataComponents.REPAIR_COST).isEmpty();
    }

    /** Client.carts: the minecarts with their feet in the cells from (x0, y0, z0) to (x1, y1, z1), as {x, y, z, item} each. */
    public static int[] carts(net.minecraft.world.level.Level level, int x0, int y0, int z0, int x1, int y1, int z1) {
        var list = level.getEntitiesOfClass(net.minecraft.world.entity.vehicle.minecart.AbstractMinecart.class, new net.minecraft.world.phys.AABB(x0, y0, z0, x1 + 1, y1 + 1, z1 + 1), e -> e.isAlive());
        int[] out = new int[list.size() * 4];
        int k = 0;
        for (var e : list) {
            BlockPos p = e.blockPosition();
            out[k++] = p.getX(); out[k++] = p.getY(); out[k++] = p.getZ(); out[k++] = BlockFacts.itemId(e.getPickResult().getItem());
        }
        return out;
    }
}
