package dev.seedhorizon.mixin;

import dev.seedhorizon.Noises;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.generator.NoiseFunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Climates and the big shapes of the land: layer by layer over all points instead of point by point through all layers. */
@Mixin(NoiseFunction.ShiftedXzSampler.class)
abstract class ShiftedNoiseMixin {
	@Inject(method = "sampleVolume", at = @At("HEAD"), cancellable = true, require = 0)
	private void seedhorizon$faster(SamplerContext context, DensityBuffer out, DensityVolume v, CallbackInfo ci) {
		var me = (NoiseFunction.ShiftedXzSampler) (Object) this;
		if (Noises.off || !Noises.plain(me.noise())) return;
		ci.cancel();
		me.shiftX().sampleVolume(context, out, v);
		try (var z = context.acquireBuffer(v)) {
			me.shiftZ().sampleVolume(context, z, v);
			Noises.shifted(me.noise(), out, z, v, me.xzScale(), me.yScale());
		}
	}
}
