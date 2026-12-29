package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Packs put their border fog at the "far" uniform. Without this they would fog the LODs away completely. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.CameraUniforms", remap = false)
public class IrisCameraUniformsMixin {
	/** See LodRenderer.shrink. */
	@ModifyReturnValue(method = "getUnshiftedCameraPosition", at = @At("RETURN"), require = 0)
	private static Vector3d seedhorizon$lower(Vector3d real) { return LodRenderer.packCamera(real); }

	@Inject(method = "getRenderDistanceInBlocks", at = @At("RETURN"), cancellable = true, require = 0)
	private static void seedhorizon$lodDistance(CallbackInfoReturnable<Integer> cir) {
		cir.setReturnValue(Math.max(cir.getReturnValueI(), (int) LodRenderer.packFar()));
	}
}
