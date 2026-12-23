package mcbc.mixin;

import mcbc.tactical.TacticalHooks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Leaving the world (kicked, server stopped, Disconnect) closes Tactical View before the level goes away. */
@Mixin(Minecraft.class)
public abstract class TacticalLeaveMixin {
    @Inject(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;ZZ)V", at = @At("HEAD"))
    private void mcbc$leaving(Screen screen, boolean keepResourcePacks, boolean stopSound, CallbackInfo ci) {
        TacticalHooks.leavingWorld();
    }
}
