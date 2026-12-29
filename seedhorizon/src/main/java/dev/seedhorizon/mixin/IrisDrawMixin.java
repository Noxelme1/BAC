package dev.seedhorizon.mixin;

import dev.seedhorizon.compat.IrisFast;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** See IrisFast. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.WorldRenderPass", remap = false)
public class IrisDrawMixin {
	@Inject(method = "beforeDraw", at = @At("HEAD"), cancellable = true, require = 0)
	private void seedhorizon$sameProgram(CallbackInfo ci) {
		if (IrisFast.skip) ci.cancel();
		else IrisFast.asked = true;
	}
}
