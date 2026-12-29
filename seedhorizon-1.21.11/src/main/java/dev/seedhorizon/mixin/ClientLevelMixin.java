package dev.seedhorizon.mixin;

import dev.seedhorizon.Veil;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A block that is gone may uncover land, see Veil. */
@Mixin(ClientLevel.class)
public class ClientLevelMixin {
	@Inject(method = "sendBlockUpdated", at = @At("HEAD"))
	private void seedhorizon$changed(BlockPos p, BlockState old, BlockState now, int flags, CallbackInfo ci) {
		if (old != now) Veil.changed(old, now);
	}
}
