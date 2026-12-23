package mcbc.tactical.ops;

import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** The player's hands, survival style: find and hold an item, face a block, use or break it. Client thread only. */
final class Hands {
    /** Comfortable reach to a block centre; vanilla's limit is 4.5 from the eyes. */
    static final double REACH = 4.3;

    private Hands() {
    }

    /** Inventory index (0..35) of the first stack matching, hotbar first; -1 if none. */
    static int find(LocalPlayer player, Predicate<ItemStack> match) {
        Inventory inv = player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && match.test(stack)) return i;
        }
        return -1;
    }

    static int count(LocalPlayer player, Predicate<ItemStack> match) {
        Inventory inv = player.getInventory();
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && match.test(stack)) n += stack.getCount();
        }
        return n;
    }

    /**
     * Put a matching stack in the main hand: select it if it is on the hotbar, otherwise swap it into the selected
     * hotbar slot (the same packet a number key over the inventory sends). False if the player has none, or a
     * container is open so the inventory cannot be touched.
     */
    static boolean hold(Minecraft mc, Predicate<ItemStack> match) {
        LocalPlayer player = mc.player;
        Inventory inv = player.getInventory();
        if (match.test(inv.getSelectedItem()) && !inv.getSelectedItem().isEmpty()) return true;
        int slot = find(player, match);
        if (slot < 0) return false;
        if (slot < 9) {
            inv.setSelectedSlot(slot);
            return true;
        }
        if (player.containerMenu != player.inventoryMenu) return false;
        // InventoryMenu slots 9..35 are the main inventory with the same indices; button = target hotbar index.
        mc.gameMode.handleContainerInput(player.inventoryMenu.containerId, slot, inv.getSelectedSlot(), ContainerInput.SWAP, player);
        return match.test(inv.getSelectedItem());
    }

    static boolean inReach(LocalPlayer player, BlockPos pos) {
        return player.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) <= REACH * REACH;
    }

    static void face(LocalPlayer player, Vec3 target) {
        Vec3 eye = player.getEyePosition();
        double dx = target.x - eye.x, dy = target.y - eye.y, dz = target.z - eye.z;
        double flat = Math.sqrt(dx * dx + dz * dz);
        player.setYRot(Mth.wrapDegrees((float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90f));
        player.setXRot(Mth.clamp((float) (-(Mth.atan2(dy, flat) * Mth.RAD_TO_DEG)), -90f, 90f));
    }

    static Vec3 faceCentre(BlockPos pos, Direction face) {
        return Vec3.atCenterOf(pos).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
    }

    /** Right-click {@code face} of {@code pos} with the held item. */
    static boolean useOn(Minecraft mc, BlockPos pos, Direction face) {
        LocalPlayer player = mc.player;
        Vec3 hit = faceCentre(pos, face);
        face(player, hit);
        InteractionResult result = mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, pos, false));
        if (result.consumesAction()) player.swing(InteractionHand.MAIN_HAND);
        return result.consumesAction();
    }

    /** One tick of left-click mining on {@code pos}; call every tick until the block is gone. */
    static void mine(Minecraft mc, BlockPos pos, Direction face) {
        // Aim just under the top of the block's outline: grass and flowers are shorter than a block, and a ray to a
        // ground block's centre from a few blocks away would hit the nearer neighbour first (and break that instead).
        var shape = mc.level.getBlockState(pos).getShape(mc.level, pos);
        Vec3 aim = Vec3.atCenterOf(pos);
        if (!shape.isEmpty()) {
            var box = shape.bounds();
            aim = new Vec3(pos.getX() + (box.minX + box.maxX) / 2, pos.getY() + box.minY + (box.maxY - box.minY) * 0.9,
                pos.getZ() + (box.minZ + box.maxZ) / 2);
        }
        face(mc.player, aim);
        Bari.leftClick(true);
    }

    /** Break a block that breaks in one hit (grass, flowers), at exactly {@code pos} whatever else the look ray crosses. */
    static void breakInstant(Minecraft mc, BlockPos pos) {
        face(mc.player, Vec3.atCenterOf(pos));
        mc.gameMode.startDestroyBlock(pos, Direction.UP);
        mc.player.swing(InteractionHand.MAIN_HAND);
    }

    static void stopMining(Minecraft mc) {
        if (Bari.available() && mc.player != null) Bari.leftClick(false);
        if (mc.gameMode != null && mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
    }
}
