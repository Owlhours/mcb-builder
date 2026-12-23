package mcbc.mixin;

import mcbc.tactical.TacticalHooks;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells Tactical View what changed in the world it shows. */
@Mixin(ClientLevel.class)
public abstract class TacticalLevelMixin {
    @Inject(method = "sendBlockUpdated", at = @At("HEAD"))
    private void mcbc$tacticalBlock(BlockPos pos, BlockState old, BlockState now, int flags, CallbackInfo ci) { if (old != now) TacticalHooks.blockChanged(pos); }

    @Inject(method = "onChunkLoaded", at = @At("HEAD"))
    private void mcbc$tacticalChunk(ChunkPos pos, CallbackInfo ci) { TacticalHooks.chunkLoaded(pos.x(), pos.z()); }
}
