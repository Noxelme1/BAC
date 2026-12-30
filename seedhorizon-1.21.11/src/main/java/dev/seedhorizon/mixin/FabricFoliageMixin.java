package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.seedhorizon.Foliage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

/** The same for the Fabric API, which draws the blocks of chunks in place of the game. */
@Pseudo
@Mixin(targets = "net.fabricmc.fabric.impl.client.indigo.renderer.render.BlockRenderInfo")
public class FabricFoliageMixin {
	@Shadow public BlockAndTintGetter blockView;
	@Shadow public BlockPos blockPos;
	@Shadow public BlockState blockState;
	@Shadow private boolean enableCulling;

	@WrapMethod(method = "shouldDrawSide", require = 0)
	private boolean seedhorizon$foliage(Direction to, Operation<Boolean> draws) { return draws.call(to) && !(to != null && enableCulling && Foliage.hidden(blockView, blockState, blockPos, to)); }
}
