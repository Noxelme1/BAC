package dev.seedhorizon.mixin;

import com.mojang.blaze3d.pipeline.PipelineCache;
import java.util.concurrent.Executor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * 26.3 gives a missing shader to the workers and waits for it, behind all the chunks they are busy with: up to a second
 * without a picture when a world is entered. Compiled right here it takes no more than its own time, as in later versions,
 * which have nothing to change.
 */
@Mixin(PipelineCache.class)
public class PipelineCacheMixin {
	@ModifyArg(method = "get", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuDevice;compilePipeline(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lcom/mojang/renderpearl/api/pipeline/ShaderSource;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"), index = 2, require = 0)
	private Executor seedhorizon$atOnce(Executor workers) {
		// While the game loads everything stays as it is without us.
		return net.minecraft.client.Minecraft.getInstance().gui.overlay() != null ? workers : Runnable::run;
	}
}
