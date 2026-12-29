package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.seedhorizon.FarView;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.caffeinemc.mods.sodium.client.util.FogStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** The same for the fog. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.FogUniforms", remap = false)
public class IrisFogMixin {
	@WrapOperation(method = "lambda$*", at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/util/FogStorage;sodium$getFogParameters()Lnet/caffeinemc/mods/sodium/client/util/FogParameters;"), require = 0)
	private static FogParameters seedhorizon$farFog(FogStorage from, Operation<FogParameters> get) {
		if (!FarView.drawing) return get.call(from);
		var f = FarView.fog;
		return new FogParameters(f[0], f[1], f[2], 1, f[3], f[4], f[3], f[4]);
	}
}
