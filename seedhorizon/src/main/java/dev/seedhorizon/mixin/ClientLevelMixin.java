package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.seedhorizon.PortalRenderer;
import dev.seedhorizon.Veil;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Until the first chunk arrives the game takes everything for the void, with bluish fog even in the nether. Behind a portal more is known. */
@Mixin(ClientLevel.class)
public class ClientLevelMixin {
	@WrapMethod(method = "getUncachedBiome")
	private Holder<Biome> seedhorizon$known(int x, int y, int z, Operation<Holder<Biome>> guess) {
		var b = PortalRenderer.biome((ClientLevel) (Object) this, x >> 2, y >> 2, z >> 2);
		return b == null ? guess.call(x, y, z) : b;
	}

	@Inject(method = "sendBlockUpdated", at = @At("HEAD"))
	private void seedhorizon$changed(BlockPos p, BlockState old, BlockState now, int flags, CallbackInfo ci) {
		if (old != now) Veil.changed((ClientLevel) (Object) this, p, old, now);
	}
}
