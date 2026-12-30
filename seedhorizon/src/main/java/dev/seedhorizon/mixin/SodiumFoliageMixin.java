package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.seedhorizon.Foliage;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

/** The same for Sodium. Around the whole method, as MoreCulling leaves it early. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.model.AbstractBlockRenderContext")
public class SodiumFoliageMixin {
	@Shadow protected BlockAndTintGetter level;
	@Shadow protected BlockPos pos;
	@Shadow protected BlockState state;

	@WrapMethod(method = "shouldDrawSide", require = 0)
	private boolean seedhorizon$foliage(Direction to, Operation<Boolean> draws) { return draws.call(to) && !Foliage.hidden(level, state, pos, to); }
}
