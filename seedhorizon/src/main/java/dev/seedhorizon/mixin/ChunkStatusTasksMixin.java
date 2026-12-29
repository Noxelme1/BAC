package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.seedhorizon.Config;
import dev.seedhorizon.FixedRegion;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.status.ChunkStatusTasks;
import net.minecraft.world.level.chunk.status.ChunkStep;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Lets every chunk grow the same trees no matter which of its neighbours came first. */
@Mixin(ChunkStatusTasks.class)
public class ChunkStatusTasksMixin {
	@WrapOperation(method = "generateFeatures", require = 0, at = @At(value = "NEW", target = "net/minecraft/server/level/WorldGenRegion"))
	private static WorldGenRegion seedhorizon$region(ServerLevel level, StaticCache2D<GenerationChunkHolder> cache, ChunkStep step, ChunkAccess chunk, Operation<WorldGenRegion> original) {
		return Config.INSTANCE.fixedTrees ? new FixedRegion(level, cache, step, chunk) : original.call(level, cache, step, chunk);
	}

	@WrapOperation(method = "generateFeatures", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkGenerator;applyBiomeDecoration(Lnet/minecraft/world/level/WorldGenLevel;Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/StructureManager;)V"))
	private static void seedhorizon$settle(ChunkGenerator gen, WorldGenLevel level, ChunkAccess chunk, StructureManager structures, Operation<Void> original) {
		original.call(gen, level, chunk, structures);
		if (level instanceof FixedRegion r) r.finish();
	}
}
