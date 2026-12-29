package dev.seedhorizon.mixin;

import dev.seedhorizon.NoShape;
import dev.seedhorizon.Preview;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Half the time of growing a tree goes into leaf decay distances and neighbour updates, which nobody sees in a preview. */
@Mixin(TreeFeature.class)
public class TreeFeatureMixin {
	@Inject(method = "updateLeaves", at = @At("HEAD"), cancellable = true, require = 0)
	private static void seedhorizon$skip(LevelAccessor level, BoundingBox box, Set<BlockPos> a, Set<BlockPos> b, Set<BlockPos> c, CallbackInfoReturnable<DiscreteVoxelShape> cir) {
		// An empty shape leaves no edges to update afterwards.
		if (level instanceof Preview) cir.setReturnValue(NoShape.INSTANCE);
	}

	/** Far from everything, so that nothing is inside. */
	private static final Optional<BoundingBox> seedhorizon$NOWHERE = Optional.of(new BoundingBox(new BlockPos(0, -100_000, 0)));

	/** The box around all of its blocks is only needed for that as well. */
	@Redirect(method = "place", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/structure/BoundingBox;encapsulatingPositions(Ljava/lang/Iterable;)Ljava/util/Optional;"))
	private Optional<BoundingBox> seedhorizon$box(Iterable<BlockPos> blocks, @Local(argsOnly = true) WorldGenLevel level) {
		if (!(level instanceof Preview)) return BoundingBox.encapsulatingPositions(blocks);
		return blocks.iterator().hasNext() ? seedhorizon$NOWHERE : Optional.empty();
	}
}
