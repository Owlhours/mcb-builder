package mcbc.mixin;

import mcbc.tactical.TacticalHooks;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keys go to Tactical View while it has the controls without a screen (watching, or its own free camera). */
@Mixin(value = KeyboardHandler.class, priority = 900)
public abstract class TacticalInputMixin {
    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void mcbc$tacticalKey(long window, int action, KeyEvent event, CallbackInfo ci) {
        if (TacticalHooks.key(action, event)) ci.cancel();
    }
}
