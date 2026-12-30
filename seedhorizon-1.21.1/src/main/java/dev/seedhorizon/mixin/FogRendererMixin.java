package dev.seedhorizon.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.seedhorizon.SeedHorizon;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.world.level.material.FogType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = FogRenderer.class, priority = 1500)
public class FogRendererMixin {
	/** With few real chunks the game shows a pale sky without any blue, as if there was nothing but haze behind them. */
	@ModifyVariable(method = "setupColor", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private static int seedhorizon$clearSky(int chunks) { return SeedHorizon.lodRange() > 0 ? Math.max(chunks, 32) : chunks; }

	/** The haze at the end of the render distance would tint real chunks but not the ones behind them. Dense fog, as under water, stays. */
	@Inject(method = "setupFog", at = @At("RETURN"))
	private static void seedhorizon$pushBack(Camera camera, FogRenderer.FogMode mode, float distance, boolean thick, float time, CallbackInfo ci) {
		float range = (float) SeedHorizon.lodRange();
		if (range > 0 && mode == FogRenderer.FogMode.FOG_SKY && !thick && camera.getFluidInCamera() == FogType.NONE && FogRenderer.getPriorityFogFunction(camera.getEntity(), time) == null) RenderSystem.setShaderFogEnd(Math.max(RenderSystem.getShaderFogEnd(), 512));
		if (mode == FogRenderer.FogMode.FOG_TERRAIN) {
			dev.seedhorizon.Journal.fogStart = RenderSystem.getShaderFogStart();
			dev.seedhorizon.Journal.fogEnd = RenderSystem.getShaderFogEnd();
		}
		if (range <= 0 || thick || mode != FogRenderer.FogMode.FOG_TERRAIN || camera.getFluidInCamera() != FogType.NONE || FogRenderer.getPriorityFogFunction(camera.getEntity(), time) != null) return;
		RenderSystem.setShaderFogStart(Math.max(RenderSystem.getShaderFogStart(), range * .9f));
		RenderSystem.setShaderFogEnd(Math.max(RenderSystem.getShaderFogEnd(), range));
	}
}
