package dev.seedhorizon.mixin;

import dev.seedhorizon.BigGlobe;
import dev.seedhorizon.Quiet;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Scripts of Big Globe set trees through this, which needs the server of a real world. Our preview has none. */
@Pseudo
@Mixin(targets = "builderb0y.bigglobe.util.WorldOrChunk$WorldDelegator", remap = false)
public class GlobeFeatureMixin {
	@Shadow @Final public WorldGenLevel world;

	@Inject(method = "placeFeature", at = @At("HEAD"), cancellable = true, require = 0)
	private void seedhorizon$place(BlockPos pos, @Coerce Object feature, RandomSource random, CallbackInfoReturnable<Boolean> cir) {
		if (Quiet.ours()) cir.setReturnValue(BigGlobe.place(world, feature, pos, random));
	}
}
