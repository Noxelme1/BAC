package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Packs find out where a pixel looks by turning the projection around and dividing by w. For the sky, which is as far away as
 * the depth goes, w is 1 / the far end of the view. Beyond some million blocks that is lost between two much larger numbers,
 * and what comes out is 0: a black sky. So w stays at what it is some 500,000 blocks away. The direction is the same.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.MatrixUniforms$Inverted", remap = false)
public class IrisInverseMixin {
	private static final float LEAST = 1 / 524_288f;

	@ModifyReturnValue(method = "get()Lorg/joml/Matrix4fc;", at = @At("RETURN"), require = 0)
	private Matrix4fc seedhorizon$sky(Matrix4fc m) {
		// Only a view in perspective has a w that depends on the depth.
		if (m.m23() == 0 || !(m.m23() + m.m33() < LEAST)) return m;
		return new Matrix4f(m).m33(LEAST - m.m23());
	}
}
