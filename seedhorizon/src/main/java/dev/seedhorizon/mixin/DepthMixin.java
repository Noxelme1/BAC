package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import dev.seedhorizon.Veil;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hands the depth to Veil once it holds everything solid and nothing that moves. It can only be read while no pass is open, so the pass is taken apart in two. */
@Mixin(LevelRenderer.class)
public class DepthMixin {
	@Shadow @Final private LevelTargetBundle targets;
	@Shadow @Final private LevelRenderState levelRenderState;
	@Unique private static RenderPass seedhorizon$second;

	@WrapOperation(method = "executeSolid", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;executeSolid(Lcom/mojang/renderpearl/api/commands/RenderPass;)V"))
	private void seedhorizon$depth(FeatureRenderDispatcher.PreparedFrame frame, RenderPass pass, Operation<Void> original) {
		seedhorizon$second = null;
		if (Veil.wants()) {
			pass.close();
			var mc = Minecraft.getInstance();
			var main = mc.gameRenderer.mainRenderTarget();
			Veil.take(main, levelRenderState.cameraRenderState, mc.level);
			pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Main", RenderPassLayouts.COLOR_DEPTH, main.getColorTextureView(), Optional.empty(), main.getDepthTextureView(), OptionalDouble.empty());
			RenderSystem.bindDefaultUniforms(pass);
			pass.setUniform("WaterMaskSampler", targets.waterMask.get().getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			seedhorizon$second = pass;
		}
		original.call(frame, pass);
	}

	@Inject(method = "lambda$addMainPass$0", at = @At(value = "INVOKE", shift = At.Shift.AFTER, target = "Lnet/minecraft/client/renderer/LevelRenderer;executeSolid(Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender$ImprovedFogTextures;Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;Lcom/mojang/renderpearl/api/commands/RenderPass;Z)V"))
	private void seedhorizon$goOn(CallbackInfo ci, @Local LocalRef<RenderPass> pass) {
		if (seedhorizon$second != null) pass.set(seedhorizon$second);
		seedhorizon$second = null;
	}
}
