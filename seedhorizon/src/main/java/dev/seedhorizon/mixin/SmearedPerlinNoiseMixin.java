package dev.seedhorizon.mixin;

import dev.seedhorizon.Noises;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.synth.SmearedPerlinNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The same numbers in less time. Another mod may have replaced this already, which is just as well. */
@Mixin(SmearedPerlinNoise.class)
abstract class SmearedPerlinNoiseMixin {
	@Inject(method = "addToVolume", at = @At("HEAD"), cancellable = true, require = 0)
	private void seedhorizon$faster(DensityBuffer to, DensityVolume v, double xz, double y, float amplitude, CallbackInfo ci) {
		if (Noises.off) return;
		var n = (SmearedPerlinNoise) (Object) this;
		Noises.add(n.perms, n.offsetX, n.offsetY, n.offsetZ, n.fudgeYScale, to, v, xz, y, amplitude);
		ci.cancel();
	}
}
