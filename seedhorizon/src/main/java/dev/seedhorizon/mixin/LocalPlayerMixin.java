package dev.seedhorizon.mixin;

import dev.seedhorizon.PortalRenderer;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No dizziness and purple haze in a portal one simply walks through. */
@Mixin(LocalPlayer.class)
public class LocalPlayerMixin {
	@Inject(method = "tick", at = @At("HEAD"))
	private void seedhorizon$go(CallbackInfo ci) {
		var p = (LocalPlayer) (Object) this;
		((PortalRenderer.Loads) p.connection).seedhorizon$loaded(p);
	}

	@Inject(method = "handlePortalTransitionEffect", at = @At("HEAD"), cancellable = true)
	private void seedhorizon$smooth(CallbackInfo ci) {
		if (!PortalRenderer.smooth()) return;
		var p = (LocalPlayer) (Object) this;
		p.portalEffectIntensity = p.oPortalEffectIntensity = 0;
		ci.cancel();
	}
}
