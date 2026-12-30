package dev.seedhorizon.mixin;

import dev.seedhorizon.SeedHorizon;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Real chunks must not vanish in fog at the render distance: the landscape goes on behind them. Comes first, because Sodium copies the values at the same place. */
@Mixin(value = FogRenderer.class, priority = 500)
public class FogRendererMixin {
	/** With few real chunks the game shows a pale sky without any blue, as if there was nothing but haze behind them. */
	@ModifyVariable(method = "setupFog", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private int seedhorizon$clearSky(int chunks) { return SeedHorizon.lodRange() > 0 ? Math.max(chunks, 32) : chunks; }

	@Inject(method = "setupFog", at = @At("RETURN"))
	private void seedhorizon$pushBack(CallbackInfoReturnable<FogData> cir) {
		float range = (float) SeedHorizon.lodRange();
		FogData fog = cir.getReturnValue();
		dev.seedhorizon.Journal.fogStart = Math.min(fog.environmentalStart, fog.renderDistanceStart);
		dev.seedhorizon.Journal.fogEnd = Math.min(fog.environmentalEnd, fog.renderDistanceEnd);
		if (range <= 0) return;
		// The haze of clear days would tint real chunks but not the ones behind them. Dense fog, as under water, stays.
		if (fog.environmentalEnd >= 256) {
			fog.environmentalStart = Math.max(fog.environmentalStart, range * .9f);
			fog.environmentalEnd = Math.max(fog.environmentalEnd, range);
		}
		fog.renderDistanceStart = Math.max(fog.renderDistanceStart, range * .9f);
		fog.renderDistanceEnd = Math.max(fog.renderDistanceEnd, range);
	}
}
