package mcbc.mixin;

import mcbc.tactical.TacticalHooks;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tactical View's world overlay (selection, ghost, gizmo, supply containers): after the level, before the hand. */
@Mixin(GameRenderer.class)
public abstract class TacticalRenderMixin {
    @Inject(method = "renderLevel", at = @At(value = "INVOKE_STRING",
        target = "Lnet/minecraft/util/profiling/ProfilerFiller;popPush(Ljava/lang/String;)V", args = "ldc=hand"))
    private void mcbc$tacticalWorld(net.minecraft.client.DeltaTracker delta, CallbackInfo ci) {
        TacticalHooks.renderWorld((GameRenderer) (Object) this);
    }

    /** The camera is not the player's while Tactical View is open: no hand in front of it. */
    @Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
    private void mcbc$noHand(net.minecraft.client.renderer.state.level.CameraRenderState camera, float partialTicks,
                             org.joml.Matrix4fc projection, CallbackInfo ci) {
        if (TacticalHooks.cameraDetached()) ci.cancel();
    }
}
