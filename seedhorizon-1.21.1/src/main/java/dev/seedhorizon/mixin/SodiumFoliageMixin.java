package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.seedhorizon.Foliage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** The same for Sodium. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.frapi.render.AbstractBlockRenderContext")
public class SodiumFoliageMixin {
	@Shadow protected BlockAndTintGetter level;
	@Shadow protected BlockPos pos;
	@Shadow protected BlockState state;
	@Shadow private boolean enableCulling;

	@ModifyReturnValue(method = "isFaceCulled", at = @At("RETURN"), require = 0)
	private boolean seedhorizon$foliage(boolean culled, Direction to) { return culled || to != null && enableCulling && Foliage.hidden(level, state, pos, to); }
}
