package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.seedhorizon.Preview;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.treedecorators.PaleMossDecorator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Pale oaks ask the server's level for the generator. A preview of a world on another server has none. */
@Mixin(PaleMossDecorator.class)
public class PaleMossDecoratorMixin {
	@Redirect(method = "lambda$place$1", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getChunkSource()Lnet/minecraft/server/level/ServerChunkCache;"))
	private static ServerChunkCache seedhorizon$source(ServerLevel level) { return level == null ? null : level.getChunkSource(); }

	@Redirect(method = "lambda$place$1", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;getGenerator()Lnet/minecraft/world/level/chunk/ChunkGenerator;"))
	private static ChunkGenerator seedhorizon$generator(ServerChunkCache source, @Local(argsOnly = true) WorldGenLevel level) {
		return level instanceof Preview p ? p.generator() : source.getGenerator();
	}
}
