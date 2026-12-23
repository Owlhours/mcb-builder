package mcbc.mixin;

import mcbc.SupplyStock;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every use on a block tells {@link SupplyStock} which container is about to open. After the other mixins at this place
 *  (priority): a use that one of them refuses opens nothing and is not noted. */
@Mixin(value = MultiPlayerGameMode.class, priority = 1100)
public abstract class SupplyClickMixin {
    @Inject(method = "useItemOn", at = @At("HEAD"))
    private void mcbc$supplyClick(LocalPlayer player, InteractionHand hand, BlockHitResult hit, CallbackInfoReturnable<InteractionResult> cir) { SupplyStock.clicked(hit.getBlockPos()); }
}
