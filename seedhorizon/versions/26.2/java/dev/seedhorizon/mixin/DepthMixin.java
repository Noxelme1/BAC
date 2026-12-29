package dev.seedhorizon.mixin;

import dev.seedhorizon.Veil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hands the depth to Veil once it holds everything solid and nothing that moves. No pass is open then. */
@Mixin(LevelRenderer.class)
public class DepthMixin {
	@Shadow @Final private LevelRenderState levelRenderState;

	@Inject(method = "lambda$addMainPass$0", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;executeSolid()V"))
	private void seedhorizon$depth(CallbackInfo ci) {
		var mc = Minecraft.getInstance();
		if (Veil.wants()) Veil.take(mc.gameRenderer.mainRenderTarget(), levelRenderState.cameraRenderState, mc.level);
	}
}
