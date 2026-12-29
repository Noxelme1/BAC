package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.seedhorizon.Portals;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Leaves the purple surface out of chunks where the view through the portal is drawn instead. Works the same with Sodium. */
@Mixin(BlockBehaviour.BlockStateBase.class)
public class BlockStateMixin {
	@ModifyReturnValue(method = "getRenderShape", at = @At("RETURN"))
	private RenderShape seedhorizon$window(RenderShape shape) {
		return shape == RenderShape.MODEL && ((BlockState) (Object) this).getBlock() == Blocks.NETHER_PORTAL && Portals.replaced() ? RenderShape.INVISIBLE : shape;
	}
}
