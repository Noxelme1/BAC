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

/** The same for Sodium. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.model.AbstractBlockRenderContext")
public class SodiumFoliageMixin {
	@Shadow protected BlockAndTintGetter level;
	@Shadow protected BlockPos pos;
	@Shadow protected BlockState state;

	@ModifyReturnValue(method = "shouldDrawSide", at = @At("RETURN"), require = 0)
	private boolean seedhorizon$foliage(boolean draws, Direction to) { return draws && !Foliage.hidden(level, state, pos, to); }
}
