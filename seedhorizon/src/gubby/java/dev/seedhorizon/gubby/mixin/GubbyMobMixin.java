package dev.seedhorizon.gubby.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.seedhorizon.gubby.GubbyMob;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.state.CreeperRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.UvMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Players and armour stands stay as they are. */
@Mixin(LivingEntityRenderer.class)
public abstract class GubbyMobMixin {
	@Unique private static final String SUBMIT = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V";

	@Shadow protected abstract float getWhiteOverlayProgress(LivingEntityRenderState state);

	@Unique private boolean gubby$mob() { return (Object) this instanceof MobRenderer<?, ?, ?>; }

	@WrapOperation(method = SUBMIT, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;setupRotations(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;FF)V"))
	private void gubby$instead(LivingEntityRenderer<?, ?, ?> self, LivingEntityRenderState state, PoseStack pose, float turn, float scale, Operation<Void> original, @Local(argsOnly = true) SubmitNodeCollector out, @Local(argsOnly = true) CameraRenderState camera) {
		original.call(self, state, pose, turn, scale);
		if (!gubby$mob() || state.isInvisible) return;
		pose.pushPose();
		if (state instanceof CreeperRenderState c) pose.scale(1 + c.swelling * 0.4f, 1 + c.swelling * 0.1f, 1 + c.swelling * 0.4f);
		GubbyMob.submit(state, pose, out, camera, LivingEntityRenderer.getOverlayCoords(state, getWhiteOverlayProgress(state)), scale, state.walkAnimationPos, state.walkAnimationSpeed);
		pose.popPose();
	}

	@WrapOperation(method = SUBMIT, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;IIILnet/minecraft/client/renderer/texture/UvMapping;I)V"))
	private void gubby$noModel(SubmitNodeCollector out, Model<?> model, Object state, PoseStack pose, RenderType type, int light, int overlay, int tint, UvMapping uv, int outline, Operation<Void> original) {
		if (!gubby$mob()) original.call(out, model, state, pose, type, light, overlay, tint, uv, outline);
	}

	@ModifyExpressionValue(method = SUBMIT, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;shouldRenderLayers(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;)Z"))
	private boolean gubby$noLayers(boolean layers) { return layers && !gubby$mob(); }
}
