package mcbc.mixin;

import mcbc.SupplyStock;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** At the end of every client tick, after the mods' own end-of-tick events (priority): {@link SupplyStock} notes what the
 *  open container holds. */
@Mixin(value = Minecraft.class, priority = 1100)
public abstract class SupplyTickMixin {
    @Inject(method = "tick", at = @At("RETURN"))
    private void mcbc$supplyTick(CallbackInfo ci) { SupplyStock.tick((Minecraft) (Object) this); }
}
