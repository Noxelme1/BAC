package dev.seedhorizon.mixin;

import dev.seedhorizon.Islands;
import dev.seedhorizon.Noises;
import net.minecraft.world.level.levelgen.densityfunction.generator.EndIslandFunction;
import net.minecraft.world.level.levelgen.synth.SimplexNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** The same numbers in less time. Another mod may have replaced this already, which is just as well. */
@Mixin(EndIslandFunction.class)
abstract class EndIslandMixin {
	@Redirect(method = "getHeightValue", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/synth/SimplexNoise;get(DD)F"), require = 0)
	private static float seedhorizon$known(SimplexNoise noise, double x, double z) {
		return Noises.off ? noise.get(x, z) : Islands.at(noise, (int) x, (int) z);
	}
}
