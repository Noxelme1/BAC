package dev.seedhorizon.mixin;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.gl.Painter;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LevelRenderer.class, priority = 900)
public class LevelRendererMixin {
	@Inject(method = "renderLevel", at = @At("HEAD"))
	private void seedhorizon$remember(GraphicsResourceAllocator memory, DeltaTracker time, boolean outline, Camera camera, Matrix4f view, Matrix4f projection, Matrix4f culling, GpuBufferSlice fog, Vector4f fogColor, boolean sky, CallbackInfo ci) {
		Painter.fogColor = fogColor;
		SeedHorizon.picture(camera, view, projection);
	}

	/** Our water comes before that of the real chunks, which is nearer. */
	@Inject(method = "method_62214", require = 0, at = @At(value = "INVOKE", ordinal = 1, target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;renderGroup(Lnet/minecraft/client/renderer/chunk/ChunkSectionLayerGroup;Lcom/mojang/blaze3d/textures/GpuSampler;)V"))
	private void seedhorizon$water(CallbackInfo ci) { SeedHorizon.water(); }
}
