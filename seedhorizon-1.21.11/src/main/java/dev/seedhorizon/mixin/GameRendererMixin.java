package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Zoom;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GameRenderer.class)
public class GameRendererMixin {
	@ModifyReturnValue(method = "getFov", at = @At("RETURN"))
	private float seedhorizon$zoom(float fov, Camera camera, float time, boolean world) { return world ? Zoom.fov(fov) : fov; }

	/** Packs find out from this matrix how far away something is, and take what lies behind its end for sky. */
	@ModifyReturnValue(method = "getDepthFar", at = @At("RETURN"))
	private float seedhorizon$packFar(float far) {
		return SeedHorizon.active() && SeedHorizon.shadersActive() ? Math.max(far, (float) dev.seedhorizon.LodRenderer.packFar() * 1.05f + 1024) : far;
	}

	/**
	 * View bobbing also turns the camera, which swings the sky and everything far away across the screen. Only the steps up, down and aside are kept:
	 * they move what is near, while the distance stays still. The hand has its own bobbing.
	 */
	@WrapOperation(method = "renderLevel", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;bobView(Lcom/mojang/blaze3d/vertex/PoseStack;F)V"))
	private void seedhorizon$steadyDistance(GameRenderer r, PoseStack stack, float time, Operation<Void> bob) {
		if (!SeedHorizon.active()) {
			bob.call(r, stack, time);
			return;
		}
		var own = new PoseStack();
		bob.call(r, own, time);
		var m = own.last().pose();
		stack.translate(m.m30(), m.m31(), m.m32());
	}
}
