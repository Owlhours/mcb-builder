package mcbc.mixin;

import mcbc.tactical.TacticalHooks;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Mouse buttons, wheel and look go to Tactical View while it has the controls without a screen. */
@Mixin(value = MouseHandler.class, priority = 900)
public abstract class TacticalMouseMixin {
    @Inject(method = "onButton", at = @At("HEAD"), cancellable = true)
    private void mcbc$tacticalButton(long window, MouseButtonInfo info, int action, CallbackInfo ci) {
        if (TacticalHooks.mouseButton(info, action)) ci.cancel();
    }

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void mcbc$tacticalScroll(long window, double xoffset, double yoffset, CallbackInfo ci) {
        if (TacticalHooks.scroll(yoffset)) ci.cancel();
    }

    @Shadow private double accumulatedDX;
    @Shadow private double accumulatedDY;

    /** The free camera turns with the mouse instead of the player. */
    @Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
    private void mcbc$tacticalLook(double movementTime, CallbackInfo ci) {
        if (accumulatedDX != 0 || accumulatedDY != 0) mcbc.Hooks.mouseMoved();
        if (TacticalHooks.look(accumulatedDX, accumulatedDY)) {
            accumulatedDX = 0;
            accumulatedDY = 0;
            ci.cancel();
        }
    }
}
