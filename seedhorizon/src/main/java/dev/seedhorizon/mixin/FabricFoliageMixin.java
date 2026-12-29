package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.seedhorizon.Foliage;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** The same for the Fabric API, which draws the blocks of chunks in place of the game. */
@Pseudo
@Mixin(targets = "net.fabricmc.fabric.impl.client.indigo.renderer.render.AltModelBlockRendererImpl")
public class FabricFoliageMixin {
	@Shadow private BlockAndTintGetter level;
	@Shadow private BlockPos pos;
	@Shadow private BlockState blockState;

	@ModifyReturnValue(method = "shouldCullFace", at = @At("RETURN"), require = 0)
	private boolean seedhorizon$foliage(boolean culled, Direction to) { return culled || to != null && level != null && Foliage.hidden(level, blockState, pos, to); }
}
