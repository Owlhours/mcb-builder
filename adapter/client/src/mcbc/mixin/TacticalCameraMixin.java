package mcbc.mixin;

import mcbc.TacticalWatch;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tactical View's watch mode: the camera sits at the tactical pose while the player itself is left to the builder. */
@Mixin(Camera.class)
public abstract class TacticalCameraMixin {
    @Shadow private boolean detached;

    @Shadow protected abstract void setPosition(double x, double y, double z);

    @Shadow protected abstract void setRotation(float yRot, float xRot);

    /** After the camera has followed its entity and before {@code update} builds the cull frustum from the pose. */
    @Inject(method = "alignWithEntity", at = @At("TAIL"))
    private void mcbc$tacticalWatch(float partialTicks, CallbackInfo ci) {
        double[] pose = TacticalWatch.pose();
        if (pose == null) return;
        setRotation((float) pose[3], (float) pose[4]);
        setPosition(pose[0], pose[1], pose[2]);
        detached = true;
    }
}
