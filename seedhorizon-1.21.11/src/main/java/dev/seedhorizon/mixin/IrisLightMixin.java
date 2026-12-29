package dev.seedhorizon.mixin;

import dev.seedhorizon.LodRenderer;
import org.joml.Vector2i;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** See LodRenderer.packSky. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.CommonUniforms", remap = false)
public class IrisLightMixin {
	@Inject(method = "getEyeBrightness", at = @At("HEAD"), cancellable = true, require = 0)
	private static void seedhorizon$highUp(CallbackInfoReturnable<Vector2i> cir) {
		int sky = LodRenderer.packSky();
		if (sky >= 0) cir.setReturnValue(new Vector2i(0, sky));
	}
}
