package mcbc.mixin;

import mcbc.tactical.ops.AreaFence;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The area-operation fence ({@link AreaFence}) at the one place every client block break goes through: Baritone's
 * builder and walks, the tasks' own left clicks, anything. While an area task runs, a break outside its fence is
 * refused before a packet is sent. No fence, no effect.
 *
 * <p>It also notes where the player places a block during a task (a cell that was open before the use and holds a
 * block after it), so the task may take its own scaffold down again even outside the selection.</p>
 *
 * <p>Pinned to Minecraft 26.2 (Mojang names); {@code defaultRequire: 1} fails loudly if a target moves.</p>
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class AreaFenceMixin {
    @Unique
    private static BlockPos mcbc$placeAt;

    @Inject(method = "startDestroyBlock", at = @At("HEAD"), cancellable = true)
    private void mcbc$fenceStart(BlockPos pos, Direction face, CallbackInfoReturnable<Boolean> cir) {
        if (!AreaFence.allowsBreak(pos)) cir.setReturnValue(false);
    }

    @Inject(method = "continueDestroyBlock", at = @At("HEAD"), cancellable = true)
    private void mcbc$fenceContinue(BlockPos pos, Direction face, CallbackInfoReturnable<Boolean> cir) {
        if (!AreaFence.allowsBreak(pos)) {
            ((MultiPlayerGameMode) (Object) this).stopDestroyBlock();
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "destroyBlock", at = @At("HEAD"), cancellable = true)
    private void mcbc$fenceDestroy(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (!AreaFence.allowsBreak(pos)) cir.setReturnValue(false);
    }

    @Inject(method = "useItemOn", at = @At("HEAD"))
    private void mcbc$beforeUse(LocalPlayer player, InteractionHand hand, BlockHitResult hit, CallbackInfoReturnable<InteractionResult> cir) {
        mcbc$placeAt = null;
        if (!AreaFence.isActive()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        BlockPos pos = hit.getBlockPos();
        BlockPos target = mc.level.getBlockState(pos).canBeReplaced() ? pos : pos.relative(hit.getDirection());
        if (mc.level.getBlockState(target).canBeReplaced()) mcbc$placeAt = target.immutable();
    }

    @Inject(method = "useItemOn", at = @At("RETURN"))
    private void mcbc$afterUse(LocalPlayer player, InteractionHand hand, BlockHitResult hit, CallbackInfoReturnable<InteractionResult> cir) {
        BlockPos at = mcbc$placeAt;
        mcbc$placeAt = null;
        Minecraft mc = Minecraft.getInstance();
        if (at == null || mc.level == null) return;
        BlockState now = mc.level.getBlockState(at);
        if (!now.isAir() && !now.canBeReplaced()) AreaFence.placedBy(at);
    }
}
