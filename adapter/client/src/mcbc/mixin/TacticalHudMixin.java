package mcbc.mixin;

import mcbc.tactical.TacticalHooks;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tactical View's GUI while it watches a build or job without a screen; drawn even with the vanilla HUD hidden. */
@Mixin(Hud.class)
public abstract class TacticalHudMixin {
    @Inject(method = "extractRenderState", at = @At("RETURN"))
    private void mcbc$tacticalHud(GuiGraphicsExtractor graphics, DeltaTracker delta, CallbackInfo ci) {
        TacticalHooks.renderHud(graphics);
    }
}
