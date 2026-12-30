package dev.seedhorizon.mixin;

import dev.seedhorizon.gen.SideBySide;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatusTasks;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** See SideBySide. Before anything other mods do there. */
@Mixin(value = ChunkStatusTasks.class, priority = 100)
public class SideBySideMixin {
	@Inject(method = "generateSurface", at = @At("HEAD"), cancellable = true, require = 0)
	private static void seedhorizon$surface(WorldGenContext context, ChunkStep step, StaticCache2D<GenerationChunkHolder> around, ChunkAccess chunk, CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
		var f = SideBySide.start(false, context, step, around, chunk);
		if (f != null) cir.setReturnValue(f);
	}

	@Inject(method = "generateCarvers", at = @At("HEAD"), cancellable = true, require = 0)
	private static void seedhorizon$caves(WorldGenContext context, ChunkStep step, StaticCache2D<GenerationChunkHolder> around, ChunkAccess chunk, CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
		var f = SideBySide.start(true, context, step, around, chunk);
		if (f != null) cir.setReturnValue(f);
	}
}
