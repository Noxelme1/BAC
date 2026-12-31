package dev.seedhorizon.mixin;

import dev.seedhorizon.BigGlobe;
import dev.seedhorizon.Quiet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** What hangs on the trees of Big Globe asks the server for its generator. Our preview has no server behind it. */
@Pseudo
@Mixin(targets = "builderb0y.bigglobe.trees.decoration.FeatureDecorator", remap = false)
public class GlobeDecorMixin {
	@Inject(method = "decorate", at = @At("HEAD"), cancellable = true, require = 0)
	private void seedhorizon$decorate(@Coerce Object tree, BlockPos pos, BlockState state, CallbackInfo ci) {
		if (!Quiet.ours()) return;
		BigGlobe.decorate(this, tree, pos);
		ci.cancel();
	}
}
