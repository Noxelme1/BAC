package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.seedhorizon.Foliage;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

/** See Foliage. Asked with the place of the block the face looks at. */
@Mixin(ModelBlockRenderer.class)
public class FoliageMixin {
	@WrapMethod(method = "shouldRenderFace", require = 0)
	private static boolean seedhorizon$foliage(BlockAndTintGetter level, BlockState state, boolean culls, Direction to, BlockPos beyond, Operation<Boolean> draws) {
		return draws.call(level, state, culls, to, beyond) && !(culls && Foliage.hidden(level, state, beyond.relative(to.getOpposite()), to));
	}
}
