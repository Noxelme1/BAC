package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.seedhorizon.Room;
import dev.seedhorizon.SeedTerrain;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Whether houses overlap, found out much quicker. Only on our own threads, although the answer is the same. */
@Mixin(targets = "net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement$Placer")
public class JigsawPlacerMixin {
	@WrapOperation(method = "tryPlacingChildren", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/shapes/Shapes;joinIsNotEmpty(Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/BooleanOp;)Z"))
	private boolean seedhorizon$sticksOut(VoxelShape free, VoxelShape box, BooleanOp op, Operation<Boolean> original) {
		return SeedTerrain.ASKS.get() != null && op == BooleanOp.ONLY_SECOND ? Room.sticksOut(free, box) : original.call(free, box, op);
	}

	@WrapOperation(method = "tryPlacingChildren", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/shapes/Shapes;joinUnoptimized(Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/BooleanOp;)Lnet/minecraft/world/phys/shapes/VoxelShape;"))
	private VoxelShape seedhorizon$without(VoxelShape free, VoxelShape box, BooleanOp op, Operation<VoxelShape> original) {
		return SeedTerrain.ASKS.get() != null && op == BooleanOp.ONLY_FIRST ? Room.without(free, box) : original.call(free, box, op);
	}
}
