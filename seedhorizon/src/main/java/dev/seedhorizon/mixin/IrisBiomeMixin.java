package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.seedhorizon.FarView;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** The biome a pack asks for is the one at the player, who is still on this side of the portal. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.BiomeUniforms", remap = false)
public class IrisBiomeMixin {
	@WrapOperation(method = "lambda$addBiomeUniforms$*", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;level()Lnet/minecraft/world/level/Level;"), require = 0)
	private static Level seedhorizon$farLevel(LocalPlayer p, Operation<Level> get) { return FarView.drawing ? FarView.level : get.call(p); }

	@WrapOperation(method = "lambda$addBiomeUniforms$*", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;blockPosition()Lnet/minecraft/core/BlockPos;"), require = 0)
	private static BlockPos seedhorizon$farPlace(LocalPlayer p, Operation<BlockPos> get) { return FarView.drawing ? FarView.at() : get.call(p); }
}
