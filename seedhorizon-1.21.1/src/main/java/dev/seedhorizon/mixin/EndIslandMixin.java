package dev.seedhorizon.mixin;

import dev.seedhorizon.Islands;
import net.minecraft.world.level.levelgen.synth.SimplexNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** The same numbers in less time. Another mod may have replaced this already, which is just as well. */
@Mixin(targets = "net.minecraft.world.level.levelgen.DensityFunctions$EndIslandDensityFunction")
abstract class EndIslandMixin {
	@Redirect(method = "getHeightValue", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/synth/SimplexNoise;getValue(DD)D"), require = 0)
	private static double seedhorizon$known(SimplexNoise noise, double x, double z) { return Islands.at(noise, (int) x, (int) z); }
}
