package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Shadows and the way from the camera to the player belong to what is close by, so they need the camera where it really is. See LodRenderer.shrink. */
@Pseudo
@Mixin(targets = {"net.irisshaders.iris.shadows.ShadowRenderer", "net.irisshaders.iris.uniforms.IrisExclusiveUniforms"}, remap = false)
public class IrisRealCameraMixin {
	@WrapOperation(method = "*", at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/uniforms/CameraUniforms;getUnshiftedCameraPosition()Lorg/joml/Vector3d;"), require = 0)
	private static Vector3d seedhorizon$real(Operation<Vector3d> lowered) {
		var p = Minecraft.getInstance().gameRenderer.mainCamera().position();
		return new Vector3d(p.x, p.y, p.z);
	}
}
