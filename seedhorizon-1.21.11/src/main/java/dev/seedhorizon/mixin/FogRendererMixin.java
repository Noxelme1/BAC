package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.gl.Painter;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.material.FogType;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = FogRenderer.class, priority = 500)
public class FogRendererMixin {
	/** With few real chunks the game shows a pale sky without any blue, as if there was nothing but haze behind them. */
	@ModifyVariable(method = "setupFog", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private int seedhorizon$clearSky(int chunks) { return SeedHorizon.lodRange() > 0 ? Math.max(chunks, 32) : chunks; }

	@Inject(method = "setupFog", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;getDevice()Lcom/mojang/blaze3d/systems/GpuDevice;"))
	private void seedhorizon$pushBack(CallbackInfoReturnable<Vector4f> cir, @Local(argsOnly = true) Camera camera, @Local FogData fog) {
		float range = (float) SeedHorizon.lodRange();
		if (range > 0) {
			// The haze of the air would tint real chunks but not the ones behind them. Some mods put it right at the end of the render distance.
			// Dense fog, as under water, stays.
			if (fog.environmentalEnd >= 256 || seedhorizon$air(camera)) {
				fog.environmentalStart = Math.max(fog.environmentalStart, range * .9f);
				fog.environmentalEnd = Math.max(fog.environmentalEnd, range);
			}
			fog.renderDistanceStart = Math.max(fog.renderDistanceStart, range * .9f);
			fog.renderDistanceEnd = Math.max(fog.renderDistanceEnd, range);
		}
		Painter.fogText = fog.environmentalStart + " " + fog.environmentalEnd + " " + fog.renderDistanceStart + " " + fog.renderDistanceEnd;
		boolean near = fog.environmentalEnd < fog.renderDistanceEnd;
		Painter.fogStart = near ? fog.environmentalStart : fog.renderDistanceStart;
		Painter.fogEnd = near ? fog.environmentalEnd : fog.renderDistanceEnd;
		dev.seedhorizon.Journal.fogStart = Painter.fogStart;
		dev.seedhorizon.Journal.fogEnd = Painter.fogEnd;
	}

	private static boolean seedhorizon$air(Camera camera) {
		return camera.getFluidInCamera() == FogType.NONE && !Minecraft.getInstance().gui.getBossOverlay().shouldCreateWorldFog()
			&& !(camera.entity() instanceof LivingEntity e && (e.hasEffect(MobEffects.BLINDNESS) || e.hasEffect(MobEffects.DARKNESS)));
	}
}
