package dev.seedhorizon.mixin;

import dev.seedhorizon.Preview;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.feature.treedecorators.PlaceOnGroundDecorator;
import net.minecraft.world.level.levelgen.feature.treedecorators.TreeDecorator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Leaf litter tries hundreds of places around each tree, nearly all of them in the air or below the ground. */
@Mixin(PlaceOnGroundDecorator.class)
public class PlaceOnGroundMixin {
	@Inject(method = "attemptToPlaceBlockAbove", at = @At("HEAD"), cancellable = true, require = 0)
	private void seedhorizon$onlyGround(TreeDecorator.Context context, BlockPos pos, CallbackInfo ci) {
		if (context.level() instanceof Preview p && !p.top(pos)) ci.cancel();
	}
}
