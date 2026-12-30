package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.seedhorizon.FarView;
import dev.seedhorizon.PortalRenderer;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Smooth;
import dev.seedhorizon.Temporal;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class GameRendererMixin {
	/** Shader packs take the camera from here. */
	@ModifyReturnValue(method = "mainCamera", at = @At("RETURN"))
	private Camera seedhorizon$farCamera(Camera own) { return FarView.drawing ? FarView.camera : own; }

	/** The world and the hand are done, also those of shader packs. */
	@Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;tryTakeScreenshotIfNeeded()V"))
	private void seedhorizon$smooth(CallbackInfo ci) { Smooth.run(); }

	/** Before the game's own uniforms and Sodium read the projection, so that everything moves alike. */
	@Inject(method = "renderLevel", at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/GameRenderer;levelProjectionMatrixBuffer:Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;", ordinal = 0))
	private void seedhorizon$shift(CallbackInfo ci, @Local(ordinal = 0) Matrix4f projection, @Local(ordinal = 0) CameraRenderState camera) { Temporal.shift(projection, camera); }

	@Inject(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;render", shift = At.Shift.AFTER))
	private void seedhorizon$mix(CallbackInfo ci) { Temporal.mix(); }

	/**
	 * View bobbing also turns the camera, which swings the sky and everything far away across the screen. Only the steps up, down and aside are kept:
	 * they move what is near, while the distance stays still. The hand has its own bobbing.
	 */
	@WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;bobView(Lnet/minecraft/client/renderer/state/level/CameraRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;)V"))
	private void seedhorizon$steadyDistance(GameRenderer r, CameraRenderState camera, PoseStack stack, Operation<Void> bob) {
		if (!SeedHorizon.active()) {
			bob.call(r, camera, stack);
			return;
		}
		var own = new PoseStack();
		bob.call(r, camera, own);
		var m = own.last().pose();
		stack.translate(m.m30(), m.m31(), m.m32());
	}

	@WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;last()Lcom/mojang/blaze3d/vertex/PoseStack$Pose;", ordinal = 0))
	private PoseStack.Pose seedhorizon$bobbing(PoseStack stack, Operation<PoseStack.Pose> last) {
		var pose = last.call(stack);
		PortalRenderer.BOB.set(pose.pose());
		return pose;
	}
}
