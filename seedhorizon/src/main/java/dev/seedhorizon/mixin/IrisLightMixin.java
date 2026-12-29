package dev.seedhorizon.mixin;

import dev.seedhorizon.FarView;
import dev.seedhorizon.LodRenderer;
import net.minecraft.world.level.LightLayer;
import org.joml.Vector2i;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Iris asks for the light at the player, who is still on this side of the portal. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.CommonUniforms", remap = false)
public class IrisLightMixin {
	@Inject(method = "getEyeBrightness", at = @At("HEAD"), cancellable = true, require = 0)
	private static void seedhorizon$farLight(CallbackInfoReturnable<Vector2i> cir) {
		if (FarView.drawing) cir.setReturnValue(new Vector2i(FarView.light(LightLayer.BLOCK) * 16, FarView.light(LightLayer.SKY) * 16));
		else {
			int sky = LodRenderer.packSky();
			if (sky >= 0) cir.setReturnValue(new Vector2i(0, sky));
		}
	}
}
