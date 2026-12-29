package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.seedhorizon.Foliage;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** See Foliage. Asked with the place of the block the face looks at. */
@Mixin(ModelBlockRenderer.class)
public class FoliageMixin {
	@ModifyReturnValue(method = "shouldRenderFace", at = @At("RETURN"), require = 0)
	private static boolean seedhorizon$foliage(boolean draws, BlockAndTintGetter level, BlockState state, boolean culls, Direction to, BlockPos beyond) {
		return draws && !(culls && Foliage.hidden(level, state, beyond.relative(to.getOpposite()), to));
	}
}
