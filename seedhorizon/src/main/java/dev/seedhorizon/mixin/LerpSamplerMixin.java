package dev.seedhorizon.mixin;

import dev.seedhorizon.Noises;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.op.LerpFunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The land is a mixture of two noises with sixteen layers each. Where only one of them counts, the other is not worked out. */
@Mixin(LerpFunction.Sampler.class)
abstract class LerpSamplerMixin {
	@Inject(method = "sampleVolume", at = @At("HEAD"), cancellable = true, require = 0)
	private void seedhorizon$onlyOne(SamplerContext context, DensityBuffer out, DensityVolume volume, CallbackInfo ci) {
		if (Noises.off) return;
		ci.cancel();
		var me = (LerpFunction.Sampler) (Object) this;
		me.alpha().sampleVolume(context, out, volume);
		int n = out.size();
		boolean first = false, second = false;
		for (int i = 0; i < n && !(first && second); i++) {
			float a = out.get(i);
			first |= a != 1;
			second |= a != 0;
		}
		if (!first || !second) {
			DensitySampler only = first ? me.first() : me.second();
			only.sampleVolume(context, out, volume);
			return;
		}
		try (var a = context.acquireBuffer(volume); var b = context.acquireBuffer(volume)) {
			me.first().sampleVolume(context, a, volume);
			me.second().sampleVolume(context, b, volume);
			for (int i = 0; i < n; i++) {
				float t = out.get(i);
				out.set(i, t == 0 ? a.get(i) : t == 1 ? b.get(i) : Mth.lerp(t, a.get(i), b.get(i)));
			}
		}
	}
}
