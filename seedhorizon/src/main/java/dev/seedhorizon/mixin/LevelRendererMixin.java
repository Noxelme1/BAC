package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.renderpearl.api.commands.RenderPass;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.PortalRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hands out the pass being drawn: 26.3 has no other way, and Fabric's event returns a closed one when Iris started its own. */
@Mixin(value = LevelRenderer.class, priority = 900)
public class LevelRendererMixin {
	/** The projection of the frame is set by now, and no pass is open yet. Comes before Iris begins the frame. */
	@Inject(method = "render", at = @At("HEAD"))
	private void seedhorizon$portal(CallbackInfo ci, @Local(argsOnly = true) CameraRenderState camera) {
		LodRenderer.upload(camera);
		PortalRenderer.frame(camera);
	}

	@Inject(method = {"executeSolid", "executeClassicTransparency"}, at = @At("HEAD"))
	private void seedhorizon$rememberPass(CallbackInfo ci, @Local(argsOnly = true) RenderPass pass) { LodRenderer.pass = pass; }

	@Inject(method = {"executeSolid", "executeClassicTransparency"}, at = @At("RETURN"))
	private void seedhorizon$forgetPass(CallbackInfo ci) { LodRenderer.pass = null; }
}
